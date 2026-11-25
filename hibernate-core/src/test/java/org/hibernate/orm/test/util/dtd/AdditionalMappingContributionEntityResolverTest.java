/*
 * Hibernate, Relational Persistence for Idiomatic Java
 *
 * License: GNU Lesser General Public License (LGPL), version 2.1 or later.
 * See the lgpl.txt file in the root directory or <http://www.gnu.org/licenses/lgpl-2.1.html>.
 */
package org.hibernate.orm.test.util.dtd;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Verifies that XML contributed via {@link org.hibernate.boot.spi.AdditionalMappingContributions#contributeBinding(java.io.InputStream)}
 * honors {@link MappingSettings#XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES} when enabled.
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@BootstrapServiceRegistry(javaServices = @BootstrapServiceRegistry.JavaService(
		role = AdditionalMappingContributor.class,
		impl = InternalEntityMappingContributor.class
))
@ServiceRegistry(settings = @Setting(name = MappingSettings.XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES, value = "true"))
@BaseUnitTest
public class AdditionalMappingContributionEntityResolverTest {
	@Test
	public void testInternalEntityResolution(ServiceRegistryScope registryScope) {
		final var metadata = new MetadataSources( registryScope.getRegistry() ).buildMetadata();
		assertNotNull( metadata.getEntityBinding( Parent.class.getName() ) );
		assertNotNull( metadata.getEntityBinding( Child.class.getName() ) );
	}
}
