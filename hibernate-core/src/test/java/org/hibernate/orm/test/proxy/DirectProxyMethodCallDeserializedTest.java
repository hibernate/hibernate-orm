package org.hibernate.orm.test.proxy;

import java.io.Serializable;

import org.hibernate.Hibernate;
import org.hibernate.cfg.TransactionSettings;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.proxy.HibernateProxy;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A deserialized proxy is generated anew and calls the entity directly once it is initialized.
 */
@Jira("https://hibernate.atlassian.net/browse/HHH-21402")
@DomainModel(annotatedClasses = DirectProxyMethodCallDeserializedTest.Pamphlet.class)
@ServiceRegistry(settings = @Setting(name = TransactionSettings.ENABLE_LAZY_LOAD_NO_TRANS, value = "true"))
@SessionFactory
public class DirectProxyMethodCallDeserializedTest {

	private static final long PAMPHLET_ID = 1L;
	private static final StackWalker STACK_WALKER = StackWalker.getInstance( RETAIN_CLASS_REFERENCE );

	private static Class<?> lastCaller;

	@BeforeAll
	static void createPamphlet(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Pamphlet( PAMPHLET_ID, "Common Sense" ) ) );
	}

	@AfterAll
	static void dropPamphlet(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void deserializedProxyCallsEntityDirectlyOnceInitialized(SessionFactoryScope scope) {
		final byte[] serializedProxy = scope.fromSession(
				session -> SerializationHelper.serialize( session.getReference( Pamphlet.class, PAMPHLET_ID ) ) );
		final Pamphlet pamphlet =
				(Pamphlet) SerializationHelper.deserialize( serializedProxy, getClass().getClassLoader() );
		assertThat( pamphlet ).isInstanceOf( HibernateProxy.class );
		assertThat( Hibernate.isInitialized( pamphlet ) ).isFalse();

		assertThat( pamphlet.getTitle() ).isEqualTo( "Common Sense" );
		assertThat( lastCaller ).isNotSameAs( pamphlet.getClass() );
		assertThat( pamphlet.getTitle() ).isEqualTo( "Common Sense" );
		assertThat( lastCaller ).isSameAs( pamphlet.getClass() );
	}

	private static void recordCaller() {
		lastCaller = STACK_WALKER.walk( frames -> frames.skip( 2 ).findFirst() )
				.orElseThrow()
				.getDeclaringClass();
	}

	@Entity(name = "Pamphlet")
	public static class Pamphlet implements Serializable {
		@Id
		private Long id;
		private String title;

		protected Pamphlet() {
		}

		public Pamphlet(Long id, String title) {
			this.id = id;
			this.title = title;
		}

		public String getTitle() {
			recordCaller();
			return title;
		}
	}
}
