package org.hibernate.orm.test.mapping.naturalid.caching;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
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
@DomainModel(annotatedClasses = MutableNaturalIdReattachmentTest.Owner.class)
@SessionFactory(generateStatistics = true)
@JiraKey("HHH-21328")
public class MutableNaturalIdReattachmentTest {
	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testSnapshotReusesDatabaseStateAndReturnsScalar(SessionFactoryScope scope) {
		persistOwner( scope );
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Owner.class );
			final var persistenceContext = session.getPersistenceContextInternal();
			persistenceContext.getDatabaseSnapshot( 1L, persister );
			final var statistics = scope.getSessionFactory().getStatistics();
			statistics.clear();

			assertThat( persistenceContext.getNaturalIdSnapshot( 1L, persister ) ).isEqualTo( "old" );
			assertThat( persistenceContext.getNaturalIdSnapshot( 1L, persister ) ).isEqualTo( "old" );
			assertThat( statistics.getPrepareStatementCount() ).isZero();
		} );
	}

	@Test
	public void testRemoveWithUnchangedSimpleNaturalId(SessionFactoryScope scope) {
		final Owner detached = persistOwner( scope );
		scope.inTransaction( session -> session.remove( detached ) );
		scope.inTransaction( session -> {
			assertThat( session.find( Owner.class, 1L ) ).isNull();
			assertThat( cachedId( session, "old" ) ).isNull();
		} );
	}

	@Test
	public void testRemoveWithChangedSimpleNaturalIdEvictsOldKey(SessionFactoryScope scope) {
		final Owner detached = persistOwner( scope );
		detached.code = "new";
		scope.inTransaction( session -> session.remove( detached ) );
		scope.inTransaction( session -> {
			assertThat( session.find( Owner.class, 1L ) ).isNull();
			assertThat( cachedId( session, "old" ) ).isNull();
		} );
	}

	private static Owner persistOwner(SessionFactoryScope scope) {
		final Owner detached = scope.fromTransaction( session -> {
			final Owner owner = new Owner();
			owner.id = 1L;
			owner.code = "old";
			session.persist( owner );
			return owner;
		} );
		scope.inTransaction( session -> assertThat( cachedId( session, "old" ) ).isEqualTo( 1L ) );
		return detached;
	}

	private static Object cachedId(SharedSessionContractImplementor session, String code) {
		final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Owner.class );
		final var access = persister.requireNaturalIdMapping().getCacheAccess();
		return access.get( session, access.generateCacheKey( code, persister, session ) );
	}

	@Entity(name = "SimpleReattachmentOwner")
	@NaturalIdCache
	public static class Owner {
		@Id
		Long id;
		@NaturalId(mutable = true)
		String code;
	}
}
