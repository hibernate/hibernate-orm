package org.hibernate.orm.test.type.serialization;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.io.Serializable;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.PersistentValueSerialization;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.mapping.internal.context.MappingResolutionState;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.SyntheticProperty;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.annotations.JavaType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Struct;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.java.ByteArrayJavaType;
import org.hibernate.type.descriptor.java.CharacterArrayJavaType;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.MappedSuperclass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Tests which mappings are rejected at startup by default.
///
/// @author Steve Ebersole
/// @see MappingSettings#JAVA_SERIALIZATION
@Jira("https://hibernate.atlassian.net/browse/HHH-21484")
public class JavaSerializationMappingTest {

	@Test
	void completedGraphIncludesLateAuxiliaryStorageAndRejectsMalformedDeclarations() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JAVA_SERIALIZATION, "allow" ).build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, ImplicitEntity.class );
			final var entity = metadata.getEntityBinding( ImplicitEntity.class.getName() );
			final var original = (BasicValue) entity.getProperty( "amount" ).getValue();
			final var table = entity.getTable();
			final var late = new BasicValue( null, table );
			late.setMappingRole( MappingRole.entity( entity.getEntityName() ).appendAttribute( "late" ) );
			final var names = metadata.getDatabase().getJdbcEnvironment().getIdentifierHelper().getPhysicalNameFactory();
			final var column = new Column( names.create( "late_amount", false ) );
			late.addColumn( column );
			late.applyResolution( original.requireResolution(), new MappingResolutionState(
					metadata, metadata.getDatabase(), metadata.getMappingResolutionOptions(), null
			) );
			table.addColumn( column );
			final var alias = new SyntheticProperty();
			alias.setName( "amountAlias" );
			alias.setMappingRole( MappingRole.entity( entity.getEntityName() ).appendAttribute( "amountAlias" ) );
			alias.setValue( original );
			entity.addProperty( alias );
			assertThat( PersistentValueSerialization.analyze( metadata ) ).hasSize( 2 );
			assertThat( PersistentValueSerialization.analyze( metadata ) )
					.anySatisfy( finding -> assertThat( finding.roles() ).hasSize( 2 ) );
			assertThatThrownBy( () -> PersistentValueSerialization.validate( metadata, JavaSerializationHandling.DISALLOW, false ) )
					.hasMessageContaining( "late_amount" ).hasMessageContaining( "JavaType" )
					.hasMessageContaining( "nonserialized" ).hasMessageContaining( "permission does not eliminate" );
			final var first = PersistentValueSerialization.analyze( metadata );
			assertThat( PersistentValueSerialization.analyze( metadata ) ).isEqualTo( first );
			late.setRelationalDeclaration( original, entity.getEntityName() );
			original.setRelationalDeclaration( late, entity.getEntityName() );
			assertThatThrownBy( () -> PersistentValueSerialization.analyze( metadata ) )
					.hasMessageContaining( "Cyclic canonical relational declaration" );
			original.setRelationalDeclaration( null, entity.getEntityName() );
			late.setRelationalDeclaration( null, entity.getEntityName() );
			late.setMappingRole( null );
			assertThatThrownBy( () -> PersistentValueSerialization.analyze( metadata ) )
					.hasMessageContaining( "no applied mapping role" ).hasMessageContaining( "late_amount" );
		}
	}

	@Test
	void testImplicitMapping() {
		assertRejected( ImplicitEntity.class, 1, "ImplicitEntity.amount", Amount.class.getName() );
	}

	@Test
	void testJdkType() {
		assertRejected( BitSetEntity.class, 1, "BitSetEntity.bits", BitSet.class.getName() );
	}

	@Test
	void testExplicitMapping() {
		assertRejected( ExplicitEntity.class, 1, "ExplicitEntity.amount", Amount.class.getName() );
	}

	@Test
	void testLob() {
		assertRejected( LobEntity.class, 1, "LobEntity.amount", Amount.class.getName() );
	}

	@Test
	void testEmbedded() {
		assertRejected( EmbeddedEntity.class, 1, "holder.amount", Amount.class.getName() );
	}

	@Test
	void testElementCollection() {
		assertRejected( ElementCollectionEntity.class, 1, "amounts", Amount.class.getName() );
	}

	@Test
	void testMapKey() {
		assertRejected( MapKeyEntity.class, 1, "amounts", Amount.class.getName() );
	}

	@Test
	void testArraysAndCollection() {
		// the message names every column
		final String message = assertRejected( ArrayEntity.class, 9, "ArrayEntity.ints", "int[]" );
		assertThat( message ).contains(
				"ArrayEntity.booleans",
				"ArrayEntity.shorts",
				"ArrayEntity.longs",
				"ArrayEntity.floats",
				"ArrayEntity.doubles",
				"ArrayEntity.strings",
				"ArrayEntity.bytes",
				"ArrayEntity.list"
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsTypedArrays.class)
	void testNativeArrayElements() {
		assertRejected( AmountArrayEntity.class, 2, "AmountArrayEntity.array", Amount[].class.getTypeName(), "ARRAY" );
		build( OrdinaryArrayEntity.class, "ARRAY" );
	}

	@Test
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	void testDocumentArrayElements() {
		for ( String arrayType : List.of( "JSON_ARRAY", "XML_ARRAY" ) ) {
			assertRejected( AmountArrayEntity.class, 2, "AmountArrayEntity.array", Amount[].class.getTypeName(), arrayType );
			build( OrdinaryArrayEntity.class, arrayType );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonAggregate.class)
	void testJsonAggregate() {
		assertRejected( JsonAggregateEntity.class, 2, "aggregate.text", Amount.class.getName() );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsXmlAggregate.class)
	void testXmlAggregate() {
		assertRejected( XmlAggregateEntity.class, 2, "aggregate.text", Amount.class.getName() );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsStructAggregate.class)
	void testStructAggregate() {
		assertRejected( StructAggregateEntity.class, 2, "aggregate.text", Amount.class.getName() );
	}

	@Test
	void testMessage() {
		final String message = assertRejected( ImplicitEntity.class, 1, "ImplicitEntity.amount", Amount.class.getName() );
		assertThat( message ).contains(
				"column 'ImplicitEntity.amount'",
				"attribute converter",
				"@JdbcTypeCode(SqlTypes.JSON)",
				"embeddable",
				"JavaType",
				"Serializable fallback",
				"nonserialized",
				MappingSettings.JAVA_SERIALIZATION
		);
	}

	@Test
	void testNotSerialized() {
		build( UnaffectedEntity.class );
	}

	@Test
	void testGenericDeclaration() {
		build( GenericEntity.class );
	}

	private static String assertRejected(Class<?> entity, int columns, String attribute, String typeName) {
		return assertRejected( entity, columns, attribute, typeName, "VARBINARY" );
	}

	private static String assertRejected(
			Class<?> entity,
			int columns,
			String attribute,
			String typeName,
			String arrayType) {
		final String[] message = new String[1];
		assertThatThrownBy( () -> build( entity, arrayType ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( attribute )
				.hasMessageContaining( "Java type '" + typeName + "'" )
				.satisfies( e -> message[0] = e.getMessage() );
		assertThat( message[0].lines().filter( line -> line.startsWith( "  - " ) ) ).hasSize( columns );
		return message[0];
	}

	private static void build(Class<?> entity) {
		build( entity, "VARBINARY" );
	}

	// Also builds the SessionFactory, as this resolves further values
	private static void build(Class<?> entity, String arrayType) {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JAVA_SERIALIZATION, "disallow" )
				.applySetting( MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, arrayType )
				.build();
				var sessionFactory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingHelper.buildMetadata( registry, new MappingSources()
						.addManagedClass( entity ) ) ) ) {
			assertThat( sessionFactory.getMetamodel().entity( entity ) ).isNotNull();
		}
	}

	@Entity(name = "ImplicitEntity")
	static class ImplicitEntity {
		@Id
		Long id;
		Amount amount;
	}

	@Entity(name = "BitSetEntity")
	static class BitSetEntity {
		@Id
		Long id;
		BitSet bits;
	}

	@Entity(name = "ExplicitEntity")
	static class ExplicitEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.VARBINARY)
		Amount amount;
	}

	@Entity(name = "LobEntity")
	static class LobEntity {
		@Id
		Long id;
		@Lob
		Amount amount;
	}

	@Embeddable
	static class Holder {
		String name;
		Amount amount;
	}

	@Entity(name = "EmbeddedEntity")
	static class EmbeddedEntity {
		@Id
		Long id;
		@Embedded
		Holder holder;
	}

	@Entity(name = "ElementCollectionEntity")
	static class ElementCollectionEntity {
		@Id
		Long id;
		@ElementCollection
		List<Amount> amounts;
	}

	@Entity(name = "MapKeyEntity")
	static class MapKeyEntity {
		@Id
		Long id;
		@ElementCollection
		Map<Amount, String> amounts;
	}

	@Entity(name = "ArrayEntity")
	static class ArrayEntity {
		@Id
		Long id;
		boolean[] booleans;
		short[] shorts;
		int[] ints;
		long[] longs;
		float[] floats;
		double[] doubles;
		String[] strings;
		@JdbcTypeCode(SqlTypes.VARBINARY)
		Byte[] bytes;
		@JdbcTypeCode(SqlTypes.VARBINARY)
		List<String> list;
	}

	@Entity(name = "AmountArrayEntity")
	static class AmountArrayEntity {
		@Id
		Long id;
		Amount[] array;
		List<Amount> list;
	}

	@Entity(name = "OrdinaryArrayEntity")
	static class OrdinaryArrayEntity {
		@Id
		Long id;
		int[] ints;
		String[] strings;
		List<Long> longs;
		Color[] colors;
		@Convert(converter = Amount.Converter.class)
		List<Amount> converted;
	}

	@Embeddable
	static class AmountAggregate {
		String name;
		Amount bytes;
		@JdbcTypeCode(SqlTypes.VARCHAR)
		Amount text;
	}

	@Entity(name = "JsonAggregateEntity")
	static class JsonAggregateEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		AmountAggregate aggregate;
	}

	@Entity(name = "XmlAggregateEntity")
	static class XmlAggregateEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.SQLXML)
		AmountAggregate aggregate;
	}

	@Entity(name = "StructAggregateEntity")
	static class StructAggregateEntity {
		@Id
		Long id;
		@Struct(name = "amount_aggregate")
		AmountAggregate aggregate;
	}

	enum Color { RED, GREEN }

	@Embeddable
	static class SerializableHolder implements Serializable {
		String name;
	}

	@Entity(name = "UnaffectedEntity")
	static class UnaffectedEntity implements Serializable {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		Amount json;
		@JdbcTypeCode(SqlTypes.SQLXML)
		SerializableXml xml;
		@Convert(converter = Amount.Converter.class)
		Amount converted;
		@Embedded
		SerializableHolder holder;
		Color[] colors;
		byte[] primitiveBytes;
		char[] primitiveChars;
		@JavaType(ByteArrayJavaType.class)
		Byte[] legacyBytes;
		@JavaType(CharacterArrayJavaType.class)
		Character[] legacyCharacters;
	}

	public static class SerializableXml implements Serializable {
		public String name;
	}

	@MappedSuperclass
	static abstract class GenericBase<ID extends Serializable, V extends Serializable> {
		@Id
		ID id;
		V value;
	}

	@Entity(name = "GenericEntity")
	static class GenericEntity extends GenericBase<Long, String> {
	}
}
