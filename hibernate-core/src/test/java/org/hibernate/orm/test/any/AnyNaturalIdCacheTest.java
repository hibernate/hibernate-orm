package org.hibernate.orm.test.any;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.cache.internal.DefaultCacheKeysFactory;
import org.hibernate.cache.internal.SimpleCacheKeysFactory;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Removing a detached entity invalidates its natural-ID cache entry, also when the
 * natural ID is an embeddable holding an {@link Any @Any}.
 */
@ServiceRegistry(settings = @Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@DomainModel(
		annotatedClasses = {
				AnyNaturalIdCacheTest.Person.class,
				AnyNaturalIdCacheTest.Owner.class,
				AnyNaturalIdCacheTest.NestedOwner.class,
				AnyNaturalIdCacheTest.CompoundOwner.class,
				AnyNaturalIdCacheTest.AnyOwner.class
		}
)
@SessionFactory
@JiraKey("HHH-21328")
public class AnyNaturalIdCacheTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRemoveDetachedEntityWithAnyInMutableNaturalId(SessionFactoryScope scope) {
		final Owner detached = scope.fromTransaction( session -> persistOwner( session, "a" ) );

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session -> assertThat( session.find( Owner.class, 1L ) ).isNull() );
	}

	@Test
	public void testRemoveDetachedEntityWithAnyInNestedEmbeddableOfMutableNaturalId(SessionFactoryScope scope) {
		final NestedOwner detached = scope.fromTransaction( AnyNaturalIdCacheTest::persistNestedOwner );

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session -> assertThat( session.find( NestedOwner.class, 1L ) ).isNull() );
	}

	@Test
	public void testRemoveDetachedEntityWithAnyInCompoundMutableNaturalId(SessionFactoryScope scope) {
		final CompoundOwner detached = scope.fromTransaction( AnyNaturalIdCacheTest::persistCompoundOwner );

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session -> assertThat( session.find( CompoundOwner.class, 1L ) ).isNull() );
	}

	@Test
	public void testRemoveDetachedEntityWithAnyAsMutableNaturalId(SessionFactoryScope scope) {
		final AnyOwner detached = scope.fromTransaction( AnyNaturalIdCacheTest::persistAnyOwner );

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session -> assertThat( session.find( AnyOwner.class, 1L ) ).isNull() );
	}

	@Test
	public void testRemoveDetachedEntityEvictsTheNaturalIdItHadInTheDatabase(SessionFactoryScope scope) {
		final Owner detached = scope.fromTransaction( session -> persistOwner( session, "a" ) );
		final OwnerKey keyInDatabase = new OwnerKey();
		keyInDatabase.code = "a";
		keyInDatabase.target = detached.key.target;

		scope.inTransaction( session ->
				assertThat( cachedId( session, keyInDatabase ) ).isEqualTo( 1L ) );

		// the natural id changes while the entity is detached
		final OwnerKey changedKey = new OwnerKey();
		changedKey.code = "b";
		changedKey.target = detached.key.target;
		detached.key = changedKey;

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session ->
				assertThat( cachedId( session, keyInDatabase ) ).isNull() );
	}

	@Test
	public void testSnapshotAndDomainValueGiveEqualCacheKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> persistOwner( session, "a" ) );
		scope.inTransaction( AnyNaturalIdCacheTest::persistNestedOwner );
		scope.inTransaction( AnyNaturalIdCacheTest::persistCompoundOwner );
		scope.inTransaction( AnyNaturalIdCacheTest::persistAnyOwner );
		scope.inTransaction( session -> {
			// a null @Any in the embeddable
			final Owner owner = new Owner( 2L );
			owner.key = new OwnerKey();
			owner.key.code = "c";
			session.persist( owner );
		} );

		scope.inTransaction( session -> {
			assertEqualCacheKeys( session, session.find( Owner.class, 1L ), 1L );
			assertEqualCacheKeys( session, session.find( Owner.class, 2L ), 2L );
			assertEqualCacheKeys( session, session.find( AnyOwner.class, 1L ), 1L );
			assertEqualCacheKeys( session, session.find( NestedOwner.class, 1L ), 1L );
			assertEqualCacheKeys( session, session.find( CompoundOwner.class, 1L ), 1L );
		} );
	}

	@Test
	public void testNaturalIdSnapshotHoldsTheDomainValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> persistOwner( session, "a" ) );

		scope.inTransaction( session -> {
			final Owner owner = session.find( Owner.class, 1L );
			final EntityPersister persister = persister( session, Owner.class );
			session.getPersistenceContextInternal().getNaturalIdResolutions().removeLocalResolution(
					1L,
					persister.requireNaturalIdMapping().extractNaturalIdFromEntity( owner ),
					persister
			);

			// read from the database, since the resolution is no longer cached
			final Object naturalIdSnapshot =
					session.getPersistenceContextInternal().getNaturalIdSnapshot( 1L, persister );

			// the domain value, as the cached resolutions hold, not the database snapshot of the embeddable
			assertThat( naturalIdSnapshot ).isInstanceOf( OwnerKey.class );
			final OwnerKey key = (OwnerKey) naturalIdSnapshot;
			assertThat( key.code ).isEqualTo( "a" );
			assertThat( key.target ).isSameAs( owner.key.target );
		} );
	}

	@Test
	public void testNaturalIdSnapshotOfAnyHoldsTheDomainValue(SessionFactoryScope scope) {
		scope.inTransaction( AnyNaturalIdCacheTest::persistAnyOwner );

		scope.inTransaction( session -> {
			final AnyOwner owner = session.find( AnyOwner.class, 1L );
			final EntityPersister persister = persister( session, AnyOwner.class );
			session.getPersistenceContextInternal().getNaturalIdResolutions().removeLocalResolution(
					1L,
					persister.requireNaturalIdMapping().extractNaturalIdFromEntity( owner ),
					persister
			);

			// the entity, not the entity name and identifier held by the database snapshot
			assertThat( session.getPersistenceContextInternal().getNaturalIdSnapshot( 1L, persister ) )
					.isSameAs( owner.target );
		} );
	}

	private static void assertEqualCacheKeys(SessionImplementor session, Object entity, Object id) {
		final EntityPersister persister = persister( session, entity.getClass() );
		final var naturalIdMapping = persister.requireNaturalIdMapping();
		final Object naturalId = naturalIdMapping.extractNaturalIdFromEntity( entity );
		final var persistenceContext = session.getPersistenceContextInternal();
		persistenceContext.getNaturalIdResolutions().removeLocalResolution( id, naturalId, persister );
		final Object naturalIdSnapshot = persistenceContext.getNaturalIdSnapshot( id, persister );

		final Object defaultKey = DefaultCacheKeysFactory.staticCreateNaturalIdKey( naturalId, persister, session );
		final Object defaultSnapshotKey =
				DefaultCacheKeysFactory.staticCreateNaturalIdKey( naturalIdSnapshot, persister, session );
		assertThat( defaultSnapshotKey ).isEqualTo( defaultKey );
		assertThat( defaultSnapshotKey.hashCode() ).isEqualTo( defaultKey.hashCode() );

		final Object simpleKey = SimpleCacheKeysFactory.INSTANCE.createNaturalIdKey( naturalId, persister, session );
		final Object simpleSnapshotKey =
				SimpleCacheKeysFactory.INSTANCE.createNaturalIdKey( naturalIdSnapshot, persister, session );
		assertThat( simpleSnapshotKey ).isEqualTo( simpleKey );
		assertThat( simpleSnapshotKey.hashCode() ).isEqualTo( simpleKey.hashCode() );
	}

	private static Object cachedId(SessionImplementor session, OwnerKey naturalId) {
		final EntityPersister persister = persister( session, Owner.class );
		final var cacheAccess = persister.requireNaturalIdMapping().getCacheAccess();
		return cacheAccess.get( session, cacheAccess.generateCacheKey( naturalId, persister, session ) );
	}

	private static EntityPersister persister(SessionImplementor session, Class<?> entityClass) {
		return session.getFactory().getMappingMetamodel().getEntityDescriptor( entityClass );
	}

	private static Owner persistOwner(SessionImplementor session, String code) {
		final Person person = new Person( 1L );
		session.persist( person );
		final Owner owner = new Owner( 1L );
		owner.key = new OwnerKey();
		owner.key.code = code;
		owner.key.target = person;
		session.persist( owner );
		return owner;
	}

	private static NestedOwner persistNestedOwner(SessionImplementor session) {
		final Person person = new Person( 2L );
		session.persist( person );
		final NestedOwner owner = new NestedOwner( 1L );
		owner.key = new NestedKey();
		owner.key.code = "a";
		owner.key.reference = new Reference();
		owner.key.reference.target = person;
		owner.key.reference.person = person;
		session.persist( owner );
		return owner;
	}

	private static CompoundOwner persistCompoundOwner(SessionImplementor session) {
		final Person person = new Person( 3L );
		session.persist( person );
		final CompoundOwner owner = new CompoundOwner( 1L );
		owner.name = "n";
		owner.key = new OwnerKey();
		owner.key.code = "a";
		owner.key.target = person;
		session.persist( owner );
		return owner;
	}

	private static AnyOwner persistAnyOwner(SessionImplementor session) {
		final Person person = new Person( 4L );
		session.persist( person );
		final AnyOwner owner = new AnyOwner( 1L );
		owner.target = person;
		session.persist( owner );
		return owner;
	}

	@Entity(name = "Person")
	@Table(name = "any_nid_person")
	public static class Person {
		@Id
		Long id;

		Person() {
		}

		Person(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class OwnerKey {
		String code;

		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "P", entity = Person.class)
		@Column(name = "target_type")
		@JoinColumn(name = "target_id")
		Object target;
	}

	@Entity(name = "Owner")
	@Table(name = "any_nid_owner")
	@NaturalIdCache
	public static class Owner {
		@Id
		Long id;

		@Embedded
		@NaturalId(mutable = true)
		OwnerKey key;

		Owner() {
		}

		Owner(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class Reference {
		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "P", entity = Person.class)
		@Column(name = "target_type")
		@JoinColumn(name = "target_id")
		Object target;

		@ManyToOne
		@JoinColumn(name = "person_id")
		Person person;
	}

	@Embeddable
	public static class NestedKey {
		String code;

		@Embedded
		Reference reference;
	}

	@Entity(name = "NestedOwner")
	@Table(name = "any_nid_nested_owner")
	@NaturalIdCache
	public static class NestedOwner {
		@Id
		Long id;

		@Embedded
		@NaturalId(mutable = true)
		NestedKey key;

		NestedOwner() {
		}

		NestedOwner(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "CompoundOwner")
	@Table(name = "any_nid_compound_owner")
	@NaturalIdCache
	public static class CompoundOwner {
		@Id
		Long id;

		@NaturalId(mutable = true)
		String name;

		@Embedded
		@NaturalId(mutable = true)
		OwnerKey key;

		CompoundOwner() {
		}

		CompoundOwner(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "AnyOwner")
	@Table(name = "any_nid_any_owner")
	@NaturalIdCache
	public static class AnyOwner {
		@Id
		Long id;

		@NaturalId(mutable = true)
		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "P", entity = Person.class)
		@Column(name = "target_type")
		@JoinColumn(name = "target_id")
		Object target;

		AnyOwner() {
		}

		AnyOwner(Long id) {
			this.id = id;
		}
	}
}
