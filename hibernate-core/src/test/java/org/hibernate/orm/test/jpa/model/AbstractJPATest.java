package org.hibernate.orm.test.jpa.model;

import java.sql.Connection;
import java.util.HashMap;

import jakarta.persistence.FetchType;

import org.hibernate.Session;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.MappingResolutionPipeline;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.pipeline.internal.settings.SettingsResolver;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Environment;

import org.hibernate.testing.SkipLog;
import org.hibernate.testing.orm.junit.BaseSessionFactoryFunctionalTest;

import jakarta.persistence.EntityNotFoundException;

/**
 * An abstract test for all JPA spec related tests.
 *
 * @author Steve Ebersole
 */
public abstract class AbstractJPATest extends BaseSessionFactoryFunctionalTest {
	@Override
	protected String[] getOrmXmlFiles() {
		return new String[] {
				"org/hibernate/orm/test/jpa/model/Part.orm.xml",
				"org/hibernate/orm/test/jpa/model/Item.orm.xml",
				"org/hibernate/orm/test/jpa/model/MyEntity.orm.xml"
		};
	}

	@Override
	public MetadataImplementor produceModel(StandardServiceRegistry serviceRegistry) {
		final var sources = new MappingSources();
		applyMetadataSources( sources );
		final var configuration = new HashMap<>(
				serviceRegistry.requireService( ConfigurationService.class ).getSettings()
		);
		final var bootstrap = SettingsResolver.resolveBootstrapSettings( configuration, true );
		final var metadata = new ResolvedMappingImplementor( MappingResolutionPipeline.resolve(
				bootstrap,
				SettingsResolver.resolveMappingSettings( bootstrap, FetchType.EAGER ),
				sources,
				metadataCustomizations(),
				functionCustomizations(),
				serviceRegistry
		) );
		if ( overrideCacheStrategy() && getCacheConcurrencyStrategy() != null ) {
			applyCacheSettings( metadata );
		}
		return metadata;
	}

	// mimic specific exception aspects of the JPA environment ~~~~~~~~~~~~~~~~

	@Override
	protected void applySettings(StandardServiceRegistryBuilder builder) {
		builder.applySetting( Environment.JPA_QUERY_COMPLIANCE, "true" );
		builder.applySetting( Environment.USE_SECOND_LEVEL_CACHE, "false" );
	}

	@Override
	protected void configure(SessionFactoryOptionsCollector optionsCollector) {
		super.configure( optionsCollector );
		optionsCollector.applyEntityNotFoundDelegate( (entityName, id) -> {
			throw new EntityNotFoundException( "Unable to find " + entityName + " with id " + id );
		} );
	}

	// a useful method that doesn't really belong here ~~~~~~~~~~~~~~~~

	protected boolean readCommittedIsolationMaintained(String scenario) {
		final int isolation;
		try ( Session testSession = sessionFactory().openSession() ) {
			isolation = testSession.doReturningWork(Connection::getTransactionIsolation);
		}
		if ( isolation < Connection.TRANSACTION_READ_COMMITTED ) {
			SkipLog.reportSkip( "environment does not support at least read committed isolation", scenario );
			return false;
		}
		else {
			return true;
		}
	}
}
