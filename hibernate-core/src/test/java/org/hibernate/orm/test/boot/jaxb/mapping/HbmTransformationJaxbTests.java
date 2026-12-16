package org.hibernate.orm.test.boot.jaxb.mapping;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.xml.stream.XMLEventFactory;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;

import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.jaxb.Origin;
import org.hibernate.boot.jaxb.SourceType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmHibernateMapping;
import org.hibernate.boot.jaxb.hbm.transform.HbmXmlTransformer;
import org.hibernate.boot.jaxb.hbm.transform.TransformationException;
import org.hibernate.boot.jaxb.hbm.transform.UnsupportedFeatureHandling;
import org.hibernate.boot.jaxb.internal.stax.HbmEventReader;
import org.hibernate.boot.jaxb.mapping.GenerationTiming;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAttributeOverrideImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbBasicImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCompositeUserTypeRegistrationImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmbeddableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmbeddedImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEntityImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbHqlImportImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEntityMappingsImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbIdImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbManyToManyImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbMappedSuperclassImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbManyToOneImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbOneToManyImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbOneToOneImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbTransientImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbVersionImpl;
import org.hibernate.boot.jaxb.spi.Binding;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSingularFetchModeImpl;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.xsd.MappingXsdSupport;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.ToOne;
import org.hibernate.orm.test.boot.jaxb.JaxbHelper;
import org.hibernate.orm.test.onetoone.formula.Person;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.type.ForeignKeyDirection;
import org.hibernate.type.SpecialOneToOneType;
import org.hibernate.type.descriptor.java.IntegerJavaType;
import org.junit.jupiter.api.Test;

import jakarta.persistence.FetchType;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ParameterMode;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;

import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.boot.jaxb.JaxbHelper.withStaxEventReader;

/**
 * @author Steve Ebersole
 */
@ServiceRegistry
public class HbmTransformationJaxbTests {
	@Test
	public void hbmTransformationNamespaceTest(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/basic/hbm.xml", scope, transformed -> {
			assertThatCode( () -> {
				final var context = JAXBContext.newInstance( JaxbEntityMappingsImpl.class );
				final var writer = new StringWriter();
				context.createMarshaller().marshal( transformed, writer );
				final String xml = writer.toString();
				assertThat( xml ).contains( "https://www.hibernate.org/xsd/orm/mapping", "version=\"8.0\"" )
						.doesNotContain( "http://www.hibernate.org/xsd/orm/mapping" );
				final var unmarshaller = context.createUnmarshaller();
				// Unmarshal through StAX: unmarshalling from a Reader makes JAXB look up a
				// SAXParserFactory, which resolves to Oracle's xmlparserv2 when it is on the classpath
				final JaxbEntityMappingsImpl roundTrip;
				final var xmlReader = XMLInputFactory.newInstance().createXMLStreamReader( new StringReader( xml ) );
				try {
					roundTrip = (JaxbEntityMappingsImpl) unmarshaller.unmarshal( xmlReader );
				}
				finally {
					xmlReader.close();
				}
				assertThat( roundTrip.getEntities() ).hasSize( 1 );
				assertThat( roundTrip.getEntities().get( 0 ).getClazz() )
						.isEqualTo( transformed.getEntities().get( 0 ).getClazz() );
			} ).doesNotThrowAnyException();
		} );
	}

	@Test
	@JiraKey( "HHH-21206" )
	public void testBasicAttributeIsValidWhenSerialized(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/basic-generated/hbm.xml", scope, transformed -> {
			final var writer = new StringWriter();
			assertThatCode( () -> JAXBContext.newInstance( JaxbEntityMappingsImpl.class ).createMarshaller()
					.marshal( transformed, writer ) ).doesNotThrowAnyException();
			// reading the serialized mapping back validates it against the schema
			final var metadata = new MetadataSources( scope.getRegistry() )
					.addInputStream( new ByteArrayInputStream( writer.toString().getBytes( StandardCharsets.UTF_8 ) ) )
					.buildMetadata();
			final var entity = metadata.getEntityBinding( GeneratedBasicEntity.class.getName() );
			assertThat( entity.getProperty( "name" ) ).isNotNull();
			assertThat( entity.getProperty( "lastUpdated" ).getValueGeneratorCreator() ).isNotNull();
		} );
	}

	@Test
	public void hbmTransformationTest(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/basic/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );
			assertThat( transformed.getPackage() ).isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping" );

			final JaxbEntityImpl ormEntity = transformed.getEntities().get( 0 );
			assertThat( ormEntity.getName() ).isNull();
			assertThat( ormEntity.getClazz() ).isEqualTo( "SimpleEntity" );

			assertThat( ormEntity.getAttributes().getIdAttributes() ).hasSize( 1 );
			assertThat( ormEntity.getAttributes().getBasicAttributes() ).hasSize( 1 );
			assertThat( ormEntity.getAttributes().getEmbeddedAttributes() ).isEmpty();
			assertThat( ormEntity.getAttributes().getOneToOneAttributes() ).isEmpty();
			assertThat( ormEntity.getAttributes().getManyToOneAttributes() ).isEmpty();
			assertThat( ormEntity.getAttributes().getAnyMappingAttributes() ).isEmpty();
			assertThat( ormEntity.getAttributes().getOneToManyAttributes() ).isEmpty();
			assertThat( ormEntity.getAttributes().getManyToManyAttributes() ).isEmpty();
			assertThat( ormEntity.getAttributes().getPluralAnyMappingAttributes() ).isEmpty();
		} );
	}

	@Test
	@JiraKey( "HHH-20935" )
	public void testElementCollectionMapKeyManyToManyNoDuplication(ServiceRegistryScope scope) {
		// An element-collection <map> with <map-key-many-to-many> used to be transferred twice
		// (transformElementCollection + transferElementInfo both invoked the common-info/table
		// transfer), duplicating the map-key join column — mirroring the HHH-11841 envers failure.
		transformAndVerify( "xml/jaxb/mapping/map-key-many-to-many-element/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl entity = transformed.getEntities().stream()
					.filter( e -> "MapKeyElementEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( entity.getAttributes().getElementCollectionAttributes() ).hasSize( 1 );

			final var textItem = entity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( textItem.getName() ).isEqualTo( "textItem" );
			assertThat( textItem.getMapKeyJoinColumns() )
					.as( "map-key join column must be transferred exactly once" )
					.hasSize( 1 );
			assertThat( textItem.getMapKeyJoinColumns().get( 0 ).getName() ).isEqualTo( "item_id" );
		} );
	}

	@Test
	@JiraKey( "HHH-20451" )
	public void mapKeyManyToManyTransformationTest(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/ternary/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl mapKeyManyToManyEntity = transformed.getEntities().stream()
					.filter( e -> "MapKeyManyToManyEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( mapKeyManyToManyEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );

			final JaxbManyToManyImpl managersAttr = mapKeyManyToManyEntity.getAttributes()
					.getManyToManyAttributes()
					.get( 0 );
			assertThat( managersAttr.getName() ).isEqualTo( "managers" );
			assertThat( managersAttr.getMapKeyJoinColumns() ).hasSize( 1 );
			assertThat( managersAttr.getMapKeyJoinColumns().get( 0 ).getName() ).isEqualTo( "siteId" );
		} );
	}

	@Test
	public void manyToOnePropertyRefTransformationTest(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/many-to-one-property-ref/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl sourceEntity = transformed.getEntities().stream()
					.filter( e -> "PropertyRefSourceEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( sourceEntity.getAttributes().getManyToOneAttributes() ).hasSize( 1 );

			final JaxbManyToOneImpl manyToOne = sourceEntity.getAttributes().getManyToOneAttributes().get( 0 );
			assertThat( manyToOne.getName() ).isEqualTo( "target" );
			assertThat( manyToOne.getTargetEntity() ).isEqualTo( "PropertyRefTargetEntity" );
			assertThat( manyToOne.getPropertyRef() ).isNotNull();
			assertThat( manyToOne.getPropertyRef().getName() ).isEqualTo( "name" );
			assertThat( manyToOne.getJoinColumnOrJoinFormula() ).isEmpty();
		} );
	}

	@Test
	public void testManyToManyOrphanRemovalHbmTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/manytomany/UserGroup.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl userEntity = transformed.getEntities().stream()
					.filter( e -> "User".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( userEntity.getAttributes().getManyToManyAttributes() ).isEmpty();
			assertThat( userEntity.getAttributes().getOneToManyAttributes() ).hasSize( 1 );
			final JaxbOneToManyImpl oneToMany = userEntity.getAttributes().getOneToManyAttributes().get( 0 );

					assertThat( oneToMany.getJoinTable() ).isNotNull();
					assertThat( oneToMany.getJoinTable().getName() ).isEqualTo( "UserGroup" );
					assertThat( oneToMany.getJoinTable().getJoinColumn() ).hasSize( 1 );
					assertThat( oneToMany.getJoinTable().getJoinColumn().get( 0 ).getName() ).isEqualTo( "name" );
					assertThat( oneToMany.getJoinTable().getInverseJoinColumn() ).hasSize( 1 );
					assertThat( oneToMany.getJoinTable().getInverseJoinColumn().get( 0 ).getName() ).isEqualTo( "groupName" );

			assertThat( oneToMany.getCascade() ).isNotNull();
			assertThat( oneToMany.getCascade().getCascadeAll() ).isNotNull();

			assertThat( oneToMany.isOrphanRemoval() ).isTrue();

			final var mapKeyJavaType = oneToMany.getMapKeyJavaType();
			assertThat( mapKeyJavaType ).isNotNull();
			assertThat( mapKeyJavaType ).isEqualTo( IntegerJavaType.class.getName() );
		} );
	}

	@Test
	@JiraKey( "HHH-20483" )
	public void testQuotedTableName(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/manytomany/UserGroup.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl userEntity = transformed.getEntities().stream()
					.filter( e -> "User".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( userEntity.getTable() ).isNotNull();
			assertThat( userEntity.getTable().getName() ).isEqualTo( "`User`" );

			final JaxbEntityImpl groupEntity = transformed.getEntities().stream()
					.filter( e -> "Group".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( groupEntity.getTable() ).isNotNull();
			assertThat( groupEntity.getTable().getName() ).isEqualTo( "`Group`" );
		} );
	}

	@Test
	@JiraKey( "HHH-20484" )
	public void testNativeIdGeneratorTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/basic/nativeId.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			assertThat( entity.getAttributes().getIdAttributes() ).hasSize( 1 );
			final JaxbIdImpl id = entity.getAttributes().getIdAttributes().get( 0 );

			assertThat( id.getName() ).isEqualTo( "id" );
			assertThat( id.getGeneratedValue() ).isNotNull();
			assertThat( id.getGenericGenerator() ).isNotNull();
			assertThat( id.getGenericGenerator().getClazz() ).isEqualTo( "native" );
			assertThat( id.getGenericGenerator().getName() ).isNotNull();
			assertThat( id.getGenericGenerator().getName() )
					.isEqualTo( id.getGeneratedValue().getGenerator() );
		} );
	}

	@Test
	@JiraKey( "HHH-20564" )
	public void testComponentGeneratedPropertyTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/component-generated/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			assertThat( embeddable.getAttributes().getBasicAttributes() ).hasSize( 1 );

			final JaxbBasicImpl basicAttr = embeddable.getAttributes().getBasicAttributes().get( 0 );
			assertThat( basicAttr.getName() ).isEqualTo( "generated" );
			assertThat( basicAttr.getGenerated() ).isEqualTo( GenerationTiming.ALWAYS );
		} );
	}

	@Test
	@JiraKey( "HHH-20723" )
	public void testJoinedSubclassForeignKeyNameWithNestedColumn(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/joined-subclass-fk/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "JoinedSubclassFkChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( childEntity.getPrimaryKeyJoinColumns() ).hasSize( 1 );

			final var joinColumn = childEntity.getPrimaryKeyJoinColumns().get( 0 );
			assertThat( joinColumn.getName() )
					.as( "Column name from nested <column> element should be preserved" )
					.isEqualTo( "CHILD_BASE_ID" );
			assertThat( joinColumn.getForeignKey() )
					.as( "Foreign key should be set" )
					.isNotNull();
			assertThat( joinColumn.getForeignKey().getName() )
					.as( "Foreign key name from <key foreign-key='...'> should be preserved" )
					.isEqualTo( "FK_CHILD_BASE" );
		} );
	}

	@Test
	public void testJoinedSubclassMultipleKeyColumns(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/joined-subclass-composite-key/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "JoinedSubclassCompositeChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( childEntity.getPrimaryKeyJoinColumns() )
					.as( "All <column> elements in the composite <key> should be transferred" )
					.hasSize( 2 );
			assertThat( childEntity.getPrimaryKeyJoinColumns().get( 0 ).getName() )
					.isEqualTo( "CHILD_TENANT_ID" );
			assertThat( childEntity.getPrimaryKeyJoinColumns().get( 1 ).getName() )
					.isEqualTo( "CHILD_BASE_ID" );
		} );
	}

	@Test
	@JiraKey( "HHH-20566" )
	public void testJoinedSubclassInheritanceStrategy(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/joined-subclass/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl baseEntity = transformed.getEntities().stream()
					.filter( e -> "JoinedSubclassBase".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( baseEntity.getInheritance() ).isNotNull();
			assertThat( baseEntity.getInheritance().getStrategy() ).isEqualTo( InheritanceType.JOINED );

			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "JoinedSubclassChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( childEntity.getPrimaryKeyJoinColumns() ).isNotEmpty();
			assertThat( childEntity.getPrimaryKeyJoinColumns().get( 0 ).getName() ).isEqualTo( "base_id" );
		} );
	}

	@Test
	@JiraKey( "HHH-20566" )
	public void testUnionSubclassInheritanceStrategy(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/union-subclass/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl baseEntity = transformed.getEntities().stream()
					.filter( e -> "UnionSubclassBase".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( baseEntity.getInheritance() ).isNotNull();
			assertThat( baseEntity.getInheritance().getStrategy() ).isEqualTo( InheritanceType.TABLE_PER_CLASS );

			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "UnionSubclassChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( childEntity.getTable() ).isNotNull();
			assertThat( childEntity.getTable().getName() ).isEqualTo( "us_child" );
		} );
	}

	@Test
	public void testUnmappedPropertiesAreTransient(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/unmapped-property/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl entity = transformed.getEntities().stream()
					.filter( e -> e.getClazz() != null && e.getClazz().endsWith( "UnmappedPropEntity" ) )
					.findFirst()
					.orElseThrow();

			final var attributes = entity.getAttributes();

			assertThat( attributes.getIdAttributes() )
					.extracting( JaxbIdImpl::getName )
					.contains( "id" );

			assertThat( attributes.getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.contains( "name", "anotherCompositeName" )
					.doesNotContain( "compositeName" );

			final var transients = attributes.getTransients();

			assertThat( transients )
					.extracting( JaxbTransientImpl::getName )
					.as( "Unmapped field 'unmappedRef' should be marked as transient" )
					.contains( "unmappedRef" )
					.as( "compositeName has no backing field and access is field — should not be transient" )
					.doesNotContain( "compositeName" )
					.as( "Mapped properties should not be marked as transient" )
					.doesNotContain( "id", "name", "anotherCompositeName" );
		} );
	}

	@Test
	public void testSubselectEntityTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/subselect-entity/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl viewEntity = transformed.getEntities().stream()
					.filter( e -> "SubselectView".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( viewEntity.getTableExpression() )
					.as( "Subselect entity should have a table-expression" )
					.isNotNull();
			assertThat( viewEntity.getTableExpression() ).contains( "select id, name, value from base_table" );
			assertThat( viewEntity.getTable() )
					.as( "Subselect entity should not have a regular table" )
					.isNull();
			assertThat( viewEntity.getSynchronizeTables() ).hasSize( 1 );
			assertThat( viewEntity.getSynchronizeTables().get( 0 ).getTable() ).isEqualTo( "base_table" );
			assertThat( viewEntity.isMutable() ).isFalse();

			for ( JaxbBasicImpl basic : viewEntity.getAttributes().getBasicAttributes() ) {
				if ( basic.getColumn() != null ) {
					assertThat( basic.getColumn().getTable() )
							.as( "Column for property '%s' should not have a table attribute on a subselect entity", basic.getName() )
							.isNull();
				}
			}
		} );
	}

	@Test
	@JiraKey( "HHH-20600" )
	public void testRecursiveComponentTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/recursive-component/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			assertThat( embeddable.getAttributes().getBasicAttributes() )
					.as( "Only the mapped 'name' property should be present" )
					.hasSize( 1 );
			assertThat( embeddable.getAttributes().getBasicAttributes().get( 0 ).getName() )
					.isEqualTo( "name" );
		} );
	}

	@Test
	@JiraKey( "HHH-20600" )
	public void testComponentPropertyAccessTransientDetection(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/component-access-transient/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );

			assertThat( embeddable.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactlyInAnyOrder( "street", "city" );

			assertThat( embeddable.getAttributes().getTransients() )
					.extracting( JaxbTransientImpl::getName )
					.as( "getFullAddress() is an unmapped getter — with property access it must be marked transient" )
					.contains( "fullAddress" )
					.as( "Mapped properties should not be marked transient" )
					.doesNotContain( "street", "city" );
		} );
	}

	@Test
	public void testCompositeElementParentTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/parent/composite-element-parent.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			assertThat( embeddable.getAttributes().getParent() )
					.as( "<parent> in <composite-element> should produce <parent> in the embeddable" )
					.isEqualTo( "parent" );
		} );
	}

	@Test
	public void testComponentParentTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/parent/component-parent.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			assertThat( embeddable.getAttributes().getParent() )
					.as( "<parent> in <component> should produce <parent> in the embeddable" )
					.isEqualTo( "owner" );
		} );
	}

	@Test
	@JiraKey( "HHH-20628" )
	public void testCompositeElementAccessTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-element/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			assertThat( embeddable.getAccess() )
					.as( "Composite-element embeddable should have access=PROPERTY (HBM default)" )
					.isEqualTo( jakarta.persistence.AccessType.PROPERTY );
		} );
	}

	@Test
	@JiraKey( "HHH-20599" )
	public void testCompositeElementColumnTableTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-element/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			for ( JaxbBasicImpl basic : embeddable.getAttributes().getBasicAttributes() ) {
				if ( basic.getColumn() != null ) {
					assertThat( basic.getColumn().getTable() )
							.as( "Column '%s' should not have a table attribute — it belongs to the collection table, not a secondary table",
									basic.getName() )
							.isNull();
				}
			}
		} );
	}

	@Test
	@JiraKey( "HHH-20598" )
	public void testSortNaturalTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/sort-natural/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl personEntity = transformed.getEntities().get( 0 );
			assertThat( personEntity.getAttributes().getElementCollectionAttributes() ).hasSize( 1 );

			final var nickNames = personEntity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( nickNames.getName() ).isEqualTo( "nickNames" );
			assertThat( nickNames.getSortNatural() )
					.as( "sort='natural' should become <sort-natural/>, not sort='natural'" )
					.isNotNull();
			assertThat( nickNames.getSort() )
					.as( "sort attribute should be null when sort-natural is used" )
					.isNull();
		} );
	}

	@Test
	@JiraKey( "HHH-20596" )
	public void testNonAggregatedCompositeIdKeyManyToOneTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/non-aggregate-key-many-to-one/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl detailEntity = transformed.getEntities().stream()
					.filter( e -> "Detail".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( detailEntity.getAttributes().getManyToOneAttributes() )
					.as( "key-many-to-one should be transformed to a many-to-one with id=true" )
					.hasSize( 1 );

			final JaxbManyToOneImpl manyToOne = detailEntity.getAttributes().getManyToOneAttributes().get( 0 );
			assertThat( manyToOne.getName() ).isEqualTo( "master" );
			assertThat( manyToOne.isId() )
					.as( "many-to-one should have id=true for non-aggregated composite-id key-many-to-one" )
					.isTrue();
		} );
	}

	@Test
	@JiraKey( "HHH-20593" )
	public void testCompositePkPropertyRefOneToOneTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-pk-property-ref/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl entityA = transformed.getEntities().stream()
					.filter( e -> "EntityA".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( entityA.getAttributes().getOneToOneAttributes() ).hasSize( 1 );

			final JaxbOneToOneImpl oneToOne = entityA.getAttributes().getOneToOneAttributes().get( 0 );
			assertThat( oneToOne.getName() ).isEqualTo( "entityB" );
			assertThat( oneToOne.getMappedBy() )
					.as( "mapped-by should resolve to 'entityA' via property-ref on composite-PK entity" )
					.isEqualTo( "entityA" );
		} );
	}

	@Test
	@JiraKey( "HHH-20591" )
	public void testCollectionOptimisticLockTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-optimistic-lock/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 3 );

			final JaxbEntityImpl ownerEntity = transformed.getEntities().stream()
					.filter( e -> "Owner".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( ownerEntity.getAttributes().getOneToManyAttributes() ).hasSize( 2 );

			final JaxbOneToManyImpl lockedItems = ownerEntity.getAttributes().getOneToManyAttributes().stream()
					.filter( a -> "lockedItems".equals( a.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( lockedItems.isOptimisticLock() )
					.as( "lockedItems should have optimistic-lock=true (default)" )
					.isTrue();

			final JaxbOneToManyImpl unlockedItems = ownerEntity.getAttributes().getOneToManyAttributes().stream()
					.filter( a -> "unlockedItems".equals( a.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( unlockedItems.isOptimisticLock() )
					.as( "unlockedItems should have optimistic-lock=false" )
					.isFalse();
		} );
	}

	@Test
	@JiraKey( "HHH-20591" )
	public void testCompositeIdKeyManyToOneMappedByTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-key-many-to-one/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl parentEntity = transformed.getEntities().stream()
					.filter( e -> "Parent".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( parentEntity.getAttributes().getOneToManyAttributes() ).hasSize( 1 );

			final JaxbOneToManyImpl children = parentEntity.getAttributes().getOneToManyAttributes().get( 0 );
			assertThat( children.getName() ).isEqualTo( "children" );
			assertThat( children.getMappedBy() )
					.as( "mapped-by should resolve to 'id.parent' for key-many-to-one inside composite-id" )
					.isEqualTo( "id.parent" );
		} );
	}

	@Test
	@JiraKey( "HHH-19424" )
	public void testCompositeUserTypeComponentTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-user-type/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			assertThat( transformed.getCompositeUserTypeRegistrations() )
					.as( "CompositeUserType component should generate a <composite-user-type> registration" )
					.hasSize( 1 );

			final JaxbCompositeUserTypeRegistrationImpl registration =
					transformed.getCompositeUserTypeRegistrations().get( 0 );
			assertThat( registration.getClazz() )
					.isEqualTo( "org.hibernate.orm.test.cut.MonetoryAmount" );
			assertThat( registration.getDescriptor() )
					.isEqualTo( "org.hibernate.orm.test.cut.MonetoryAmountUserType" );

			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			assertThat( embeddable.getClazz() )
					.isEqualTo( "org.hibernate.orm.test.cut.MonetoryAmount" );

			final JaxbBasicImpl amountAttr = embeddable.getAttributes().getBasicAttributes().stream()
					.filter( b -> "amount".equals( b.getName() ) )
					.findFirst()
					.orElseThrow();

			final JaxbEntityImpl mutualFundEntity = transformed.getEntities().stream()
					.filter( e -> "MutualFund".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( mutualFundEntity.getAttributes().getEmbeddedAttributes() ).hasSize( 1 );
			assertThat( mutualFundEntity.getAttributes().getEmbeddedAttributes().get( 0 ).getName() )
					.isEqualTo( "holdings" );
		} );
	}

	@Test
	@JiraKey( "HHH-20627" )
	public void testSharedEmbeddableAttributeOverrideTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-user-type/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl mutualFundEntity = transformed.getEntities().stream()
					.filter( e -> "MutualFund".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			final JaxbEmbeddedImpl holdings = mutualFundEntity.getAttributes().getEmbeddedAttributes().get( 0 );
			assertThat( holdings.getName() ).isEqualTo( "holdings" );

			assertThat( holdings.getAttributeOverrides() )
					.as( "MutualFund.holdings should have an attribute-override for 'amount'" )
					.hasSize( 1 );

			final JaxbAttributeOverrideImpl override = holdings.getAttributeOverrides().get( 0 );
			assertThat( override.getName() ).isEqualTo( "amount" );
			assertThat( override.getColumn() ).isNotNull();
			assertThat( override.getColumn().getName() ).isEqualTo( "amount_millions" );
			assertThat( override.getColumn().getRead() ).isEqualTo( "amount_millions * 1000000.0" );
			assertThat( override.getColumn().getWrite() ).isEqualTo( "? / 1000000.0" );

			final JaxbEntityImpl transactionEntity = transformed.getEntities().stream()
					.filter( e -> "Transaction".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			final JaxbEmbeddedImpl value = transactionEntity.getAttributes().getEmbeddedAttributes().get( 0 );
			assertThat( value.getAttributeOverrides() )
					.as( "Transaction.value should not have attribute overrides (it matches the embeddable)" )
					.isEmpty();
		} );
	}

	@Test
	public void testComponentUpdateFalseTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/component-update-false/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEmbeddables() ).hasSize( 1 );

			final JaxbEmbeddableImpl embeddable = transformed.getEmbeddables().get( 0 );
			final JaxbBasicImpl nameAttr = embeddable.getAttributes().getBasicAttributes().stream()
					.filter( b -> "name".equals( b.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( nameAttr.getColumn() )
					.as( "Property with update=\"false\" should generate a column element" )
					.isNotNull();
			assertThat( nameAttr.getColumn().isUpdatable() )
					.as( "Column should have updatable=false" )
					.isFalse();

			final JaxbBasicImpl descAttr = embeddable.getAttributes().getBasicAttributes().stream()
					.filter( b -> "description".equals( b.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( descAttr.getColumn() )
					.as( "Property with insert=\"false\" should generate a column element" )
					.isNotNull();
			assertThat( descAttr.getColumn().isInsertable() )
					.as( "Column should have insertable=false" )
					.isFalse();
		} );
	}

	@Test
	public void testUnionSubclassNoInheritedTransients(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/union-subclass-transient/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl employeeEntity = transformed.getEntities().stream()
					.filter( e -> "Employee".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			for ( JaxbTransientImpl transientAttr : employeeEntity.getAttributes().getTransients() ) {
				assertThat( transientAttr.getName() )
						.as( "Subclass should not have transient for inherited property '%s'", transientAttr.getName() )
						.isNotIn( "sex", "name", "id" );
			}

			final JaxbEntityImpl customerEntity = transformed.getEntities().stream()
					.filter( e -> "Customer".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			for ( JaxbTransientImpl transientAttr : customerEntity.getAttributes().getTransients() ) {
				assertThat( transientAttr.getName() )
						.as( "Subclass should not have transient for inherited property '%s'", transientAttr.getName() )
						.isNotIn( "sex", "name", "id" );
			}
		} );
	}

	@Test
	public void testPropertyIndexTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/property-index/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl personEntity = transformed.getEntities().stream()
					.filter( e -> "Person".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( personEntity.getTable() ).isNotNull();
			assertThat( personEntity.getTable().getIndexes() )
					.as( "Entity table should have indexes from property and many-to-one index attributes" )
					.hasSizeGreaterThanOrEqualTo( 2 );

			assertThat( personEntity.getTable().getIndexes() )
					.anySatisfy( index -> {
						assertThat( index.getName() ).isEqualTo( "person_name_index" );
						assertThat( index.getColumnList() ).isEqualTo( "name" );
					} );

			assertThat( personEntity.getTable().getIndexes() )
					.anySatisfy( index -> {
						assertThat( index.getName() ).isEqualTo( "person_persongroup_index" );
						assertThat( index.getColumnList() ).isEqualTo( "personGroup" );
					} );
		} );
	}

	@Test
	public void testImmutableTypeTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/immutable-type/hbm.xml", scope, (transformed) -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			final JaxbBasicImpl createdAttr = entity.getAttributes().getBasicAttributes().stream()
					.filter( b -> "created".equals( b.getName() ) )
					.findFirst()
					.orElseThrow();

			// imm_date type should generate <mutable>false</mutable>
			// to avoid false dirty-checks during merge
			assertThat( createdAttr.isMutable() )
					.as( "Property with imm_date type should have mutable=false" )
					.isFalse();
		} );
	}

	@Test
	public void testOneToOnePropertyRefTransformation(ServiceRegistryScope scope) {
		transformAndVerifyMultiple(
				new String[] { "xml/jaxb/mapping/one-to-one-property-ref/hbm.xml" },
				scope,
				(transformedRoots) -> {
					final JaxbEntityMappingsImpl transformed = transformedRoots.get( 0 );
					assertThat( transformed.getEntities() ).hasSize( 2 );

					final JaxbEntityImpl personEntity = transformed.getEntities().stream()
							.filter( e -> "Person".equals( e.getClazz() ) )
							.findFirst()
							.orElseThrow();

					// Person.address one-to-one with property-ref should become mapped-by
					assertThat( personEntity.getAttributes().getOneToOneAttributes() ).hasSize( 1 );
					final JaxbOneToOneImpl address = personEntity.getAttributes().getOneToOneAttributes().get( 0 );
					assertThat( address.getName() ).isEqualTo( "address" );
					assertThat( address.getMappedBy() )
							.as( "One-to-one with property-ref should generate mapped-by" )
							.isEqualTo( "resident" );
				}
		);
	}

	@Test
	public void testOneToOnePropertyRefInferredTargetTransformation(ServiceRegistryScope scope) {
		transformAndVerifyMultiple(
				new String[] { "xml/jaxb/mapping/one-to-one-property-ref-inferred/hbm.xml" },
				scope,
				(transformedRoots) -> {
					final JaxbEntityMappingsImpl transformed = transformedRoots.get( 0 );
					assertThat( transformed.getEntities() ).hasSize( 2 );

					final JaxbEntityImpl personEntity = transformed.getEntities().stream()
							.filter( e -> "Person".equals( e.getClazz() ) )
							.findFirst()
							.orElseThrow();

					assertThat( personEntity.getAttributes().getOneToOneAttributes() ).hasSize( 1 );
					final JaxbOneToOneImpl address = personEntity.getAttributes().getOneToOneAttributes().get( 0 );
					assertThat( address.getName() ).isEqualTo( "address" );

					assertThat( address.getMappedBy() )
							.as( "One-to-one with property-ref but no class attribute should still generate mapped-by" )
							.isEqualTo( "resident" );
					assertThat( address.getPropertyRef() )
							.as( "Property-ref is represented as mapped-by, so no <property-ref> should be emitted" )
							.isNull();
					assertThat( address.getTargetEntity() )
							.as( "Target entity should be inferred from the boot model" )
							.isEqualTo( "org.hibernate.orm.test.ops.Address" );
				}
		);
	}

	@Test
	public void testCollectionKeyPropertyRefTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-key-property-ref/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl personEntity = transformed.getEntities().stream()
					.filter( e -> "Person".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( personEntity.getAttributes().getElementCollectionAttributes() ).hasSize( 1 );
			final var systems = personEntity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( systems.getName() ).isEqualTo( "systems" );
			final var collectionTable = systems.getCollectionTable();
			assertThat( collectionTable ).isNotNull();
			assertThat( collectionTable.getJoinColumns() ).hasSize( 1 );
			final var keyJoinColumn = collectionTable.getJoinColumns().get( 0 );
			assertThat( keyJoinColumn.getName() ).isEqualTo( "USER_ID" );
			assertThat( keyJoinColumn.getReferencedColumnName() )
					.as( "Collection <key property-ref='userId'> should reference the alternate-key column" )
					.isEqualTo( "person_userid" );

			final JaxbEntityImpl groupEntity = transformed.getEntities().stream()
					.filter( e -> "Group".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( groupEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final var users = groupEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( users.getName() ).isEqualTo( "users" );
			final var joinTable = users.getJoinTable();
			assertThat( joinTable ).isNotNull();
			assertThat( joinTable.getInverseJoinColumn() ).hasSize( 1 );
			final var elementJoinColumn = joinTable.getInverseJoinColumn().get( 0 );
			assertThat( elementJoinColumn.getName() ).isEqualTo( "userId" );
			assertThat( elementJoinColumn.getReferencedColumnName() )
					.as( "<many-to-many property-ref='userId'> should reference the alternate-key column" )
					.isEqualTo( "person_userid" );
		} );
	}

	@Test
	@JiraKey( "HHH-20975" )
	public void testListIndexBaseTransformation(ServiceRegistryScope scope) {
		// <list-index base="1"/> has no equivalent attribute on <order-column/> in mapping.xml;
		// it must be transferred as the sibling <list-index-base/> element instead. The <key/>
		// also uses property-ref, targeting the owning entity's alternate key rather than its PK.
		transformAndVerify( "xml/jaxb/mapping/list-index-base/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl noteEntity = transformed.getEntities().get( 0 );
			assertThat( noteEntity.getAttributes().getElementCollectionAttributes() ).hasSize( 1 );

			final var items = noteEntity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( items.getName() ).isEqualTo( "items" );
			assertThat( items.getOrderColumn() ).isNotNull();
			assertThat( items.getOrderColumn().getName() ).isEqualTo( "position" );
			assertThat( items.getListIndexBase() )
					.as( "<list-index base='1'/> should be transferred as <list-index-base>1</list-index-base>" )
					.isEqualTo( 1 );

			final var collectionTable = items.getCollectionTable();
			assertThat( collectionTable ).isNotNull();
			assertThat( collectionTable.getJoinColumns() ).hasSize( 1 );
			final var keyJoinColumn = collectionTable.getJoinColumns().get( 0 );
			assertThat( keyJoinColumn.getName() ).isEqualTo( "note_id" );
			assertThat( keyJoinColumn.getReferencedColumnName() )
					.as( "Collection <key property-ref='altKey'> should reference the alternate-key column" )
					.isEqualTo( "alt_key" );
		} );
	}

	@Test
	public void testElementCollectionNotNullTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/element-not-null/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			assertThat( entity.getAttributes().getElementCollectionAttributes() ).hasSize( 1 );

			final var elementCollection = entity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( elementCollection.getName() ).isEqualTo( "persons" );
			assertThat( elementCollection.getColumn() )
					.as( "Element collection should have a column element" )
					.isNotNull();
			assertThat( elementCollection.getColumn().isNullable() )
					.as( "Element column with not-null='true' should have nullable=false" )
					.isFalse();
		} );
	}

	@Test
	public void testSharedEmbeddableFormulaPropertyTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/shared-embeddable-formula/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl formulaUserEntity = transformed.getEntities().stream()
					.filter( e -> "FormulaUser".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			final JaxbEmbeddedImpl userPerson = formulaUserEntity.getAttributes().getEmbeddedAttributes().get( 0 );
			assertThat( userPerson.getName() ).isEqualTo( "person" );

			final JaxbEntityImpl formulaEmployeeEntity = transformed.getEntities().stream()
					.filter( e -> "FormulaEmployee".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			final JaxbEmbeddedImpl empPerson = formulaEmployeeEntity.getAttributes().getEmbeddedAttributes().get( 0 );
			assertThat( empPerson.getName() ).isEqualTo( "person" );

			assertThat( empPerson.getAttributeOverrides() )
					.as( "FormulaEmployee.person should have attribute override for 'heightInches'" )
					.anySatisfy( override ->
							assertThat( override.getName() ).isEqualTo( "heightInches" )
					);
		} );
	}

	@Test
	@JiraKey( "HHH-20709" )
	public void testCollectionFetchJoinLazyTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-fetch-join-lazy/hbm.xml", scope, (transformed) -> {
			final JaxbEntityImpl userEntity = transformed.getEntities().stream()
					.filter( e -> "User".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( userEntity.getAttributes().getOneToManyAttributes() ).hasSize( 1 );

			final JaxbOneToManyImpl emailAddresses = userEntity.getAttributes().getOneToManyAttributes().get( 0 );
			assertThat( emailAddresses.getName() ).isEqualTo( "emailAddresses" );
			assertThat( emailAddresses.getFetchMode() )
					.as( "Lazy collection with fetch='join' should not have fetch-mode=JOIN" )
					.isNotEqualTo( org.hibernate.boot.jaxb.mapping.spi.JaxbPluralFetchModeImpl.JOIN );
			assertThat( emailAddresses.getFetch() )
					.as( "Collection with default lazy='true' should have fetch=LAZY" )
					.isEqualTo( jakarta.persistence.FetchType.LAZY );
		} );
	}

	@Test
	@JiraKey( "HHH-20712" )
	public void testOnDeleteCascadeTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/on-delete-toone/hbm.xml", scope, (transformed) -> {
			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "Child".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( childEntity.getAttributes().getManyToOneAttributes() ).hasSize( 1 );

			final JaxbManyToOneImpl parentManyToOne = childEntity.getAttributes().getManyToOneAttributes().get( 0 );
			assertThat( parentManyToOne.getName() ).isEqualTo( "parent" );
			assertThat( parentManyToOne.getOnDelete() )
					.as( "many-to-one with on-delete='cascade' should have on-delete=CASCADE" )
					.isEqualTo( org.hibernate.annotations.OnDeleteAction.CASCADE );
		} );
	}

	@Test
	@JiraKey( "HHH-20709" )
	public void testCollectionFetchJoinEagerTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-fetch-join-eager/hbm.xml", scope, (transformed) -> {
			final JaxbEntityImpl userEntity = transformed.getEntities().stream()
					.filter( e -> "User".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( userEntity.getAttributes().getOneToManyAttributes() ).hasSize( 1 );

			final JaxbOneToManyImpl emailAddresses = userEntity.getAttributes().getOneToManyAttributes().get( 0 );
			assertThat( emailAddresses.getName() ).isEqualTo( "emailAddresses" );
			assertThat( emailAddresses.getFetchMode() )
					.as( "Eager collection with fetch='join' should have fetch-mode=JOIN" )
					.isEqualTo( org.hibernate.boot.jaxb.mapping.spi.JaxbPluralFetchModeImpl.JOIN );
			assertThat( emailAddresses.getFetch() )
					.as( "Collection with lazy='false' should have fetch=EAGER" )
					.isEqualTo( jakarta.persistence.FetchType.EAGER );
		} );
	}

	@Test
	@JiraKey( "HHH-20711" )
	public void testIdClassTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/id-class/hbm.xml", scope, (transformed) -> {
			final JaxbEntityImpl customerEntity = transformed.getEntities().stream()
					.filter( e -> "Customer".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( customerEntity.getIdClass() )
					.as( "Entity with composite-id class should have id-class" )
					.isNotNull();
			assertThat( customerEntity.getIdClass().getClazz() )
					.as( "id-class should reference the fully qualified CustomerId class" )
					.isEqualTo( "org.hibernate.orm.test.idclass.CustomerId" );

			assertThat( customerEntity.getAttributes().getIdAttributes() )
					.as( "Entity should have 2 id attributes" )
					.hasSize( 2 );
		} );
	}

	@Test
	@JiraKey( "HHH-20791" )
	public void testEmbeddedIdGeneratorTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/embedded-id-generator/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			final var embeddedId = entity.getAttributes().getEmbeddedIdAttribute();
			assertThat( embeddedId )
					.as( "Aggregated composite-id should be transformed to an embedded-id" )
					.isNotNull();
			assertThat( embeddedId.getName() ).isEqualTo( "id" );

			assertThat( embeddedId.getGenericGenerator() )
					.as( "The <generator> on <composite-id> should be transferred to the embedded-id" )
					.isNotNull();
			assertThat( embeddedId.getGenericGenerator().getClazz() )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.compositeidgenerator.OrderIdGenerator" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21330")
	public void testCompositeKeyPropertyColumns(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-key-columns/hbm.xml", scope, transformed -> {
			var attributes = transformed.getEmbeddables().get( 0 ).getAttributes().getBasicAttributes();
			assertThat( attributes ).hasSize( 2 );
			var firstColumn = attributes.get( 0 ).getColumn();
			assertThat( firstColumn ).isNotNull();
			assertThat( firstColumn.getName() ).isEqualTo( "first_key" );
			assertThat( firstColumn.getPrecision() ).isEqualTo( 17 );
			assertThat( firstColumn.getScale() ).isEqualTo( 5 );
			var secondColumn = attributes.get( 1 ).getColumn();
			assertThat( secondColumn ).isNotNull();
			assertThat( secondColumn.getName() ).isEqualTo( "second_key" );
			assertThat( secondColumn.getPrecision() ).isEqualTo( 9 );
			assertThat( secondColumn.getScale() ).isEqualTo( 2 );

			var writer = new StringWriter();
			assertThatCode( () -> JAXBContext.newInstance( JaxbEntityMappingsImpl.class ).createMarshaller()
					.marshal( transformed, writer ) ).doesNotThrowAnyException();
			var metadata = new MetadataSources( scope.getRegistry() )
					.addInputStream( new ByteArrayInputStream( writer.toString().getBytes( StandardCharsets.UTF_8 ) ) )
					.buildMetadata();
			var table = metadata.getEntityBindings().iterator().next().getTable();
			var first = table.getColumn( new Column( "first_key" ) );
			assertThat( first ).isNotNull();
			assertThat( first.getPrecision() ).isEqualTo( 17 );
			assertThat( first.getScale() ).isEqualTo( 5 );
			var second = table.getColumn( new Column( "second_key" ) );
			assertThat( second ).isNotNull();
			assertThat( second.getPrecision() ).isEqualTo( 9 );
			assertThat( second.getScale() ).isEqualTo( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21330")
	public void testCompositeKeyManyToOneColumns(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-key-association-columns/hbm.xml", scope, transformed -> {
			var writer = new StringWriter();
			assertThatCode( () -> JAXBContext.newInstance( JaxbEntityMappingsImpl.class ).createMarshaller()
					.marshal( transformed, writer ) ).doesNotThrowAnyException();
			var metadata = new MetadataSources( scope.getRegistry() )
					.addInputStream( new ByteArrayInputStream( writer.toString().getBytes( StandardCharsets.UTF_8 ) ) )
					.buildMetadata();
			for ( var entityName : List.of( "NamedAssociationKeyEntity", "FlatAssociationKeyEntity" ) ) {
				var table = metadata.getEntityBinding( HbmTransformationJaxbTests.class.getName() + "$" + entityName ).getTable();
				assertThat( table.getColumns() ).extracting( Column::getName )
						.containsExactlyInAnyOrder( "parent_fk", "sequence_number" );
				assertThat( table.getPrimaryKey().getColumns() ).extracting( Column::getName )
						.containsExactlyInAnyOrder( "parent_fk", "sequence_number" );
				assertThat( table.getForeignKeys() ).singleElement().satisfies( foreignKey ->
						assertThat( foreignKey.getColumns() ).extracting( Column::getName ).containsExactly( "parent_fk" ) );
			}
		} );
	}

	public static class KeyParent {
		Long id;
	}

	public static class NamedAssociationKeyEntity {
		AssociationKey id;
	}

	public static class AssociationKey implements Serializable {
		KeyParent parent;
		int sequence;
	}

	public static class FlatAssociationKeyEntity implements Serializable {
		KeyParent parent;
		int sequence;
	}

	public static class SizedKeyEntity {
		SizedKey id;
	}

	public static class SizedKey implements Serializable {
		BigDecimal partOne;
		BigDecimal partTwo;
	}

	@Test
	@JiraKey( "HHH-20811" )
	public void testExplicitPolymorphismIsUnsupported(ServiceRegistryScope scope) {
		// The <class polymorphism="explicit"> attribute has no equivalent in mapping.xsd,
		// so the transformer must route it through handleUnsupported.
		assertThatThrownBy( () ->
				transformAndVerify( "xml/jaxb/mapping/polymorphism-explicit/hbm.xml", scope, transformed -> {} )
		)
				.isInstanceOf( UnsupportedOperationException.class )
				.hasMessageContaining( "polymorphism" );
	}

	@Test
	@JiraKey( "HHH-20907" )
	public void testUnsupportedCascadeLockThrowsException(ServiceRegistryScope scope) {
		// cascade="lock" is not supported and should throw an UnsupportedOperationException
		assertThatThrownBy( () ->
				transformAndVerify( "xml/jaxb/mapping/cascade-lock/hbm.xml", scope, transformed -> {} )
		)
				.isInstanceOf( TransformationException.class )
				.rootCause()
				.isInstanceOf( UnsupportedOperationException.class )
				.hasMessageContaining( "Unsupported cascade style: lock" );
	}

	@Test
	@JiraKey( "HHH-20908" )
	public void testClassProxyAttributeIsUnsupported(ServiceRegistryScope scope) {
		// The <class proxy="..."> attribute has no equivalent in mapping.xsd,
		// so the transformer must route it through handleUnsupported.
		assertThatThrownBy( () ->
				transformAndVerify( "xml/jaxb/mapping/proxy-attribute/hbm.xml", scope, transformed -> {} )
		)
				.isInstanceOf( UnsupportedOperationException.class )
				.hasMessageContaining( "proxy" );
	}

	@Test
	@JiraKey( "HHH-20908" )
	public void testSubClassProxyAttributeIsUnsupported(ServiceRegistryScope scope) {
		// The <subclass proxy="..."> attribute has no equivalent in mapping.xsd,
		// so the transformer must route it through handleUnsupported.
		assertThatThrownBy( () ->
				transformAndVerify( "xml/jaxb/mapping/proxy-attribute/hbm2.xml", scope, transformed -> {} )
		)
				.isInstanceOf( UnsupportedOperationException.class )
				.hasMessageContaining( "proxy" );
	}

	private void transformAndVerify(
			String resourceName,
			ServiceRegistryScope scope,
			Consumer<JaxbEntityMappingsImpl> assertions) {
		scope.withService( ClassLoaderService.class, (cls) -> {
			try (final InputStream inputStream = cls.locateResourceStream( resourceName )) {
				withStaxEventReader( inputStream, cls, (staxEventReader) -> {
					final XMLEventReader reader = new HbmEventReader( staxEventReader, XMLEventFactory.newInstance() );
					try {
						final JAXBContext jaxbCtx = JAXBContext.newInstance( JaxbHbmHibernateMapping.class );
						final JaxbHbmHibernateMapping hbmMapping = JaxbHelper.VALIDATING.jaxb(
								reader,
								MappingXsdSupport.hbmXml.getSchema(),
								jaxbCtx
						);
						assertThat( hbmMapping ).isNotNull();

						final MetadataImplementor metadata = (MetadataImplementor) new MetadataSources(
								scope.getRegistry()
						).addHbmXmlBinding( new Binding<>(
								hbmMapping,
								new Origin( SourceType.RESOURCE, resourceName )
						) ).buildMetadata();
						final List<Binding<JaxbEntityMappingsImpl>> transformedBindingList = HbmXmlTransformer.transform(
								singletonList( new Binding<>(
										hbmMapping,
										new Origin( SourceType.RESOURCE, resourceName )
								) ),
								metadata,
								UnsupportedFeatureHandling.ERROR
						);
						final JaxbEntityMappingsImpl transformed = transformedBindingList.get( 0 ).getRoot();
						assertThat( transformed ).isNotNull();

						assertions.accept( transformed );
					}
					catch (JAXBException e) {
						throw new RuntimeException( "Error during JAXB processing", e );
					}
				} );
			}
			catch (IOException e) {
				throw new RuntimeException( "Error accessing mapping file", e );
			}
		} );
	}

	@Test
	public void testCustomSqlCallableTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/custom-sql/hbm.xml", scope, (transformed) -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );

			assertThat( entity.getSqlInsert() )
					.as( "sql-insert should be present" )
					.isNotNull();
			assertThat( entity.getSqlInsert().isCallable() )
					.as( "sql-insert should have callable=true" )
					.isTrue();

			assertThat( entity.getSqlUpdate() )
					.as( "sql-update should be present" )
					.isNotNull();
			assertThat( entity.getSqlUpdate().isCallable() )
					.as( "sql-update should have callable=true" )
					.isTrue();

			assertThat( entity.getSqlDelete() )
					.as( "sql-delete should be present" )
					.isNotNull();
			assertThat( entity.getSqlDelete().isCallable() )
					.as( "sql-delete should have callable=true" )
					.isTrue();
		} );
	}

	@Test
	public void testPropertyUniqueTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/property-unique/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			final JaxbBasicImpl nameAttr = entity.getAttributes().getBasicAttributes().stream()
					.filter( b -> "name".equals( b.getName() ) )
					.findFirst()
					.orElseThrow();

			assertThat( nameAttr.getColumn() )
					.as( "Property with unique='true' should generate a column element" )
					.isNotNull();
			assertThat( nameAttr.getColumn().isUnique() )
					.as( "Column should have unique=true" )
					.isTrue();
		} );
	}

	private void transformAndVerifyMultiple(
			String[] resourceNames,
			ServiceRegistryScope scope,
			Consumer<List<JaxbEntityMappingsImpl>> assertions) {
		scope.withService( ClassLoaderService.class, (cls) -> {
			try {
				final JAXBContext jaxbCtx = JAXBContext.newInstance( JaxbHbmHibernateMapping.class );
				final List<Binding<JaxbHbmHibernateMapping>> hbmBindings = new ArrayList<>();

				for ( String resourceName : resourceNames ) {
					try (final InputStream inputStream = cls.locateResourceStream( resourceName )) {
						withStaxEventReader( inputStream, cls, (staxEventReader) -> {
							final XMLEventReader reader = new HbmEventReader( staxEventReader, XMLEventFactory.newInstance() );
							try {
								final JaxbHbmHibernateMapping hbmMapping = JaxbHelper.VALIDATING.jaxb(
										reader,
										MappingXsdSupport.hbmXml.getSchema(),
										jaxbCtx
								);
								hbmBindings.add( new Binding<>( hbmMapping, new Origin( SourceType.RESOURCE, resourceName ) ) );
							}
							catch (JAXBException e) {
								throw new RuntimeException( "Error during JAXB processing of " + resourceName, e );
							}
						} );
					}
				}

				final MetadataSources metadataSources = new MetadataSources( scope.getRegistry() );
				hbmBindings.forEach( metadataSources::addHbmXmlBinding );
				final MetadataImplementor metadata = (MetadataImplementor) metadataSources.buildMetadata();

				final List<Binding<JaxbEntityMappingsImpl>> transformedBindings = HbmXmlTransformer.transform(
						hbmBindings,
						metadata,
						UnsupportedFeatureHandling.ERROR
				);

				final List<JaxbEntityMappingsImpl> transformedRoots = transformedBindings.stream()
						.map( Binding::getRoot )
						.toList();
				assertions.accept( transformedRoots );
			}
			catch (JAXBException | IOException e) {
				throw new RuntimeException( "Error during transformation", e );
			}
		} );
	}

	@Test
	@JiraKey( "HHH-20638" )
	public void testFilterDefParameterTypeResolution(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/filter-def-types/hbm.xml", scope, transformed -> {
			assertThat( transformed.getFilterDefinitions() ).hasSize( 3 );

			final var stringFilter = transformed.getFilterDefinitions().stream()
					.filter( f -> "stringFilter".equals( f.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( stringFilter.getFilterParams() ).hasSize( 1 );
			assertThat( stringFilter.getFilterParams().get( 0 ).getType() )
					.as( "HBM type 'string' should resolve to java.lang.String" )
					.isEqualTo( "java.lang.String" );

			final var timestampFilter = transformed.getFilterDefinitions().stream()
					.filter( f -> "timestampFilter".equals( f.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( timestampFilter.getFilterParams() ).hasSize( 1 );
			assertThat( timestampFilter.getFilterParams().get( 0 ).getType() )
					.as( "HBM type 'timestamp' should resolve to java.util.Date" )
					.isEqualTo( "java.util.Date" );

			final var numericFilter = transformed.getFilterDefinitions().stream()
					.filter( f -> "numericFilter".equals( f.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( numericFilter.getFilterParams() ).hasSize( 3 );

			final var doubleParam = numericFilter.getFilterParams().stream()
					.filter( p -> "amount".equals( p.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( doubleParam.getType() )
					.as( "HBM type 'double' should resolve to double" )
					.isEqualTo( "double" );

			final var longParam = numericFilter.getFilterParams().stream()
					.filter( p -> "count".equals( p.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( longParam.getType() )
					.as( "HBM type 'long' should resolve to long" )
					.isEqualTo( "long" );

			final var intParam = numericFilter.getFilterParams().stream()
					.filter( p -> "code".equals( p.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( intParam.getType() )
					.as( "HBM type 'integer' should resolve to int" )
					.isEqualTo( "int" );
		} );
	}

	@Test
	@JiraKey( "HHH-20639" )
	public void testManyToManyElementFilterTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/many-to-many-element-filter/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl productEntity = transformed.getEntities().stream()
					.filter( e -> "Product".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( productEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );

			final JaxbManyToManyImpl categories = productEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( categories.getName() ).isEqualTo( "categories" );

			assertThat( categories.getFilters() )
					.as( "Filters from <many-to-many> element should be transferred" )
					.hasSizeGreaterThanOrEqualTo( 2 );

			assertThat( categories.getFilters() )
					.extracting( f -> f.getName() )
					.contains( "effectiveDate", "cat" );
		} );
	}

	@Test
	public void testConverterPropertyNoJavaTypeTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/converter/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			final JaxbBasicImpl balanceAttr = entity.getAttributes().getBasicAttributes().stream()
					.filter( b -> "balance".equals( b.getName() ) )
					.findFirst()
					.orElseThrow();

			assertThat( balanceAttr.getConvert() )
					.as( "converted:: property should generate a <convert> element" )
					.isNotNull();
			assertThat( balanceAttr.getConvert().getConverter() )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.MoneyConverter" );

			assertThat( balanceAttr.getJavaType() )
					.as( "converted:: property should not have a java-type — the converter provides type information" )
					.isNull();
			assertThat( balanceAttr.getJdbcType() )
					.as( "converted:: property should not have a jdbc-type" )
					.isNull();
			assertThat( balanceAttr.getJdbcTypeCode() )
					.as( "converted:: property should not have a jdbc-type-code" )
					.isNull();
		} );
	}

	@Test
	@JiraKey( "HHH-20640" )
	public void testInverseManyToManyMappedByTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/many-to-many-inverse/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl productEntity = transformed.getEntities().stream()
					.filter( e -> "Product".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( productEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final JaxbManyToManyImpl categories = productEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( categories.getName() ).isEqualTo( "categories" );
			assertThat( categories.getMappedBy() )
					.as( "Owning side should not have mapped-by" )
					.isNull();
			assertThat( categories.getJoinTable() )
					.as( "Owning side should have a join-table" )
					.isNotNull();
			assertThat( categories.getJoinTable().getName() ).isEqualTo( "PROD_CAT" );

			final JaxbEntityImpl categoryEntity = transformed.getEntities().stream()
					.filter( e -> "Category".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( categoryEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final JaxbManyToManyImpl products = categoryEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( products.getName() ).isEqualTo( "products" );
			assertThat( products.getMappedBy() )
					.as( "Inverse side should have mapped-by pointing to the owning side" )
					.isEqualTo( "categories" );
			assertThat( products.getJoinTable() )
					.as( "Inverse side should not have a join-table" )
					.isNull();
		} );
	}

	@Test
	@JiraKey( "HHH-20686" )
	public void testNaturalIdNullablePropertyTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/natural-id-nullable/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl userEntity = transformed.getEntities().get( 0 );
			assertThat( userEntity.getAttributes().getNaturalId() ).isNotNull();
			assertThat( userEntity.getAttributes().getNaturalId().isMutable() ).isTrue();

			final var naturalIdBasics = userEntity.getAttributes().getNaturalId().getBasicAttributes();
			assertThat( naturalIdBasics ).hasSize( 3 );

			for ( JaxbBasicImpl basic : naturalIdBasics ) {
				assertThat( basic.getColumn() )
						.as( "Natural-id property '%s' with not-null='false' should generate a column element",
								basic.getName() )
						.isNotNull();
				assertThat( basic.getColumn().isNullable() )
						.as( "Natural-id property '%s' should have nullable=true", basic.getName() )
						.isTrue();
			}
		} );
	}

	@Test
	@JiraKey( "HHH-20683" )
	public void testDynamicEntityIdNameTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/dynamic-entity/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl baseEntity = transformed.getEntities().stream()
					.filter( e -> "Base".equals( e.getName() ) )
					.findFirst()
					.orElseThrow();

			assertThat( baseEntity.getAttributes().getIdAttributes() ).hasSize( 1 );
			final JaxbIdImpl id = baseEntity.getAttributes().getIdAttributes().get( 0 );
			assertThat( id.getName() )
					.as( "Dynamic entity <id/> without name should get a default name from the boot model" )
					.isNotNull();
		} );
	}

	@Test
	@JiraKey( "HHH-20684" )
	public void testDiscriminatorSubclassTransientGeneration(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/subclass-transient/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 3 );

			final JaxbEntityImpl employeeEntity = transformed.getEntities().stream()
					.filter( e -> "Employee".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( employeeEntity.getAttributes().getTransients() )
					.extracting( JaxbTransientImpl::getName )
					.as( "Unmapped field 'manager' on discriminator subclass Employee should be marked transient" )
					.contains( "manager" );
		} );
	}

	@Test
	@JiraKey( "HHH-20680" )
	public void testDiscriminatorSubclassJoinTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/subclass-join/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl subclassEntity = transformed.getEntities().stream()
					.filter( e -> e.getClazz() != null && e.getClazz().endsWith( ".B" ) )
					.findFirst()
					.orElseThrow();

			assertThat( subclassEntity.getSecondaryTables() )
					.as( "<join> on discriminator subclass should produce a secondary table" )
					.hasSize( 1 );
			assertThat( subclassEntity.getSecondaryTables().get( 0 ).getName() )
					.isEqualTo( "B2" );

			assertThat( subclassEntity.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.as( "Properties from <join> should be transferred" )
					.contains( "BName" );
		} );
	}

	@Test
	@JiraKey( "HHH-20726" )
	public void testDiscriminatorColumnLengthForLongValues(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/discriminator-length/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl baseEntity = transformed.getEntities().stream()
					.filter( e -> "DiscriminatorLengthBase".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( baseEntity.getDiscriminatorColumn() ).isNotNull();
			assertThat( baseEntity.getDiscriminatorColumn().getLength() )
					.as( "Discriminator column length should accommodate the longest discriminator value" )
					.isGreaterThanOrEqualTo(
							"org.hibernate.orm.test.boot.jaxb.mapping.DiscriminatorLengthChild".length()
					);
		} );
	}

	@Test
	@JiraKey( "HHH-20724" )
	public void testSubclassJoinForeignKeyNameTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/subclass-join-fk/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "SubclassJoinFkChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( childEntity.getSecondaryTables() ).hasSize( 1 );

			final var secondaryTable = childEntity.getSecondaryTables().get( 0 );
			assertThat( secondaryTable.getName() ).isEqualTo( "SJ_FK_CHILD" );
			assertThat( secondaryTable.getPrimaryKeyJoinColumn() ).hasSize( 1 );

			final var joinColumn = secondaryTable.getPrimaryKeyJoinColumn().get( 0 );
			assertThat( joinColumn.getName() )
					.isEqualTo( "CHILD_BASE_ID" );
			assertThat( joinColumn.getForeignKey() )
					.as( "Foreign key should be set on the join column from <key foreign-key='...'>" )
					.isNotNull();
			assertThat( joinColumn.getForeignKey().getName() )
					.as( "Foreign key name should be preserved" )
					.isEqualTo( "FK_CHILD_SJ" );
		} );
	}

	@Test
	public void testSecondaryTableMultipleKeyColumns(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/subclass-join-composite-key/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "SubclassJoinCompositeChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( childEntity.getSecondaryTables() ).hasSize( 1 );

			final var secondaryTable = childEntity.getSecondaryTables().get( 0 );
			assertThat( secondaryTable.getName() ).isEqualTo( "SJ_CK_CHILD" );
			assertThat( secondaryTable.getPrimaryKeyJoinColumn() )
					.as( "All <column> elements in the composite <key> should be transferred" )
					.hasSize( 2 );
			assertThat( secondaryTable.getPrimaryKeyJoinColumn().get( 0 ).getName() )
					.isEqualTo( "CHILD_COL_1" );
			assertThat( secondaryTable.getPrimaryKeyJoinColumn().get( 1 ).getName() )
					.isEqualTo( "CHILD_COL_2" );
		} );
	}

	@Test
	@JiraKey( "HHH-20687" )
	public void testSharedPkOneToOneTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/one-to-one-shared-pk/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl parentEntity = transformed.getEntities().stream()
					.filter( e -> "C1".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( parentEntity.getAttributes().getOneToOneAttributes() ).hasSize( 1 );
			final JaxbOneToOneImpl oneToOne = parentEntity.getAttributes().getOneToOneAttributes().get( 0 );
			assertThat( oneToOne.getName() ).isEqualTo( "d" );
			assertThat( oneToOne.getPrimaryKeyJoinColumn() )
					.as( "Shared PK one-to-one should produce <primary-key-join-column/>" )
					.isNotEmpty();
		} );
	}

	@Test
	public void testOneToOneFormulaTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/one-to-one-formula/Person.hbm.xml", scope, transformed -> {
			final JaxbEntityImpl personEntity = transformed.getEntities().stream()
					.filter( e -> "Person".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();
			assertThat( personEntity.getAttributes().getOneToOneAttributes() ).hasSize( 2 );

			final JaxbOneToOneImpl address = oneToOneNamed( personEntity, "address" );
			assertThat( address.isOptional() )
					.as( "constrained=\"false\" in hbm.xml must translate to optional=true" )
					.isTrue();
			assertThat( address.getFetch() ).isEqualTo( FetchType.EAGER );
			assertThat( address.getFetchMode() ).isEqualTo( JaxbSingularFetchModeImpl.JOIN );
			assertThat( address.getJoinColumnOrJoinFormula() ).containsExactly( "name", "'HOME'" );
			assertThat( address.getCascade() ).isNotNull();
			assertThat( address.getCascade().getCascadeAll() ).isNotNull();

			final JaxbOneToOneImpl mailingAddress = oneToOneNamed( personEntity, "mailingAddress" );
			assertThat( mailingAddress.isOptional() ).isTrue();
			assertThat( mailingAddress.getFetch() ).isEqualTo( FetchType.EAGER );
			assertThat( mailingAddress.getFetchMode() ).isEqualTo( JaxbSingularFetchModeImpl.JOIN );
			assertThat( mailingAddress.getJoinColumnOrJoinFormula() ).containsExactly( "name", "'MAILING'" );
			assertThat( mailingAddress.getCascade() == null || mailingAddress.getCascade().getCascadeAll() == null )
					.as( "mailingAddress has no cascade in the original hbm.xml" )
					.isTrue();
		} );
	}

	@Test
	public void testOneToOneFormulaTransformationBootModelParity(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/one-to-one-formula/Person.hbm.xml", scope, transformed -> {
			final MetadataImplementor rebuilt = (MetadataImplementor) new MetadataSources( scope.getRegistry() )
					.addMappingXmlBinding( new Binding<>(
							transformed,
							new Origin( SourceType.RESOURCE, "transformed-Person.hbm.xml" )
					) )
					.buildMetadata();

			final PersistentClass personBinding = rebuilt.getEntityBinding( Person.class.getName() );
			assertSpecialOneToOne( personBinding.getProperty( "address" ), "name", "'HOME'" );
			assertSpecialOneToOne( personBinding.getProperty( "mailingAddress" ), "name", "'MAILING'" );

			// formula-based one-to-ones must not generate a physical foreign key or unique constraint
			assertThat( personBinding.getTable().getForeignKeys() ).isEmpty();
			assertThat( personBinding.getTable().getUniqueKeys() ).isEmpty();
		} );
	}

	private JaxbOneToOneImpl oneToOneNamed(JaxbEntityImpl entity, String name) {
		return entity.getAttributes().getOneToOneAttributes().stream()
				.filter( oneToOne -> name.equals( oneToOne.getName() ) )
				.findFirst()
				.orElseThrow();
	}

	private void assertSpecialOneToOne(Property property, String firstFormula, String secondFormula) {
		final ToOne valueMapping = (ToOne) property.getValue();
		assertThat( valueMapping ).isInstanceOf( OneToOne.class );
		final OneToOne oneToOne = (OneToOne) valueMapping;

		assertThat( oneToOne.getSelectables() ).hasSize( 2 );
		assertThat( ( (Formula) oneToOne.getSelectables().get( 0 ) ).getFormula() ).isEqualTo( firstFormula );
		assertThat( ( (Formula) oneToOne.getSelectables().get( 1 ) ).getFormula() ).isEqualTo( secondFormula );

		assertThat( oneToOne.getColumnInsertability() ).containsOnly( false );
		assertThat( oneToOne.getColumnUpdateability() ).containsOnly( false );

		assertThat( oneToOne.isReferenceToPrimaryKey() ).isTrue();
		assertThat( oneToOne.isConstrained() ).isFalse();
		assertThat( oneToOne.getForeignKeyType() ).isEqualTo( ForeignKeyDirection.TO_PARENT );
		assertThat( oneToOne.getType() ).isInstanceOf( SpecialOneToOneType.class );
	}

	@Test
	@JiraKey( "HHH-20690" )
	public void testPropertyCaseNotMarkedTransient(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/property-case-transient/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );

			assertThat( entity.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.contains( "C1Name" );

			assertThat( entity.getAttributes().getTransients() )
					.extracting( JaxbTransientImpl::getName )
					.as( "Mapped property 'C1Name' should not have its backing field 'c1Name' marked transient" )
					.doesNotContain( "c1Name" );
		} );
	}

	@Test
	@JiraKey( "HHH-20694" )
	public void testInverseOneToManyWithCompositeKeyPropertyMappedBy(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/inverse-composite-key/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl employeeEntity = transformed.getEntities().stream()
					.filter( e -> "Employee".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( employeeEntity.getAttributes().getOneToManyAttributes() ).hasSize( 1 );
			final JaxbOneToManyImpl employments = employeeEntity.getAttributes().getOneToManyAttributes().get( 0 );
			assertThat( employments.getName() ).isEqualTo( "employments" );
			assertThat( employments.getMappedBy() )
					.as( "Inverse one-to-many should resolve mapped-by to composite-id key-property 'personName'" )
					.isEqualTo( "personName" );
		} );
	}

	@Test
	@JiraKey( "HHH-20715" )
	public void testUnmappedSuperclassGeneratesMappedSuperclass(ServiceRegistryScope scope) {
		// ConcreteEntity and AnotherEntity both extend AbstractBase (a plain Java class, not an entity).
		// The hbm.xml maps properties (id, version, name, relatedBase) declared on AbstractBase.
		// The transformer should generate a single <mapped-superclass> for AbstractBase,
		// move the inherited attributes there, and mark unmapped superclass properties as transient.
		transformAndVerify( "xml/jaxb/mapping/unmapped-superclass/hbm.xml", scope, (transformed) -> {
			// A single mapped-superclass should be generated even though two entities share the same superclass
			assertThat( transformed.getMappedSuperclasses() )
					.as( "Exactly one <mapped-superclass> should be generated for the shared AbstractBase" )
					.hasSize( 1 );

			final JaxbMappedSuperclassImpl mappedSuperclass = transformed.getMappedSuperclasses().get( 0 );
			assertThat( mappedSuperclass.getClazz() )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.unmappedsuperclass.AbstractBase" );
			assertThat( mappedSuperclass.isMetadataComplete() ).isTrue();

			final var superAttrs = mappedSuperclass.getAttributes();

			// Id attribute should be on the mapped-superclass
			assertThat( superAttrs.getIdAttributes() )
					.extracting( JaxbIdImpl::getName )
					.containsExactly( "id" );

			// Version attribute should be on the mapped-superclass
			assertThat( superAttrs.getVersion() )
					.as( "version should be moved to the mapped-superclass" )
					.isNotNull();
			assertThat( superAttrs.getVersion().getName() )
					.isEqualTo( "version" );

			// Basic attribute 'name' should be on the mapped-superclass
			assertThat( superAttrs.getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactly( "name" );

			// Many-to-one attribute 'relatedBase' should be on the mapped-superclass
			assertThat( superAttrs.getManyToOneAttributes() )
					.extracting( JaxbManyToOneImpl::getName )
					.containsExactly( "relatedBase" );

			// Unmapped property should be declared as transient
			assertThat( superAttrs.getTransients() )
					.extracting( JaxbTransientImpl::getName )
					.contains( "unmappedProperty" );

			// --- ConcreteEntity assertions ---
			final JaxbEntityImpl concreteEntity = transformed.getEntities().stream()
					.filter( e -> "ConcreteEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			// Inherited attributes should NOT be on the entity
			assertThat( concreteEntity.getAttributes().getIdAttributes() )
					.as( "Entity should not have id — inherited from mapped-superclass" )
					.isEmpty();
			assertThat( concreteEntity.getAttributes().getVersion() )
					.as( "Entity should not have version — inherited from mapped-superclass" )
					.isNull();
			assertThat( concreteEntity.getAttributes().getManyToOneAttributes() )
					.as( "Entity should not have relatedBase — inherited from mapped-superclass" )
					.isEmpty();

			// Entity's own attribute should remain
			assertThat( concreteEntity.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactly( "description" );

			// --- AnotherEntity assertions ---
			final JaxbEntityImpl anotherEntity = transformed.getEntities().stream()
					.filter( e -> "AnotherEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			// Inherited attributes should NOT be on the entity
			assertThat( anotherEntity.getAttributes().getIdAttributes() ).isEmpty();
			assertThat( anotherEntity.getAttributes().getVersion() ).isNull();

			// Entity's own attribute should remain
			assertThat( anotherEntity.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactly( "code" );
		} );
	}

	@Test
	@JiraKey( "HHH-21016" )
	public void testTimestampSourceDbTransformation(ServiceRegistryScope scope) {
		// hbm <timestamp source="db"/> should be transformed into a <version> with
		// <temporal>TIMESTAMP</temporal> and an <update-timestamp source="DB"/>.
		transformAndVerify( "xml/jaxb/mapping/timestamp-source/hbm.xml", scope, (transformed) -> {
			final JaxbEntityImpl dbSourcedEntity = transformed.getEntities().stream()
					.filter( e -> "DbSourcedEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			final JaxbVersionImpl version = dbSourcedEntity.getAttributes().getVersion();
			assertThat( version ).isNotNull();
			assertThat( version.getName() ).isEqualTo( "lastModified" );
			assertThat( version.getColumn().getName() ).isEqualTo( "last_modified" );
			//noinspection deprecation
			assertThat( version.getTemporal() ).isEqualTo( jakarta.persistence.TemporalType.TIMESTAMP );
			assertThat( version.getUpdateTimestamp() ).isNotNull();
			assertThat( version.getUpdateTimestamp().getSource() )
					.isEqualTo( org.hibernate.annotations.SourceType.DB );
		} );
	}

	@Test
	@JiraKey( "HHH-21016" )
	public void testTimestampSourceVmTransformation(ServiceRegistryScope scope) {
		// hbm <timestamp source="vm"/> (the default) should not produce an <update-timestamp> element.
		transformAndVerify( "xml/jaxb/mapping/timestamp-source/hbm.xml", scope, (transformed) -> {
			final JaxbEntityImpl vmSourcedEntity = transformed.getEntities().stream()
					.filter( e -> "VmSourcedEntity".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			final JaxbVersionImpl version = vmSourcedEntity.getAttributes().getVersion();
			assertThat( version ).isNotNull();
			assertThat( version.getName() ).isEqualTo( "lastModified" );
			//noinspection deprecation
			assertThat( version.getTemporal() ).isEqualTo( jakarta.persistence.TemporalType.TIMESTAMP );
			assertThat( version.getUpdateTimestamp() ).isNull();
		} );
	}

	@Test
	@JiraKey( "HHH-20800" )
	public void testMultiLevelUnmappedSuperclassTransientsAreDeclaredOnly(ServiceRegistryScope scope) {
		// MultiLevelChild extends MultiLevelMiddle (declares id) extends MultiLevelBase (declares name).
		// With property access the transformer generates a mapped-superclass for both MultiLevelMiddle
		// and MultiLevelBase. Because getMethods() returns inherited getters, MultiLevelMiddle used to
		// get a spurious <transient name="name"/> for the getter inherited from MultiLevelBase — which
		// then fails member resolution at boot (name is not declared on MultiLevelMiddle).
		// A generated mapped-superclass must only declare transients for properties it actually declares.
		transformAndVerify( "xml/jaxb/mapping/multilevel-superclass/hbm.xml", scope, transformed -> {
			assertThat( transformed.getMappedSuperclasses() )
					.as( "One mapped-superclass per unmapped Java superclass" )
					.hasSize( 2 );

			final JaxbMappedSuperclassImpl middle = transformed.getMappedSuperclasses().stream()
					.filter( ms -> ms.getClazz().endsWith( "MultiLevelMiddle" ) )
					.findFirst()
					.orElseThrow();

			// id is declared on MultiLevelMiddle → it moves here
			assertThat( middle.getAttributes().getIdAttributes() )
					.extracting( JaxbIdImpl::getName )
					.containsExactly( "id" );

			// name is declared on MultiLevelBase, not MultiLevelMiddle → no transient here
			assertThat( middle.getAttributes().getTransients() )
					.extracting( JaxbTransientImpl::getName )
					.as( "'name' is inherited from MultiLevelBase and must not be transient on MultiLevelMiddle" )
					.doesNotContain( "name" );

			final JaxbMappedSuperclassImpl base = transformed.getMappedSuperclasses().stream()
					.filter( ms -> ms.getClazz().endsWith( "MultiLevelBase" ) )
					.findFirst()
					.orElseThrow();

			// name is declared on and mapped for MultiLevelBase → it moves here as a basic attribute
			assertThat( base.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactly( "name" );

			// --- MultiLevelChild: keeps only its own 'data' ---
			final JaxbEntityImpl child = transformed.getEntities().stream()
					.filter( e -> "MultiLevelChild".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( child.getAttributes().getIdAttributes() )
					.as( "id is inherited from the mapped-superclass" )
					.isEmpty();
			assertThat( child.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactly( "data" );
		} );
	}

	@Test
	@JiraKey( "HHH-20749" )
	public void testSiblingEntitiesWithDifferentMappings(ServiceRegistryScope scope) {
		// SiblingEntityA and SiblingEntityB both extend SiblingBase.
		// Both redeclare 'id' so each keeps its own id on the entity.
		// Only SiblingEntityA maps 'related' (and redeclares the field), so
		// 'related' stays on the entity and becomes transient on the superclass.
		// 'name' is shared by both — it moves to the mapped-superclass.
		transformAndVerify( "xml/jaxb/mapping/sibling-mapping/hbm.xml", scope, transformed -> {
			// One mapped-superclass for SiblingBase
			assertThat( transformed.getMappedSuperclasses() )
					.as( "One <mapped-superclass> should be generated for SiblingBase" )
					.hasSize( 1 );

			final JaxbMappedSuperclassImpl mappedSuperclass = transformed.getMappedSuperclasses().get( 0 );
			assertThat( mappedSuperclass.getClazz() )
					.endsWith( "SiblingBase" );

			final var superAttrs = mappedSuperclass.getAttributes();

			// 'name' should be on the mapped-superclass (shared by both siblings)
			assertThat( superAttrs.getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.containsExactly( "name" );

			// 'id' and 'related' should be transient on the superclass
			assertThat( superAttrs.getTransients() )
					.extracting( JaxbTransientImpl::getName )
					.contains( "id", "related" );

			// No id on the superclass (both entities redeclare the field)
			assertThat( superAttrs.getIdAttributes() )
					.as( "Superclass should not have an id — both entities redeclare the field" )
					.isEmpty();

			// --- SiblingEntityA: has its own id and many-to-one related ---
			final JaxbEntityImpl entityA = transformed.getEntities().stream()
					.filter( e -> "SiblingEntityA".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( entityA.getAttributes().getIdAttributes() )
					.extracting( JaxbIdImpl::getName )
					.containsExactly( "id" );

			assertThat( entityA.getAttributes().getManyToOneAttributes() )
					.extracting( JaxbManyToOneImpl::getName )
					.containsExactly( "related" );

			// --- SiblingEntityB: has its own id, no 'related' ---
			final JaxbEntityImpl entityB = transformed.getEntities().stream()
					.filter( e -> "SiblingEntityB".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( entityB.getAttributes().getIdAttributes() )
					.extracting( JaxbIdImpl::getName )
					.containsExactly( "id" );

			assertThat( entityB.getAttributes().getManyToOneAttributes() )
					.as( "SiblingEntityB should not have 'related' — it was not mapped in the hbm.xml" )
					.isEmpty();
		} );
	}

	@Test
	@JiraKey( "HHH-20749" )
	public void testSiblingEntitiesWithConflictingIdStrategies(ServiceRegistryScope scope) {
		// ConflictEntityA redeclares 'id' field → keeps its own id (sequence generator).
		// ConflictEntityB does NOT redeclare 'id' → its id (native generator) moves to
		// the ConflictBase mapped-superclass. ConflictEntityA then has its own id AND
		// inherits one from the superclass — which JPA does not allow.
		// The transformer should detect this and report it as unsupported.
		assertThatThrownBy( () ->
				transformAndVerify( "xml/jaxb/mapping/sibling-conflict/hbm.xml", scope, transformed -> {} )
		)
				.isInstanceOf( UnsupportedOperationException.class )
				.hasMessageContaining( "different id generation strategies" );
	}

	@Test
	@JiraKey( "HHH-20749" )
	public void testSiblingEntitiesWithSameIdGeneratorDifferentColumns(ServiceRegistryScope scope) {
		// OverrideEntityA and OverrideEntityB both extend OverrideBase and both use
		// the native id generator, but OverrideEntityA maps the id to column "entity_a_id".
		// OverrideEntityA redeclares the id field, so its id initially stays on the entity.
		// Since the generators match, the transformer should resolve the overlap by removing
		// the entity's id and generating an <attribute-override> for the different column.
		transformAndVerify( "xml/jaxb/mapping/sibling-override/hbm.xml", scope, transformed -> {
			assertThat( transformed.getMappedSuperclasses() ).hasSize( 1 );

			final JaxbMappedSuperclassImpl mappedSuperclass = transformed.getMappedSuperclasses().get( 0 );
			assertThat( mappedSuperclass.getClazz() ).endsWith( "OverrideBase" );

			// Id should be on the mapped-superclass (inherited by both entities)
			assertThat( mappedSuperclass.getAttributes().getIdAttributes() )
					.extracting( JaxbIdImpl::getName )
					.containsExactly( "id" );

			// --- OverrideEntityA: no id attributes, but has an attribute-override for the column ---
			final JaxbEntityImpl entityA = transformed.getEntities().stream()
					.filter( e -> "OverrideEntityA".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( entityA.getAttributes().getIdAttributes() )
					.as( "EntityA should not have its own id — resolved by attribute-override" )
					.isEmpty();

			assertThat( entityA.getAttributeOverrides() )
					.as( "EntityA should have an attribute-override for the id column" )
					.hasSize( 1 );
			assertThat( entityA.getAttributeOverrides().get( 0 ).getName() )
					.isEqualTo( "id" );
			assertThat( entityA.getAttributeOverrides().get( 0 ).getColumn().getName() )
					.isEqualTo( "entity_a_id" );

			// --- OverrideEntityB: no id attributes, no overrides (inherits as-is) ---
			final JaxbEntityImpl entityB = transformed.getEntities().stream()
					.filter( e -> "OverrideEntityB".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( entityB.getAttributes().getIdAttributes() )
					.as( "EntityB should not have its own id — inherits from superclass" )
					.isEmpty();

			assertThat( entityB.getAttributeOverrides() )
					.as( "EntityB should have no attribute-overrides" )
					.isEmpty();
		} );
	}

	@Test
	public void testSiblingEntitiesWithSameGeneratorClassDifferentParameters(ServiceRegistryScope scope) {
		assertThatThrownBy( () ->
				transformAndVerify( "xml/jaxb/mapping/sibling-generator-params/hbm.xml", scope, transformed -> {} )
		)
				.isInstanceOf( UnsupportedOperationException.class )
				.hasMessageContaining( "different id generation strategies" );
	}

	@Test
	public void testSiblingEntitiesWithSameColumnNameDifferentColumnMetadata(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/sibling-column-override/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl entityA = transformed.getEntities().stream()
					.filter( e -> "ColumnOverrideEntityA".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( entityA.getAttributes().getBasicAttributes() )
					.extracting( JaxbBasicImpl::getName )
					.doesNotContain( "name" );

			final JaxbAttributeOverrideImpl override = entityA.getAttributeOverrides().stream()
					.filter( candidate -> "name".equals( candidate.getName() ) )
					.findFirst()
					.orElseThrow();

			assertThat( override.getColumn() ).isNotNull();
			assertThat( override.getColumn().getName() ).isEqualTo( "shared_name" );
			assertThat( override.getColumn().getLength() ).isEqualTo( 77 );
		} );
	}

	@Test
	@JiraKey( "HHH-20762" )
	public void testIdBagOrderByTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/idbag-order-by/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl ownerEntity = transformed.getEntities().stream()
					.filter( e -> "IdBagOwner".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( ownerEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );

			final JaxbManyToManyImpl items = ownerEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( items.getName() ).isEqualTo( "items" );
			assertThat( items.getOrderBy() )
					.as( "idbag order-by should be transferred to the many-to-many" )
					.isEqualTo( "itemName asc" );
		} );
	}

	@Test
	@JiraKey( "HHH-20697" )
	public void testNonAggregatedCompositeIdColumnsNotUnique(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/inverse-composite-key/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl employmentEntity = transformed.getEntities().stream()
					.filter( e -> "Employment".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			for ( JaxbIdImpl id : employmentEntity.getAttributes().getIdAttributes() ) {
				if ( id.getColumn() != null ) {
					assertThat( id.getColumn().isUnique() )
							.as( "Composite-id key-property '%s' should not have unique=true — " +
									"uniqueness is guaranteed by the composite PK, not individual columns",
									id.getName() )
							.isNotEqualTo( true );
				}
			}
		} );
	}

	@Test
	@JiraKey( "HHH-20699" )
	public void testCompositeKeyManyToOneFetchLazy(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/composite-key-many-to-one-fetch/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl addressEntity = transformed.getEntities().stream()
					.filter( e -> "Address".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( addressEntity.getAttributes().getManyToOneAttributes() )
					.hasSize( 1 );

			final JaxbManyToOneImpl personManyToOne = addressEntity.getAttributes().getManyToOneAttributes().get( 0 );
			assertThat( personManyToOne.getName() ).isEqualTo( "person" );
			assertThat( personManyToOne.isId() ).isTrue();
			assertThat( personManyToOne.getFetch() )
					.as( "Composite-id key-many-to-one should have fetch=LAZY" )
					.isEqualTo( jakarta.persistence.FetchType.LAZY );
		} );
	}

	@Test
	@JiraKey( "HHH-20751" )
	public void testIdBagCollectionIdTransformation(ServiceRegistryScope scope) {
		// An <idbag> with a <collection-id> using a sequence generator should be
		// transformed into a <many-to-many> with a <collection-id> element containing
		// the column, generator reference, and target type.
		transformAndVerify( "xml/jaxb/mapping/idbag-collection-id/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );

			// The many-to-many should have a collection-id
			assertThat( entity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final var manyToMany = entity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( manyToMany.getName() ).isEqualTo( "children" );

			final var collectionId = manyToMany.getCollectionId();
			assertThat( collectionId )
					.as( "collection-id should be present on the idbag many-to-many" )
					.isNotNull();

			// Column
			assertThat( collectionId.getColumn() ).isNotNull();
			assertThat( collectionId.getColumn().getName() ).isEqualTo( "bag_id" );

			// Generator reference
			assertThat( collectionId.getGenerator() ).isNotNull();
			assertThat( collectionId.getGenerator().getGenerator() )
					.as( "Generator should reference a named generic-generator" )
					.isEqualTo( "children-collection-id-generator" );

			// Target type
			assertThat( collectionId.getTarget() ).isEqualTo( "Long" );

			// The named generic-generator should be registered at entity-mappings level
			assertThat( transformed.getGenericGenerators() )
					.as( "A generic-generator for the collection-id should be at entity-mappings level" )
					.anyMatch( g -> "children-collection-id-generator".equals( g.getName() )
									&& "sequence".equals( g.getClazz() ) );
		} );
	}

	@Test
	@JiraKey( "HHH-20717" )
	public void testImportWithoutRenameDefaultsToUnqualifiedClassName(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/import-no-rename/hbm.xml", scope, transformed -> {
			assertThat( transformed.getHqlImports() ).hasSize( 1 );
			final JaxbHqlImportImpl hqlImport = (JaxbHqlImportImpl) transformed.getHqlImports().get( 0 );
			assertThat( hqlImport.getClazz() ).isEqualTo( "Animal" );
			assertThat( hqlImport.getRename() )
					.as( "When hbm.xml import has no rename, transformer should default to unqualified class name" )
					.isEqualTo( "Animal" );
		} );
	}

	@Test
	@JiraKey( "HHH-20777" )
	public void testReturnScalarTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/return-scalar/hbm.xml", scope, transformed -> {
			// Scalar query should produce an implicit result set mapping
			assertThat( transformed.getSqlResultSetMappings() ).hasSize( 2 );
			assertThat( transformed.getNamedNativeQueries() ).hasSize( 2 );

			// --- findScalars: return-scalar with typed and untyped columns ---
			final var scalarMapping = transformed.getSqlResultSetMappings().stream()
					.filter( m -> m.getName().startsWith( "findScalars" ) )
					.findFirst()
					.orElseThrow();
			assertThat( scalarMapping.getColumnResult() ).hasSize( 3 );

			final var colName = scalarMapping.getColumnResult().stream()
					.filter( c -> "col_name".equals( c.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( colName.getClazz() )
					.as( "HBM type 'string' should resolve to java.lang.String" )
					.isEqualTo( "java.lang.String" );

			final var colValue = scalarMapping.getColumnResult().stream()
					.filter( c -> "col_value".equals( c.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( colValue.getClazz() )
					.as( "HBM type 'long' should resolve to long" )
					.isEqualTo( "long" );

			final var colUntyped = scalarMapping.getColumnResult().stream()
					.filter( c -> "col_untyped".equals( c.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( colUntyped.getClazz() )
					.as( "Untyped return-scalar should have null class" )
					.isNull();

			// The query should reference the implicit result set mapping
			final var scalarQuery = transformed.getNamedNativeQueries().stream()
					.filter( q -> "findScalars".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( scalarQuery.getResultSetMapping() )
					.as( "Named native query with return-scalar should reference the implicit result set mapping" )
					.isEqualTo( scalarMapping.getName() );
			assertThat( scalarQuery.getQuery() )
					.as( "Query text should be set (whitespace-only text nodes should be skipped)" )
					.isNotNull();

			// --- findEntityByName: return with entity-name instead of class ---
			final var entityMapping = transformed.getSqlResultSetMappings().stream()
					.filter( m -> m.getName().startsWith( "findEntityByName" ) )
					.findFirst()
					.orElseThrow();
			assertThat( entityMapping.getEntityResult() ).hasSize( 1 );
			assertThat( entityMapping.getEntityResult().get( 0 ).getEntityClass() )
					.as( "Entity return using entity-name should resolve the entity class" )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.SimpleEntity" );

			final var entityQuery = transformed.getNamedNativeQueries().stream()
					.filter( q -> "findEntityByName".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( entityQuery.getResultSetMapping() )
					.as( "Named native query with entity return should reference the implicit result set mapping" )
					.isEqualTo( entityMapping.getName() );
		} );
	}

	@Test
	@JiraKey( "HHH-20817" )
	public void testCallableStoredProcedureTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/stored-procedure/hbm.xml", scope, transformed -> {
			// Callable <sql-query> elements must become <named-stored-procedure-query>, not <named-native-query>
			assertThat( transformed.getNamedNativeQueries() )
					.as( "callable <sql-query> must not be emitted as a named native query" )
					.isEmpty();
			assertThat( transformed.getNamedProcedureQueries() ).hasSize( 5 );

			// --- simpleScalar: single named parameter with scalar returns ---
			final var simpleScalar = transformed.getNamedProcedureQueries().stream()
					.filter( q -> "simpleScalar".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( simpleScalar.getProcedureName() )
					.as( "procedure name should be parsed from the JDBC call syntax" )
					.isEqualTo( "simpleScalar" );
			assertThat( simpleScalar.getProcedureParameters() ).hasSize( 1 );
			final var namedParam = simpleScalar.getProcedureParameters().get( 0 );
			assertThat( namedParam.getName() ).isEqualTo( "p_number" );
			assertThat( namedParam.getMode() ).isEqualTo( ParameterMode.IN );
			assertThat( namedParam.getClazz() )
					.as( "the declared <query-param type> should be resolved to the parameter Java class" )
					.isEqualTo( long.class.getName() );
			assertThat( simpleScalar.getResultSetMappings() )
					.as( "scalar returns should be transformed into an implicit result set mapping reference" )
					.hasSize( 1 );
			assertThat( transformed.getSqlResultSetMappings() )
					.anyMatch( m -> m.getName().equals( simpleScalar.getResultSetMappings().get( 0 ) )
							&& m.getColumnResult().size() == 2 );

			// --- paramhandling: two positional parameters ---
			final var paramhandling = transformed.getNamedProcedureQueries().stream()
					.filter( q -> "paramhandling".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( paramhandling.getProcedureName() ).isEqualTo( "paramHandling" );
			assertThat( paramhandling.getProcedureParameters() ).hasSize( 2 );
			assertThat( paramhandling.getProcedureParameters() )
					.as( "positional parameters should be unnamed" )
					.allMatch( p -> p.getName() == null && p.getMode() == ParameterMode.IN );

			// --- paramhandling_mixed: a positional followed by a named parameter, in order ---
			final var mixed = transformed.getNamedProcedureQueries().stream()
					.filter( q -> "paramhandling_mixed".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( mixed.getProcedureParameters() ).hasSize( 2 );
			assertThat( mixed.getProcedureParameters().get( 0 ).getName() )
					.as( "first parameter is positional" )
					.isNull();
			assertThat( mixed.getProcedureParameters().get( 0 ).getClazz() )
					.as( "a positional parameter has no <query-param> to correlate with and defaults to void" )
					.isEqualTo( void.class.getName() );
			assertThat( mixed.getProcedureParameters().get( 1 ).getName() )
					.as( "second parameter is named" )
					.isEqualTo( "second" );
			assertThat( mixed.getProcedureParameters().get( 1 ).getClazz() )
					.as( "the named parameter should pick up the declared <query-param type>" )
					.isEqualTo( String.class.getName() );

			// --- querySettings: only ProcedureCall-relevant settings survive as hints ---
			final var querySettings = transformed.getNamedProcedureQueries().stream()
					.filter( q -> "querySettings".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( querySettings.getHints() )
					.as( "comment/flush-mode/timeout are honoured by ProcedureCall and should become hints" )
					.anyMatch( h -> "org.hibernate.comment".equals( h.getName() )
							&& "a stored procedure call".equals( h.getValue() ) )
					.anyMatch( h -> "org.hibernate.flushMode".equals( h.getName() )
							&& "ALWAYS".equals( h.getValue() ) )
					.anyMatch( h -> "jakarta.persistence.query.timeout".equals( h.getName() )
							&& "30000".equals( h.getValue() ) );
			assertThat( querySettings.getHints() )
					.as( "cache/read-only/fetch-size settings are rejected by ProcedureCall and must be dropped" )
					.noneMatch( h -> h.getName().startsWith( "org.hibernate.cache" )
							|| "org.hibernate.readOnly".equals( h.getName() )
							|| "org.hibernate.fetchSize".equals( h.getName() ) );

			// --- selectAll: entity return, no parameters ---
			final var selectAll = transformed.getNamedProcedureQueries().stream()
					.filter( q -> "selectAll".equals( q.getName() ) )
					.findFirst()
					.orElseThrow();
			assertThat( selectAll.getProcedureName() ).isEqualTo( "selectAll" );
			assertThat( selectAll.getProcedureParameters() ).isEmpty();
			assertThat( selectAll.getResultSetMappings() ).hasSize( 1 );
			assertThat( transformed.getSqlResultSetMappings() )
					.anyMatch( m -> m.getName().equals( selectAll.getResultSetMappings().get( 0 ) )
							&& m.getEntityResult().size() == 1 );
		} );
	}

	@Test
	@JiraKey( "HHH-20814" )
	public void testCollectionLoaderTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-loader/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl ownerEntity = transformed.getEntities().stream()
					.filter( e -> "Owner".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( ownerEntity.getAttributes().getOneToManyAttributes() ).hasSize( 1 );

			final JaxbOneToManyImpl employments = ownerEntity.getAttributes().getOneToManyAttributes().get( 0 );
			assertThat( employments.getName() ).isEqualTo( "employments" );

			assertThat( employments.getSqlSelect() )
					.as( "collection <loader query-ref> to a <load-collection> query should become <sql-select>" )
					.isNotNull();
			assertThat( employments.getSqlSelect().getSql() )
					.as( "sql-select should carry the referenced native query SQL" )
					.contains( "FROM Employment" );

			assertThat( transformed.getNamedNativeQueries() )
					.as( "a <load-collection> query is consumed as a collection loader and must not be emitted as a named native query" )
					.noneMatch( q -> "ownerEmployments".equals( q.getName() ) );

			// Verify that a result-set-mapping is created with an entity-result for Employment
			assertThat( transformed.getSqlResultSetMappings() )
					.as( "A result-set-mapping should be created for the collection loader" )
					.isNotEmpty();
			assertThat( transformed.getSqlResultSetMappings() )
					.anySatisfy( mapping -> {
						assertThat( mapping.getEntityResult() )
								.as( "Result set mapping should contain an entity-result" )
								.hasSize( 1 );
						assertThat( mapping.getEntityResult().get( 0 ).getEntityClass() )
								.as( "Entity result should reference Employment entity" )
								.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.collectionloader.Employment" );
						assertThat( mapping.getEntityResult().get( 0 ).getLockMode() )
								.as( "Lock mode 'upgrade' should be converted to PESSIMISTIC_WRITE" )
								.isEqualTo( LockModeType.PESSIMISTIC_WRITE );
					} );
		} );
	}

	@Test
	@JiraKey( "HHH-20823" )
	public void testEntityLoaderTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/entity-loader/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl productEntity = transformed.getEntities().stream()
					.filter( e -> "Product".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( productEntity.getSqlSelect() )
					.as( "entity <loader query-ref> to a native query should become <sql-select>" )
					.isNotNull();
			assertThat( productEntity.getSqlSelect().getSql() )
					.as( "sql-select should carry the referenced native query SQL" )
					.contains( "FROM products" );

			// Verify that a result-set-mapping is created with the correct lock mode
			assertThat( transformed.getSqlResultSetMappings() )
					.as( "A result-set-mapping should be created for the entity loader" )
					.isNotEmpty();
			assertThat( transformed.getSqlResultSetMappings() )
					.anySatisfy( mapping -> {
						assertThat( mapping.getEntityResult() )
								.as( "Result set mapping should contain an entity-result" )
								.hasSize( 1 );
						assertThat( mapping.getEntityResult().get( 0 ).getEntityClass() )
								.as( "Entity result should reference Product entity" )
								.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.entityloader.Product" );
						assertThat( mapping.getEntityResult().get( 0 ).getLockMode() )
								.as( "Lock mode 'upgrade' should be converted to PESSIMISTIC_WRITE" )
								.isEqualTo( LockModeType.PESSIMISTIC_WRITE );
					} );
		} );
	}

	@Test
	@JiraKey( "HHH-20703" )
	public void testCollectionTypeTypedefResolution(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-type-typedef/hbm.xml", scope, transformed -> {
			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );

			assertThat( entity.getAttributes().getElementCollectionAttributes() ).hasSize( 1 );
			final var elementCollection = entity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( elementCollection.getName() ).isEqualTo( "values" );
			assertThat( elementCollection.getCollectionType() )
					.as( "collection-type referencing a typedef should be resolved" )
					.isNotNull();
			assertThat( elementCollection.getCollectionType().getType() )
					.as( "collection-type should use the typedef class, not the typedef name" )
					.isEqualTo( "org.hibernate.orm.test.mapping.collections.custom.parameterized.DefaultableListType" );
			assertThat( elementCollection.getCollectionType().getParameters() )
					.as( "collection-type should include typedef parameters" )
					.hasSize( 1 );
		} );
	}

	@Test
	@JiraKey( "HHH-20854" )
	public void testCollectionKeyNotNullPreserved(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-key-not-null/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			assertThat( entity.getClazz() ).isEqualTo( "SimpleEntity" );

			// Find the element-collection (list with element type)
			assertThat( entity.getAttributes().getElementCollectionAttributes() )
					.as( "Should have one element-collection" )
					.hasSize( 1 );

			final var elementCollection = entity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( elementCollection.getName() ).isEqualTo( "items" );

			// Verify that the join column has nullable="false" from HBM's not-null="true"
			assertThat( elementCollection.getCollectionTable() )
					.as( "Element collection should have collection table" )
					.isNotNull();

			assertThat( elementCollection.getCollectionTable().getJoinColumns() )
					.as( "Collection table should have join columns" )
					.isNotEmpty();

			final var joinColumn = elementCollection.getCollectionTable().getJoinColumns().get( 0 );
			assertThat( joinColumn.getName() )
					.as( "Join column should be named parent_id" )
					.isEqualTo( "parent_id" );

			assertThat( joinColumn.isNullable() )
					.as( "Join column should be non-nullable (HBM had not-null='true')" )
					.isFalse();
		} );
	}

	@Test
	@JiraKey( "HHH-20834" )
	public void testJoinedSubclassOnDeleteTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/on-delete-joined-subclass/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl childEntity = transformed.getEntities().stream()
					.filter( e -> "Child".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( childEntity.getPrimaryKeyJoinColumns() )
					.as( "Child entity should have primary-key-join-column" )
					.hasSize( 1 );

			assertThat( childEntity.getPrimaryKeyJoinColumns().get( 0 ).getName() )
					.isEqualTo( "parent_id" );

			assertThat( childEntity.getOnDelete() )
					.as( "joined-subclass with key on-delete='cascade' should have on-delete at entity level" )
					.isEqualTo( OnDeleteAction.CASCADE );
		} );
	}

	@Test
	@JiraKey( "HHH-20845" )
	public void testNamedQueryWithFullyQualifiedEntityName(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/named-query-in-class/simple-name.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			assertThat( entity.getClazz() ).isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.SimpleEntity" );

			assertThat( entity.getNamedQueries() )
					.as( "Named query defined in <class> should be transformed" )
					.hasSize( 1 );

			final var namedQuery = entity.getNamedQueries().get( 0 );
			assertThat( namedQuery.getName() )
					.as( "Named query should be prefixed with fully qualified entity name" )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.SimpleEntity.findAll" );
			assertThat( namedQuery.getQuery() ).isEqualTo( "from SimpleEntity" );
		} );
	}

	@Test
	@JiraKey( "HHH-20845" )
	public void testNamedQueryAtRootLevelWithoutPrefix(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/named-query-in-class/package-name.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			assertThat( entity.getClazz() ).isEqualTo( "PackageEntity" );

			assertThat( entity.getNamedQueries() )
					.as( "Entity should not have named queries when query is defined at root level" )
					.isEmpty();

			assertThat( transformed.getNamedQueries() )
					.as( "Named query defined at root level should be in the root element" )
					.hasSize( 1 );

			final var namedQuery = transformed.getNamedQueries().get( 0 );
			assertThat( namedQuery.getName() )
					.as( "Named query at root level should NOT be prefixed with entity name" )
					.isEqualTo( "findAllPackageEntities" );
			assertThat( namedQuery.getQuery() ).isEqualTo( "from PackageEntity" );
		} );
	}

	@Test
	@JiraKey( "HHH-20845" )
	public void testNamedQueriesInsideClassWithHqlAndSql(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/named-query-in-class/with-sql-query.hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl entity = transformed.getEntities().get( 0 );
			assertThat( entity.getClazz() ).isEqualTo( "EntityWithQueries" );

			// Check HQL query
			assertThat( entity.getNamedQueries() )
					.as( "HQL query defined in <class> should be transformed" )
					.hasSize( 1 );

			final var hqlQuery = entity.getNamedQueries().get( 0 );
			assertThat( hqlQuery.getName() )
					.as( "HQL query should be prefixed with fully qualified entity name" )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.EntityWithQueries.findByName" );
			assertThat( hqlQuery.getQuery() ).isEqualTo( "from EntityWithQueries where name = :name" );

			// Check SQL query
			assertThat( entity.getNamedNativeQueries() )
					.as( "SQL query defined in <class> should be transformed" )
					.hasSize( 1 );

			final var sqlQuery = entity.getNamedNativeQueries().get( 0 );
			assertThat( sqlQuery.getName() )
					.as( "SQL query should be prefixed with fully qualified entity name" )
					.isEqualTo( "org.hibernate.orm.test.boot.jaxb.mapping.EntityWithQueries.findAll" );
		} );
	}

	@Test
	@JiraKey( "HHH-20836" )
	public void testCollectionKeyOnDeleteTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/on-delete-collection/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl parentEntity = transformed.getEntities().stream()
					.filter( e -> "Parent".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( parentEntity.getAttributes().getOneToManyAttributes() )
					.as( "Parent entity should have one-to-many collection" )
					.hasSize( 1 );

			final JaxbOneToManyImpl childrenCollection = parentEntity.getAttributes().getOneToManyAttributes().get( 0 );
			assertThat( childrenCollection.getName() ).isEqualTo( "children" );

			assertThat( childrenCollection.getOnDelete() )
					.as( "collection with key on-delete='cascade' should have on-delete on one-to-many" )
					.isEqualTo( OnDeleteAction.CASCADE );
		} );
	}

	@Test
	@JiraKey( "HHH-20836" )
	public void testManyToManyKeyOnDeleteTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/on-delete-many-to-many/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl authorEntity = transformed.getEntities().stream()
					.filter( e -> "Author".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( authorEntity.getAttributes().getManyToManyAttributes() )
					.as( "Author entity should have many-to-many collection" )
					.hasSize( 1 );

			final JaxbManyToManyImpl booksCollection = authorEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( booksCollection.getName() ).isEqualTo( "books" );

			assertThat( booksCollection.getOnDelete() )
					.as( "many-to-many with key on-delete='cascade' should have on-delete on many-to-many" )
					.isEqualTo( OnDeleteAction.CASCADE );
		} );
	}

	@Test
	@JiraKey( "HHH-20836" )
	public void testElementCollectionKeyOnDeleteTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/on-delete-element-collection/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 1 );

			final JaxbEntityImpl productEntity = transformed.getEntities().get( 0 );
			assertThat( productEntity.getClazz() ).isEqualTo( "Product" );

			assertThat( productEntity.getAttributes().getElementCollectionAttributes() )
					.as( "Product entity should have element-collection" )
					.hasSize( 1 );

			final var tagsCollection = productEntity.getAttributes().getElementCollectionAttributes().get( 0 );
			assertThat( tagsCollection.getName() ).isEqualTo( "tags" );

			assertThat( tagsCollection.getOnDelete() )
					.as( "element-collection with key on-delete='cascade' should have on-delete" )
					.isEqualTo( OnDeleteAction.CASCADE );
		} );
	}

	@Test
	@JiraKey( "HHH-20852" )
	public void testManyToOneUniqueOrphanRemovalTransformedToOneToOne(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/many-to-one-unique-orphan-removal/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );
			assertThat( transformed.getPackage() ).isEqualTo( "org.hibernate.orm.test.orphan.one2one.fk.reversed.bidirectional" );

			// Find the Employee entity
			final JaxbEntityImpl employeeEntity = transformed.getEntities().stream()
					.filter( e -> "Employee".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			// Verify that the many-to-one with unique="true" and cascade="all,delete-orphan"
			// was converted to a one-to-one
			assertThat( employeeEntity.getAttributes().getManyToOneAttributes() )
					.as( "many-to-one with unique='true' and delete-orphan should be converted to one-to-one" )
					.isEmpty();

			assertThat( employeeEntity.getAttributes().getOneToOneAttributes() )
					.as( "should have one-to-one attribute" )
					.hasSize( 1 );

			final JaxbOneToOneImpl infoAttr = employeeEntity.getAttributes().getOneToOneAttributes().get( 0 );
			assertThat( infoAttr.getName() )
					.as( "one-to-one should be named 'info'" )
					.isEqualTo( "info" );
			assertThat( infoAttr.isOrphanRemoval() )
					.as( "one-to-one should have orphan-removal='true'" )
					.isTrue();

			// Verify join column was preserved
			assertThat( infoAttr.getJoinColumnOrJoinFormula() )
					.as( "one-to-one should have join column" )
					.isNotEmpty();

			// Find the EmployeeInfo entity
			final JaxbEntityImpl employeeInfoEntity = transformed.getEntities().stream()
					.filter( e -> "EmployeeInfo".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			// Verify the inverse side one-to-one remains
			assertThat( employeeInfoEntity.getAttributes().getOneToOneAttributes() )
					.as( "EmployeeInfo should have one-to-one attribute" )
					.hasSize( 1 );

			final JaxbOneToOneImpl employeeAttr = employeeInfoEntity.getAttributes().getOneToOneAttributes().get( 0 );
			assertThat( employeeAttr.getName() )
					.as( "one-to-one should be named 'employee'" )
					.isEqualTo( "employee" );
			assertThat( employeeAttr.getMappedBy() )
					.as( "inverse side should have mapped-by='info'" )
					.isEqualTo( "info" );
		} );
	}

	@Test
	@JiraKey( "HHH-20900" )
	public void testManyToManyForeignKeyTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/many-to-many-fk/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl studentEntity = transformed.getEntities().stream()
					.filter( e -> "Student".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( studentEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final JaxbManyToManyImpl courses = studentEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( courses.getName() ).isEqualTo( "courses" );

			assertThat( courses.getJoinTable() )
					.as( "Owning side should have a join-table" )
					.isNotNull();
			assertThat( courses.getJoinTable().getName() ).isEqualTo( "student_course" );

			assertThat( courses.getJoinTable().getForeignKey() )
					.as( "Foreign key from <key foreign-key='...'> should be set on join-table" )
					.isNotNull();
			assertThat( courses.getJoinTable().getForeignKey().getName() )
					.as( "Foreign key name from join table to owning entity should be preserved" )
					.isEqualTo( "fk_student_course" );

			assertThat( courses.getJoinTable().getInverseForeignKey() )
					.as( "Inverse foreign key from <many-to-many foreign-key='...'> should be set on join-table" )
					.isNotNull();
			assertThat( courses.getJoinTable().getInverseForeignKey().getName() )
					.as( "Inverse foreign key name from join table to target entity should be preserved" )
					.isEqualTo( "fk_course_student" );
		} );
	}

	@Test
	@JiraKey("HHH-20901")
	public void testCollectionBatchSizeTransformation(ServiceRegistryScope scope) {
		transformAndVerify( "xml/jaxb/mapping/collection-batch-size/hbm.xml", scope, transformed -> {
			assertThat( transformed.getEntities() ).hasSize( 2 );

			final JaxbEntityImpl authorEntity = transformed.getEntities().stream()
					.filter( e -> "Author".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( authorEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final JaxbManyToManyImpl books = authorEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( books.getName() ).isEqualTo( "books" );
			assertThat( books.getBatchSize() )
					.as( "batch-size from <set> should be transferred to many-to-many" )
					.isEqualTo( 25 );

			final JaxbEntityImpl bookEntity = transformed.getEntities().stream()
					.filter( e -> "Book".equals( e.getClazz() ) )
					.findFirst()
					.orElseThrow();

			assertThat( bookEntity.getAttributes().getManyToManyAttributes() ).hasSize( 1 );
			final JaxbManyToManyImpl authors = bookEntity.getAttributes().getManyToManyAttributes().get( 0 );
			assertThat( authors.getName() ).isEqualTo( "authors" );
			assertThat( authors.getBatchSize() )
					.as( "batch-size from inverse <set> should be transferred to many-to-many" )
					.isEqualTo( 25 );
		} );
	}
}
