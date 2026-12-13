package org.hibernate.orm.test.xml.inheritance;

import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;

import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

@ServiceRegistry
public class JoinedSubclassesWithSameFieldNamesButDifferentTypesTest {

	@Test
	@JiraKey(value = "HHH-15369")
	public void testNoExceptionIsThrown(ServiceRegistryScope scope) {
		try ( var sessionFactory = SessionFactoryUtil.buildSessionFactory(
				MetadataBuildingHelper.buildMetadata(
						scope.getRegistry(),
						new MappingSources().addMappingResource(
								"org/hibernate/orm/test/xml/inheritance/AnimalReport.orm.xml"
						)
				)
		) ) {
		}
	}
}
