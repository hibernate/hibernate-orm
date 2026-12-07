package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Tuple;

import org.hibernate.ScrollMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.internal.scrollable.ListScrollableResults;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.annotations.FetchMode.JOIN;

/**
 * A collection fetched by a fetch profile must not multiply the results of a
 * paginated query which selects a single entity packaged in an array or tuple.
 */
@DomainModel(annotatedClasses = {
		FetchProfileSingleEntityTuplePaginationTest.Parent.class,
		FetchProfileSingleEntityTuplePaginationTest.Child.class
})
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-21376")
class FetchProfileSingleEntityTuplePaginationTest {

	static final String HQL = "select p from Parent p order by p.id";

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int parentId = 1; parentId <= 2; parentId++ ) {
				final var parent = new Parent();
				parent.id = parentId;
				session.persist( parent );
				for ( int i = 1; i <= 3; i++ ) {
					final var child = new Child();
					child.id = parentId * 10 + i;
					child.parent = parent;
					session.persist( child );
				}
			}
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void objectArrayWithoutLimit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			assertThat( session.createSelectionQuery( HQL, Object[].class ).getResultList() ).hasSize( 2 );
		} );
	}

	@Test
	void multipleSelectionsMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			assertThat( session.createSelectionQuery( "select p, p.id from Parent p order by p.id", Object[].class )
					.setMaxResults( 1 ).getResultList() ).hasSize( 1 );
		} );
	}

	@Test
	void entityMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			assertThat( session.createSelectionQuery( HQL, Parent.class )
					.setMaxResults( 1 ).getResultList() ).hasSize( 1 );
		} );
	}

	@Test
	void objectArrayMaxResultsWithoutProfile(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createSelectionQuery( HQL, Object[].class )
				.setMaxResults( 1 ).getResultList() ).hasSize( 1 ) );
	}

	@Test
	void objectArrayMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			final var rows = session.createSelectionQuery( HQL, Object[].class ).setMaxResults( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( ( (Parent) rows.get( 0 )[0] ).children ).hasSize( 3 );
		} );
	}

	@Test
	void tupleMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			assertThat( session.createSelectionQuery( HQL, Tuple.class )
					.setMaxResults( 1 ).getResultList() ).hasSize( 1 );
		} );
	}

	@Test
	void implicitSelectObjectArrayMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			assertThat( session.createSelectionQuery( "from Parent p order by p.id", Object[].class )
					.setMaxResults( 1 ).getResultList() ).hasSize( 1 );
		} );
	}

	@Test
	void objectArrayFirstResult(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			final var rows = session.createSelectionQuery( HQL, Object[].class ).setFirstResult( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( ( (Parent) rows.get( 0 )[0] ).id ).isEqualTo( 2 );
		} );
	}

	@Test
	void objectArrayStreamMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			try ( var rows = session.createSelectionQuery( HQL, Object[].class ).setMaxResults( 1 ).getResultStream() ) {
				assertThat( rows.toList() ).hasSize( 1 );
			}
		} );
	}

	@Test
	void objectArrayScrollMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			final List<Object[]> rows = new ArrayList<>();
			try ( var results = session.createSelectionQuery( HQL, Object[].class )
					.setMaxResults( 1 ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( results.next() ) {
					rows.add( results.get() );
				}
			}
			assertThat( rows ).hasSize( 1 );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = { "p", "p, p.id" } )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21376" )
	void uniqueRootsDoNotNeedRowNumbering(String selection, SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			final var rows = session.createSelectionQuery(
						"select " + selection + " from Parent p order by p.id",
						Object[].class
					)
					.setFirstResult( 1 ).setMaxResults( 1 ).list();
			assertThat( rows ).hasSize( 1 );
			final var parent = (Parent) rows.get( 0 )[0];
			assertThat( parent.id ).isEqualTo( 2 );
			assertThat( parent.children ).hasSize( 3 );
		} );
		assertThat( inspector.getSqlQueries() ).hasSize( 1 )
				.allSatisfy( sql -> assertThat( sql ).doesNotContain( "hibernate_row_nr", "row_number()" ) );
	}

	@ParameterizedTest
	@ValueSource( strings = { "p", "p, p.id" } )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsWindowFunctions.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21376" )
	void uniqueRootsScrollIncrementally(String selection, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			try ( var results = session.createSelectionQuery(
							"select " + selection + " from Parent p order by p.id",
							Object[].class
					)
					.scroll( ScrollMode.FORWARD_ONLY ) ) {
				// the numbered rows tell where a result ends, without reading the whole list
				assertThat( results ).isNotInstanceOf( ListScrollableResults.class );
				for ( int id = 1; id <= 2; id++ ) {
					assertThat( results.next() ).isTrue();
					final var parent = (Parent) results.get()[0];
					assertThat( parent.id ).isEqualTo( id );
					assertThat( parent.children ).hasSize( 3 );
				}
				assertThat( results.next() ).isFalse();
			}
		} );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21376" )
	void transformedUniqueRootsDoNotNeedRowNumbering(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			session.enableFetchProfile( "join" );
			final int[] transformations = { 0 };
			final var rows = session.createQuery( HQL, Parent.class )
					.setTupleTransformer( (tuple, aliases) -> {
						transformations[0]++;
						return List.of( (Parent) tuple[0] );
					} )
					.setFirstResult( 1 ).setMaxResults( 1 ).list();
			assertThat( transformations[0] ).isEqualTo( 1 );
			assertThat( rows ).hasSize( 1 );
			final var parent = rows.get( 0 ).get( 0 );
			assertThat( parent.id ).isEqualTo( 2 );
			assertThat( parent.children ).hasSize( 3 );
		} );
		assertThat( inspector.getSqlQueries() ).hasSize( 1 )
				.allSatisfy( sql -> assertThat( sql ).doesNotContain( "hibernate_row_nr", "row_number()" ) );
	}

	@Entity(name = "Parent")
	@FetchProfile(name = "join")
	static class Parent {
		@Id
		Integer id;
		@OneToMany(mappedBy = "parent")
		@FetchProfileOverride(profile = "join", mode = JOIN)
		Set<Child> children = new HashSet<>();
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		Integer id;
		@ManyToOne
		Parent parent;
	}
}
