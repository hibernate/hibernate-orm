package org.hibernate.orm.test.xml.mappingexception;

import org.hibernate.MappingException;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.boot.registry.StandardServiceRegistry;

import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

public class UnmappedAssociationExceptioTest {

	@Test
	@JiraKey( value = "HHH-15354")
	public void mappingExceptionTest() {
		StandardServiceRegistry ssr = ServiceRegistryUtil.serviceRegistry();
		try {
			assertThrows( MappingException.class, () -> {
				MetadataBuildingHelper.buildMetadata(
				ssr,
				new MappingSources()
						.addMappingResource( "org/hibernate/orm/test/xml/mappingexception/unmapped_association.orm.xml" )
		);

			} );
		}
		finally {
			ssr.close();
		}

	}
}
