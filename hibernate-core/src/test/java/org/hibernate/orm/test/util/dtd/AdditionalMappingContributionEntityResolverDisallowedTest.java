/*
 * Hibernate, Relational Persistence for Idiomatic Java
 *
 * License: GNU Lesser General Public License (LGPL), version 2.1 or later.
 * See the lgpl.txt file in the root directory or <http://www.gnu.org/licenses/lgpl-2.1.html>.
 */
package org.hibernate.orm.test.util.dtd;

import org.hibernate.boot.MappingException;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that, by default, XML contributed via
 * {@link org.hibernate.boot.spi.AdditionalMappingContributions#contributeBinding(java.io.InputStream)}
 * declaring entities is rejected.
 *
 * @see MappingSettings#XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@BootstrapServiceRegistry(javaServices = @BootstrapServiceRegistry.JavaService(
		role = AdditionalMappingContributor.class,
		impl = InternalEntityMappingContributor.class
))
@ServiceRegistry
@BaseUnitTest
public class AdditionalMappingContributionEntityResolverDisallowedTest {
	@Test
	public void testInternalEntityRejectedByDefault(ServiceRegistryScope registryScope) {
		final var exception = assertThrows(
				Exception.class,
				() -> new MetadataSources( registryScope.getRegistry() ).buildMetadata()
		);
		final var mappingException = findMappingException( exception );
		assertNotNull( mappingException, "Expected a MappingException in the cause chain" );
		assertTrue(
				mappingException.getMessage().contains( MappingSettings.XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES ),
				mappingException.getMessage()
		);
	}

	private static MappingException findMappingException(Throwable throwable) {
		for ( Throwable current = throwable; current != null; current = current.getCause() ) {
			if ( current instanceof MappingException
					&& current.getMessage().contains( MappingSettings.XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES ) ) {
				return (MappingException) current;
			}
		}
		return null;
	}
}
