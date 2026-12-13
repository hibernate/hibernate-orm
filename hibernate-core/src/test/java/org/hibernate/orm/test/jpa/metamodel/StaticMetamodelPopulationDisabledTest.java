package org.hibernate.orm.test.jpa.metamodel;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.registry.classloading.internal.ClassLoaderServiceImpl;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that {@code hibernate.jpa.static_metamodel.population=disabled}
 * avoids looking up the static metamodel class of an entity which declares
 * named queries, named entity graphs or named result set mappings.
 */
@BaseUnitTest
@Jira("https://hibernate.atlassian.net/browse/HHH-21395")
public class StaticMetamodelPopulationDisabledTest {

	// same convention as MetadataContext#metamodelClassName(), for a top-level type
	private static final String METAMODEL_CLASS_NAME = StaticMetamodelDisabledEntity.class.getName() + '_';

	@Test
	void testMetamodelClassIsNotLoadedWhenPopulationIsDisabled() {
		assertThat( buildSessionFactory( "disabled" ).requestedClassNames )
				.doesNotContain( METAMODEL_CLASS_NAME );
	}

	@Test
	void testMetamodelClassIsLoadedWhenPopulationIsEnabled() {
		// control: proves the recording class loader observes the lookup
		assertThat( buildSessionFactory( "enabled" ).requestedClassNames )
				.contains( METAMODEL_CLASS_NAME );
	}

	private static RecordingClassLoaderService buildSessionFactory(String population) {
		final var classLoaderService = new RecordingClassLoaderService();
		final var bootstrapServiceRegistry = new BootstrapServiceRegistryBuilder()
				.applyClassLoaderService( classLoaderService )
				.build();
		final var serviceRegistry = ServiceRegistryUtil.serviceRegistryBuilder( bootstrapServiceRegistry )
				.applySetting( MappingSettings.STATIC_METAMODEL_POPULATION, population )
				.build();
		try {
			try ( var sessionFactory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata( serviceRegistry, StaticMetamodelDisabledEntity.class ) ) ) {
				return classLoaderService;
			}
		}
		finally {
			StandardServiceRegistryBuilder.destroy( serviceRegistry );
		}
	}

	private static class RecordingClassLoaderService extends ClassLoaderServiceImpl {
		private final Set<String> requestedClassNames = ConcurrentHashMap.newKeySet();

		@Override
		public <T> Class<T> classForName(String className) {
			requestedClassNames.add( className );
			return super.classForName( className );
		}
	}
}
