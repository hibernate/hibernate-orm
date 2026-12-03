package org.hibernate.orm.test.sql.ast;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.sql.ast.internal.SQLServerSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseConstant;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.StandardVirtualTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.hibernate.testing.orm.junit.Jira;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Records the collector behavior before changing the WHERE hook contract.
/// Some assertions intentionally describe duplicate predicates or translation
/// failures. They are baseline observations, not desired regression behavior.
/// The producer cases invoke real FROM/APPLY rendering on constructed SQL ASTs;
/// they do not claim to exercise HQL conversion or a SQL Server database.
///
/// @author Steve Ebersole
@Jira( "https://hibernate.atlassian.net/browse/HHH-21347" )
class SqlAstTranslatorQueryGroupCollectorCharacterizationTests {

	@Test
	void aGroupWithoutPendingRestrictionsNeedsNoPredicateWrapper() {
		final var fixture = new Fixture();
		final var group = fixture.group( true );
		final var translator = fixture.translator( group );

		final var operation = translator.translate( null, new QueryOptionsImpl() );

		assertThat( operation.getSqlString() )
				.isEqualTo( "select 1 from first_item a union all select 1 from second_item b" );
		assertThat( translator.groups ).containsExactly( new Observation( group, null, null, false ) );
		assertThat( translator.pending() ).isFalse();
		assertThat( new ArrayList<JdbcParameterBinder>( operation.getParameterBinders() ) ).isEmpty();
	}

	@Test
	void injectedPendingRestrictionsWithoutRowNumberingFailBeforeConsumption() {
		final var fixture = new Fixture();
		final var group = fixture.group( true );
		final var translator = fixture.translator( group );
		translator.seed( fixture.comparison( "7", fixture.firstParameter ) );

		assertThatNullPointerException()
				.isThrownBy( () -> translator.translate( null, new QueryOptionsImpl() ) )
				.withStackTraceContaining( "getFetchClauseTypeForRowNumbering" );

		assertThat( translator.groups ).containsExactly( new Observation( group, null, null, true ) );
		assertThat( translator.pending() ).isTrue();
		assertThat( translator.clauses ).isEmpty();
	}

	@Test
	void injectedPendingRestrictionsAreDuplicatedByARowNumberedGroup() {
		final var fixture = new Fixture();
		final var group = fixture.windowedGroup( true );
		final var translator = fixture.translator( group );
		translator.seed( fixture.comparison( "7", fixture.firstParameter ) );

		final var operation = translator.translate( null, new QueryOptionsImpl() );

		assertThat( operation.getSqlString() ).contains( " where 7=? and 7=?" );
		assertThat( new ArrayList<JdbcParameterBinder>( operation.getParameterBinders() ) )
				.containsExactly( fixture.firstParameter, fixture.firstParameter );
		assertThat( translator.groups ).hasSize( 2 ).allMatch( observation -> observation.pending() );
		assertThat( translator.clauses ).hasSize( 2 ).allMatch( observation -> !observation.pending() );
		assertThat( translator.pending() ).isFalse();
	}

	@Test
	void querySpecsSaveAndRestorePendingRestrictionsAroundTheirChildren() {
		final var fixture = new Fixture();
		final var nested = fixture.group( false );
		final var outer = fixture.querySpec( true, "work_item", "w" );
		outer.applyPredicate( new ExistsPredicate( nested, false, fixture.booleanType ) );
		final var translator = fixture.translator( outer );
		translator.seed( fixture.comparison( "7", fixture.firstParameter ) );

		final var operation = translator.translate( null, new QueryOptionsImpl() );

		assertThat( translator.groups )
				.containsExactly( new Observation( nested, outer, Clause.WHERE, false ) );
		assertThat( operation.getSqlString() ).doesNotContain( "7=?" );
		assertThat( new ArrayList<JdbcParameterBinder>( operation.getParameterBinders() ) ).isEmpty();
		assertThat( translator.pending() ).isTrue();
	}

	@Test
	void applyTransfersItsJoinPredicateToTheGroupWithoutTestInjection() {
		final var fixture = new Fixture();
		final var nested = fixture.windowedGroup( false );
		final var outer = fixture.querySpec( true, "work_item", "w" );
		fixture.addApply( outer, nested, fixture.comparison( "w.id", fixture.firstParameter ) );
		final var translator = fixture.translator( outer );

		final var operation = translator.translate( null, new QueryOptionsImpl() );

		assertThat( operation.getSqlString() )
				.contains( "cross apply", " where w.id=? and w.id=?" );
		assertThat( new ArrayList<JdbcParameterBinder>( operation.getParameterBinders() ) )
				.containsExactly( fixture.firstParameter, fixture.firstParameter );
		assertThat( translator.groups ).hasSize( 2 ).allMatch( observation -> observation.pending() );
		assertThat( translator.pending() ).isFalse();
	}

	@Test
	void applyWithoutPaginationAlsoReachesThePendingGroupFailure() {
		final var fixture = new Fixture();
		final var nested = fixture.group( false );
		final var outer = fixture.querySpec( true, "work_item", "w" );
		fixture.addApply( outer, nested, fixture.comparison( "w.id", fixture.firstParameter ) );
		final var translator = fixture.translator( outer );

		assertThatNullPointerException()
				.isThrownBy( () -> translator.translate( null, new QueryOptionsImpl() ) )
				.withStackTraceContaining( "getFetchClauseTypeForRowNumbering" );

		assertThat( translator.groups )
				.containsExactly( new Observation( nested, outer, Clause.FROM, true ) );
	}

	@Test
	void applyAlsoConsumesAnEnclosingPredicateProducedByAVirtualFromRoot() {
		final var fixture = new Fixture();
		final var nested = fixture.windowedGroup( false );
		final var outer = fixture.virtualRootQuery( fixture.comparison( "w.id", fixture.firstParameter ) );
		fixture.addApply( outer, nested, fixture.comparison( "1", fixture.secondParameter ) );
		final var translator = fixture.translator( outer );

		final var operation = translator.translate( null, new QueryOptionsImpl() );

		assertThat( operation.getSqlString() )
				.contains( "cross apply", "w.id=? and 1=? and w.id=? and 1=?" )
				.endsWith( "derived_values(value)" );
		assertThat( new ArrayList<JdbcParameterBinder>( operation.getParameterBinders() ) ).containsExactly(
				fixture.firstParameter, fixture.secondParameter, fixture.firstParameter, fixture.secondParameter );
		assertThat( translator.pending() ).isFalse();
	}

	@Test
	void aGroupVisitedInWhereSeesTheEnclosingFromPredicate() {
		final var fixture = new Fixture();
		final var nested = fixture.windowedGroup( false );
		final var outer = fixture.virtualRootQuery( fixture.comparison( "w.id", fixture.firstParameter ) );
		outer.applyPredicate( new ExistsPredicate( nested, false, fixture.booleanType ) );
		final var translator = fixture.translator( outer );

		final var operation = translator.translate( null, new QueryOptionsImpl() );

		assertThat( translator.groups ).hasSize( 2 ).allMatch( observation -> observation.pending()
				&& observation.parent() == outer && observation.clause() == Clause.WHERE );
		assertThat( operation.getSqlString() ).contains( "where w.id=? and w.id=?" );
		assertThat( new ArrayList<JdbcParameterBinder>( operation.getParameterBinders() ) ).containsExactly(
				fixture.firstParameter, fixture.firstParameter, fixture.firstParameter );
		assertThat( translator.pending() ).isFalse();
	}

	private record Observation(QueryPart part, QueryPart parent, Clause clause, boolean pending) {
	}

	private static class Fixture {
		final TypeConfiguration types = new TypeConfiguration();
		final BasicType<Integer> integerType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );
		final BasicType<Boolean> booleanType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.BOOLEAN );
		final JdbcParameterImpl firstParameter = new JdbcParameterImpl( integerType, 0 );
		final JdbcParameterImpl secondParameter = new JdbcParameterImpl( integerType, 1 );
		final SessionFactoryImplementor factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );

		Fixture() {
			when( factory.getTypeConfiguration() ).thenReturn( types );
			when( factory.getJdbcServices().getDialect() ).thenReturn( new SQLServerDialect() );
			when( factory.getJdbcServices().getParameterMarkerStrategy() ).thenReturn( ParameterMarkerStrategyStandard.INSTANCE );
			when( factory.getJdbcSelectWithActionsBuilder() )
					.thenAnswer( invocation -> new JdbcSelectWithActions.Builder() );
		}

		QuerySpec querySpec(boolean root, String table, String alias) {
			final var spec = new QuerySpec( root );
			spec.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, new QueryLiteral<>( 1, integerType ) ) );
			spec.getFromClause().addRoot( new StandardTableGroup(
					true, new NavigablePath( table ), mock( TableGroupProducer.class ), alias,
					new NamedTableReference( table, alias ), new SqlAliasBaseConstant( alias ), factory ) );
			return spec;
		}

		QueryGroup group(boolean root) {
			return new QueryGroup( root, SetOperator.UNION_ALL, List.of(
					querySpec( false, "first_item", "a" ), querySpec( false, "second_item", "b" ) ) );
		}

		QueryGroup windowedGroup(boolean root) {
			final var group = group( root );
			group.setFetchClauseExpression( new QueryLiteral<>( 2, integerType ), FetchClauseType.ROWS_WITH_TIES );
			return group;
		}

		Predicate comparison(String column, JdbcParameterImpl parameter) {
			return new ComparisonPredicate( new ColumnReference( (String) null, column, false, null, integerType ),
					ComparisonOperator.EQUAL, parameter );
		}

		void addApply(QuerySpec outer, QueryGroup group, Predicate predicate) {
			final var root = underlyingRoot( outer );
			final var path = new NavigablePath( "derived_values" );
			final var derived = new QueryPartTableGroup( path, mock( TableGroupProducer.class ),
					new SelectStatement( group ), "derived_values", List.of( "value" ), true, true, factory );
			root.addTableGroupJoin( new TableGroupJoin( path, SqlAstJoinType.INNER, derived, predicate ) );
		}

		QuerySpec virtualRootQuery(Predicate predicate) {
			final var root = querySpec( true, "work_item", "w" ).getFromClause().getRoots().get( 0 );
			final var path = new NavigablePath( "work_item" ).append( "virtual" );
			final var virtual = new StandardVirtualTableGroup( path, mock( ModelPartContainer.class ), root, false );
			virtual.addTableGroupJoin( new TableGroupJoin( path, SqlAstJoinType.INNER, root, predicate ) );
			final var outer = new QuerySpec( true );
			outer.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, new QueryLiteral<>( 1, integerType ) ) );
			outer.getFromClause().addRoot( virtual );
			return outer;
		}

		TableGroup underlyingRoot(QuerySpec outer) {
			final var root = outer.getFromClause().getRoots().get( 0 );
			return root instanceof StandardVirtualTableGroup virtual ? virtual.getTableGroupJoins().get( 0 ).getJoinedGroup()
					: root;
		}

		RecordingTranslator translator(QueryPart part) {
			return new RecordingTranslator( new SqlAstTranslationRequest.Select( factory, new SelectStatement( part ) ) );
		}
	}

	static class RecordingTranslator extends SQLServerSqlAstTranslator<JdbcSelect> {
		final List<Observation> groups = new ArrayList<>();
		final List<Observation> clauses = new ArrayList<>();

		RecordingTranslator(SqlAstTranslationRequest.Select request) {
			super( request );
		}

		void seed(Predicate predicate) {
			addAdditionalWherePredicate( predicate );
		}

		boolean pending() {
			return hasWhere( null );
		}

		@Override
		protected void renderQueryGroup(QueryGroup queryGroup) {
			groups.add( new Observation( queryGroup, getCurrentQueryPart(), getCurrentClause(), pending() ) );
			super.renderQueryGroup( queryGroup );
		}

		@Override
		protected void renderQueryClauses(QuerySpec querySpec) {
			clauses.add( new Observation( querySpec, getCurrentQueryPart(), getCurrentClause(), pending() ) );
			super.renderQueryClauses( querySpec );
		}
	}
}
