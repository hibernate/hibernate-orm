package org.hibernate.orm.test.columntransformer;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.OptimisticLockType;
import org.hibernate.annotations.OptimisticLocking;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Only a reference to the column is qualified with the table alias
 * in the read expression of a {@link ColumnTransformer}. The name
 * of the column might also occur in a quoted string, or as part of
 * a longer identifier.
 */
@DomainModel(annotatedClasses = {
		ColumnTransformerReadExpressionTest.Greeting.class,
		ColumnTransformerReadExpressionTest.Product.class
})
@SessionFactory
public class ColumnTransformerReadExpressionTest {

	@BeforeAll
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Greeting( 1L, "Hello" ) );
			session.persist( new Product() );
		} );
	}

	@AfterAll
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15081")
	public void testColumnNameInQuotedString(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( "no note",
				session.createSelectionQuery( "select g.note from Greeting g", String.class )
						.getSingleResult() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12859")
	public void testColumnNameInLongerIdentifier(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( "hello",
				session.createSelectionQuery( "select g.text from Greeting g", String.class )
						.getSingleResult() ) );
	}

	@Test
	public void testEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var greeting = session.find( Greeting.class, 1L );
			assertEquals( "hello", greeting.text );
			assertEquals( "no note", greeting.note );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void arithmeticAndOptimisticLocking(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( 6, session.createSelectionQuery(
					"select price * 2 from Product",
					Integer.class
			).getSingleResult() );
			assertEquals( 1, session.createMutationQuery( "update Product set price = price * 2" ).executeUpdate() );
		} );
		scope.inTransaction( session -> {
			final var product = session.find( Product.class, 1 );
			assertEquals( 6, product.price );
			product.description = "edited";
		} );
		scope.inTransaction( session -> {
			final var product = session.find( Product.class, 1 );
			assertEquals( "edited", product.description );
			session.remove( product );
		} );
	}

	@Entity(name = "Product")
	@DynamicUpdate
	@OptimisticLocking(type = OptimisticLockType.ALL)
	static class Product {
		@Id
		int id = 1;

		@Column(name = "stored_price")
		@ColumnTransformer(read = "stored_price - 50", write = "? + 50")
		int price = 3;

		String description;
	}

	@Entity(name = "Greeting")
	public static class Greeting {
		@Id
		Long id;

		// the name of the function contains the name of the column
		@Column(name = "low")
		@ColumnTransformer(read = "lower(low)")
		String text;

		// the quoted string contains the name of the column
		@Column(name = "note")
		@ColumnTransformer(read = "coalesce(note, 'no note')")
		String note;

		Greeting() {
		}

		Greeting(Long id, String text) {
			this.id = id;
			this.text = text;
		}
	}
}
