package org.hibernate.orm.test.sql.ast;

import java.util.List;

import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.orm.test.sql.ast.SqlAstTranslatorQueryGroupCollectorHqlTests.CollectorItem;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.dialect.sql.ast.spi.StandardSqlAstTranslator;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Executes WHERE conjunctions with SQL's true, false and unknown values.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = CollectorItem.class)
@SessionFactory(useCollectingStatementObserver = true)
class SqlAstTranslatorWhereSemanticsTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21242")
	void combinedOpaqueAndStructuredPredicatesPreserveThreeValuedLogic(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var factory = session.getFactory();
			final var types = factory.getTypeConfiguration();
			for (Integer left : new Integer[] { 0, 1, null }) {
				for (Integer right : new Integer[] { 0, 1, null }) {
					for (boolean opaque : new boolean[] { false, true }) {
						final Predicate explicit;
						if ( opaque ) {
							explicit = new SqlFragmentPredicate( operandSql( left ) + "=1 or 0=1" );
						}
						else {
							final var disjunction = new Junction( Junction.Nature.DISJUNCTION );
							disjunction.add( comparison( left, types ) );
							disjunction.add( comparison( 0, types ) );
							explicit = disjunction;
						}
						final Predicate additional = opaque
								? new SqlFragmentPredicate( operandSql( right ) + "=1" )
								: comparison( right, types );
						final var translator = new WhereTranslator( factory );
						final String sql = translator.sql( explicit, additional );
						final List<?> rows = session.createNativeQuery( sql, Integer.class ).getResultList();
						assertThat( rows ).as( "left=%s, right=%s, opaque=%s: %s", left, right, opaque, sql )
								.hasSize( Integer.valueOf( 1 ).equals( left ) && Integer.valueOf( 1 ).equals( right ) ? 1 : 0 );
						// FALSE becomes TRUE under NOT; UNKNOWN must remain UNKNOWN.
						final var conjunction = new Junction();
						conjunction.add( new GroupedPredicate( explicit ) );
						conjunction.add( new GroupedPredicate( additional ) );
						final var negatedSql = new WhereTranslator( factory ).sql(
								new NegatedPredicate( conjunction ),
								null
						);
						final var negatedRows = session.createNativeQuery( negatedSql, Integer.class ).getResultList();
						assertThat( negatedRows )
								.as( "NOT: left=%s, right=%s, opaque=%s: %s", left, right, opaque, negatedSql )
								.hasSize( Integer.valueOf( 0 ).equals( left ) || Integer.valueOf( 0 ).equals( right ) ? 1 : 0 );
					}
				}
			}
		} );
	}

	@Test
	@RequiresDialect(SQLServerDialect.class)
	void applyOnPredicateIsCollectedAndExecutedOnceInTheNativePipeline(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var item = new CollectorItem();
			item.id = 1;
			session.persist( item );
			session.flush();
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var query = session.createQuery(
					"select w.id from CollectorItem w join lateral "
							+ "(select a.id as item_id from CollectorItem a where a.id = w.id) d "
							+ "on w.id = :guard", Integer.class );
			assertThat( query.setParameter( "guard", 1 ).getResultList() ).containsExactly( 1 );
			assertThat( query.setParameter( "guard", 2 ).getResultList() ).isEmpty();
			assertThat( observer.getSqlQueries() ).hasSize( 2 ).allSatisfy( sql -> {
				assertThat( sql ).contains( "cross apply", ") and (" );
				assertThat( sql.chars().filter( character -> character == '?' ).count() ).isEqualTo( 1 );
			} );
		} );
	}

	private static String operandSql(Integer value) {
		// Spanner rejects literal NULL as a comparison operand. This typed
		// expression still evaluates to NULL, so comparison with 1 is UNKNOWN.
		return value == null ? "case when 1=0 then 1 else null end" : value.toString();
	}

	private static ComparisonPredicate comparison(Integer value, TypeConfiguration types) {
		final var integerType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );
		final Expression operand;
		if ( value == null ) {
			final var unknown = new CaseSearchedExpression( integerType );
			unknown.when(
					new ComparisonPredicate(
							new QueryLiteral<>( 1, integerType ),
							ComparisonOperator.EQUAL,
							new QueryLiteral<>( 0, integerType )
					),
					new QueryLiteral<>( 1, integerType )
			);
			unknown.otherwise( new QueryLiteral<>( null, integerType ) );
			operand = unknown;
		}
		else {
			operand = new QueryLiteral<>( value, integerType );
		}
		return new ComparisonPredicate(
				operand,
				ComparisonOperator.EQUAL,
				new QueryLiteral<>( 1, integerType )
		);
	}

	private static class WhereTranslator extends StandardSqlAstTranslator<JdbcSelect> {
		WhereTranslator(SessionFactoryImplementor factory) {
			super( new SqlAstTranslationRequest.Select( factory, new SelectStatement( new QuerySpec( true ) ) ) );
		}

		String sql(Predicate explicit, Predicate additional) {
			appendSql( "select 1 from " );
			appendSql( getSingleRowTableExpression() );
			if ( getDialect().getSingleRowTableSupport().canBeAliased() ) {
				appendSql( " d_" );
				if ( getDialect().getSingleRowTableSupport().needsColumnAlias() ) {
					appendSql( "(c0)" );
				}
			}
			addAdditionalWherePredicate( additional );
			visitWhereClause( explicit );
			return getSql();
		}
	}
}
