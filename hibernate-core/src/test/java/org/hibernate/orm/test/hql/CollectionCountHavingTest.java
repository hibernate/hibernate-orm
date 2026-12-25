package org.hibernate.orm.test.hql;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;

import org.hibernate.query.sqm.produce.function.FunctionArgumentException;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = { CollectionCountHavingTest.Book.class, CollectionCountHavingTest.Author.class })
@SessionFactory
@JiraKey("HHH-14200")
class CollectionCountHavingTest {
	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var first = new Author( 1 );
			final var second = new Author( 2 );
			session.persist( first );
			session.persist( second );
			session.persist( new Book( 1, "two authors", first, second ) );
			session.persist( new Book( 2, "one author", first ) );
			session.persist( new Book( 3, "no authors" ) );
			session.persist( new Book( 4, "same title", first ) );
			session.persist( new Book( 5, "same title", second ) );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void implicitCollectionCount(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var exception = assertThrows( FunctionArgumentException.class, () ->
					session.createSelectionQuery( """
							select b.title from CountBook b group by b.title
							having count(b.authors) > 1 order by b.title
							""", String.class ) );
			assertTrue( exception.getMessage().contains( "collection-valued path" ) );
		} );
	}

	@Test
	void distinctCollectionCount(SessionFactoryScope scope) {
		scope.inSession( session -> assertThrows( FunctionArgumentException.class, () ->
				session.createSelectionQuery( "select count(distinct b.authors) from CountBook b", Long.class ) ) );
	}

	@Test
	void criteriaCollectionCount(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var builder = session.getCriteriaBuilder();
			final var query = builder.createQuery( Long.class );
			final var root = query.from( Book.class );
			assertThrows( FunctionArgumentException.class, () -> builder.count( root.get( "authors" ) ) );
		} );
	}

	@Test
	void explicitJoinCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( List.of( "same title", "two authors" ),
				session.createSelectionQuery( """
						select b.title from CountBook b join b.authors a group by b.title
						having count(a) > 1 order by b.title
						""", String.class ).getResultList() ) );
	}

	@Test
	void supportedCounts(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( 5L, session.createSelectionQuery( "select count(*) from CountBook", Long.class )
					.getSingleResult() );
			assertEquals( 5L, session.createSelectionQuery( "select count(b.title) from CountBook b", Long.class )
					.getSingleResult() );
			assertEquals( 5L, session.createSelectionQuery( "select count(b.data) from CountBook b", Long.class )
					.getSingleResult() );
			assertEquals( 5L, session.createSelectionQuery( "select count(element(b.authors)) from CountBook b", Long.class )
					.getSingleResult() );
			assertEquals( 2L, session.createSelectionQuery(
					"select count(distinct a) from CountBook b join b.authors a", Long.class ).getSingleResult() );
			assertEquals( 0L, session.createSelectionQuery( """
					select count(a) from CountBook b left join b.authors a where b.title = 'no authors'
					""", Long.class ).getSingleResult() );
		} );
	}

	@Entity(name = "CountBook")
	static class Book {
		@Id
		Integer id;
		String title;
		byte[] data = { 1 };
		@ManyToMany
		Set<Author> authors = new HashSet<>();

		Book() {
		}

		Book(int id, String title, Author... authors) {
			this.id = id;
			this.title = title;
			this.authors.addAll( List.of( authors ) );
		}
	}

	@Entity(name = "CountAuthor")
	static class Author {
		@Id
		Integer id;

		Author() {
		}

		Author(int id) {
			this.id = id;
		}
	}
}
