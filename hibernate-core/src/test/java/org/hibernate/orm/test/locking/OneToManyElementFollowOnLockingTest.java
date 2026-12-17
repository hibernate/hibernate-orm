package org.hibernate.orm.test.locking;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PessimisticLockScope;

import org.hibernate.LockMode;
import org.hibernate.Locking;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The elements of a one-to-many collection are read from the table group of the
/// collection, but loaded under the element path, which must be locked too.
@DomainModel(annotatedClasses = {
		OneToManyElementFollowOnLockingTest.Shelf.class,
		OneToManyElementFollowOnLockingTest.Book.class,
		OneToManyElementFollowOnLockingTest.Author.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21341")
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSelectLocking.class)
@Tag("db-locking")
class OneToManyElementFollowOnLockingTest {
	@BeforeEach
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var author = new Author( 1L );
			session.persist( author );
			final var shelf = new Shelf( 1L );
			for ( long id = 1; id <= 2; id++ ) {
				final var book = new Book( id, shelf, author );
				shelf.books.add( book );
			}
			session.persist( shelf );
		} );
	}

	@AfterEach
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void fetchedScopeLocksElementsAndTheirFetches(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var shelf = session.createQuery(
							"from LockShelf s join fetch s.books b left join fetch b.author",
							Shelf.class
					)
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.setLockScope( PessimisticLockScope.FETCHED )
					.setFollowOnStrategy( Locking.FollowOn.FORCE )
					.getSingleResult();

			assertThat( session.getCurrentLockMode( shelf ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
			assertThat( shelf.books ).hasSize( 2 ).allSatisfy( book -> {
				assertThat( session.getCurrentLockMode( book ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
				assertThat( session.getCurrentLockMode( book.author ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
			} );
		} );
	}

	@Test
	void selectedElementIsLocked(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var books = session.createQuery( "select b from LockShelf s join s.books b", Book.class )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.setFollowOnStrategy( Locking.FollowOn.FORCE )
					.getResultList();

			assertThat( books ).hasSize( 2 ).allSatisfy( book ->
					assertThat( session.getCurrentLockMode( book ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE ) );
		} );
	}

	@Entity(name = "LockShelf")
	static class Shelf {
		@Id
		Long id;

		@OneToMany(mappedBy = "shelf", cascade = CascadeType.PERSIST)
		List<Book> books = new ArrayList<>();

		Shelf() {
		}

		Shelf(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "LockBook")
	static class Book {
		@Id
		Long id;

		@ManyToOne
		Shelf shelf;

		@ManyToOne
		Author author;

		Book() {
		}

		Book(Long id, Shelf shelf, Author author) {
			this.id = id;
			this.shelf = shelf;
			this.author = author;
		}
	}

	@Entity(name = "LockAuthor")
	static class Author {
		@Id
		Long id;

		Author() {
		}

		Author(Long id) {
			this.id = id;
		}
	}
}
