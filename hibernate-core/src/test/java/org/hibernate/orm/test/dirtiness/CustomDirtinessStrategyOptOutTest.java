package org.hibernate.orm.test.dirtiness;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.CustomEntityDirtinessStrategy;
import org.hibernate.Session;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-15611")
@DomainModel(annotatedClasses = CustomDirtinessStrategyOptOutTest.Item.class)
@ServiceRegistry(settings = @Setting(
		name = AvailableSettings.CUSTOM_ENTITY_DIRTINESS_STRATEGY,
		value = "org.hibernate.orm.test.dirtiness.CustomDirtinessStrategyOptOutTest$OptOutStrategy"
))
@SessionFactory
class CustomDirtinessStrategyOptOutTest {
	@Test
	void fallsBackToSnapshotDirtyChecking(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var item = new Item();
			item.id = 1L;
			item.name = "before";
			session.persist( item );
		} );
		scope.inTransaction( session -> session.find( Item.class, 1L ).name = "after" );
		scope.inTransaction( session ->
				assertThat( session.find( Item.class, 1L ).name ).isEqualTo( "after" ) );
	}

	@Entity(name = "Item")
	static class Item {
		@Id
		long id;
		String name;
	}

	public static class OptOutStrategy implements CustomEntityDirtinessStrategy {
		@Override
		public boolean canDirtyCheck(Object entity, EntityPersister persister, Session session) {
			return false;
		}

		@Override
		public boolean isDirty(Object entity, EntityPersister persister, Session session) {
			throw new AssertionError( "isDirty called after canDirtyCheck returned false" );
		}

		@Override
		public void resetDirty(Object entity, EntityPersister persister, Session session) {
		}

		@Override
		public void findDirty(Object entity, EntityPersister persister, Session session, DirtyCheckContext context) {
			throw new AssertionError( "findDirty called after canDirtyCheck returned false" );
		}
	}
}
