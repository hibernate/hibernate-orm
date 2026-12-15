package org.hibernate.temporal;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.Temporal;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// The version of an instance of a single-table temporal entity is read
/// from its current row, and not from a superseded revision.
@DomainModel(annotatedClasses = VersionedTemporalCurrentVersionTest.Item.class)
@SessionFactory
@ServiceRegistry(settings = @Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"))
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class VersionedTemporalCurrentVersionTest {
	@BeforeAll
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Item( 1 ) ) );
		for ( int i = 0; i < 2; i++ ) {
			awaitTimestampTick();
			final String name = "revision " + i;
			scope.inTransaction( session -> session.find( Item.class, 1 ).name = name );
		}
	}

	@AfterAll
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21368")
	void currentVersion(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Item.class );
			assertEquals( 2, persister.getCurrentVersion( 1, session ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21368")
	void verifyVersionAtCommit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var item = session.find( Item.class, 1, LockModeType.OPTIMISTIC );
			assertEquals( 2, item.version );
		} );
	}

	@Entity(name = "Item")
	@Table(name = "temporal_current_version_item")
	@Temporal
	static class Item {
		@Id
		Integer id;
		@Version
		Integer version;
		String name;

		Item() {
		}

		Item(Integer id) {
			this.id = id;
		}
	}
}
