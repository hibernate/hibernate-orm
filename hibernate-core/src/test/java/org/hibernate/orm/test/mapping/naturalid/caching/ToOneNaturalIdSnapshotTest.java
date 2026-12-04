package org.hibernate.orm.test.mapping.naturalid.caching;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import org.hibernate.Hibernate;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@ServiceRegistry(settings = @Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@DomainModel(annotatedClasses = {
		ToOneNaturalIdSnapshotTest.Person.class,
		ToOneNaturalIdSnapshotTest.Owner.class,
		ToOneNaturalIdSnapshotTest.LazyOwner.class,
		ToOneNaturalIdSnapshotTest.UncachedOwner.class
})
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-21328")
public class ToOneNaturalIdSnapshotTest {
	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testToOneNaturalIdSnapshotIsDomainValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Person person = new Person();
			person.id = 1L;
			session.persist( person );
			final Owner owner = new Owner();
			owner.id = 1L;
			owner.person = person;
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Owner.class );
			final Object snapshot = session.getPersistenceContextInternal().getNaturalIdSnapshot( 1L, persister );
			assertThat( snapshot ).isInstanceOf( Person.class );
			assertThat( session.getIdentifier( snapshot ) ).isEqualTo( 1L );
			assertThat( Hibernate.isInitialized( snapshot ) ).isTrue();
		} );
	}

	@Test
	public void testSnapshotDoesNotInitializeLazyAssociation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Person person = new Person();
			person.id = 1L;
			person.name = "person";
			session.persist( person );
			final LazyOwner owner = new LazyOwner();
			owner.id = 1L;
			owner.person = person;
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( LazyOwner.class );
			final Object snapshot = persister.getNaturalIdentifierSnapshot( 1L, session );
			assertThat( snapshot ).isInstanceOf( Person.class );
			assertThat( session.getIdentifier( snapshot ) ).isEqualTo( 1L );
			assertThat( Hibernate.isInitialized( snapshot ) ).isFalse();
			observer.assertQueries().hasSize( 1 );
			observer.assertQuery( 0 ).contains( "person_id" ).doesNotContain( " join ", ".name" );
			Hibernate.initialize( snapshot );
			assertThat( ((Person) Hibernate.unproxy( snapshot )).name ).isEqualTo( "person" );
		} );
	}

	@Test
	public void testRemoveWithoutNaturalIdCacheDoesNotLoadNaturalIdSnapshot(SessionFactoryScope scope) {
		final UncachedOwner detached = scope.fromTransaction( session -> {
			final Person person = new Person();
			person.id = 1L;
			person.name = "person";
			session.persist( person );
			final UncachedOwner owner = new UncachedOwner();
			owner.id = 1L;
			owner.person = person;
			session.persist( owner );
			return owner;
		} );
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> session.remove( detached ) );
		observer.assertQueries().hasSize( 3 );
	}

	@Test
	public void testRemoveWithChangedAssociationEvictsOldKey(SessionFactoryScope scope) {
		final Owner detached = scope.fromTransaction( session -> {
			final Person person = new Person();
			person.id = 1L;
			session.persist( person );
			final Owner owner = new Owner();
			owner.id = 1L;
			owner.person = person;
			session.persist( owner );
			return owner;
		} );
		final Person oldPerson = detached.person;
		scope.inTransaction( session -> assertThat( cachedId( session, oldPerson ) ).isEqualTo( 1L ) );
		detached.person = scope.fromTransaction( session -> {
			final Person person = new Person();
			person.id = 2L;
			session.persist( person );
			return person;
		} );

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session -> {
			assertThat( session.find( Owner.class, 1L ) ).isNull();
			assertThat( cachedId( session, oldPerson ) ).isNull();
		} );
	}

	private static Object cachedId(SharedSessionContractImplementor session, Person person) {
		final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Owner.class );
		final var access = persister.requireNaturalIdMapping().getCacheAccess();
		return access.get( session, access.generateCacheKey( person, persister, session ) );
	}

	@Entity(name = "DomainSnapshotPerson")
	public static class Person {
		@Id
		Long id;
		String name;
	}

	@Entity(name = "LazyDomainSnapshotOwner")
	public static class LazyOwner {
		@Id
		Long id;
		String description;
		@NaturalId(mutable = true)
		@ManyToOne(fetch = FetchType.LAZY)
		Person person;
	}

	@Entity(name = "DomainSnapshotOwner")
	@NaturalIdCache
	public static class Owner {
		@Id
		Long id;
		@ManyToOne
		@NaturalId(mutable = true)
		Person person;
	}

	@Entity(name = "UncachedDomainSnapshotOwner")
	public static class UncachedOwner {
		@Id
		Long id;
		@NaturalId(mutable = true)
		@ManyToOne
		Person person;
	}
}
