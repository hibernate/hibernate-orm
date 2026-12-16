package org.hibernate.orm.test.foreignkeys.sorting;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.hibernate.MappingException;
import org.hibernate.SessionFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.internal.XmlAttributeOrder;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.model.relational.ColumnOrderingStrategyStandard;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Constraint;
import org.hibernate.mapping.ForeignKeyColumnMapping;
import org.hibernate.mapping.ForeignKeyColumnMappings;
import org.hibernate.models.spi.MethodDetails;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.orm.test.cid.Customer;
import org.hibernate.orm.test.cid.Order;
import org.hibernate.orm.test.cid.Product;
import org.hibernate.orm.test.onetoone.formula.Address;
import org.hibernate.orm.test.onetoone.formula.Person;
import org.hibernate.orm.test.unionsubclass.alias.CarBuyer;
import org.hibernate.orm.test.unionsubclass.alias.PersonID;
import org.hibernate.orm.test.unionsubclass.alias.Seller;
import org.hibernate.testing.boot.MetadataBuildingContextTestingImpl;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Preserves positional key values and constraint pairs through physical ordering
/// and independent mapping archive restores.
///
/// @author Steve Ebersole
public class CompositeKeyOrderingArchiveTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void implicitCompositeIdentifierOrderIsIndependentOfGetterEnumeration() {
		for ( var reverse : new boolean[] { false, true } ) {
			try ( var registry = ServiceRegistryUtil.serviceRegistry() ) {
				final var context = new MetadataBuildingContextTestingImpl( registry ).getModelsContext();
				final var address = context.getClassDetailsRegistry().resolveClassDetails( Address.class.getName() );
				final var person = context.getClassDetailsRegistry().resolveClassDetails( Person.class.getName() );
				address.getMethods().sort( Comparator.comparing( MethodDetails::getName ) );
				if ( reverse ) {
					Collections.reverse( address.getMethods() );
				}
				final var metadata = MetadataBuildingTestHelper.buildMetadata(
						registry,
						new MappingSources().addClassDetails( address ).addClassDetails( person ).addMappingResource(
								"org/hibernate/orm/test/onetoone/formula/Person.orm.xml"
						)
				);
				final var identifier = (Component) metadata.getEntityBinding( address.getName() ).getIdentifier();
				assertThat( identifier.getProperties() ).extracting( property -> property.getName() )
						.as( "identifier order with reversed getters: %s", reverse )
						.containsExactly( "person", "type" );
			}
		}
	}

	static Stream<Arguments> ordersAndQueues() {
		return Stream.of( "standard", "identity", "reverse" ).flatMap( order ->
				Stream.of( "graph", "legacy" ).map( queue -> Arguments.of( order, queue ) ) );
	}

	static Stream<Arguments> inspectionAndQueues() {
		return Stream.of( false, true ).flatMap( inspect ->
				Stream.of( "graph", "legacy" ).map( queue -> Arguments.of( inspect, queue ) ) );
	}

	@ParameterizedTest(name = "{0}-{1}")
	@MethodSource("ordersAndQueues")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void originalAndIndependentRestores(String order, String queue) {
		try ( var registry = registry( order, queue ) ) {
			final var original = MetadataBuildingTestHelper.buildMetadata( registry, Parent.class );
			assertConstraint( original );
			final var archive = new ByteArrayOutputStream();
			MetadataSerialization.serialize( original ).writeTo( archive );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( original ) ) {
				assertOrderedAndVerifyIo( original, factory );
			}
			Metadata previous = original;
			for ( int i = 0; i < 2; i++ ) {
				final var restored = MetadataSerialization.read(
						new ByteArrayInputStream( archive.toByteArray() )
				).restore( registry );
				final var metadata = restored.getMetadata();
				assertThat( metadata ).isNotSameAs( original ).isNotSameAs( previous );
				assertConstraint( metadata );
				try ( var factory = restored.buildSessionFactory() ) {
					assertOrderedAndVerifyIo( metadata, factory );
				}
				previous = metadata;
			}
		}
	}

	@ParameterizedTest(name = "joined-unique-{0}-{1}")
	@MethodSource("ordersAndQueues")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void joinedUniqueTargetSurvivesIndependentRestores(String order, String queue) {
		for ( var xml : List.of( false, true ) ) {
			try ( var registry = registry( order, queue ) ) {
				final Metadata original;
				if ( xml ) {
					original = MetadataBuildingTestHelper.buildMetadata( registry, new MappingSources().addMappingResource(
							"org/hibernate/orm/test/foreignkeys/sorting/JoinedForeignKeyTarget.orm.xml"
					) );
				}
				else {
					original = MetadataBuildingTestHelper.buildMetadata(
							registry, JoinedForeignKeyTargetTest.Root.class, JoinedForeignKeyTargetTest.Child.class, JoinedForeignKeyTargetTest.Owner.class
					);
				}
				final var bytes = new ByteArrayOutputStream();
				MetadataSerialization.serialize( original ).writeTo( bytes );
				try ( var factory = SessionFactoryUtil.buildSessionFactory( original ) ) {
					verifyJoinedUniqueTarget( original, factory );
				}
				for ( int i = 0; i < 2; i++ ) {
					final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) ).restore( registry );
					try ( var factory = restored.buildSessionFactory() ) {
						verifyJoinedUniqueTarget( restored.getMetadata(), factory );
					}
				}
			}
		}
	}

	private static void verifyJoinedUniqueTarget(Metadata metadata, SessionFactory factory) {
		final var child = metadata.getEntityBinding( JoinedForeignKeyTargetTest.Child.class.getName() );
		final var owner = metadata.getEntityBinding( JoinedForeignKeyTargetTest.Owner.class.getName() );
		final var target = child.getProperty( "alternate" ).getColumns().get( 0 );
		final var key = owner.getTable().getForeignKeyCollection().stream()
				.filter( foreignKey -> foreignKey.getColumns().get( 0 ).getName().equals( "local_ref" ) )
				.findFirst().orElseThrow();
		assertThat( key.getReferencedTable() ).isSameAs( child.getTable() );
		assertThat( key.getResolvedColumnMappings().mappings().get( 0 ).referencedColumn() ).isSameAs( target );
		assertThat( key.isReferenceToPrimaryKey() ).isFalse();
		factory.inTransaction( session -> {
			final var entity = new JoinedForeignKeyTargetTest.Child();
			entity.id = 10L;
			entity.alternate = 91L;
			session.persist( entity );
			final var association = new JoinedForeignKeyTargetTest.Owner();
			association.id = 1L;
			association.reference = entity;
			association.identifierReference = entity;
			session.persist( association );
		} );
		factory.inTransaction( session -> {
			assertThat( session.createNativeQuery( "select local_ref from fk_target_owner where id=1", Long.class ).getSingleResult() ).isEqualTo( 91L );
			assertThat( session.find( JoinedForeignKeyTargetTest.Owner.class, 1L ).reference.id ).isEqualTo( 10L );
		} );
	}

	@ParameterizedTest(name = "xml-{0}-{1}")
	@MethodSource("ordersAndQueues")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void xmlPositionsSurviveIndependentRestores(String order, String queue) {
		try ( var registry = registry( order, queue ) ) {
			final var sources = new MappingSources();
			for ( var type : List.of( "Customer", "Order", "LineItem", "Product" ) ) {
				sources.addMappingResource( "org/hibernate/orm/test/cid/" + type + ".orm.xml" );
			}
			final var metadata = MetadataBuildingHelper.buildMetadata( registry, sources );
			assertXmlPositions( metadata );
			final var bytes = new ByteArrayOutputStream();
			MetadataSerialization.serialize( metadata ).writeTo( bytes );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				verifyXmlIo( factory );
			}
			for ( int i = 0; i < 2; i++ ) {
				final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) )
						.restore( registry );
				assertXmlPositions( restored.getMetadata() );
				try ( var factory = restored.buildSessionFactory() ) {
					verifyXmlIo( factory );
				}
			}
		}
	}

	@ParameterizedTest(name = "xml-canonical-{0}-{1}")
	@MethodSource("ordersAndQueues")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void noncanonicalXmlDeclarationsSurviveIndependentRestores(String order, String queue) {
		try ( var registry = registry( order, queue ) ) {
			final var metadata = MetadataBuildingHelper.buildMetadata(
					registry,
					new MappingSources().addMappingResource(
							"org/hibernate/orm/test/unionsubclass/alias/mapping.orm.xml"
					)
			);
			assertNoncanonicalXmlDeclaration( metadata );
			final var bytes = new ByteArrayOutputStream();
			MetadataSerialization.serialize( metadata ).writeTo( bytes );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				verifySellerIo( factory );
			}
			for ( int i = 0; i < 2; i++ ) {
				final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) )
						.restore( registry );
				assertNoncanonicalXmlDeclaration( restored.getMetadata() );
				try ( var factory = restored.buildSessionFactory() ) {
					verifySellerIo( factory );
				}
			}
		}
	}

	private static void assertNoncanonicalXmlDeclaration(Metadata metadata) {
		final var declaration = ((MetadataImplementor) metadata).getTypeConfiguration().getMetadataBuildingContext()
				.getBootstrapContext().getModelsContext()
				.getClassDetailsRegistry().resolveClassDetails( PersonID.class.getName() )
				.getDirectAnnotationUsage( XmlAttributeOrder.class );
		assertThat( declaration ).isNotNull();
		assertThat( declaration.value() ).containsExactly( "num", "name" );
		assertThat( metadata.getEntityBinding( Seller.class.getName() ).getIdentifier().getColumns() )
				.extracting( Column::getName ).containsExactly( "TXT_OID", "NR_RZBK" );
	}

	private static void verifySellerIo(SessionFactory factory) {
		factory.inTransaction( session -> {
			final var seller = new Seller();
			seller.setId( personId( "seller", 100L ) );
			final var buyer = new CarBuyer();
			buyer.setId( personId( "buyer", 100L ) );
			buyer.setSeller( seller );
			buyer.setSellerName( "seller" );
			seller.getBuyers().add( buyer );
			session.persist( seller );
		} );
		factory.inTransaction( session -> {
			final var seller = session.createNativeQuery( "select TXT_OID, NR_RZBK from Seller", Object[].class )
					.getSingleResult();
			assertThat( seller[0] ).isEqualTo( "seller" );
			assertThat( ((Number) seller[1]).longValue() ).isEqualTo( 100L );
			final var buyer = session.createNativeQuery(
					"select TXT_OID, NR_RZBK, TXT_OID_TESTB from CarBuyer",
					Object[].class
			).getSingleResult();
			assertThat( buyer[0] ).isEqualTo( "buyer" );
			assertThat( ((Number) buyer[1]).longValue() ).isEqualTo( 100L );
			assertThat( buyer[2] ).isEqualTo( "seller" );
			assertThat( session.find( Seller.class, personId( "seller", 100L ) ).getBuyers() ).hasSize( 1 );
		} );
	}

	private static PersonID personId(String name, long number) {
		final var id = new PersonID();
		id.setName( name );
		id.setNum( number );
		return id;
	}

	private static void assertXmlPositions(Metadata metadata) {
		final var declaration = ((MetadataImplementor) metadata).getTypeConfiguration().getMetadataBuildingContext()
				.getBootstrapContext().getModelsContext()
				.getClassDetailsRegistry().resolveClassDetails( Order.Id.class.getName() )
				.getDirectAnnotationUsage( XmlAttributeOrder.class );
		assertThat( declaration ).isNotNull();
		assertThat( declaration.value() ).containsExactly( "customerId", "orderNumber" );
	}

	private static void verifyXmlIo(SessionFactory factory) {
		factory.inTransaction( session -> {
			final var customer = new Customer();
			customer.setCustomerId( "100" );
			customer.setName( "Customer" );
			customer.setAddress( "Address" );
			session.persist( customer );
			final var product = new Product();
			product.setProductId( "p1" );
			product.setDescription( "Product" );
			product.setPrice( BigDecimal.ONE );
			product.setNumberAvailable( 10 );
			session.persist( product );
			final var order = customer.generateNewOrder( BigDecimal.ONE );
			session.persist( order );
			session.persist( order.generateLineItem( product, 2 ) );
		} );
		factory.inTransaction( session -> {
			for ( var table : List.of( "CustomerOrder", "LineItem" ) ) {
				final var row = session.createNativeQuery(
						"select customerId,orderNumber from " + table,
						Object[].class
				).getSingleResult();
				assertThat( row[0] ).isEqualTo( "100" );
				assertThat( ((Number) row[1]).intValue() ).isEqualTo( 0 );
			}
			final var order = session.find( Order.class, new Order.Id( "100", 0 ) );
			assertThat( order.getLineItems() ).hasSize( 1 );
		} );
	}

	@ParameterizedTest(name = "inspect={0}-{1}")
	@MethodSource("inspectionAndQueues")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void metadataInspectionDoesNotChangeBinding(boolean inspect, String queue) {
		try ( var registry = registry( "standard", queue ) ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, Parent.class );
			if ( inspect ) {
				metadata.getEntityBinding( Parent.class.getName() ).getIdentifier().getType();
			}
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				assertOrderedAndVerifyIo( metadata, factory );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void creationKeyAndPairValidationSurviveOrdering() {
		try ( var registry = registry( "reverse", "graph" ) ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, Parent.class );
			final var table = metadata.getCollectionBinding( Parent.class.getName() + ".labels" ).getCollectionTable();
			final var foreignKey = table.getForeignKeyCollection().iterator().next();
			final var pairs = foreignKey.getResolvedColumnMappings().mappings();
			final var creationKey = new ForeignKeyColumnMappings( pairs.stream()
					.map( pair -> new ForeignKeyColumnMapping( pair.column(), null ) ).toList() );
			((MetadataImplementor) metadata).orderColumns( true );
			assertThat( table.createForeignKey(
					foreignKey.getName(),
					creationKey,
					foreignKey.getReferencedEntityName(),
					null,
					null
			) ).isSameAs( foreignKey );
			assertThat( table.getForeignKeyCollection() ).hasSize( 1 );
			final var reversed = new ArrayList<>( pairs );
			Collections.reverse( reversed );
			foreignKey.setResolvedColumnMappings( new ForeignKeyColumnMappings( reversed ) );
			foreignKey.alignColumns();
			assertConstraint( metadata );
			assertThatThrownBy( () -> foreignKey.setResolvedColumnMappings( new ForeignKeyColumnMappings( List.of(
					new ForeignKeyColumnMapping( pairs.get( 0 ).column(), pairs.get( 1 ).referencedColumn() ),
					new ForeignKeyColumnMapping( pairs.get( 1 ).column(), pairs.get( 0 ).referencedColumn() )
			) ) ) ).isInstanceOf( MappingException.class ).hasMessageContaining( "Conflicting resolved column pairs" );
			assertConstraint( metadata );
			assertThatThrownBy( () -> foreignKey.setResolvedColumnMappings( new ForeignKeyColumnMappings( List.of(
					new ForeignKeyColumnMapping(
							pairs.get( 0 ).column(),
							new Column( pairs.get( 0 ).referencedColumn().getPhysicalName() )
					),
					pairs.get( 1 )
			) ) ) ).isInstanceOf( MappingException.class ).hasMessageContaining( "Resolved column pairs do not match" );
			assertConstraint( metadata );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void currentFormatRejectsChangedReferencedKeySpan() {
		try ( var registry = registry( "standard", "graph" ) ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, Parent.class );
			metadata.getEntityBinding( Parent.class.getName() ).getTable().getPrimaryKey().getColumns().remove( 0 );
			final var bytes = new ByteArrayOutputStream();
			MetadataSerialization.serialize( metadata ).writeTo( bytes );
			final var archive = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) );
			assertThatThrownBy( () -> {
				final var restored = archive.restore( registry );
				try ( var factory = restored.buildSessionFactory() ) {
					assertThat( factory ).isNotNull();
				}
			} ).hasStackTraceContaining( "must have same number of columns as the referenced primary key" );
		}
	}

	private static StandardServiceRegistry registry(String order, String queue) {
		final var strategy = switch ( order ) {
			case "identity" -> IdentityOrder.class;
			case "reverse" -> ReverseOrder.class;
			default -> ColumnOrderingStrategyStandard.class;
		};
		return ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( MappingSettings.COLUMN_ORDERING_STRATEGY, strategy.getName() )
				.applySetting( FlushSettings.FLUSH_QUEUE_TYPE, queue )
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" )
				.build();
	}

	private static void assertOrderedAndVerifyIo(Metadata metadata, SessionFactory factory) {
		assertConstraint( metadata );
		final var implementor = (MetadataImplementor) metadata;
		implementor.orderColumns( true );
		assertConstraint( metadata );
		implementor.orderColumns( true );
		assertConstraint( metadata );
		factory.inTransaction( session -> {
			final var parent = new Parent();
			parent.id = new ParentId( 1, 100 );
			parent.labels.add( "payload" );
			session.persist( parent );
		} );
		factory.inTransaction( session -> {
			final var dialect = factory.unwrap( SessionFactoryImplementor.class ).getJdbcServices().getDialect();
			final var owner = session.createNativeQuery(
					"select " + dialect.quote( "`Site Key`" ) + ",lot_key from ordered_key_parent",
					Object[].class
			).getSingleResult();
			assertThat( ((Number) owner[0]).intValue() ).isEqualTo( 1 );
			assertThat( ((Number) owner[1]).intValue() ).isEqualTo( 100 );
			final var key = session.createNativeQuery(
					"select owner_site,owner_lot from ordered_key_labels",
					Object[].class
			).getSingleResult();
			assertThat( ((Number) key[0]).intValue() ).isEqualTo( 1 );
			assertThat( ((Number) key[1]).intValue() ).isEqualTo( 100 );
			final var loaded = session.find( Parent.class, new ParentId( 1, 100 ) );
			assertThat( loaded.labels ).containsExactly( "payload" );
			session.remove( loaded );
		} );
	}

	private static void assertConstraint(Metadata metadata) {
		final var collection = metadata.getCollectionBinding( Parent.class.getName() + ".labels" );
		final var foreignKeys = collection.getCollectionTable().getForeignKeyCollection();
		assertThat( foreignKeys ).hasSize( 1 );
		final var foreignKey = foreignKeys.iterator().next();
		assertThat( foreignKey.getName() ).isEqualTo( "fk_ordered_parent" );
		assertThat( foreignKey.isReferenceToPrimaryKey() ).isTrue();
		assertThat( foreignKey.getResolvedColumnMappings() ).isNotNull();
		final var pairs = foreignKey.getResolvedColumnMappings().mappings();
		assertThat( pairs ).hasSize( 2 );
		for ( var pair : pairs ) {
			assertThat( pair.referencedColumn().getName() ).isEqualTo(
					pair.column().getName().equals( "owner_site" ) ? "Site Key" : "lot_key"
			);
			final var position = foreignKey.getColumns().indexOf( pair.column() );
			assertThat( foreignKey.getReferencedTable().getPrimaryKey().getColumn( position ) )
					.isSameAs( pair.referencedColumn() );
		}
	}

	public static class IdentityOrder extends ColumnOrderingStrategyStandard {
		@Override
		public List<Column> orderConstraintColumns(Constraint constraint, Metadata metadata) {
			return new ArrayList<>( constraint.getColumns() );
		}
	}

	public static class ReverseOrder extends ColumnOrderingStrategyStandard {
		@Override
		public List<Column> orderConstraintColumns(Constraint constraint, Metadata metadata) {
			final var columns = new ArrayList<>( constraint.getColumns() );
			Collections.reverse( columns );
			return columns;
		}
	}

	@Entity(name = "OrderedKeyParent")
	@Table(name = "ordered_key_parent")
	public static class Parent {
		@EmbeddedId
		ParentId id;

		@ElementCollection
		@CollectionTable(
				name = "ordered_key_labels",
				joinColumns = {
						@JoinColumn(name = "owner_site"),
						@JoinColumn(name = "owner_lot")
				},
				foreignKey = @ForeignKey(name = "fk_ordered_parent")
		)
		Set<String> labels = new HashSet<>();
	}

	@Embeddable
	public static class ParentId implements Serializable {
		@jakarta.persistence.Column(name = "`Site Key`")
		Integer siteId;
		@jakarta.persistence.Column(name = "lot_key")
		Integer lotNumber;

		public ParentId() {
		}

		ParentId(Integer siteId, Integer lotNumber) {
			this.siteId = siteId;
			this.lotNumber = lotNumber;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof ParentId id && Objects.equals( siteId, id.siteId )
					&& Objects.equals( lotNumber, id.lotNumber );
		}

		@Override
		public int hashCode() {
			return Objects.hash( siteId, lotNumber );
		}
	}
}
