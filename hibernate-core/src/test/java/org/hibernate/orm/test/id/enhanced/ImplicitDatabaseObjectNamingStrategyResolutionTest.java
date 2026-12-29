package org.hibernate.orm.test.id.enhanced;

import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.id.enhanced.StandardNamingStrategy;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.testing.transaction.TransactionUtil2.inTransaction;

/// Verifies that the [org.hibernate.id.enhanced.ImplicitDatabaseObjectNamingStrategy]
/// is resolved once, during metadata building, and that the identifier generators
/// reuse that instance when the session factory is built.
@BaseUnitTest
public class ImplicitDatabaseObjectNamingStrategyResolutionTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18975")
	public void testStrategyResolvedDuringMetadataBuilding() {
		CountingNamingStrategy.INSTANCES.set( 0 );
		try (var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.ID_DB_STRUCTURE_NAMING_STRATEGY, CountingNamingStrategy.class.getName() )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" )
				.build()) {
			final var metadata = (MetadataImplementor) new MetadataSources( registry )
					.addAnnotatedClass( SequenceEntity.class )
					.addAnnotatedClass( OtherSequenceEntity.class )
					.addAnnotatedClass( TableEntity.class )
					.buildMetadata();

			assertThat( metadata.getMetadataBuildingOptions().getImplicitDatabaseObjectNamingStrategy() )
					.isInstanceOf( CountingNamingStrategy.class );
			assertThat( CountingNamingStrategy.INSTANCES ).hasValue( 1 );

			try (var sessionFactory = (SessionFactoryImplementor) metadata.buildSessionFactory()) {
				inTransaction( sessionFactory, session -> {
					session.persist( new SequenceEntity() );
					session.persist( new OtherSequenceEntity() );
					session.persist( new TableEntity() );
				} );
			}

			assertThat( CountingNamingStrategy.INSTANCES ).hasValue( 1 );
		}
	}

	public static class CountingNamingStrategy extends StandardNamingStrategy {
		static final AtomicInteger INSTANCES = new AtomicInteger();

		public CountingNamingStrategy() {
			INSTANCES.incrementAndGet();
		}
	}

	@Entity(name = "SequenceEntity")
	public static class SequenceEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE)
		Long id;
	}

	@Entity(name = "OtherSequenceEntity")
	public static class OtherSequenceEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE)
		Long id;
	}

	@Entity(name = "TableEntity")
	public static class TableEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.TABLE)
		Long id;
	}
}
