package org.hibernate.orm.test.id;

import java.math.BigInteger;

import org.hibernate.action.internal.DelayedPostInsertIdentifier;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@DomainModel(annotatedClasses = BigIntegerDelayedIdentityTest.Terminal.class)
@SessionFactory
@RequiresDialect(H2Dialect.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-20299")
class BigIntegerDelayedIdentityTest {
	@Test
	void persistBeforeTransaction(SessionFactoryScope scope) {
		try ( var em = scope.getSessionFactory().createEntityManager() ) {
			final var tx = em.getTransaction();
			assertFalse( tx.isActive() );
			final var first = new Terminal();
			final var second = new Terminal();
			em.persist( first );
			em.persist( second );
			assertNull( first.id );
			assertNull( second.id );

			tx.begin();
			try {
				em.flush();
				assertNotNull( first.id );
				assertNotNull( second.id );
				assertNotEquals( first.id, second.id );
				assertSame( first, em.find( Terminal.class, first.id ) );
				assertSame( second, em.find( Terminal.class, second.id ) );
				em.clear();
				assertEquals( first.id, em.find( Terminal.class, first.id ).id );
				assertEquals( second.id, em.find( Terminal.class, second.id ).id );
			}
			finally {
				tx.rollback();
			}
		}
	}

	@Test
	void persistInTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var terminal = new Terminal();
			session.persist( terminal );
			session.flush();
			assertNotNull( terminal.id );
			assertSame( terminal, session.find( Terminal.class, terminal.id ) );
			session.remove( terminal );
		} );
	}

	@Test
	void delayedAndActualKeysRemainDistinct(SessionFactoryScope scope) {
		final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Terminal.class );
		final var delayed = new DelayedPostInsertIdentifier();
		final var first = new EntityKey( delayed, persister );
		final var same = new EntityKey( delayed, persister );
		final var second = new EntityKey( new DelayedPostInsertIdentifier(), persister );
		final var actualId = BigInteger.valueOf( delayed.hashCode() );
		final var actual = new EntityKey( actualId, persister );
		assertEquals( first, same );
		assertEquals( first.hashCode(), same.hashCode() );
		assertNotEquals( first, second );
		assertNotEquals( second, first );
		assertEquals( first.hashCode(), actual.hashCode() );
		assertNotEquals( first, actual );
		assertNotEquals( actual, first );
		assertEquals( actual, new EntityKey( new BigInteger( actualId.toString() ), persister ) );
	}

	@Entity(name = "DelayedIdentityTerminal")
	static class Terminal {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		BigInteger id;
	}
}
