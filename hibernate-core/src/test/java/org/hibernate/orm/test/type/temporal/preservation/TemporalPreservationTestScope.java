package org.hibernate.orm.test.type.temporal.preservation;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.util.Map;

import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.internal.MetadataImpl;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.util.ServiceRegistryUtil;

/// Independently owned factories for mapping and database-origin assertions.
///
/// @author Steve Ebersole
final class TemporalPreservationTestScope implements AutoCloseable {
	final StandardServiceRegistry registry;
	final MetadataImplementor metadata;
	final ModelsContext models;
	final SessionFactoryImplementor factory;
	final SQLStatementInspector sql = new SQLStatementInspector();

	TemporalPreservationTestScope(Map<String, ?> settings, Class<?>... classes) {
		var builder = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( "hibernate.type.temporal_preservation", true )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" )
				.applySetting( "hibernate.cache.use_second_level_cache", false )
				.applySetting( "hibernate.cache.use_query_cache", false )
				.applySetting( "hibernate.session_factory.statement_inspector", sql );
		settings.forEach( builder::applySetting );
		registry = builder.build();
		try {
			var sources = new MappingSources();
			for ( var type : classes ) {
				sources.addManagedClass( type );
			}
			metadata = MetadataBuildingHelper.buildMetadata( registry, sources );
			models = ((MetadataImpl) ((ResolvedMappingImplementor) metadata).getResolvedMapping().metadata())
					.getBootstrapContext().getModelsContext();
			factory = (SessionFactoryImplementor) SessionFactoryUtil.buildSessionFactory( metadata );
		}
		catch (RuntimeException | Error failure) {
			registry.close();
			throw failure;
		}
	}

	@Override
	public void close() {
		try {
			factory.close();
		}
		finally {
			registry.close();
		}
	}
}
