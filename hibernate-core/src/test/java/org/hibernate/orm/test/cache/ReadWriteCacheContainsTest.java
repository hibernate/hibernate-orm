package org.hibernate.orm.test.cache;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@code READ_WRITE} cache keeps a soft lock in place of an entry which
 * was removed or invalidated. A soft lock is not cached data, so
 * {@link org.hibernate.Cache#containsEntity} and
 * {@link org.hibernate.Cache#containsCollection} must not report it.
 */
@JiraKey("HHH-13632")
@DomainModel(annotatedClasses = ReadWriteCacheContainsTest.Owner.class)
@SessionFactory
public class ReadWriteCacheContainsTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	void removedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner();
			owner.id = 1L;
			session.persist( owner );
		} );
		final var cache = scope.getSessionFactory().getCache();
		assertTrue( cache.containsEntity( Owner.class, 1L ) );

		scope.inTransaction( session -> session.remove( session.find( Owner.class, 1L ) ) );
		assertFalse( cache.containsEntity( Owner.class, 1L ) );
		assertFalse( cache.contains( Owner.class, 1L ) );
		assertNull( scope.fromTransaction( session -> session.find( Owner.class, 1L ) ) );
	}

	@Test
	void updatedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner();
			owner.id = 1L;
			owner.tags.add( "a" );
			session.persist( owner );
		} );
		final var cache = scope.getSessionFactory().getCache();
		final String role = Owner.class.getName() + ".tags";
		scope.inTransaction( session -> session.find( Owner.class, 1L ).tags.size() );
		assertTrue( cache.containsCollection( role, 1L ) );

		// a collection update invalidates the cached collection
		scope.inTransaction( session -> session.find( Owner.class, 1L ).tags.add( "b" ) );
		assertFalse( cache.containsCollection( role, 1L ) );

		scope.inTransaction( session -> session.find( Owner.class, 1L ).tags.size() );
		assertTrue( cache.containsCollection( role, 1L ) );
	}

	@Entity(name = "Owner")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Owner {
		@Id
		Long id;

		@ElementCollection
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		Set<String> tags = new HashSet<>();
	}
}
