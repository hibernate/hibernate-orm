package org.hibernate.orm.test.xml.version;

import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

/**
 * @author Steve Ebersole
 */
@BaseUnitTest
public class GeneratedVersionBindingTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testIt() {
		try ( var serviceRegistry = ServiceRegistryUtil.serviceRegistry() ) {
			MetadataBuildingHelper.buildMetadata(
					serviceRegistry,
					new MappingSources()
							.addMappingResource( "org/hibernate/orm/test/xml/version/Mappings.orm.xml" )
			);
		}
	}
}
