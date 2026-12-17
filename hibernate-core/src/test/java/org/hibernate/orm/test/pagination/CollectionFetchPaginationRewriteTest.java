package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;

/// Pagination must preserve complete collections when the projection contains a subquery.
/// When the rewrite is needed to preserve the rows of the query, it is performed with or
/// without pagination.
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationRewriteTest.Parent.class,
		CollectionFetchPaginationRewriteTest.Child.class
})
@SessionFactory(useCollectingStatementObserver = true)
class CollectionFetchPaginationRewriteTest {
	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 5; id++ ) {
				final var parent = new Parent();
				parent.id = id;
				session.persist( parent );
				for ( int i = 0; i < 3; i++ ) {
					final var child = new Child();
					child.id = id * 10 + i;
					child.parent = parent;
					session.persist( child );
				}
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource({ "false,false", "false,true", "true,false", "true,true" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSubqueryInSelect.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21409")
	void subqueryProjectionPaginatesCompleteResults(
			boolean hqlLimit,
			boolean stream,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			final var sql = scope.getCollectingStatementObserver();
			sql.clear();
			final var query = session.createSelectionQuery(
					"select p, (select count(*) from RewriteChild c where c.parent = p)"
							+ " from RewriteParent p left join fetch p.children order by p.id"
							+ (hqlLimit ? " limit :max offset :first" : ""),
					Object[].class
			);
			if ( hqlLimit ) {
				query.setParameter( "first", 1 ).setParameter( "max", 2 );
			}
			else {
				query.setFirstResult( 1 ).setMaxResults( 2 );
			}
			try ( var results = stream ? query.getResultStream() : query.list().stream() ) {
				final var rows = results.toList();
				assertThat( rows ).hasSize( 2 );
				for ( int i = 0; i < rows.size(); i++ ) {
					final var parent = (Parent) rows.get( i )[0];
					assertThat( parent.id ).isEqualTo( i + 2 );
					assertThat( rows.get( i )[1] ).isEqualTo( 3L );
					assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
					assertThat( parent.children ).extracting( child -> child.id )
							.containsExactlyInAnyOrder( parent.id * 10, parent.id * 10 + 1, parent.id * 10 + 2 );
				}
			}
			assertThat( sql.getSqlQueries() ).hasSize( 1 );
			assertThat( sql.getSqlQueries().get( 0 ).toLowerCase() ).contains( "from (select" );
		} );
	}

	// A subquery or CTE has no identifier, so the rows of the query are numbered
	// in a derived table, whether or not the query is paginated
	@ParameterizedTest
	@MethodSource("requiredRewrites")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21409")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	void requiredRewritePreservesResults(
			boolean cte,
			boolean profile,
			boolean tuple,
			boolean limited,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			if ( profile ) {
				session.enableFetchProfile( "rewrite-children" );
			}
			final String hql = (cte ? "with ids as (select p.id as id from RewriteParent p) " : "")
					+ (tuple ? "select p, p.id from " : "select p from ")
					+ (cte ? "ids i" : "(select p.id as id from RewriteParent p) i")
					+ " join RewriteParent p on p.id = i.id"
					+ (profile ? "" : " left join fetch p.children") + " order by p.id";
			final Class<?> resultType = tuple ? Object[].class : Parent.class;
			final var query = session.createSelectionQuery( hql, resultType );
			if ( limited ) {
				query.setFirstResult( 1 ).setMaxResults( 2 );
			}
			final var sql = scope.getCollectingStatementObserver();
			sql.clear();
			assertRequiredRewriteResults( query.getResultList(), tuple, limited );
			session.clear();
			try ( var results = query.getResultStream() ) {
				assertRequiredRewriteResults( results.toList(), tuple, limited );
			}
			assertThat( sql.getSqlQueries() ).hasSize( 2 );
		} );
	}

	private static void assertRequiredRewriteResults(List<?> results, boolean tuple, boolean limited) {
		assertThat( results ).hasSize( limited ? 2 : 5 );
		for ( int i = 0; i < results.size(); i++ ) {
			final var result = results.get( i );
			final var parent = (Parent) ( tuple ? ( (Object[]) result )[0] : result );
			assertThat( parent.id ).isEqualTo( limited ? i + 2 : i + 1 );
			if ( tuple ) {
				assertThat( ( (Object[]) result )[1] ).isEqualTo( parent.id );
			}
			assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
			assertThat( parent.children ).extracting( child -> child.id )
					.containsExactlyInAnyOrder( parent.id * 10, parent.id * 10 + 1, parent.id * 10 + 2 );
		}
	}

	static Stream<Arguments> requiredRewrites() {
		return Stream.of( false, true ).flatMap( cte ->
				Stream.of( false, true ).flatMap( profile ->
						Stream.of( false, true ).flatMap( tuple ->
								Stream.of( false, true ).map( limited -> Arguments.of( cte, profile, tuple, limited ) )
						)
				)
		);
	}

	@Entity(name = "RewriteParent")
	@FetchProfile(
			name = "rewrite-children",
			fetchOverrides = @FetchProfile.FetchOverride(entity = Parent.class, association = "children", mode = FetchMode.JOIN)
	)
	public static class Parent {
		@Id
		int id;
		@OneToMany(mappedBy = "parent")
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "RewriteChild")
	public static class Child {
		@Id
		int id;
		@ManyToOne(fetch = LAZY)
		Parent parent;
	}
}
