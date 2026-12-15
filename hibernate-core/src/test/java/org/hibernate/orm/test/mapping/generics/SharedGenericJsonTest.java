package org.hibernate.orm.test.mapping.generics;

import java.util.HashMap;
import java.util.Base64;
import java.util.Properties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.type.SqlTypes;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.type.internal.SharedGenericBasicType;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Native JSON applications retain Java views over the same raw document carrier.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
@DomainModel(annotatedClasses = {
		SharedGenericJsonTest.StringRow.class,
		SharedGenericJsonTest.Root.class,
		SharedGenericJsonTest.MapRow.class,
		SharedGenericJsonTest.ObjectRow.class,
		SharedGenericJsonTest.StringOnlyRoot.class,
		SharedGenericJsonTest.StringOnly.class,
		SharedGenericJsonTest.ConcreteRoot.class,
		SharedGenericJsonTest.ConcreteText.class,
		SharedGenericJsonTest.DtoRow.class
})
@ServiceRegistry(settings = {
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = CacheSettings.USE_QUERY_CACHE, value = "true")
})
@SessionFactory(generateStatistics = true, useCollectingStatementObserver = true)
class SharedGenericJsonTest {
	private static final String DOCUMENT = "{\"book\":\"2\"}";

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var map = new MapRow();
			map.id = 1L;
			map.payload = new HashMap<>( Map.of( "book", "1" ) );
			session.persist( map );
			final var string = new StringRow();
			string.id = 2L;
			string.payload = DOCUMENT;
			session.persist( string );
			final var object = new ObjectRow();
			object.id = 3L;
			object.payload = Map.of( "book", "3" );
			session.persist( object );
			final var only = new StringOnly();
			only.id = 4L;
			only.payload = DOCUMENT;
			only.label = "42";
			session.persist( only );
			final var concrete = new ConcreteRoot<Object>();
			concrete.id = 5L;
			concrete.payload = Map.of( "book", "root" );
			session.persist( concrete );
			final var concreteText = new ConcreteText();
			concreteText.id = 6L;
			concreteText.payload = DOCUMENT;
			session.persist( concreteText );
			final var dto = new DtoRow();
			dto.id = 7L;
			dto.payload = new Payload();
			dto.payload.book = "dto";
			session.persist( dto );
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	@SuppressWarnings("unchecked")
	void mutableObjectAndDtoViews(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			((Map<String, String>) session.find( ObjectRow.class, 3L ).payload).put( "changed", "yes" );
			session.find( DtoRow.class, 7L ).payload.book = "changed";
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.inTransaction( session -> {
			assertThat( (Map<String, String>) session.find( ObjectRow.class, 3L ).payload ).containsEntry( "changed", "yes" );
			assertThat( session.find( DtoRow.class, 7L ).payload.book ).isEqualTo( "changed" );
			assertThat( session.createSelectionQuery(
					"select e.payload from JsonGenericRoot e where e.id = 7", Object.class
			).getSingleResult() ).isEqualTo( Map.of( "book", "changed" ) );
		} );
	}

	@Test
	void concreteRootRetainsItsOwnView(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.find( ConcreteRoot.class, 5L ).payload ).isEqualTo( Map.of( "book", "root" ) );
			assertThat( session.find( ConcreteText.class, 6L ).payload ).contains( "\"book\"", "\"2\"" );
			assertThat( session.createSelectionQuery(
					"select e.payload from ConcreteJsonRoot e where e.id = 6", Object.class
			).getSingleResult() ).isEqualTo( Map.of( "book", "2" ) );
		} );
	}

	@Test
	void readsAnExistingBaselineRawDocument(SessionFactoryScope scope) throws IOException {
		final var fixture = new Properties();
		try ( var input = getClass().getResourceAsStream( "legacy-generic-encodings.properties" ) ) {
			assertThat( input ).isNotNull();
			fixture.load( input );
		}
		assertThat( fixture.getProperty( "main.json.string.document.bytes" ) )
				.isEqualTo( fixture.getProperty( "original.json.string.document.bytes" ) );
		final var document = new String(
				Base64.getDecoder().decode( fixture.getProperty( "main.json.string.document.bytes" ) ),
				StandardCharsets.UTF_8
		);
		final var attribute = (BasicValuedMapping) scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( StringRow.class ).findAttributeMapping( "payload" );
		final var raw = ((SharedGenericBasicType<?>) attribute.getJdbcMapping()).getStorageMapping();
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement( "insert into JsonGenericString (id,payload) values (8,?)" ) ) {
				raw.getJdbcValueBinder().bind( statement, document, 1, session.unwrap( SessionImplementor.class ) );
				statement.executeUpdate();
			}
		} ) );
		scope.inTransaction( session -> {
			assertThat( session.find( StringRow.class, 8L ).payload ).contains( "\"book\"", "\"2\"" );
			assertThat( session.createSelectionQuery(
					"select e.payload from JsonGenericRoot e where e.id=8", Object.class
			).getSingleResult() ).isEqualTo( Map.of( "book", "2" ) );
		} );
	}

	@Test
	void entityAndScalarViews(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.find( StringRow.class, 2L ).payload ).contains( "\"book\"", "\"2\"" );
			assertThat( session.find( Root.class, 1L ).payload ).isEqualTo( Map.of( "book", "1" ) );
			assertThat( session.createSelectionQuery(
					"select e.payload from JsonGenericRoot e where e.id = 2", Object.class
			).getSingleResult() ).isEqualTo( Map.of( "book", "2" ) );
			assertThat( session.createSelectionQuery(
					"select e.payload from JsonGenericString e where e.id = 2", String.class
			).getSingleResult() ).contains( "\"book\"", "\"2\"" );
			assertThat( session.createSelectionQuery(
					"select treat(e as JsonGenericString).payload from JsonGenericRoot e where e.id = 2", String.class
			).getSingleResult() ).contains( "\"book\"", "\"2\"" );
		} );
	}

	@Test
	void jsonNullAndSqlNull(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( StringRow.class, 2L ).payload = "null" );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.inTransaction( session -> {
			assertThat( session.find( StringRow.class, 2L ).payload ).isEqualTo( "null" );
			assertThat( session.createSelectionQuery(
					"select e.payload from JsonGenericRoot e where e.id = 2", Object.class
			).getSingleResult() ).isNull();
			session.find( StringRow.class, 2L ).payload = null;
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.inTransaction( session -> assertThat( session.find( StringRow.class, 2L ).payload ).isNull() );
	}

	@Test
	void mutableCacheAndRootQueryCache(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( MapRow.class, 1L ).payload.put( "changed", "yes" ) );
		scope.inTransaction( session -> assertThat( session.find( MapRow.class, 1L ).payload )
				.containsEntry( "changed", "yes" ) );
		assertThat( scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() ).isPositive();
		final var first = rootPayload( scope );
		final var second = rootPayload( scope );
		assertThat( first ).isNotSameAs( second );
		first.clear();
		assertThat( rootPayload( scope ) ).containsEntry( "changed", "yes" );
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isPositive();
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.inTransaction( session -> assertThat( session.find( MapRow.class, 1L ).payload )
				.containsEntry( "changed", "yes" ) );
	}

	@SuppressWarnings("unchecked")
	private Map<String, String> rootPayload(SessionFactoryScope scope) {
		return scope.fromTransaction( session -> (Map<String, String>) session.createSelectionQuery(
				"select e.payload from JsonGenericRoot e where e.id = 1", Object.class
		).setCacheable( true ).getSingleResult() );
	}

	@Test
	void concreteMutationAndConflictingRootMutation(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update JsonGenericString e set e.payload = :value where e.id = 2"
		).setParameter( "value", "{\"book\":\"changed\"}" ).executeUpdate() ).isEqualTo( 1 ) );
		scope.getCollectingStatementObserver().clear();
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery(
				"update JsonGenericRoot e set e.payload = :value"
		).setParameter( "value", DOCUMENT ).executeUpdate() ) ).isInstanceOf( IllegalArgumentException.class );
		assertThat( scope.getCollectingStatementObserver().getSqlQueries() ).isEmpty();
	}

	@Test
	void javaCompatibleAssignmentWithDifferentEncodingsRejects(SessionFactoryScope scope) {
		scope.getCollectingStatementObserver().clear();
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery(
				"update JsonStringOnlyRoot e set e.payload = :value"
		).setParameter( "value", DOCUMENT ).executeUpdate() ) )
				.isInstanceOf( IllegalArgumentException.class ).hasMessageContaining( "document encodings" );
		assertThat( scope.getCollectingStatementObserver().getSqlQueries() ).isEmpty();
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update JsonStringOnlyRoot e set e.payload = :value"
		).setParameter( "value", null ).executeUpdate() ).isEqualTo( 1 ) );
	}

	@Test
	void parametersLiteralsAndReusedOccurrences(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.inTransaction( session -> {
				assertThat( session.createSelectionQuery(
						"select e.id from JsonGenericString e where e.payload = :value", Long.class
				).setParameter( "value", DOCUMENT ).getResultList() ).containsExactly( 2L );
				assertThat( session.createSelectionQuery(
						"select e.id from JsonGenericRoot e where e.id = 2 and e.payload = :value", Long.class
				).setParameter( "value", Map.of( "book", "2" ) ).getResultList() ).containsExactly( 2L );
				final var flags = session.createSelectionQuery(
						"select case when r.payload = :value then true else false end, "
								+ "case when s.payload = :value then true else false end "
								+ "from JsonGenericRoot r, JsonGenericString s where r.id = 2 and s.id = 2", Object[].class
				).setParameter( "value", DOCUMENT ).getSingleResult();
				assertThat( flags ).containsExactly( false, true );
				final var listFlags = session.createSelectionQuery(
						"select case when r.payload in (:values) then true else false end, "
								+ "case when s.payload in (:values) then true else false end "
								+ "from JsonGenericRoot r, JsonGenericString s where r.id = 2 and s.id = 2", Object[].class
				).setParameterList( "values", List.of( DOCUMENT, "{\"book\":\"missing\"}" ) ).getSingleResult();
				assertThat( listFlags ).containsExactly( false, true );
				assertThat( session.createSelectionQuery(
						"select e.id from JsonGenericRoot e where e.id = 2 and e.payload = '{\"book\":\"2\"}'", Long.class
				).getResultList() ).isEmpty();

				assertThat( session.createSelectionQuery(
						"select e.id from JsonGenericString e where e.payload = '{\"book\":\"2\"}'", Long.class
				).getResultList() ).containsExactly( 2L );
			} );
		}
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createSelectionQuery(
				"select e.id from JsonGenericString e where e.payload = :value", Long.class
		).setParameter( "value", Map.of( "book", "2" ) ).getResultList() ) )
				.isInstanceOf( IllegalArgumentException.class );
	}

	@Test
	void originalInputSurvivesAnOrdinaryStringContextsCoercion(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( ObjectRow.class, 3L ).payload = 42 );
		for ( int i = 0; i < 3; i++ ) {
			final Object input = i == 1 ? "42" : 42;
			scope.inTransaction( session -> {
				final var builder = session.getCriteriaBuilder();
				final var criteria = builder.createQuery( Object[].class );
				final var ordinary = criteria.from( StringOnly.class );
				final var json = criteria.from( Root.class );
				final var value = builder.parameter( String.class, "value" );
				criteria.multiselect(
						builder.<Boolean>selectCase().when( builder.equal( ordinary.get( "label" ), value ), true ).otherwise( false ),
						builder.<Boolean>selectCase().when( builder.equal( json.get( "payload" ), value ), true ).otherwise( false )
				);
				criteria.where( builder.equal( ordinary.get( "id" ), 4L ), builder.equal( json.get( "id" ), 3L ) );
				final var selection = session.createSelectionQuery( criteria );
				assertThat( selection.getParameter( "value" ).getParameterType() ).isEqualTo( String.class );
				assertThat( selection.setParameter( "value", input ).setCacheable( true ).getSingleResult() )
						.containsExactly( true, input instanceof Integer );
				final Object rebound = input instanceof Integer ? "42" : 42;
				assertThat( selection.setParameter( "value", rebound ).getSingleResult() )
						.containsExactly( true, rebound instanceof Integer );
			} );
		}
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isPositive();
	}

	@Test
	void nonSerializableDtoParameterUsesTheExistingRelationalCacheKey(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.inTransaction( session -> {
				final var value = new Payload();
				value.book = "dto";
				assertThat( session.createSelectionQuery(
						"select e.id from JsonGenericDto e where e.payload = :value", Long.class
				).setParameter( "value", value ).setCacheable( true ).getResultList() ).containsExactly( 7L );
			} );
		}
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isPositive();
	}

	@Test
	void mapTextOperationRequiresDecoding(SessionFactoryScope scope) {
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createSelectionQuery(
				"select upper(e.payload) from JsonGenericMap e", String.class
		).getResultList() ) ).isInstanceOf( IllegalArgumentException.class );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonValue.class)
	void nativeDocumentOperation(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createSelectionQuery(
				"select json_value(e.payload, '$.book') from JsonGenericRoot e where e.id = 2", String.class
		).getSingleResult() ).isEqualTo( "2" ) );
	}

	@Entity(name = "JsonGenericRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	abstract static class Root<T> {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		T payload;
	}

	@Entity(name = "JsonGenericString")
	static class StringRow extends Root<String> {
	}

	@Entity(name = "JsonGenericMap")
	static class MapRow extends Root<Map<String, String>> {
	}

	@Entity(name = "JsonGenericObject")
	static class ObjectRow extends Root<Object> {
	}
	@Entity(name = "JsonStringOnlyRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class StringOnlyRoot<T> {
		@Id
		Long id;
		String label;
		@JdbcTypeCode(SqlTypes.JSON)
		T payload;
	}

	@Entity(name = "JsonStringOnly")
	static class StringOnly extends StringOnlyRoot<String> {
	}

	@Entity(name = "ConcreteJsonRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	static class ConcreteRoot<T> {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		T payload;
	}

	@Entity(name = "ConcreteJsonText")
	static class ConcreteText extends ConcreteRoot<String> {
	}

	@Entity(name = "JsonGenericDto")
	static class DtoRow extends Root<Payload> {
	}

	public static class Payload {
		public String book;

		@Override
		public boolean equals(Object other) {
			return other instanceof Payload payload && Objects.equals( book, payload.book );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( book );
		}
	}

}
