package org.hibernate.orm.test.type.serialization;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.util.List;
import java.util.Map;

import org.hibernate.SessionFactory;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.format.jaxb.JaxbXmlFormatMapper;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import jakarta.persistence.Convert;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Tests values which are stored in their serialized state as part of a JSON or XML document.
///
/// @author Steve Ebersole
/// @see MappingSettings#JAVA_SERIALIZATION
@Jira("https://hibernate.atlassian.net/browse/HHH-21484")
public class JavaSerializationDocumentTest {

	@Test
	void testJaxbList() {
		assertJaxbDisallowed( "list", List.of( new Amount( "1" ) ) );
	}

	@Test
	void testJaxbMap() {
		assertJaxbDisallowed( "map", Map.of( "first", new Amount( "1" ) ) );
	}

	private static <T> void assertJaxbDisallowed(String attribute, T value) {
		final var mapper = new JaxbXmlFormatMapper( false );
		final String[] xml = new String[1];
		try ( var sessionFactory = build( XmlEntity.class, "allow" ) ) {
			final JavaType<T> javaType = javaType( sessionFactory, attribute );
			sessionFactory.inSession( session -> xml[0] =
					mapper.toString( value, javaType, session.unwrap( SharedSessionContractImplementor.class ) ) );
			// the serialization stream header
			assertThat( xml[0] ).containsIgnoringCase( "aced0005" );
		}
		try ( var sessionFactory = build( XmlEntity.class, "disallow" ) ) {
			final JavaType<T> javaType = javaType( sessionFactory, attribute );
			sessionFactory.inSession( session -> {
				final var options = session.unwrap( SharedSessionContractImplementor.class );
				final int before = Amount.DESERIALIZED.get();
				assertThatThrownBy( () -> mapper.fromString( xml[0], javaType, options ) )
						.hasStackTraceContaining( MappingSettings.JAVA_SERIALIZATION );
				assertThat( Amount.DESERIALIZED ).hasValue( before );
				assertThatThrownBy( () -> mapper.toString( value, javaType, options ) )
						.hasStackTraceContaining( MappingSettings.JAVA_SERIALIZATION );
			} );
		}
	}

	@Test
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonAggregate.class)
	void testJsonAggregateAllowed() {
		try ( var sessionFactory = build( JsonEntity.class, "allow" ) ) {
			sessionFactory.getSchemaManager().create( true );
			try {
				sessionFactory.inTransaction( session -> {
					final var entity = new JsonEntity();
					entity.id = 1L;
					entity.aggregate = new Aggregate();
					entity.aggregate.text = new Amount( "1" );
					session.persist( entity );
				} );
				sessionFactory.inSession( session ->
						assertThat( session.find( JsonEntity.class, 1L ).aggregate.text )
								.isEqualTo( new Amount( "1" ) ) );
			}
			finally {
				sessionFactory.getSchemaManager().drop( true );
			}
		}
	}

	private static SessionFactory build(Class<?> entity, String handling) {
		final var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JAVA_SERIALIZATION, handling )
				.build();
		return SessionFactoryUtil.buildSessionFactory( MetadataBuildingHelper.buildMetadata( registry, new MappingSources()
				.addManagedClass( entity ) ) );
	}

	@SuppressWarnings("unchecked")
	private static <T> JavaType<T> javaType(SessionFactory sessionFactory, String attribute) {
		return (JavaType<T>) ( (BasicType<?>) sessionFactory.unwrap( SessionFactoryImplementor.class )
				.getMappingMetamodel()
				.getEntityDescriptor( XmlEntity.class )
				.getPropertyType( attribute ) )
				.getJavaTypeDescriptor();
	}

	@Entity(name = "XmlEntity")
	static class XmlEntity {
		@Id
		Long id;
		// registers a Java type for Amount, which is also used for the elements below
		@Convert(converter = Amount.Converter.class)
		Amount converted;
		@JdbcTypeCode(SqlTypes.SQLXML)
		List<Amount> list;
		@JdbcTypeCode(SqlTypes.SQLXML)
		Map<String, Amount> map;
	}

	@Embeddable
	static class Aggregate {
		String name;
		@JdbcTypeCode(SqlTypes.VARCHAR)
		Amount text;
	}

	@Entity(name = "JsonEntity")
	static class JsonEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		Aggregate aggregate;
	}
}
