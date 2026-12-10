package org.hibernate.orm.test.id.uuid;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Tuple;

import org.hibernate.dialect.H2Dialect;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * H2 reports a {@code uuid} column as {@code BINARY} in the result set metadata,
 * so a native query without a result type must still read it as a {@link UUID}.
 */
@JiraKey("HHH-21400")
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = H2UUIDTest.Book.class)
@SessionFactory
public class H2UUIDTest {

	private UUID id;

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		id = scope.fromTransaction( session -> {
			final Book book = new Book();
			book.title = "High-Performance Java Persistence";
			session.persist( book );
			return book.id;
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testNativeSQLUUIDAutoDiscovery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<?> results = session.createNativeQuery( "select id from Book" ).getResultList();
			assertEquals( 1, results.size() );
			assertInstanceOf( UUID.class, results.get( 0 ) );
			assertEquals( id, results.get( 0 ) );
		} );
	}

	@Test
	public void testNativeSQLUUIDAutoDiscoveryInTuple(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Tuple result = session.createNativeQuery( "select id, title from Book", Tuple.class )
					.getSingleResult();
			assertEquals( id, result.get( "id" ) );
			assertEquals( "High-Performance Java Persistence", result.get( "title" ) );
		} );
	}

	@Entity(name = "Book")
	static class Book {

		@Id
		@GeneratedValue
		UUID id;

		String title;
	}
}
