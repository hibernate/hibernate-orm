package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.annotations.FetchMode.JOIN;
import static org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer.canNumberQueryRows;

/// A query which selects the children which two parents share, and fetches the
/// grandchildren of each child. Without `distinct`, a child is a result for each
/// of its parents, and with `distinct`, it's a single result. Either way, every
/// result has the complete collection of grandchildren, and the list, a page, the
/// stream, and the count of the results agree, also when the query selects some
/// other value along with the child, or when a fetch profile fetches the
/// grandchildren.
@DomainModel(annotatedClasses = {
		DistinctCollectionFetchPaginationTest.Parent.class,
		DistinctCollectionFetchPaginationTest.Child.class,
		DistinctCollectionFetchPaginationTest.Grandchild.class
})
@SessionFactory
public class DistinctCollectionFetchPaginationTest {

	private static final String ROWS =
			"select c from Parent p join p.children c left join fetch c.grandchildren order by p.id, c.id";

	private static final String DISTINCT =
			"select distinct c from Parent p join p.children c left join fetch c.grandchildren order by c.id";

	private static final String DISTINCT_VALUES =
			"select distinct c, c.id from Parent p join p.children c left join fetch c.grandchildren order by c.id";

	// the grandchildren are fetched by a fetch profile
	private static final String DISTINCT_PROFILE =
			"select distinct c from Parent p join p.children c order by c.id";

	private static final String DISTINCT_VALUES_PROFILE =
			"select distinct c, c.id from Parent p join p.children c order by c.id";

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var first = new Child( 1 );
			final var second = new Child( 2 );
			session.persist( first );
			session.persist( second );
			for ( int id = 1; id <= 2; id++ ) {
				final var parent = new Parent( id );
				parent.children.add( first );
				parent.children.add( second );
				session.persist( parent );
			}
			session.persist( new Grandchild( 1, first ) );
			session.persist( new Grandchild( 2, first ) );
			session.persist( new Grandchild( 3, second ) );
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void rows(SessionFactoryScope scope) {
		if ( !canNumberQueryRows( scope.getSessionFactory() ) ) {
			// the bag of children may hold a child twice, so a row of the join cannot be told
			// apart from the rows the fetch adds without numbering the rows of the query
			scope.inTransaction( session ->
					assertThatThrownBy( () -> session.createSelectionQuery( ROWS, Child.class ).getResultList() )
							.hasStackTraceContaining( "rows of the query cannot be identified" ) );
			return;
		}
		assertChildren( scope, ROWS, query -> query, 1, 2, 1, 2 );
		assertChildren( scope, ROWS, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 1 );
		assertStreamAndCount( scope, ROWS, 1, 2, 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinct(SessionFactoryScope scope) {
		assertChildren( scope, DISTINCT, query -> query, 1, 2 );
		assertChildren( scope, DISTINCT, query -> query.setMaxResults( 1 ), 1 );
		assertChildren( scope, DISTINCT, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2 );
		assertStreamAndCount( scope, DISTINCT, 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctValues(SessionFactoryScope scope) {
		assertDistinctValues( scope, DISTINCT_VALUES, false );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctWithFetchProfile(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "grandchildren" );
			final var children = session.createSelectionQuery( DISTINCT_PROFILE, Child.class ).getResultList();
			assertThat( children ).extracting( child -> child.id ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( children );
		} );
		scope.inTransaction( session -> {
			session.enableFetchProfile( "grandchildren" );
			final var children =
					session.createSelectionQuery( DISTINCT_PROFILE, Child.class )
							.setFirstResult( 1 ).setMaxResults( 2 )
							.getResultList();
			assertThat( children ).extracting( child -> child.id ).containsExactly( 2 );
			assertCompleteGrandchildren( children );
		} );
		scope.inTransaction( session -> {
			session.enableFetchProfile( "grandchildren" );
			final List<Child> children;
			try ( var stream = session.createSelectionQuery( DISTINCT_PROFILE, Child.class ).getResultStream() ) {
				children = stream.toList();
			}
			assertThat( children ).extracting( child -> child.id ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( children );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctValuesWithFetchProfile(SessionFactoryScope scope) {
		assertDistinctValues( scope, DISTINCT_VALUES_PROFILE, true );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctInstantiation(SessionFactoryScope scope) {
		// the collection is fetched for an argument of the instantiation, and an
		// instance of the class is equal only to itself
		final String hql =
				"select distinct new " + ChildView.class.getName() + "(c, c.id)"
						+ " from Parent p join p.children c left join fetch c.grandchildren order by c.id";
		scope.inTransaction( session -> {
			final var instantiated = session.createSelectionQuery( hql, ChildView.class ).getResultList();
			assertThat( instantiated ).extracting( view -> view.id ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( instantiated.stream().map( view -> view.child ).toList() );
		} );
		scope.inTransaction( session -> {
			final var page =
					session.createSelectionQuery( hql, ChildView.class )
							.setFirstResult( 1 ).setMaxResults( 2 )
							.getResultList();
			assertThat( page ).extracting( view -> view.id ).containsExactly( 2 );
			assertCompleteGrandchildren( page.stream().map( view -> view.child ).toList() );
		} );
		scope.inTransaction( session -> {
			final List<ChildView> instantiated;
			try ( var stream = session.createSelectionQuery( hql, ChildView.class ).getResultStream() ) {
				instantiated = stream.toList();
			}
			assertThat( instantiated ).extracting( view -> view.id ).containsExactly( 1, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctEmbeddable(SessionFactoryScope scope) {
		// an instance of the embeddable class is a new object for each row,
		// which is equal only to itself
		scope.inTransaction( session -> {
			final var arrays =
					session.createSelectionQuery(
									"select distinct c, c.label from Parent p join p.children c"
											+ " left join fetch c.grandchildren order by c.id",
									Object[].class
							)
							.getResultList();
			assertThat( arrays ).extracting( array -> ( (Label) array[1] ).text ).containsExactly( "child 1", "child 2" );
			assertCompleteGrandchildren( arrays.stream().map( array -> (Child) array[0] ).toList() );
		} );
	}

	/// The results of a distinct query are its distinct selections, whether each
	/// is an array, is passed to a tuple transformer, or is instantiated as a
	/// record, none of which is the same object as an earlier result.
	private static void assertDistinctValues(SessionFactoryScope scope, String hql, boolean profile) {
		scope.inTransaction( session -> {
			if ( profile ) {
				session.enableFetchProfile( "grandchildren" );
			}
			final var arrays = session.createSelectionQuery( hql, Object[].class ).getResultList();
			assertThat( arrays ).extracting( array -> array[1] ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( arrays.stream().map( array -> (Child) array[0] ).toList() );
		} );
		scope.inTransaction( session -> {
			if ( profile ) {
				session.enableFetchProfile( "grandchildren" );
			}
			final var transformed =
					session.createSelectionQuery( hql, Object[].class )
							.setTupleTransformer( (tuple, aliases) -> new ChildAndId( (Child) tuple[0], (Integer) tuple[1] ) )
							.getResultList();
			assertThat( transformed ).extracting( ChildAndId::id ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( transformed.stream().map( ChildAndId::child ).toList() );
		} );
		scope.inTransaction( session -> {
			if ( profile ) {
				session.enableFetchProfile( "grandchildren" );
			}
			final var instantiated = session.createSelectionQuery( hql, ChildAndId.class ).getResultList();
			assertThat( instantiated ).extracting( ChildAndId::id ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( instantiated.stream().map( ChildAndId::child ).toList() );
		} );
		scope.inTransaction( session -> {
			if ( profile ) {
				session.enableFetchProfile( "grandchildren" );
			}
			final var page =
					session.createSelectionQuery( hql, Object[].class )
							.setFirstResult( 1 ).setMaxResults( 2 )
							.getResultList();
			assertThat( page ).extracting( array -> array[1] ).containsExactly( 2 );
			assertCompleteGrandchildren( page.stream().map( array -> (Child) array[0] ).toList() );
		} );
		scope.inTransaction( session -> {
			if ( profile ) {
				session.enableFetchProfile( "grandchildren" );
			}
			final List<Object[]> arrays;
			try ( var stream = session.createSelectionQuery( hql, Object[].class ).getResultStream() ) {
				arrays = stream.toList();
			}
			assertThat( arrays ).extracting( array -> array[1] ).containsExactly( 1, 2 );
			assertCompleteGrandchildren( arrays.stream().map( array -> (Child) array[0] ).toList() );
		} );
	}

	record ChildAndId(Child child, Integer id) {
	}

	static class ChildView {
		final Child child;
		final Integer id;

		ChildView(Child child, Integer id) {
			this.child = child;
			this.id = id;
		}
	}

	private static void assertChildren(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Child>> paginate,
			Integer... expectedIds) {
		scope.inTransaction( session -> {
			final var children = paginate.apply( session.createSelectionQuery( hql, Child.class ) ).getResultList();
			assertThat( children ).extracting( child -> child.id ).containsExactly( expectedIds );
			assertCompleteGrandchildren( children );
		} );
	}

	private static void assertStreamAndCount(SessionFactoryScope scope, String hql, Integer... expectedIds) {
		scope.inTransaction( session -> {
			final List<Child> children;
			try ( var stream = session.createSelectionQuery( hql, Child.class ).getResultStream() ) {
				children = stream.toList();
			}
			assertThat( children ).extracting( child -> child.id ).containsExactly( expectedIds );
			assertCompleteGrandchildren( children );
			assertThat( session.createSelectionQuery( hql, Child.class ).getResultCount() )
					.isEqualTo( expectedIds.length );
		} );
	}

	private static void assertCompleteGrandchildren(List<Child> children) {
		for ( var child : children ) {
			assertThat( child.grandchildren ).hasSize( child.id == 1 ? 2 : 1 );
		}
	}

	@Entity(name = "Parent")
	static class Parent {
		@Id
		Integer id;

		@ManyToMany
		List<Child> children = new ArrayList<>();

		Parent() {
		}

		Parent(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Child")
	@FetchProfile(name = "grandchildren")
	static class Child {
		@Id
		Integer id;

		@Embedded
		Label label;

		@OneToMany(mappedBy = "child")
		@FetchProfileOverride(profile = "grandchildren", mode = JOIN)
		List<Grandchild> grandchildren = new ArrayList<>();

		Child() {
		}

		Child(Integer id) {
			this.id = id;
			this.label = new Label( "child " + id );
		}
	}

	@Embeddable
	static class Label {
		String text;

		Label() {
		}

		Label(String text) {
			this.text = text;
		}
	}

	@Entity(name = "Grandchild")
	static class Grandchild {
		@Id
		Integer id;

		@ManyToOne
		Child child;

		Grandchild() {
		}

		Grandchild(Integer id, Child child) {
			this.id = id;
			this.child = child;
		}
	}
}
