package org.hibernate.orm.test.entityname;

import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.PreUpdate;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey("HHH-14207")
@DomainModel(xmlMappings = "org/hibernate/orm/test/entityname/EntityNameMultiMappingCallback.hbm.xml")
@SessionFactory
public class EntityNameMultiMappingCallbackTest {

	@Test
	void fullMappingWithCallback(SessionFactoryScope scope) {
		verifyCallback( scope, "FullCustomer", 1, true );
	}

	@Test
	void shortMappingWithCallback(SessionFactoryScope scope) {
		verifyCallback( scope, "ShortCustomer", 2, false );
	}

	@Test
	void shortMappingWithoutCallback(SessionFactoryScope scope) {
		final String entityName = "ShortCustomer";
		scope.inTransaction( session -> session.persist( entityName, new Customer( 3 ) ) );
		scope.inTransaction( session -> {
			final var customer = (Customer) session.find( entityName, 3L );
			customer.code = "changed";
		} );
		scope.inTransaction( session -> {
			final var customer = (Customer) session.find( entityName, 3L );
			assertEquals( "changed", customer.code );
			assertEquals( 1, customer.version );
		} );
	}

	private void verifyCallback(SessionFactoryScope scope, String entityName, long id, boolean full) {
		final var calls = new AtomicInteger();
		final var registration = scope.getSessionFactory().addListener(
				Customer.class,
				PreUpdate.class,
				customer -> {
					calls.incrementAndGet();
					customer.code = "callback";
					if ( full ) {
						customer.description = "callback-description";
					}
				}
		);
		try {
			scope.inTransaction( session -> session.persist( entityName, new Customer( id ) ) );
			scope.inTransaction( session -> {
				final var customer = (Customer) session.find( entityName, id );
				customer.code = "changed";
			} );
			assertEquals( 1, calls.get() );
			scope.inTransaction( session -> {
				final var customer = (Customer) session.find( entityName, id );
				assertEquals( "callback", customer.code );
				assertEquals( 1, customer.version );
				if ( full ) {
					assertEquals( "callback-description", customer.description );
				}
			} );
		}
		finally {
			registration.cancel();
		}
	}

	public static class Customer {
		long id;
		int version;
		String code;
		String description;

		public Customer() {
		}

		Customer(long id) {
			this.id = id;
			this.code = "initial";
			this.description = "initial";
		}
	}
}
