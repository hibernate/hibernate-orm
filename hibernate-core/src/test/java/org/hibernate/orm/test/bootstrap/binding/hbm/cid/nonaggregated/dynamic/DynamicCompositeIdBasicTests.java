package org.hibernate.orm.test.bootstrap.binding.hbm.cid.nonaggregated.dynamic;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.mapping.Component;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.NonAggregatedIdentifierMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;

/**
 * @author Steve Ebersole
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@ServiceRegistry(
		settings = @Setting( name = AvailableSettings.HBM2DDL_AUTO, value = "create-drop" )
)
@DomainModel( xmlMappings = "org/hibernate/orm/test/bootstrap/binding/hbm/cid/nonaggregated/dynamic/DynamicCompositeIdBasic.orm.xml")
@SessionFactory
public class DynamicCompositeIdBasicTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void testBinding(
			SessionFactoryScope factoryScope,
			DomainModelScope modelScope
	) {
		final var identifier = (Component) modelScope.getDomainModel()
				.getEntityBinding( "DynamicCompositeIdBasic" ).getIdentifier();
		assertThat( identifier.getComponentClassName(), notNullValue() );
		assertThat( identifier.getComponentClass(), nullValue() );

		final EntityPersister entityDescriptor = factoryScope.getSessionFactory()
				.getRuntimeMetamodels()
				.getMappingMetamodel()
				.findEntityDescriptor( "DynamicCompositeIdBasic" );

		assertThat( entityDescriptor.getNumberOfAttributeMappings(), is( 1 ) );

		final EntityIdentifierMapping identifierMapping = entityDescriptor.getIdentifierMapping();
		assertThat( identifierMapping, instanceOf( NonAggregatedIdentifierMapping.class ) );
		final NonAggregatedIdentifierMapping cid = (NonAggregatedIdentifierMapping) identifierMapping;
		assertThat( cid.getEmbeddableTypeDescriptor().getNumberOfAttributeMappings(), is( 2 ) );

		final AttributeMapping key1 = cid.getEmbeddableTypeDescriptor().findAttributeMapping( "key1" );
		assertThat( key1, notNullValue() );

		final AttributeMapping key2 = cid.getEmbeddableTypeDescriptor().findAttributeMapping( "key2" );
		assertThat( key2, notNullValue() );

		final AttributeMapping attr1 = entityDescriptor.findAttributeMapping( "attr1" );
		assertThat( attr1, notNullValue() );	}

	@Test
	public void testFullQueryReference(SessionFactoryScope scope) {
		scope.inTransaction(session -> {
			session.createQuery( Map.class,"from DynamicCompositeIdBasic e where e.id.key1 = 1" ).list();
		} );
	}

	@Test
	public void testEmbeddedQueryReference(SessionFactoryScope scope) {
		scope.inTransaction(session -> {
			session.createQuery(Map.class, "from DynamicCompositeIdBasic e where e.key1 = 1" ).list();
		} );
	}
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	public void testCompositeIdRoundTrip(SessionFactoryScope scope) {
		try {
			scope.inTransaction( session -> {
				final var entity = new HashMap<String, Object>();
				entity.put( "key1", 1 );
				entity.put( "key2", 2 );
				entity.put( "attr1", "stored value" );
				session.persist( "DynamicCompositeIdBasic", entity );
			} );
			scope.inTransaction( session -> {
				final var identifier = new HashMap<String, Object>();
				identifier.put( "key1", 1 );
				identifier.put( "key2", 2 );
				final var entity = (Map<?, ?>) session.byId( "DynamicCompositeIdBasic" ).load( identifier );
				assertThat( entity.get( "key1" ), is( 1 ) );
				assertThat( entity.get( "key2" ), is( 2 ) );
				assertThat( entity.get( "attr1" ), is( "stored value" ) );
			} );
		}
		finally {
			scope.dropData();
		}
	}

}
