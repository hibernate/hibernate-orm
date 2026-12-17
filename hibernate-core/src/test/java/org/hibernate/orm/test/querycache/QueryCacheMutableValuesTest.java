package org.hibernate.orm.test.querycache;

import java.io.Serializable;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;

import org.hibernate.Session;
import org.hibernate.annotations.Mutability;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.type.descriptor.java.MutableMutabilityPlan;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = QueryCacheMutableValuesTest.MutableEntity.class)
@SessionFactory(generateStatistics = true)
@ServiceRegistry(settings = {
		@Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"),
		@Setting(name = AvailableSettings.USE_QUERY_CACHE, value = "true"),
		@Setting(name = AvailableSettings.QUERY_CACHE_LAYOUT, value = "FULL"),
		@Setting(name = AvailableSettings.CACHE_REGION_FACTORY, value = "org.hibernate.testing.cache.CachingRegionFactory")
})
@RequiresDialect(H2Dialect.class)
class QueryCacheMutableValuesTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new MutableEntity();
			entity.id = 1;
			entity.bytes = new byte[] { 1, 2 };
			entity.chars = new char[] { 'a', 'b' };
			entity.numbers = new int[] { 1, 2 };
			entity.words = new String[] { "one", "two" };
			entity.eventDate = new Date( 1000 );
			entity.eventCalendar = new GregorianCalendar();
			entity.eventCalendar.setTimeInMillis( 1000 );
			entity.eventTimestamp = new java.sql.Timestamp( 1000 );
			entity.serializedBox = new TextBox( "original" );
			entity.convertedText = new TextBox( "original" );
			entity.convertedBytes = new BytesBox( new byte[] { 1, 2 } );
			entity.decodedBytes = new BytesBox( new byte[] { 1, 2 } );
			session.persist( entity );
			session.persist( new MutableEntity( 2 ) );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@EnumSource(MutableAttribute.class)
	void testScalar(MutableAttribute attribute, SessionFactoryScope scope) {
		checkIsolation( scope,
				session -> session.createQuery(
						"select e." + attribute.property + " from MutableEntity e where e.id = 1", Object.class )
						.setCacheable( true ).getSingleResult(),
				attribute.mutate, attribute.check );
	}

	@ParameterizedTest
	@EnumSource(MutableAttribute.class)
	void testTuple(MutableAttribute attribute, SessionFactoryScope scope) {
		checkIsolation( scope,
				session -> session.createQuery(
						"select e.id, e." + attribute.property + " from MutableEntity e where e.id = 1", Object[].class )
						.setCacheable( true ).getSingleResult()[1],
				attribute.mutate, attribute.check );
	}

	@Test
	void testEntity(SessionFactoryScope scope) {
		checkEntityIsolation( scope,
				session -> session.createQuery( "from MutableEntity e where e.id = 1", MutableEntity.class )
						.setCacheable( true ).getSingleResult() );
	}

	@Test
	void testNativeEntityWithExtraColumn(SessionFactoryScope scope) {
		checkEntityIsolation( scope,
				session -> session.createNativeQuery(
						"select 0 as unused, e.* from mutable_query_entity e where e.id = 1", MutableEntity.class )
						.setCacheable( true ).getSingleResult() );
	}

	private static void checkEntityIsolation(SessionFactoryScope scope, Function<Session, MutableEntity> query) {
		checkIsolation( scope, query,
				entity -> {
					entity.bytes[0] = 99;
					entity.eventDate.setTime( 99000 );
					entity.convertedBytes.bytes[0] = 99;
					entity.decodedBytes.bytes[0] = 99;
				},
				entity -> {
					assertThat( entity.bytes ).containsExactly( (byte) 1, (byte) 2 );
					assertThat( entity.eventDate.getTime() ).isEqualTo( 1000 );
					assertThat( entity.convertedBytes.bytes ).containsExactly( (byte) 1, (byte) 2 );
					assertThat( entity.decodedBytes.bytes ).containsExactly( (byte) 1, (byte) 2 );
				} );
	}

	@Test
	void testRepeatedSelection(SessionFactoryScope scope) {
		checkIsolation( scope,
				session -> session.createQuery( "select e.bytes, e.bytes from MutableEntity e where e.id = 1", Object[].class )
						.setCacheable( true ).getSingleResult(),
				row -> ( (byte[]) row[0] )[0] = 99,
				row -> {
					assertThat( row[0] ).isSameAs( row[1] );
					assertThat( (byte[]) row[0] ).containsExactly( (byte) 1, (byte) 2 );
				} );
	}

	@Test
	void testNativeScalar(SessionFactoryScope scope) {
		checkIsolation( scope,
				session -> session.createNativeQuery( "select bytes from mutable_query_entity where id = 1", byte[].class )
						.setCacheable( true ).getSingleResult(),
				bytes -> bytes[0] = 99,
				bytes -> assertThat( bytes ).containsExactly( (byte) 1, (byte) 2 ) );
	}

	@ParameterizedTest
	@EnumSource(MutableAttribute.class)
	void testNull(MutableAttribute attribute, SessionFactoryScope scope) {
		checkIsolation( scope,
				session -> session.createQuery(
						"select e." + attribute.property + " from MutableEntity e where e.id = 2", Object.class )
						.setCacheable( true ).getSingleResult(),
				value -> {}, value -> assertThat( value ).isNull() );
	}

	private static <T> void checkIsolation(
			SessionFactoryScope scope,
			Function<Session, T> query,
			Consumer<T> mutate,
			Consumer<T> check) {
		scope.getSessionFactory().getCache().evictQueryRegions();
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();

		final T miss = scope.fromSession( query::apply );
		check.accept( miss );
		// Mutate only after the session is closed, so there is no database update.
		mutate.accept( miss );
		final T hit = scope.fromSession( query::apply );
		check.accept( hit );
		mutate.accept( hit );
		check.accept( scope.fromSession( query::apply ) );

		assertThat( statistics.getQueryCacheMissCount() ).isEqualTo( 1 );
		assertThat( statistics.getQueryCachePutCount() ).isEqualTo( 1 );
		assertThat( statistics.getQueryCacheHitCount() ).isEqualTo( 2 );
		assertThat( statistics.getPrepareStatementCount() ).isEqualTo( 1 );

		// Check the stored database state as well, without allowing a cache hit.
		scope.getSessionFactory().getCache().evictQueryRegions();
		check.accept( scope.fromSession( query::apply ) );
	}

	enum MutableAttribute {
		BYTES( "bytes", value -> ( (byte[]) value )[0] = 99,
				value -> assertThat( (byte[]) value ).containsExactly( (byte) 1, (byte) 2 ) ),
		CHARS( "chars", value -> ( (char[]) value )[0] = 'Z',
				value -> assertThat( (char[]) value ).containsExactly( 'a', 'b' ) ),
		NUMBERS( "numbers", value -> ( (int[]) value )[0] = 99,
				value -> assertThat( (int[]) value ).containsExactly( 1, 2 ) ),
		WORDS( "words", value -> ( (String[]) value )[0] = "changed",
				value -> assertThat( (String[]) value ).containsExactly( "one", "two" ) ),
		DATE( "eventDate", value -> ( (Date) value ).setTime( 99000 ),
				value -> assertThat( ( (Date) value ).getTime() ).isEqualTo( 1000 ) ),
		CALENDAR( "eventCalendar", value -> ( (Calendar) value ).setTimeInMillis( 99000 ),
				value -> assertThat( ( (Calendar) value ).getTimeInMillis() ).isEqualTo( 1000 ) ),
		TIMESTAMP( "eventTimestamp", value -> ( (java.sql.Timestamp) value ).setNanos( 987654321 ),
				value -> assertThat( ( (java.sql.Timestamp) value ).getNanos() ).isZero() ),
		SERIALIZABLE( "serializedBox", value -> ( (TextBox) value ).text = "changed",
				value -> assertThat( ( (TextBox) value ).text ).isEqualTo( "original" ) ),
		CONVERTED_TEXT( "convertedText", value -> ( (TextBox) value ).text = "changed",
				value -> assertThat( ( (TextBox) value ).text ).isEqualTo( "original" ) ),
		CONVERTED_BYTES( "convertedBytes", value -> ( (BytesBox) value ).bytes[0] = 99,
				value -> assertThat( ( (BytesBox) value ).bytes ).containsExactly( (byte) 1, (byte) 2 ) ),
		DECODED_BYTES( "decodedBytes", value -> ( (BytesBox) value ).bytes[0] = 99,
				value -> assertThat( ( (BytesBox) value ).bytes ).containsExactly( (byte) 1, (byte) 2 ) );

		final String property;
		final Consumer<Object> mutate;
		final Consumer<Object> check;

		MutableAttribute(String property, Consumer<Object> mutate, Consumer<Object> check) {
			this.property = property;
			this.mutate = mutate;
			this.check = check;
		}
	}

	@Entity(name = "MutableEntity")
	@Table(name = "mutable_query_entity")
	public static class MutableEntity {
		@Id
		int id;
		byte[] bytes;
		char[] chars;
		int[] numbers;
		String[] words;
		@Temporal(TemporalType.TIMESTAMP)
		Date eventDate;
		@Temporal(TemporalType.TIMESTAMP)
		Calendar eventCalendar;
		java.sql.Timestamp eventTimestamp;
		TextBox serializedBox;
		@Convert(converter = TextConverter.class)
		TextBox convertedText;
		@Convert(converter = BytesConverter.class)
		BytesBox convertedBytes;
		@Convert(converter = BytesDecoder.class)
		BytesBox decodedBytes;

		public MutableEntity() {
		}

		MutableEntity(int id) {
			this.id = id;
		}
	}

	public static class TextBox implements Serializable {
		String text;

		TextBox(String text) {
			this.text = text;
		}
	}

	@Mutability(BytesBoxMutabilityPlan.class)
	public static class BytesBox implements Serializable {
		byte[] bytes;

		BytesBox(byte[] bytes) {
			this.bytes = bytes;
		}
	}

	public static class BytesBoxMutabilityPlan extends MutableMutabilityPlan<BytesBox> {
		@Override
		protected BytesBox deepCopyNotNull(BytesBox value) {
			return new BytesBox( value.bytes.clone() );
		}
	}

	@Converter
	public static class TextConverter implements AttributeConverter<TextBox, String> {
		@Override
		public String convertToDatabaseColumn(TextBox value) {
			return value == null ? null : value.text;
		}

		@Override
		public TextBox convertToEntityAttribute(String value) {
			return value == null ? null : new TextBox( value );
		}
	}

	@Converter
	public static class BytesConverter implements AttributeConverter<BytesBox, byte[]> {
		@Override
		public byte[] convertToDatabaseColumn(BytesBox value) {
			return value == null ? null : value.bytes;
		}

		@Override
		public BytesBox convertToEntityAttribute(byte[] value) {
			return value == null ? null : new BytesBox( value );
		}
	}

	@Converter
	public static class BytesDecoder implements AttributeConverter<BytesBox, byte[]> {
		@Override
		public byte[] convertToDatabaseColumn(BytesBox value) {
			return value == null ? null : flip( value.bytes.clone() );
		}

		@Override
		public BytesBox convertToEntityAttribute(byte[] value) {
			// A converter may modify its input before returning the domain value.
			return value == null ? null : new BytesBox( flip( value ) );
		}

		private static byte[] flip(byte[] bytes) {
			for ( int i = 0; i < bytes.length; i++ ) {
				bytes[i] = (byte) ~bytes[i];
			}
			return bytes;
		}
	}
}
