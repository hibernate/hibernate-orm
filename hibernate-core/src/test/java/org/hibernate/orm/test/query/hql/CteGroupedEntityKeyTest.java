package org.hibernate.orm.test.query.hql;

import java.util.List;
import java.util.regex.Pattern;

import org.hibernate.dialect.H2Dialect;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-20239")
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = { CteGroupedEntityKeyTest.Author.class, CteGroupedEntityKeyTest.Book.class, CteGroupedEntityKeyTest.BookOwner.class })
@SessionFactory(useCollectingStatementObserver = true)
class CteGroupedEntityKeyTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var alice = new Author( 1, "Alice" );
			var bob = new Author( 2, "Bob" );
			var first = new Book( 1, "First", alice );
			var second = new Book( 2, "Second", alice );
			var third = new Book( 3, "Third", bob );
			session.persist( alice );
			session.persist( bob );
			session.persist( first );
			session.persist( second );
			session.persist( third );
			session.persist( new BookOwner( 1, first ) );
			session.persist( new BookOwner( 2, first ) );
			session.persist( new BookOwner( 3, second ) );
			session.persist( new BookOwner( 4, third ) );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from BookOwner" ).executeUpdate();
			session.createMutationQuery( "delete from Book" ).executeUpdate();
			session.createMutationQuery( "delete from Author" ).executeUpdate();
		} );
	}

	@Test
	void groupByEntityAndAssociatedEntity(SessionFactoryScope scope) {
		var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> assertEquals(
				List.of( "Alice", "Alice", "Bob" ),
				session.createQuery( """
						with Foo as (
							select bo.book as book, bo.book.author as author
							from BookOwner bo
							group by bo.book, bo.book.author
						)
						select f.author.firstName from Foo f order by f.author.firstName
						""", String.class ).getResultList()
		) );
		assertEquals( 1, observer.getSqlQueries().size() );
		String sql = observer.getSqlQueries().get( 0 );
		// H2 accepts equivalent join columns in GROUP BY. Other databases require
		// the projected columns themselves to occur in the grouping expressions.
		var matcher = Pattern.compile(
				"select\\s+([\\w.]+)\\s*,\\s*([\\w.]+)\\s+from\\s+cte_group_owner\\b.*?group\\s+by\\s+([^)]*)",
				Pattern.CASE_INSENSITIVE | Pattern.DOTALL
		).matcher( sql );
		assertTrue( matcher.find(), sql );
		var groupingColumns = List.of( matcher.group( 3 ).replaceAll( "\\s+", "" ).split( "," ) );
		assertTrue( groupingColumns.contains( matcher.group( 1 ) ), sql );
		assertTrue( groupingColumns.contains( matcher.group( 2 ) ), sql );
	}

	@Test
	void groupByEntityWithoutAssociatedProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals(
				List.of( "First", "Second", "Third" ),
				session.createQuery( """
						with Foo as (
							select bo.book as book from BookOwner bo group by bo.book
						)
						select f.book.title from Foo f order by f.book.title
						""", String.class ).getResultList()
		) );
	}

	@Entity(name = "Author")
	@Table(name = "cte_group_author")
	static class Author {
		@Id
		Integer id;
		String firstName;

		Author() {
		}

		Author(Integer id, String firstName) {
			this.id = id;
			this.firstName = firstName;
		}
	}

	@Entity(name = "Book")
	@Table(name = "cte_group_book")
	static class Book {
		@Id
		Integer id;
		String title;
		@ManyToOne
		@JoinColumn(name = "author_id")
		Author author;

		Book() {
		}

		Book(Integer id, String title, Author author) {
			this.id = id;
			this.title = title;
			this.author = author;
		}
	}

	@Entity(name = "BookOwner")
	@Table(name = "cte_group_owner")
	static class BookOwner {
		@Id
		Integer id;
		@ManyToOne
		@JoinColumn(name = "book_id")
		Book book;

		BookOwner() {
		}

		BookOwner(Integer id, Book book) {
			this.id = id;
			this.book = book;
		}
	}
}
