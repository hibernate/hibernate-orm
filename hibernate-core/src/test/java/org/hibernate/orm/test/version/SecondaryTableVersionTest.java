package org.hibernate.orm.test.version;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.Hibernate;
import org.hibernate.StaleObjectStateException;
import org.hibernate.exception.SnapshotIsolationException;
import org.hibernate.dialect.lock.internal.OptimisticEntityLockException;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.transaction.TransactionUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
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
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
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

	@ParameterizedTest
	@EnumSource(value = LockModeType.class, names = {
			"OPTIMISTIC", "OPTIMISTIC_FORCE_INCREMENT", "PESSIMISTIC_READ",
			"PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"
	})
	void testLock(LockModeType lockMode, SessionFactoryScope scope) {
		scope.inTransaction( session -> session.lock( session.find( Customer.class, 1L ), lockMode ) );
		assertVersionAfterLock( lockMode, scope );
	}

	@ParameterizedTest
	@EnumSource(value = LockModeType.class, names = {
			"OPTIMISTIC", "OPTIMISTIC_FORCE_INCREMENT", "PESSIMISTIC_READ",
			"PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"
	})
	void testFindWithLock(LockModeType lockMode, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.find( Customer.class, 1L, lockMode ) ).isNotNull() );
		assertVersionAfterLock( lockMode, scope );
	}

	static Stream<Arguments> pessimisticLocks() {
		return Stream.of( LockModeType.PESSIMISTIC_READ, LockModeType.PESSIMISTIC_WRITE )
				.flatMap( lockMode -> Stream.of( Arguments.of( lockMode, false ), Arguments.of( lockMode, true ) ) );
	}

	@ParameterizedTest
	@MethodSource("pessimisticLocks")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
	void testPessimisticLockHoldsVersionRow(LockModeType lockMode, boolean findWithLock, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			if ( findWithLock ) {
				session.find( Customer.class, 1L, lockMode );
			}
			else {
				session.lock( session.find( Customer.class, 1L ), lockMode );
			}
			TransactionUtil.assertRowLock( scope, "CUSTOMER", "name", "id", 1L, true );
			TransactionUtil.assertRowLock( scope, "CUSTOMER_COMMENT", "customer_comment", "customer_id", 1L, true );
		} );
		TransactionUtil.assertRowLock( scope, "CUSTOMER_COMMENT", "customer_comment", "customer_id", 1L, false );
	}

	private void assertVersionAfterLock(LockModeType lockMode, SessionFactoryScope scope) {
		final boolean increment = lockMode == LockModeType.OPTIMISTIC_FORCE_INCREMENT
				|| lockMode == LockModeType.PESSIMISTIC_FORCE_INCREMENT;
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer.version ).isEqualTo( increment ? 1L : 0L );
			assertThat( customer.name ).isEqualTo( "Alice" );
			assertThat( customer.comment ).isEqualTo( "first" );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = LockModeType.class, names = {
			"OPTIMISTIC", "OPTIMISTIC_FORCE_INCREMENT", "PESSIMISTIC_READ",
			"PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
	void testStaleLock(LockModeType lockMode, SessionFactoryScope scope) {
		assertThatThrownBy( () -> scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			scope.inTransaction( other -> other.find( Customer.class, 1L ).comment = "second" );
			session.lock( customer, lockMode );
		} ) ).isInstanceOfAny( OptimisticLockException.class, StaleObjectStateException.class,
				OptimisticEntityLockException.class, SnapshotIsolationException.class );
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer.comment ).isEqualTo( "second" );
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@Test
	void testCollectionUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Customer.class, 1L ).tags.add( "new" ) );
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer.tags ).containsExactly( "new" );
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
	void testStaleCollectionUpdate(SessionFactoryScope scope) {
		assertThrows( OptimisticLockException.class, () -> scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			// Test the stale collection flush, rather than a snapshot conflict during lazy loading.
			Hibernate.initialize( customer.tags );
			scope.inTransaction( other -> other.find( Customer.class, 1L ).comment = "second" );
			customer.tags.add( "stale" );
			session.flush();
		} ) );
		scope.inTransaction( session -> {
			final var customer = session.find( Customer.class, 1L );
			assertThat( customer.tags ).isEmpty();
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@Entity(name = "Customer")
	@Table(name = "CUSTOMER")
	@SecondaryTable(name = "CUSTOMER_COMMENT", pkJoinColumns = @PrimaryKeyJoinColumn(name = "customer_id"))
	static class Customer {
		@Id
		long id;
		String name;
		@ElementCollection
		Set<String> tags = new HashSet<>();
		@Column(name = "customer_comment", table = "CUSTOMER_COMMENT")
		String comment;
		@Version
		@Column(table = "CUSTOMER_COMMENT")
		Long version;
	}
}
