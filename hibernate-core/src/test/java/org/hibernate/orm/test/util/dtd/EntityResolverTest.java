package org.hibernate.orm.test.util.dtd;

import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;
import org.hibernate.testing.orm.junit.Jira;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * @author Steve Ebersole
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@ServiceRegistry(settings = @Setting(name = MappingSettings.XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES, value = "true"))
@BaseUnitTest
public class EntityResolverTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testOrmXmlEntityIncludeResolution(ServiceRegistryScope registryScope) {
		// Parent.orm.xml contains the following entity include:
		//		<!ENTITY child SYSTEM "classpath://org/hibernate/orm/test/util/dtd/child-entity.xml">
		final var metadata = MetadataBuildingHelper.buildMetadata(
				registryScope.getRegistry(),
				new MappingSources()
						.addMappingResource( "org/hibernate/orm/test/util/dtd/Parent.orm.xml" )
		);
		assertNotNull( metadata.getEntityBinding( Child.class.getName() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testOrmXmlInternalEntityResolution(ServiceRegistryScope registryScope) {
		// InternalEntity.orm.xml uses the following internal entity as the package name:
		//		<!ENTITY package "org.hibernate.orm.test.util.dtd">
		final var metadata = MetadataBuildingHelper.buildMetadata(
				registryScope.getRegistry(),
				new MappingSources()
						.addMappingResource( "org/hibernate/orm/test/util/dtd/InternalEntity.orm.xml" )
		);
		assertNotNull( metadata.getEntityBinding( Parent.class.getName() ) );
	}
}
