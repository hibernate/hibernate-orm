package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.ScrollMode;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.jpa.HibernateHints.HINT_LIMIT_IN_MEMORY;

/**
 * A limit of zero results returns no results, from a list, a stream, and a
 * scrollable result alike, whether or not the query fetches a collection.
 */
@DomainModel(annotatedClasses = {
		MaxResultsZeroWithCollectionFetchTest.Owner.class,
		MaxResultsZeroWithCollectionFetchTest.Child.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21374")
class MaxResultsZeroWithCollectionFetchTest {

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int ownerId = 1; ownerId <= 2; ownerId++ ) {
				final var owner = new Owner();
				owner.id = ownerId;
				owner.name = "owner" + ownerId;
				session.persist( owner );
				for ( int i = 1; i <= 2; i++ ) {
					final var child = new Child();
					child.id = ownerId * 10 + i;
					child.name = "child" + child.id;
					child.owner = owner;
					session.persist( child );
				}
			}
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"from Owner o order by o.id",
			"from Owner o order by o.id limit 1",
			"from Owner o join o.children c join fetch o.children order by c.id",
			"from Owner o join o.children c join fetch o.children order by o.name, o.id, c.name",
			"from Owner o join fetch o.children order by o.id",
			"from Owner o join fetch o.children order by o.id limit 1",
			"from Owner o join fetch o.children order by o.id limit 1 offset 1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void noResults(String hql, SessionFactoryScope scope) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> assertThat(
					session.createSelectionQuery( hql, Owner.class )
							.setHint( HINT_LIMIT_IN_MEMORY, inMemory )
							.setMaxResults( 0 )
							.getResultList() )
					.isEmpty() );
			scope.inTransaction( session -> assertThat(
					session.createSelectionQuery( hql, Owner.class )
							.setHint( HINT_LIMIT_IN_MEMORY, inMemory )
							.setFirstResult( 1 )
							.setMaxResults( 0 )
							.getResultList() )
					.isEmpty() );
			scope.inTransaction( session -> {
				try ( var stream =
						session.createSelectionQuery( hql, Owner.class )
								.setHint( HINT_LIMIT_IN_MEMORY, inMemory )
								.setMaxResults( 0 )
								.getResultStream() ) {
					assertThat( stream.toList() ).isEmpty();
				}
			} );
			for ( var scrollMode : new ScrollMode[] { ScrollMode.FORWARD_ONLY, ScrollMode.SCROLL_INSENSITIVE } ) {
				scope.inTransaction( session -> {
					try ( var results =
							session.createSelectionQuery( hql, Owner.class )
									.setHint( HINT_LIMIT_IN_MEMORY, inMemory )
									.setMaxResults( 0 )
									.scroll( scrollMode ) ) {
						assertThat( results.next() ).isFalse();
					}
				} );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void scrollableResultIsEmpty(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			try ( var results =
					session.createSelectionQuery(
									"from Owner o join o.children c join fetch o.children order by o.name, o.id, c.name",
									Owner.class
							)
							.setMaxResults( 0 )
							.scroll( ScrollMode.SCROLL_INSENSITIVE ) ) {
				assertThat( results.first() ).isFalse();
				assertThat( results.last() ).isFalse();
				assertThat( results.previous() ).isFalse();
				assertThat( results.scroll( 1 ) ).isFalse();
				assertThat( results.position( 1 ) ).isFalse();
				assertThat( results.next() ).isFalse();
			}
		} );
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Integer id;
		String name;
		@OneToMany(mappedBy = "owner")
		Set<Child> children = new HashSet<>();
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		Integer id;
		String name;
		@ManyToOne
		Owner owner;
	}
}
