package org.hibernate.orm.test.proxy;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hibernate.cfg.Environment;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With {@value Environment#ENABLE_LAZY_LOAD_NO_TRANS} enabled, a lazy collection
 * or proxy deserialized after its {@code SessionFactory} was replaced by one with
 * the same name, but a different UUID, as happens on another node of a cluster or
 * after a restart, must still be able to open a temporary session for loading.
 */
@JiraKey("HHH-11091")
@JiraKey("HHH-14074")
public class LazyLoadNoTransMultipleSessionFactoriesTest {

	private static SessionFactory buildSessionFactory(String schemaAction) {
		final Configuration cfg = new Configuration()
				.addAnnotatedClass( Parent.class )
				.addAnnotatedClass( Child.class )
				.setProperty( Environment.HBM2DDL_AUTO, schemaAction )
				.setProperty( Environment.SESSION_FACTORY_NAME, "lazy-no-trans-sf" )
				.setProperty( Environment.ENABLE_LAZY_LOAD_NO_TRANS, true );
		ServiceRegistryUtil.applySettings( cfg.getStandardServiceRegistryBuilder() );
		return cfg.buildSessionFactory();
	}

	@Test
	public void testLazyLoadingAfterSessionFactoryReplaced() {
		final byte[] bytes;
		try ( var sessionFactory = buildSessionFactory( "create" ) ) {
			sessionFactory.inTransaction( session -> {
				final Parent parent = new Parent( 1L, "parent" );
				session.persist( parent );
				session.persist( new Child( 2L, parent ) );
				session.persist( new Child( 3L, parent ) );
			} );
			final List<Object> detached = sessionFactory.fromTransaction( session -> {
				final Parent parent = session.find( Parent.class, 1L );
				final Child child = session.find( Child.class, 2L );
				assertThat( Hibernate.isInitialized( parent.children ) ).isFalse();
				assertThat( Hibernate.isInitialized( child.parent ) ).isTrue();
				session.clear();
				final Child otherChild = session.find( Child.class, 3L );
				assertThat( Hibernate.isInitialized( otherChild.parent ) ).isFalse();
				return List.of( parent, otherChild );
			} );
			bytes = SerializationHelper.serialize( new ArrayList<>( detached ) );
		}

		// a new SessionFactory with the same name, but a new UUID
		try ( var sessionFactory = buildSessionFactory( "none" ) ) {
			try {
				final List<?> deserialized = (List<?>) SerializationHelper.deserialize( bytes );
				final Parent parent = (Parent) deserialized.get( 0 );
				final Child child = (Child) deserialized.get( 1 );
				assertThat( parent.children ).hasSize( 2 );
				assertThat( child.getParent().getName() ).isEqualTo( "parent" );
			}
			finally {
				sessionFactory.getSchemaManager().dropMappedObjects( false );
			}
		}
	}

	@Entity(name = "LazyNoTransParent")
	public static class Parent implements Serializable {
		@Id
		Long id;
		String name;
		@OneToMany(mappedBy = "parent")
		List<Child> children = new ArrayList<>();

		Parent() {
		}

		Parent(Long id, String name) {
			this.id = id;
			this.name = name;
		}

		public Long getId() {
			return id;
		}

		public String getName() {
			return name;
		}
	}

	@Entity(name = "LazyNoTransChild")
	public static class Child implements Serializable {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Parent parent;

		Child() {
		}

		Child(Long id, Parent parent) {
			this.id = id;
			this.parent = parent;
		}

		public Long getId() {
			return id;
		}

		public Parent getParent() {
			return parent;
		}
	}
}
