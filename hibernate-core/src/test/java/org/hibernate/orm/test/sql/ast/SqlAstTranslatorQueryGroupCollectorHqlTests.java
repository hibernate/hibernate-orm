package org.hibernate.orm.test.sql.ast;

import java.util.regex.Pattern;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.query.internal.SelectionQueryImpl;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.orm.test.sql.ast.SqlAstTranslatorQueryGroupCollectorCharacterizationTests.RecordingTranslator;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcSelect;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

/// Exercises HQL conversion under the bootstrap dialect followed by SQL Server
/// rendering. This does not establish that SQL Server's own SQM conversion
/// produces the same AST, and does not execute SQL Server SQL against H2.
/// These are collector characterization tests, not database validity tests.
///
/// @author Steve Ebersole
@Jira( "https://hibernate.atlassian.net/browse/HHH-21347" )
@DomainModel(annotatedClasses = SqlAstTranslatorQueryGroupCollectorHqlTests.CollectorItem.class)
@SessionFactory
class SqlAstTranslatorQueryGroupCollectorHqlTests {

	@Test
	void hqlApplyOnPredicateIsDuplicatedInsideThePaginatedGroup(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final JdbcSelect operation = translate( session.unwrap( SessionImplementor.class ), true );

			assertThat( operation.getSqlString() )
					.contains( "cross apply", "rnk<=2" )
					.containsPattern( "where (\\w+\\.id)=\\? and \\1=\\?" );
			assertThat( operation.getParameterBinders() ).hasSize( 2 );
			assertThat( operation.getParameterBinders().get( 0 ) )
					.isSameAs( operation.getParameterBinders().get( 1 ) );
			assertThat( operation.getSqlString().chars().filter( character -> character == '?' ).count() ).isEqualTo( 2 );
		} );
	}

	@Test
	void hqlApplyWithoutPaginationReachesThePendingGroupFailure(SessionFactoryScope scope) {
		scope.inSession( session -> assertThatNullPointerException()
				.isThrownBy( () -> translate( session.unwrap( SessionImplementor.class ), false ) )
				.withStackTraceContaining( "getFetchClauseTypeForRowNumbering" ) );
	}

	@Test
	void hqlApplyPredicateRetainsTheAliasDeclaredOutsideItsWrapper(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final String sql = translate( session.unwrap( SessionImplementor.class ), true, true ).getSqlString();
			final var matcher = Pattern.compile( "where (\\w+)\\.(\\w+)=\\? and \\1\\.\\2=\\?" ).matcher( sql );

			assertThat( matcher.find() ).as( "duplicated reference to the derived result: %s", sql ).isTrue();
			final String alias = matcher.group( 1 );
			assertThat( sql.lastIndexOf( " " + alias + "(" + matcher.group( 2 ) + ")" ) )
					.as( "the derived table alias is declared outside the wrapper containing its WHERE" )
					.isGreaterThan( matcher.end() );
		} );
	}

	@Test
	void aQuerySpecAlsoReceivesTheApplyHandoff(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final JdbcSelect operation = translate( session.unwrap( SessionImplementor.class ), false, false, false );

			assertThat( operation.getSqlString() ).contains( "cross apply" ).containsPattern( "where \\w+\\.id=\\?" );
			assertThat( operation.getParameterBinders() ).hasSize( 1 );
			assertThat( operation.getSqlString().chars().filter( character -> character == '?' ).count() ).isEqualTo( 1 );
		} );
	}

	@Test
	void aQuerySpecHandoffAlsoRetainsTheOutsideDerivedAlias(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final String sql = translate( session.unwrap( SessionImplementor.class ), false, true, false ).getSqlString();
			final var matcher = Pattern.compile( "where (\\w+)\\.(\\w+)=\\?" ).matcher( sql );

			assertThat( matcher.find() ).as( "derived-result reference: %s", sql ).isTrue();
			assertThat( sql.lastIndexOf( " " + matcher.group( 1 ) + "(" + matcher.group( 2 ) + ")" ) )
					.as( "the referenced alias is declared outside the query spec receiving the handoff: %s", sql )
					.isGreaterThan( matcher.end() );
		} );
	}

	private static JdbcSelect translate(SessionImplementor session, boolean paginated) {
		return translate( session, paginated, false );
	}

	private static JdbcSelect translate(SessionImplementor session, boolean paginated, boolean derivedReference) {
		return translate( session, paginated, derivedReference, true );
	}

	private static JdbcSelect translate(
			SessionImplementor session, boolean paginated, boolean derivedReference, boolean setOperation) {
		final String body = setOperation
				? "(select a.id as item_id from CollectorItem a union all select b.id as item_id from CollectorItem b)"
				: "select a.id as item_id from CollectorItem a";
		final String hql = """
				select w.id
				from CollectorItem w
				join lateral (
					%s
					%s
				) d on %s = :guard
				""".formatted( body, paginated ? "order by item_id fetch first 2 rows with ties" : "",
					derivedReference ? "d.item_id" : "w.id" );
		final var query = (SelectionQueryImpl<?>) session.createSelectionQuery( hql, Integer.class ).setParameter( "guard", 1 );
		final var realFactory = session.getFactory();
		try {
			final var interpretation = realFactory.getQueryEngine().getSqmTranslatorFactory().createSelectTranslator(
					new SqmTranslationRequest.Select( query.getSqmStatement(), query.getQueryOptions(),
							query.getDomainParameterXref(), query.getParameterBindings(), session.getLoadQueryInfluencers(),
							realFactory.getSqlTranslationEngine(), true ) ).translate();

			// Keep the real mapping/type services, replacing only the rendering dialect.
			final var services = mock( JdbcServices.class, delegatesTo( realFactory.getJdbcServices() ) );
			doReturn( new SQLServerDialect() ).when( services ).getDialect();
			final var renderingFactory = mock( SessionFactoryImplementor.class, delegatesTo( realFactory ) );
			doReturn( services ).when( renderingFactory ).getJdbcServices();
			final var translator = new RecordingTranslator(
					new SqlAstTranslationRequest.Select( renderingFactory, interpretation.getSqlAst() ) );
			return translator.translate( JdbcParameterBindings.NO_BINDINGS, query.getQueryOptions() );
		}
		finally {
			query.getDomainParameterXref().clearExpansions();
		}
	}

	@Entity(name = "CollectorItem")
	static class CollectorItem {
		@Id
		Integer id;
	}
}
