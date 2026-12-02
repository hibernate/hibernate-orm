package org.hibernate.orm.test.bytecode.enhancement.lazy.proxy;

import java.util.UUID;

import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.proxy.HibernateProxy;

import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.Hibernate.isInitialized;

/**
 * A final {@code equals()} or {@code hashCode()} that reads the identifier through its getter
 * must not initialize a runtime proxy of an enhanced entity.
 */
@JiraKey("HHH-21333")
@DomainModel(
		annotatedClasses = {
				FinalEqualsHashCodeProxyTest.MapEntity.class,
				FinalEqualsHashCodeProxyTest.FlightMap.class,
				FinalEqualsHashCodeProxyTest.AssetMap.class
		}
)
@SessionFactory
@BytecodeEnhanced
class FinalEqualsHashCodeProxyTest {
	private static final UUID ID = UUID.randomUUID();

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new FlightMap( ID ) ) );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void hashCodeKeepsProxyUninitialized(SessionFactoryScope scope) {
		assertThat( ManagedEntity.class ).isAssignableFrom( FlightMap.class );

		scope.inTransaction( session -> {
			final MapEntity reference = session.getReference( MapEntity.class, ID );
			assertThat( reference ).isInstanceOf( HibernateProxy.class );

			assertThat( reference.hashCode() ).isEqualTo( ID.hashCode() );
			assertThat( isInitialized( reference ) ).isFalse();
		} );
	}

	@Test
	void equalsKeepsProxyUninitialized(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final MapEntity reference = session.getReference( MapEntity.class, ID );

			assertThat( reference.equals( new FlightMap( ID ) ) ).isTrue();
			assertThat( isInitialized( reference ) ).isFalse();
		} );
	}

	@Entity(name = "MapEntity")
	abstract static class MapEntity {
		@Id
		private UUID id;

		MapEntity() {
		}

		MapEntity(UUID id) {
			this.id = id;
		}

		public UUID getId() {
			return id;
		}

		@Override
		public final boolean equals(Object other) {
			return this == other || other instanceof MapEntity map && getId().equals( map.getId() );
		}

		@Override
		public final int hashCode() {
			return getId().hashCode();
		}
	}

	@Entity(name = "FlightMap")
	static class FlightMap extends MapEntity {
		FlightMap() {
		}

		FlightMap(UUID id) {
			super( id );
		}
	}

	@Entity(name = "AssetMap")
	static class AssetMap extends MapEntity {
	}
}
