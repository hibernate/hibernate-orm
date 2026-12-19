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
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.Version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Only a reference to the column is qualified with the table alias
 * in the read expression of a {@link ColumnTransformer}. The name
 * of the column might also occur in a quoted string, or as part of
 * a longer identifier.
 */
@DomainModel(annotatedClasses = {
		ColumnTransformerReadExpressionTest.Greeting.class,
		ColumnTransformerReadExpressionTest.Product.class,
		ColumnTransformerReadExpressionTest.VersionedProduct.class
})
@SessionFactory(useCollectingStatementObserver = true)
public class ColumnTransformerReadExpressionTest {

	@BeforeAll
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Greeting( 1L, "Hello" ) );
			session.persist( new Product() );
			session.persist( new VersionedProduct( 1 ) );
			session.persist( new VersionedProduct( 2 ) );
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21502")
	void arithmeticAndOptimisticLocking(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertEquals( 6, session.createSelectionQuery(
					"select price * 2 from Product where price = 3",
					Integer.class
			).getSingleResult() );
			observer.assertQuery( 0 ).containsPattern( "where .*\\.stored_price - 50" );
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21504")
	void transformedVersion(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var product = session.find( VersionedProduct.class, 1 );
			assertEquals( 0, product.version );
			product.description = "edited";
		} );
		scope.inTransaction( session -> {
			final var product = session.find( VersionedProduct.class, 1 );
			assertEquals( "edited", product.description );
			assertEquals( 1, product.version );
			session.lock( product, LockModeType.OPTIMISTIC_FORCE_INCREMENT );
		} );
		scope.inTransaction( session -> {
			final var product = session.find( VersionedProduct.class, 1 );
			assertEquals( 2, product.version );
			final var persister = scope.getSessionFactory().getMappingMetamodel()
					.getEntityDescriptor( VersionedProduct.class );
			assertEquals( 2, persister.getCurrentVersion( product.id, session ) );
			assertEquals( 12, session.createNativeQuery(
					"select stored_version from VersionedProduct where id = 1",
					Integer.class
			).getSingleResult() );
			session.remove( product );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21504")
	void staleTransformedVersion(SessionFactoryScope scope) {
		assertThrows( OptimisticLockException.class, () -> scope.inTransaction( session -> {
			final var product = session.find( VersionedProduct.class, 2 );
			assertEquals( 1, session.createMutationQuery(
					"update versioned VersionedProduct set description = 'bulk' where id = 2"
			).executeUpdate() );
			product.description = "stale";
			session.flush();
		} ) );
	}

	@Entity(name = "VersionedProduct")
	static class VersionedProduct {
		@Id
		int id;

		@Version
		@Column(name = "stored_version")
		@ColumnTransformer(read = "stored_version - 10", write = "? + 10")
		int version;

		String description;

		VersionedProduct() {
		}

		VersionedProduct(int id) {
			this.id = id;
		}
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
