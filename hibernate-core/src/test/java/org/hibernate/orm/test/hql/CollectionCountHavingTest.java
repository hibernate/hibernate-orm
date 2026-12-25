package org.hibernate.orm.test.hql;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
		scope.inTransaction( session -> assertEquals( List.of( "same title", "two authors" ),
				session.createSelectionQuery( """
						select b.title from CountBook b group by b.title
						having count(b.authors) > 1 order by b.title
						""", String.class ).getResultList() ) );
	}

	@Test
	void explicitJoinCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( List.of( "same title", "two authors" ),
				session.createSelectionQuery( """
						select b.title from CountBook b join b.authors a group by b.title
						having count(a) > 1 order by b.title
						""", String.class ).getResultList() ) );
	}

	@Entity(name = "CountBook")
	static class Book {
		@Id
		Integer id;
		String title;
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
