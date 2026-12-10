package org.hibernate.orm.test.query.count;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Root;
import org.hibernate.QueryException;
import org.hibernate.Session;
import org.hibernate.query.SemanticException;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer.canNumberQueryRows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SessionFactory
@DomainModel(annotatedClasses = {CountTest.Book.class, CountTest.Author.class, CountTest.Publisher.class})
public class CountTest {

	@AfterEach void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test void testCount(SessionFactoryScope scope) {
		scope.inTransaction(session -> session.createMutationQuery("delete Book").executeUpdate());
		scope.inTransaction(session -> {
			session.persist(new Book("9781932394153", "Hibernate in Action"));
			session.persist(new Book("9781617290459", "Java Persistence with Hibernate"));
		});
		scope.inSession(session -> {
			assertEquals(1L,
					session.createSelectionQuery("from Book where title like 'Hibernate%'", Book.class)
							.getResultCount());
			assertEquals(2L,
					session.createSelectionQuery("from Book where title like '%Hibernate%'", Book.class)
							.getResultCount());
			assertEquals(1L,
					session.createSelectionQuery("select isbn, title from Book where title like 'Hibernate%'", String.class)
							.getResultCount());
			assertEquals(1L,
					session.createSelectionQuery("from Book where title like :title", Book.class)
							.setParameter("title", "Hibernate%")
							.getResultCount());
			assertEquals(0L,
					session.createSelectionQuery("from Book where title like :title", Book.class)
							.setParameter("title", "Jibernate%")
							.getResultCount());
			assertEquals(2L,
					session.createSelectionQuery("select title from Book where title like '%Hibernate' union select title from Book where title like 'Hibernate%'", String.class)
							.getResultCount());
			assertEquals(2L,
					session.createSelectionQuery("from Book left join fetch authors left join fetch publisher", Book.class)
							.getResultCount());
			assertEquals(0L,
					session.createSelectionQuery("from Book join fetch publisher", Book.class)
							.getResultCount());
		});
	}

	@Test void testCountNative(SessionFactoryScope scope) {
		scope.inTransaction(session -> session.createMutationQuery("delete Book").executeUpdate());
		scope.inTransaction(session -> {
			session.persist(new Book("9781932394153", "Hibernate in Action"));
			session.persist(new Book("9781617290459", "Java Persistence with Hibernate"));
		});
		scope.inSession(session -> {
			assertEquals(2L,
					session.createNativeQuery("select title from books", String.class)
							.setMaxResults(1)
							.getResultCount());
			assertEquals(1L,
					session.createNativeQuery("select title from books where title like :title", String.class)
							.setParameter("title", "Hibernate%")
							.getResultCount());
			assertEquals(2L,
					session.createNativeQuery("select title from books", String.class)
							.setMaxResults(1)
							.getResultCount());
		});
	}

	@Test void testCountCriteria(SessionFactoryScope scope) {
		scope.inTransaction(session -> session.createMutationQuery("delete Book").executeUpdate());
		scope.inTransaction(session -> {
			session.persist(new Book("9781932394153", "Hibernate in Action"));
			session.persist(new Book("9781617290459", "Java Persistence with Hibernate"));
		});
		CriteriaBuilder builder = scope.getSessionFactory().getCriteriaBuilder();
		scope.inSession(session -> {
			CriteriaQuery<Book> query1 = builder.createQuery(Book.class);
			query1.where( builder.like( query1.from(Book.class).get("title"), "Hibernate%" ) );
			assertEquals(1L,
					session.createQuery(query1)
							.getResultCount());
			CriteriaQuery<Book> query2 = builder.createQuery(Book.class);
			query2.from(Book.class);
			assertEquals(2L,
					session.createQuery(query2)
							.setMaxResults(1)
							.getResultCount());
			CriteriaQuery<Book> query3 = builder.createQuery(Book.class);
			ParameterExpression<String> parameter = builder.parameter(String.class);
			query3.where( builder.like( query3.from(Book.class).get("title"), parameter ) );
			assertEquals(1L,
					session.createQuery(query3)
							.setParameter(parameter, "Hibernate%")
							.getResultCount());
			CriteriaQuery<Book> query4 = builder.createQuery(Book.class);
			Root<Book> book = query4.from(Book.class);
			book.fetch("authors", JoinType.INNER);
			assertEquals(0L,
					session.createQuery(query4)
							.getResultCount());
		});
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-17986")
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void testCountWithRepeatedRoots(SessionFactoryScope scope) {
		scope.inTransaction(session -> {
			Author gavin = new Author("123", "Gavin");
			gavin.aliases.add("G");
			gavin.aliases.add("GK");
			session.persist(gavin);
			Author christian = new Author("456", "Christian");
			session.persist(christian);
			Book book = new Book("9781932394153", "Hibernate in Action");
			book.authors = new ArrayList<>(List.of(gavin, christian));
			session.persist(book);
			session.persist(new Book("9781617290459", "Java Persistence with Hibernate"));
		});
		scope.inSession(session -> {
			assertResultCount(session, 1, "from Book join fetch authors");
			assertResultCount(session, 1, "from Book b join fetch b.authors a left join fetch a.aliases");
			var exception = assertThrows(
					SemanticException.class,
					() -> session.createSelectionQuery(
							"from Book b join fetch b.authors a join fetch a.aliases",
							Book.class
					).getResultCount()
			);
			assertTrue( exception.getMessage().contains( "incomplete collection" ) );
			assertResultCount(session, 2, "from Book b left join fetch b.authors a left join fetch a.aliases");
			assertResultCount(session, 1, "select b, b.title from Book b join fetch b.authors");
			assertResultCount(session, 1, "select distinct b from Book b join b.authors");
			assertResultCount(session, 1, "select distinct b from Book b join fetch b.authors");
			assertResultCount(session, 2, "select b.title from Book b join b.authors");
			assertResultCountOfBagRows(scope, session, 1, "select b, a from Book b join b.authors a join fetch a.aliases");
			assertResultCountOfBagRows(scope, session, 1, "select b.title, a from Book b join b.authors a join fetch a.aliases");
			assertResultCount(session, 1, "select b, p from Book b left join b.publisher p join fetch b.authors");
			assertResultCountOfBagRows(scope, session, 3, "select b, a from Book b left join b.authors a left join fetch a.aliases");
			assertResultCount(session, 2, "select a from Author a left join fetch a.aliases where a.name = 'Gavin'"
					+ " union all select a from Author a left join fetch a.aliases where a.name = 'Christian'");
			assertResultCount(session, 1, "select a from Author a join fetch a.aliases where a.name = 'Gavin'"
					+ " union all select a from Author a join fetch a.aliases where a.name = 'Christian'");
		});
		CriteriaBuilder builder = scope.getSessionFactory().getCriteriaBuilder();
		scope.inSession(session -> {
			CriteriaQuery<Book> query = builder.createQuery(Book.class);
			Root<Book> book = query.from(Book.class);
			book.fetch("authors", JoinType.INNER).fetch("aliases", JoinType.LEFT);
			assertEquals(1, session.createQuery(query).getResultList().size());
			assertEquals(1L, session.createQuery(query).getResultCount());
		});
	}

	private static void assertResultCount(Session session, long expected, String hql) {
		assertEquals(expected, session.createSelectionQuery(hql, Object.class).getResultList().size(), hql);
		assertEquals(expected, session.createSelectionQuery(hql, Object.class).getResultCount(), hql);
	}

	/**
	 * For a query which fetches a collection, and whose rows are the rows of a
	 * join of a bag. The bag might hold an element twice, so the rows cannot be
	 * identified unless the database numbers them.
	 */
	private static void assertResultCountOfBagRows(
			SessionFactoryScope scope,
			Session session,
			long expected,
			String hql) {
		if (canNumberQueryRows( scope.getSessionFactory() )) {
			assertResultCount(session, expected, hql);
		}
		else {
			var exception = assertThrows(QueryException.class,
					() -> session.createSelectionQuery(hql, Object.class).getResultList(), hql);
			assertTrue(exception.getMessage().contains("rows of the query cannot be identified"), hql);
		}
	}

	@Entity(name="Book")
	@Table(name = "books")
	static class Book {
		@Id String isbn;
		String title;

		@ManyToMany
		List<Author> authors;

		@ManyToOne
		Publisher publisher;

		Book(String isbn, String title) {
			this.isbn = isbn;
			this.title = title;
		}

		Book() {
		}
	}

	@Entity(name="Author")
	@Table(name = "authors")
	static class Author {
		@Id String ssn;
		String name;

		@ElementCollection
		Set<String> aliases = new HashSet<>();

		Author(String ssn, String name) {
			this.ssn = ssn;
			this.name = name;
		}

		Author() {
		}
	}

	@Entity(name="Publisher")
	@Table(name = "pubs")
	static class Publisher {
		@Id String name;
	}
}
