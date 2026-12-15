package org.hibernate.orm.test.namingstrategy.synchronizedTables;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.boot.model.naming.spi.PhysicalNamingContext;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.relational.naming.spi.PhysicalName;

import org.hibernate.annotations.Synchronize;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.model.naming.PhysicalNamingStrategyStandardImpl;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Steve Ebersole
 */
@BaseUnitTest
public class SynchronizeTableNamingTest {
	private StandardServiceRegistry ssr;

	@BeforeEach
	public void before() {
		ssr = ServiceRegistryUtil.serviceRegistry();
	}

	@AfterEach
	public void after() {
		if ( ssr != null ) {
			StandardServiceRegistryBuilder.destroy( ssr );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	public void testAnnotationHandling() {
		final Metadata metadata = buildMetadata(
				new MappingSources().addManagedClass( DynamicEntity.class )
		);
		verify( metadata );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	public void testOrmXmlHandling() {
		final Metadata metadata = buildMetadata(
				new MappingSources().addMappingResource( "org/hibernate/orm/test/namingstrategy/synchronizedTables/mapping.orm.xml" )
		);
		verify( metadata );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	public void physicalNamesBypassNamingStrategy() {
		final var metadata = buildMetadata( new MappingSources().addManagedClass( PhysicalEntity.class ) );
		assertThat( metadata.getEntityBinding( PhysicalEntity.class.getName() ).getSynchronizedTables() )
				.containsExactlyInAnyOrder( "table_a", "`table_a`" );
	}

	@Entity(name = "PhysicalSynchronizedEntity")
	@Synchronize(value = { "table_a", "`table_a`" }, logical = false)
	static class PhysicalEntity {
		@Id
		Integer id;
	}

	private Metadata buildMetadata(MappingSources mappingSources) {
		return MetadataBuildingTestHelper.buildMetadataWithPhysicalNaming(
				ssr,
				mappingSources,
				TestingPhysicalNamingStrategy.INSTANCE
		);
	}

	private void verify(Metadata metadata) {
		final var entityBinding = metadata.getEntityBinding( DynamicEntity.class.getName() );
		assertTrue( entityBinding.getSynchronizedTables().contains( "tbl_a" ) );
		final var dialect = metadata.getDatabase().getDialect();
		assertThat( entityBinding.getSynchronizedTables() )
				.contains( dialect.openQuote() + "tbl_a" + dialect.closeQuote() );
	}

	public static class TestingPhysicalNamingStrategy extends PhysicalNamingStrategyStandardImpl {
		/**
		 * Singleton access
		 */
		public static final TestingPhysicalNamingStrategy INSTANCE = new TestingPhysicalNamingStrategy();

		@Override
		@Nonnull
		public PhysicalName toPhysicalTableName(@Nonnull LogicalName logicalName, @Nonnull PhysicalNamingContext context) {
			String baseName = logicalName.getText();
			if ( baseName.equals( "table_a" ) ) {
				baseName = "tbl_a";
			}
			return context.getPhysicalNameFactory().create( baseName, logicalName.isQuoted() );
		}
	}
}
