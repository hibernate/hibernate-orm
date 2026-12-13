package org.hibernate.orm.test.extendxml;

import org.hibernate.HibernateException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.boot.registry.internal.StandardServiceRegistryImpl;

import org.hibernate.testing.ServiceRegistryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.hibernate.testing.orm.junit.Jira;

import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * @author Gavin King
 */
public class ExtendsTest {
	private StandardServiceRegistryImpl serviceRegistry;

	@BeforeEach
	public void setUp() {
		serviceRegistry = ServiceRegistryBuilder.buildServiceRegistry();
	}

	@AfterEach
	public void tearDown() {
		ServiceRegistryBuilder.destroy( serviceRegistry );
	}

	private String getBaseForMappings() {
		return "org/hibernate/orm/test/";
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testAllInOne() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/allinone.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Customer" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Person" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Employee" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testOutOfOrder() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/Customer.orm.xml" )
				.addMappingResource( getBaseForMappings() + "extendxml/Person.orm.xml" )
				.addMappingResource( getBaseForMappings() + "extendxml/Employee.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Customer" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Person" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Employee" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testNwaitingForSuper() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/Customer.orm.xml" )
				.addMappingResource( getBaseForMappings() + "extendxml/Employee.orm.xml" )
				.addMappingResource( getBaseForMappings() + "extendxml/Person.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Customer" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Person" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Employee" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testMissingSuper() {
		try {
			Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/Customer.orm.xml" )
					.addMappingResource( getBaseForMappings() + "extendxml/Employee.orm.xml" )
		);
			fail( "Should not be able to build sessionFactory without a Person" );
		}
		catch ( HibernateException e ) {
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testAllSeparateInOne() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/allseparateinone.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Customer" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Person" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Employee" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testJoinedSubclassAndEntityNamesOnly() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/entitynames.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "EntityHasName" ) );
		assertNotNull( metadata.getEntityBinding( "EntityCompany" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testEntityNamesWithPackage() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/packageentitynames.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "EntityHasName" ) );
		assertNotNull( metadata.getEntityBinding( "EntityCompany" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20589")
	public void testUnionSubclass() {
		Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addMappingResource( getBaseForMappings() + "extendxml/unionsubclass.orm.xml" )
		);

		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Person" ) );
		assertNotNull( metadata.getEntityBinding( "org.hibernate.orm.test.extendxml.Customer" ) );
	}

}
