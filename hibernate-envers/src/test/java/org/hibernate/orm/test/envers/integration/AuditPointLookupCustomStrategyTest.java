package org.hibernate.orm.test.envers.integration;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.Audited;
import org.hibernate.envers.configuration.Configuration;
import org.hibernate.envers.configuration.EnversSettings;
import org.hibernate.envers.internal.entities.mapper.relation.MiddleIdData;
import org.hibernate.envers.internal.tools.query.Parameters;
import org.hibernate.envers.internal.tools.query.QueryBuilder;
import org.hibernate.envers.strategy.internal.DefaultAuditStrategy;

import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@Jpa(annotatedClasses = AuditPointLookupCustomStrategyTest.Item.class,
		integrationSettings = {
				@Setting(name = EnversSettings.AUDIT_STRATEGY,
						value = "org.hibernate.orm.test.envers.integration.AuditPointLookupCustomStrategyTest$CustomAuditStrategy"),
				@Setting(name = EnversSettings.FIND_BY_REVISION_EXACT_MATCH, value = "true")
		})
class AuditPointLookupCustomStrategyTest {
	@Test
	void pointLookupHonorsCustomRestrictionAndExactMatch(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> entityManager.persist( new Item( 1L ) ) );
		scope.inTransaction( entityManager -> entityManager.persist( new Item( 2L ) ) );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final Number firstRevision = reader.getRevisions( Item.class, 1L ).get( 0 );
			final Number secondRevision = reader.getRevisions( Item.class, 2L ).get( 0 );
			CustomAuditStrategy.restrictionCalls = 0;
			assertNotNull( reader.find( Item.class, 1L, firstRevision ) );
			assertEquals( 1, CustomAuditStrategy.restrictionCalls );
			assertNull( reader.find( Item.class, 1L, secondRevision ) );
			assertEquals( 2, CustomAuditStrategy.restrictionCalls );
		} );
	}

	public static class CustomAuditStrategy extends DefaultAuditStrategy {
		static int restrictionCalls;

		@Override
		public void addEntityAtRevisionRestriction(
				Configuration configuration,
				QueryBuilder rootQueryBuilder,
				Parameters parameters,
				String revisionProperty,
				String revisionEndProperty,
				boolean addAlias,
				MiddleIdData idData,
				String revisionPropertyPath,
				String originalIdPropertyName,
				String alias1,
				String alias2,
				boolean inclusive) {
			restrictionCalls++;
			super.addEntityAtRevisionRestriction(
					configuration, rootQueryBuilder, parameters, revisionProperty, revisionEndProperty, addAlias,
					idData, revisionPropertyPath, originalIdPropertyName, alias1, alias2, inclusive
			);
		}
	}

	@Entity(name = "AuditCustomPointLookupItem")
	@Audited
	public static class Item {
		@Id
		Long id;

		protected Item() {
		}

		Item(Long id) {
			this.id = id;
		}
	}
}
