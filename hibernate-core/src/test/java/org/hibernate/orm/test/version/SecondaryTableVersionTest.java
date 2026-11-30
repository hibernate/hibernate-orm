package org.hibernate.orm.test.version;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.BatchSettings.STATEMENT_BATCH_SIZE;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = SecondaryTableVersionTest.Customer.class)
@ServiceRegistry(settings = @Setting(name = STATEMENT_BATCH_SIZE, value = "5"))
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21311")
class SecondaryTableVersionTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var customer = new Customer();
			customer.id = 1L;
			customer.name = "Alice";
			customer.comment = "first";
			session.persist( customer );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void testVersionMapping(SessionFactoryScope scope) {
		final var persister = scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( Customer.class );
		assertThat( persister.getVersionMapping().getContainingTableExpression() )
				.isEqualTo( persister.findAttributeMapping( "comment" ).asBasicValuedModelPart()
						.getContainingTableExpression() );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void testUpdate(boolean primaryTable, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			if ( primaryTable ) {
				customer.name = "Bob";
			}
			else {
				customer.comment = "second";
			}
		} );
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer.name ).isEqualTo( primaryTable ? "Bob" : "Alice" );
			assertThat( customer.comment ).isEqualTo( primaryTable ? "first" : "second" );
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void testStaleUpdate(boolean primaryTable, SessionFactoryScope scope) {
		assertThrows( OptimisticLockException.class, () -> scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			scope.inTransaction( other -> other.find( Customer.class, 1L ).comment = "second" );
			if ( primaryTable ) {
				customer.name = "Bob";
			}
			else {
				customer.comment = "stale";
			}
			session.flush();
		} ) );
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer.name ).isEqualTo( "Alice" );
			assertThat( customer.comment ).isEqualTo( "second" );
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@Test
	void testStaleMerge(SessionFactoryScope scope) {
		final var customer = scope.fromTransaction( session -> session.find( Customer.class, 1L ) );
		scope.inTransaction( session -> session.find( Customer.class, 1L ).comment = "second" );
		customer.comment = "stale";
		assertThrows( OptimisticLockException.class,
				() -> scope.inTransaction( session -> session.merge( customer ) ) );
	}

	@Test
	void testDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.remove( session.find( Customer.class, 1L ) ) );
		scope.inTransaction( session -> assertThat( session.find( Customer.class, 1L ) ).isNull() );
	}

	@Test
	void testStaleDelete(SessionFactoryScope scope) {
		assertThrows( OptimisticLockException.class, () -> scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			scope.inTransaction( other -> other.find( Customer.class, 1L ).comment = "second" );
			session.remove( customer );
			session.flush();
		} ) );
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer ).isNotNull();
			assertThat( customer.comment ).isEqualTo( "second" );
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@Entity(name = "Customer")
	@Table(name = "CUSTOMER")
	@SecondaryTable(name = "CUSTOMER_COMMENT")
	static class Customer {
		@Id
		long id;
		String name;
		@Column(table = "CUSTOMER_COMMENT")
		String comment;
		@Version
		@Column(table = "CUSTOMER_COMMENT")
		Long version;
	}
}
