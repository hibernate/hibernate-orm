package org.hibernate.orm.test.interceptor;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.RollbackException;

import org.hibernate.exception.AfterTransactionCompletionException;
import org.hibernate.exception.BeforeTransactionCompletionException;
import org.hibernate.Interceptor;
import org.hibernate.StaleStateException;
import org.hibernate.Transaction;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests, whether {@link Interceptor} gets the transaction events
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@DomainModel(annotatedClasses = InterceptorTransactionEventTest.Item.class)
@SessionFactory
public class InterceptorTransactionEventTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testTransactionEvents(SessionFactoryScope factoryScope) {
		LoggingInterceptor interceptor = new LoggingInterceptor();

		factoryScope.inTransaction(
				(sf) -> sf.withOptions().interceptor( interceptor ).openSession(),
				(s) -> {
					// Do nothing, open and closing the transaction is enough
				}
		);

		Assertions.assertTrue( interceptor.isAfterTransactionBeginCalled(), "afterTransactionBeginCalled not called" );
		Assertions.assertTrue( interceptor.isAfterTransactionCompletionCalled(),
				"afterTransactionCompletionCalled not called" );
		Assertions.assertTrue( interceptor.isBeforeTransactionCompletionCalled(),
				"beforeTransactionCompletionCalled not called" );
	}

	@ParameterizedTest
	@CsvSource({
			"false, true, false",
			"true, true, false",
			"false, false, true",
			"true, false, true",
			"false, true, true",
			"true, true, true"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-8585")
	void exceptionOnCommit(
			boolean jpaBootstrap,
			boolean failBefore,
			boolean failAfter,
			SessionFactoryScope scope) {
		if ( jpaBootstrap ) {
			try ( var factory = createJpaFactory() ) {
				verifyCommit( factory, RollbackException.class, failBefore, failAfter );
			}
		}
		else {
			verifyCommit( scope.getSessionFactory(), BeforeTransactionCompletionException.class, failBefore, failAfter );
		}
	}

	private org.hibernate.SessionFactory createJpaFactory() {
		return new HibernatePersistenceConfiguration( "interceptor-failure" )
				.managedClasses( Item.class )
				.properties( ServiceRegistryUtil.createBaseSettings() )
				.transactionCompliance( true )
				.createEntityManagerFactory();
	}

	private void verifyCommit(
			org.hibernate.SessionFactory factory,
			Class<? extends RuntimeException> beforeExceptionType,
			boolean failBefore,
			boolean failAfter) {
		final var before = new StaleStateException( "before failed" );
		final var after = new IllegalStateException( "after failed" );
		final var interceptor = new Interceptor() {
			@Override
			public void beforeTransactionCompletion(@Nonnull Transaction tx) {
				if ( failBefore ) {
					throw before;
				}
			}

			@Override
			public void afterTransactionCompletion(@Nonnull Transaction tx) {
				if ( failAfter ) {
					throw after;
				}
			}
		};
		try ( var session = factory.withOptions().interceptor( interceptor ).autoClose( true ).openSession();
				var sharedSession = session.sessionWithOptions().connection().noInterceptor().autoClose( true ).openSession() ) {
			final var transaction = session.beginTransaction();
			session.persist( new Item( 1 ) );
			if ( failBefore ) {
				final var failure = assertThrows( beforeExceptionType, transaction::commit );
				assertEquals( beforeExceptionType, failure.getClass() );
				assertSame( before, failure.getCause() );
				assertEquals( failAfter ? 1 : 0, failure.getSuppressed().length );
				if ( failAfter ) {
					final var suppressed = assertInstanceOf(
							AfterTransactionCompletionException.class,
							failure.getSuppressed()[0]
					);
					assertSame( after, suppressed.getCause() );
				}
			}
			else {
				final var failure = assertThrows( AfterTransactionCompletionException.class, transaction::commit );
				assertSame( after, failure.getCause() );
				assertTrue( failure.getMessage().contains( "Transaction committed" ) );
			}
			assertFalse( session.isOpen() );
			assertFalse( sharedSession.isOpen() );
		}

		try ( var session = factory.openSession() ) {
			assertEquals( !failBefore, session.find( Item.class, 1 ) != null );
		}
	}

	@Jira("https://hibernate.atlassian.net/browse/HHH-8585")
	@Test
	void exceptionAfterRollback(SessionFactoryScope scope) {
		final var after = new IllegalStateException( "after failed" );
		final var interceptor = new Interceptor() {
			@Override
			public void afterTransactionCompletion(@Nonnull Transaction tx) {
				throw after;
			}
		};
		try ( var session = scope.getSessionFactory().withOptions()
				.interceptor( interceptor ).autoClose( true ).openSession() ) {
			final var transaction = session.beginTransaction();
			session.persist( new Item( 1 ) );
			session.flush();
			final var failure = assertThrows( AfterTransactionCompletionException.class, transaction::rollback );
			assertSame( after, failure.getCause() );
			assertFalse( session.isOpen() );
		}
		scope.inSession( session -> Assertions.assertNull( session.find( Item.class, 1 ) ) );
	}

	@Jira("https://hibernate.atlassian.net/browse/HHH-8585")
	@Test
	void exceptionAfterRollbackOnlyCommit() {
		final var after = new IllegalStateException( "after failed" );
		final var interceptor = new Interceptor() {
			@Override
			public void afterTransactionCompletion(@Nonnull Transaction tx) {
				throw after;
			}
		};
		try ( var factory = createJpaFactory();
				var session = factory.withOptions().interceptor( interceptor ).openSession() ) {
			final var transaction = session.beginTransaction();
			transaction.setRollbackOnly();
			final var failure = assertThrows( RollbackException.class, transaction::commit );
			final var rollback = assertInstanceOf( RollbackException.class, failure.getCause() );
			assertEquals( 1, rollback.getSuppressed().length );
			final var suppressed = assertInstanceOf(
					AfterTransactionCompletionException.class,
					rollback.getSuppressed()[0]
			);
			assertSame( after, suppressed.getCause() );
		}
	}

	@Entity(name = "InterceptorTransactionEventItem")
	static class Item {
		@Id
		private Integer id;

		Item() {
		}

		Item(Integer id) {
			this.id = id;
		}
	}

	private static class LoggingInterceptor implements Interceptor {
		private boolean afterTransactionBeginCalled;
		private boolean afterTransactionCompletionCalled;
		private boolean beforeTransactionCompletionCalled;

		@Override
		public void afterTransactionBegin(@Nonnull Transaction tx) {
			afterTransactionBeginCalled = true;
		}

		@Override
		public void afterTransactionCompletion(@Nonnull Transaction tx) {
			afterTransactionCompletionCalled = true;
		}

		@Override
		public void beforeTransactionCompletion(@Nonnull Transaction tx) {
			beforeTransactionCompletionCalled = true;
		}

		public boolean isAfterTransactionBeginCalled() {
			return afterTransactionBeginCalled;
		}

		public boolean isAfterTransactionCompletionCalled() {
			return afterTransactionCompletionCalled;
		}

		public boolean isBeforeTransactionCompletionCalled() {
			return beforeTransactionCompletionCalled;
		}

	}
}
