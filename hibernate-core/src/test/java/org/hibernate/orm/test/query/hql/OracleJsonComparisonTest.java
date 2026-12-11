package org.hibernate.orm.test.query.hql;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.LongStream;

import org.hibernate.JDBCException;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.type.internal.OracleOsonJdbcType;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.java.StringJavaType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Structural JSON comparisons retain SQL null semantics on Oracle.
///
/// @author Steve Ebersole
@RequiresDialect(OracleDialect.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-21270")
@DomainModel(annotatedClasses = {OracleJsonComparisonTest.Document.class, OracleJsonComparisonTest.SecondaryDocument.class})
@SessionFactory
@ServiceRegistry(settings = @Setting(name = AvailableSettings.DIALECT_NATIVE_PARAM_MARKERS, value = "true"))
public class OracleJsonComparisonTest {
	private static final String DOCUMENT_WITH_JSON_NULL = "{\"value\":null}";

	/// Exercise fallback JSON binding, positional markers, and list padding together.
	///
	/// @author Steve Ebersole
	@ServiceRegistry(settings = {
			@Setting(name = DialectSpecificSettings.ORACLE_OSON_DISABLED, value = "true"),
			@Setting(name = AvailableSettings.DIALECT_NATIVE_PARAM_MARKERS, value = "false"),
			@Setting(name = AvailableSettings.IN_CLAUSE_PARAMETER_PADDING, value = "true")
	})
	public static class Utf8WithPadding extends OracleJsonComparisonTest {
	}

	/// Exercise the OSON JDBC type's UTF-8 fallback with a mapper without OSON support.
	///
	/// @author Steve Ebersole
	@ServiceRegistry(settings = {
			@Setting(name = AvailableSettings.JSON_FORMAT_MAPPER, value = "jsonb"),
			@Setting(name = AvailableSettings.DIALECT_NATIVE_PARAM_MARKERS, value = "true")
	})
	public static class Jsonb extends OracleJsonComparisonTest {
		@Override
		protected boolean bindsMapAsNativeOson(SessionFactoryScope scope) {
			// The mapper cannot write OSON, so even the OSON descriptor falls back to UTF-8 bytes
			return false;
		}
	}

	/// Whether the `plainMap` attribute is bound as native OSON rather than as serialized UTF-8 bytes.
	/// That requires the OSON descriptor, which is not used before Oracle 21, when OSON is disabled,
	/// or when JSON is explicitly stored as BLOB.
	protected boolean bindsMapAsNativeOson(SessionFactoryScope scope) {
		return documentMapping( scope, "plainMap" ).getJdbcMapping().getJdbcType() instanceof OracleOsonJdbcType;
	}

	@BeforeEach
	void seed(SessionFactoryScope scope) {
		insert( scope, 1, "{\"a\":1,\"nested\":{\"b\":2}}", "{ \"nested\":{\"b\":2}, \"a\":1.0 }" );
		insert( scope, 2, "{\"a\":2}", "{\"a\":3}" );
		insert( scope, 3, null, null );
		insert( scope, 4, DOCUMENT_WITH_JSON_NULL, DOCUMENT_WITH_JSON_NULL );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void structuralEquality(SessionFactoryScope scope) {
		assertIds( scope, "d.document=d.otherDocument", List.of( 1L, 4L ) );
		assertIds( scope, "d.document<>d.otherDocument", List.of( 2L ) );
		assertIds( scope, "not (d.document=d.otherDocument)", List.of( 2L ) );
		assertIds( scope, "d.document is not distinct from d.otherDocument", List.of( 1L, 3L, 4L ) );
		assertIds( scope, "d.document is distinct from d.otherDocument", List.of( 2L ) );
	}

	@Test
	void nullTruthTables(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( var operator : List.of( "=", "<>", "is distinct from", "is not distinct from" ) ) {
				final var predicate = "d.document " + operator + " :value";
				final var query = session.createQuery( "select case when " + predicate
						+ " then 'T' when not (" + predicate + ") then 'F' else 'U' end"
						+ " from OracleJsonDocument d order by d.id", String.class );
				final List<String> expected = switch ( operator ) {
					case "=" , "<>" -> List.of( "U", "U", "U", "U" );
					case "is distinct from" -> List.of( "T", "T", "F", "T" );
					default -> List.of( "F", "F", "T", "F" );
				};
				assertEquals( expected, query.setParameter( "value", null ).getResultList(), operator );
			}
		} );
	}

	@Test
	void oneNullOperand(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createQuery( "select case when d.document=:value then 'T'"
					+ " when not (d.document=:value) then 'F' else 'U' end"
					+ " from OracleJsonDocument d order by d.id", String.class );
			assertEquals( List.of( "F", "F", "U", "T" ), query.setParameter( "value", DOCUMENT_WITH_JSON_NULL ).getResultList() );
		} );
	}

	@Test
	void oneNullDistinctness(SessionFactoryScope scope) {
		insert( scope, 5, null, DOCUMENT_WITH_JSON_NULL );
		insert( scope, 6, DOCUMENT_WITH_JSON_NULL, null );
		assertIds( scope, "d.id>=5 and d.document is distinct from d.otherDocument", List.of( 5L, 6L ) );
		assertIds( scope, "d.id>=5 and d.document is not distinct from d.otherDocument", List.of() );
		assertIds( scope, "d.id>=5 and not (d.document<>d.otherDocument)", List.of() );
	}

	@Test
	void optionalParameterAndRebinding(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createQuery( "select d.id from OracleJsonDocument d"
					+ " where :value is null or d.document=:value order by d.id", Long.class );
			assertEquals( List.of( 1L, 2L, 3L, 4L ), query.setParameter( "value", null ).getResultList() );
			assertEquals( List.of( 1L ), query.setParameter( "value", "{\"nested\":{\"b\":2},\"a\":1e0}" ).getResultList() );
			assertEquals( List.of( 1L, 2L, 3L, 4L ), query.setParameter( "value", null ).getResultList() );
			assertEquals( List.of( 4L ), session.createQuery( "select d.id from OracleJsonDocument d"
					+ " where ?1=d.document", Long.class ).setParameter( 1, DOCUMENT_WITH_JSON_NULL ).getResultList() );
		} );
	}

	@Test
	void listTruthTables(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( boolean negated : List.of( false, true ) ) {
				final var predicate = "d.document " + (negated ? "not in" : "in") + " :values";
				final var query = session.createQuery( "select case when " + predicate
						+ " then 'T' when not (" + predicate + ") then 'F' else 'U' end"
						+ " from OracleJsonDocument d order by d.id", String.class );
				assertEquals( negated ? List.of( "F", "U", "U", "U" ) : List.of( "T", "U", "U", "U" ),
						query.setParameterList( "values", Arrays.asList( "{\"a\":1,\"nested\":{\"b\":2}}", null ) ).getResultList() );
				assertEquals( List.of( "U", "U", "U", "U" ),
						query.setParameterList( "values", Arrays.asList( (String) null ) ).getResultList() );
				assertEquals( negated ? List.of( "T", "T", "T", "T" ) : List.of( "F", "F", "F", "F" ),
						query.setParameterList( "values", List.of() ).getResultList() );
				assertEquals( negated ? List.of( "T", "T", "U", "F" ) : List.of( "F", "F", "U", "T" ),
						query.setParameterList( "values", List.of( DOCUMENT_WITH_JSON_NULL, DOCUMENT_WITH_JSON_NULL, DOCUMENT_WITH_JSON_NULL ) ).getResultList() );
			}
		} );
	}

	@Test
	void listGrouping(SessionFactoryScope scope) {
		assertIds( scope, "(d.document in (d.otherDocument) or d.id=3) and d.id<>4", List.of( 1L, 3L ) );
		assertIds( scope, "d.document not in (d.otherDocument) or d.id=3", List.of( 2L, 3L ) );
	}

	@Test
	void jsonValueKinds(SessionFactoryScope scope) {
		insert( scope, 5, "[1,2]", "[2,1]" );
		insert( scope, 6, "[1,2]", "[1,2,3]" );
		insert( scope, 7, "{\"value\":\"1\"}", "{\"value\":1}" );
		insert( scope, 8, "{\"value\":true}", "{\"value\":\"true\"}" );
		insert( scope, 9, "{}", "{\"missing\":null}" );
		insert( scope, 10, "{\"value\":1.0}", "{\"value\":1e0}" );
		assertIds( scope, "d.id>=5 and d.document=d.otherDocument", List.of( 10L ) );
		assertIds( scope, "d.id>=5 and d.document<>d.otherDocument", List.of( 5L, 6L, 7L, 8L, 9L ) );
	}

	@Test
	@RequiresDialect(value = OracleDialect.class, majorVersion = 21,
			comment = "Top-level JSON scalars require Oracle 21c or newer")
	void topLevelScalarComparisons(SessionFactoryScope scope) {
		insert( scope, 5, "null", "null" );
		insert( scope, 6, "\"1\"", "1" );
		insert( scope, 7, "true", "\"true\"" );
		insert( scope, 8, "1.0", "1e0" );
		insert( scope, 9, "false", "false" );
		assertIds( scope, "d.id>=5 and d.document=d.otherDocument", List.of( 5L, 8L, 9L ) );
		assertIds( scope, "d.id>=5 and d.document<>d.otherDocument", List.of( 6L, 7L ) );
		scope.inTransaction( session -> {
			final var values = List.of( "null", "\"1\"", "true", "1e0", "false" );
			for ( int i = 0; i < values.size(); i++ ) {
				for ( var predicate : List.of( "d.document=:value", ":value=d.document" ) ) {
					assertEquals( List.of( 5L + i ), session.createQuery(
							"select d.id from OracleJsonDocument d where " + predicate, Long.class )
							.setParameter( "value", values.get( i ) ).getResultList(), predicate );
				}
			}
		} );
	}

	@Test
	@RequiresDialect(value = OracleDialect.class, majorVersion = 21,
			comment = "Top-level JSON null requires Oracle 21c or newer")
	void topLevelJsonNullSemantics(SessionFactoryScope scope) {
		insert( scope, 5, "null", "null" );
		insert( scope, 6, null, "null" );
		insert( scope, 7, "null", null );
		assertIds( scope, "d.id>=5 and d.document is not distinct from d.otherDocument", List.of( 5L ) );
		assertIds( scope, "d.id>=5 and d.document is distinct from d.otherDocument", List.of( 6L, 7L ) );
		scope.inTransaction( session -> {
			final var query = session.createQuery( "select case when d.document=:value then 'T'"
					+ " when not (d.document=:value) then 'F' else 'U' end"
					+ " from OracleJsonDocument d where d.id>=5 order by d.id", String.class );
			assertEquals( List.of( "T", "U", "T" ), query.setParameter( "value", "null" ).getResultList() );
			assertEquals( List.of( "U", "U", "U" ), query.setParameter( "value", null ).getResultList() );
			final var optional = session.createQuery( "select d.id from OracleJsonDocument d"
					+ " where d.id>=5 and (:value is null or d.document=:value) order by d.id", Long.class );
			assertEquals( List.of( 5L, 6L, 7L ), optional.setParameter( "value", null ).getResultList() );
			assertEquals( List.of( 5L, 7L ), optional.setParameter( "value", "null" ).getResultList() );
			assertEquals( List.of( 5L, 6L, 7L ), optional.setParameter( "value", null ).getResultList() );
			assertEquals( List.of( 5L, 7L ), session.createQuery(
						"select d.id from OracleJsonDocument d where d.document=?1 order by d.id", Long.class )
						.setParameter( 1, "null" ).getResultList() );
			final var builder = session.getCriteriaBuilder();
			final var criteria = builder.createQuery( Long.class );
			final var root = criteria.from( Document.class );
			final var value = builder.parameter( String.class, "value" );
			criteria.select( root.get( "id" ) ).where( builder.equal( value, root.get( "document" ) ) )
					.orderBy( builder.asc( root.get( "id" ) ) );
			assertEquals( List.of( 5L, 7L ), session.createQuery( criteria ).setParameter( value, "null" ).getResultList() );
			for ( boolean negated : List.of( false, true ) ) {
				final var predicate = "d.document " + (negated ? "not in" : "in") + " :values";
				assertEquals( List.of( negated ? "F" : "T", "U", negated ? "F" : "T" ), session.createQuery(
						"select case when " + predicate + " then 'T' when not (" + predicate
								+ ") then 'F' else 'U' end from OracleJsonDocument d where d.id>=5 order by d.id", String.class )
						.setParameterList( "values", Arrays.asList( "null", null ) ).getResultList() );
			}
		} );
	}

	@Test
	void largeDocuments(SessionFactoryScope scope) {
		final var json = "{\"text\":\"" + "x".repeat( 40000 ) + "\"}";
		insert( scope, 5, json, json );
		scope.inTransaction( session -> assertEquals( List.of( 5L ), session.createQuery(
				"select d.id from OracleJsonDocument d where d.document=:value", Long.class )
				.setParameter( "value", json ).getResultList() ) );
		final var other = "{\"text\":\"" + "x".repeat( 39999 ) + "y\"}";
		scope.inTransaction( session -> assertEquals( List.of(), session.createQuery(
				"select d.id from OracleJsonDocument d where d.document=:value", Long.class )
				.setParameter( "value", other ).getResultList() ) );
		assertIds( scope, "d.id=5 and d.document is not distinct from d.otherDocument", List.of( 5L ) );
	}

	/// A temporary LOB which was created for the parameter must stay usable while rows are fetched,
	/// and must be freed along with the statement.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void largeDocumentWhileFetching(SessionFactoryScope scope) {
		final var json = "{\"text\":\"" + "x".repeat( 40000 ) + "\"}";
		for ( long id = 5; id < 30; id++ ) {
			insert( scope, id, json, json );
		}
		final var expected = LongStream.range( 5, 30 ).boxed().toList();
		final var hql = "select d.id from OracleJsonDocument d where d.document=:value order by d.id";
		scope.inTransaction( session -> {
			final var registry = session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry();
			final var scrolled = new ArrayList<Long>();
			try ( var results = session.createQuery( hql, Long.class )
					.setParameter( "value", json ).setFetchSize( 2 ).scroll() ) {
				while ( results.next() ) {
					scrolled.add( results.get() );
				}
			}
			assertEquals( expected, scrolled );
			assertFalse( registry.hasRegisteredResources() );
			try ( var results = session.createQuery( hql, Long.class )
					.setParameter( "value", json ).setFetchSize( 2 ).getResultStream() ) {
				assertEquals( expected, results.toList() );
			}
			assertFalse( registry.hasRegisteredResources() );
		} );
	}

	@Test
	void byteBoundaryRoundTrips(SessionFactoryScope scope) {
		long id = 5;
		for ( boolean multibyte : List.of( false, true ) ) {
			for ( int byteCount : List.of( 32766, 32767, 32768 ) ) {
				final var json = boundaryJson( byteCount, multibyte );
				assertEquals( byteCount, json.getBytes( StandardCharsets.UTF_8 ).length );
				final var document = new Document();
				document.id = id++;
				document.document = json;
				scope.inTransaction( session -> session.persist( document ) );
				scope.inTransaction( session -> {
					assertEquals( json, session.find( Document.class, document.id ).document );
					assertEquals( List.of( document.id ), session.createQuery(
							"select d.id from OracleJsonDocument d where d.document in :values", Long.class )
							.setParameterList( "values", List.of( json ) ).getResultList() );
				} );
				final var updated = "{\"text\":\"changed" + "é".repeat( 20000 ) + "\"}";
				scope.inTransaction( session -> session.find( Document.class, document.id ).document = updated );
				scope.inTransaction( session -> {
					assertEquals( updated, session.find( Document.class, document.id ).document );
					assertEquals( List.of( document.id ), session.createQuery(
							"select d.id from OracleJsonDocument d where d.id=:id"
									+ " and (:value is null or d.document=:value)", Long.class )
							.setParameter( "id", document.id ).setParameter( "value", updated ).getResultList() );
				} );
			}
		}
	}

	@Test
	void largeMapRoundTrip(SessionFactoryScope scope) {
		final var document = new Document();
		document.id = 5;
		document.plainMap = Map.of( "text", "é".repeat( 20000 ) );
		scope.inTransaction( session -> session.persist( document ) );
		scope.inTransaction( session -> {
			assertEquals( document.plainMap, session.find( Document.class, 5L ).plainMap );
			assertEquals( List.of( 5L ), session.createQuery(
					"select d.id from OracleJsonDocument d where d.plainMap=:value", Long.class )
					.setParameter( "value", document.plainMap ).getResultList() );
		} );
		final var updated = Map.of( "text", "changed" + "é".repeat( 20000 ) );
		scope.inTransaction( session -> assertEquals( 1, session.createMutationQuery(
				"update OracleJsonDocument d set d.plainMap=:value where d.id=5" )
				.setParameter( "value", updated ).executeUpdate() ) );
		scope.inTransaction( session -> assertEquals( updated, session.find( Document.class, 5L ).plainMap ) );
	}

	@Test
	void namedCallableBinding(SessionFactoryScope scope) {
		final var json = boundaryJson( 40000, true );
		insert( scope, 5, json, json );
		scope.inTransaction( session -> {
			final var mapping = (BasicValuedModelPart) session.getSessionFactory().getMappingMetamodel()
					.getEntityDescriptor( Document.class ).findAttributeMapping( "document" );
			final var binder = mapping.getJdbcMapping().getJdbcType().getBinder( StringJavaType.INSTANCE );
			session.doWork( connection -> {
				try ( var statement = connection.prepareCall(
						"begin select case when json_equal(document,:value error on error) then 1 else 0 end"
								+ " into :result from oracle_json_comparison where id=5; end;" ) ) {
					final List<String> calls = new ArrayList<>();
					final var recording = recording( CallableStatement.class, statement, calls );
					for ( var value : Arrays.asList( "{}", json, null, json ) ) {
						calls.clear();
						binder.bind( recording, value, "value", session );
						assertEquals(
								List.of( value == null ? "setNull" : json.equals( value ) ? "setBlob(Blob)" : "setBytes" ),
								calls
						);
						statement.registerOutParameter( "result", Types.INTEGER );
						statement.execute();
						assertEquals( json.equals( value ) ? 1 : 0, statement.getInt( "result" ) );
					}
					final var mapMapping = (BasicValuedModelPart) session.getSessionFactory().getMappingMetamodel()
							.getEntityDescriptor( Document.class ).findAttributeMapping( "plainMap" );
					final var mapBinder = mapMapping.getJdbcMapping().getJdbcValueBinder();
					final var map = Map.of( "text", json.substring( "{\"text\":\"".length(), json.length() - "\"}".length() ) );
					for ( var value : Arrays.asList( Map.of(), map, null, map ) ) {
						calls.clear();
						mapBinder.bind( recording, value, "value", session );
						assertEquals(
								List.of( value == null ? "setNull"
										: bindsMapAsNativeOson( scope ) ? "setObject"
										: map.equals( value ) ? "setBlob(Blob)" : "setBytes" ),
								calls
						);
						statement.execute();
						assertEquals( map.equals( value ) ? 1 : 0, statement.getInt( "result" ) );
					}
				}
			} );
		} );
	}

	@Test
	void binderTransport(SessionFactoryScope scope) {
		final var documentBinder = documentMapping( scope, "document" ).getJdbcMapping().getJdbcType()
				.getBinder( StringJavaType.INSTANCE );
		long id = 100;
		for ( boolean multibyte : List.of( false, true ) ) {
			for ( int byteCount : List.of( 32766, 32767, 32768, 1 << 20 ) ) {
				final var json = boundaryJson( byteCount, multibyte );
				final var nonDirect = byteCount > 32767 ? "setBlob(Blob)" : "setBytes";
				final Function<Document, Object> document = d -> d.document;
				assertTransport( scope, id++, "document", documentBinder, json, ParameterContext.DIRECT_COLUMN_VALUE, "setBytes", document );
				assertTransport( scope, id++, "document", documentBinder, json, ParameterContext.OTHER, nonDirect, document );
				assertTransport( scope, id++, "document", documentBinder, json, null, nonDirect, document );
			}
		}
		assertTransport( scope, id++, "document", documentBinder, null, ParameterContext.DIRECT_COLUMN_VALUE, "setNull", d -> d.document );

		@SuppressWarnings("unchecked")
		final var mapBinder = (ValueBinder<Object>) documentMapping( scope, "plainMap" ).getJdbcMapping().getJdbcValueBinder();
		for ( int length : List.of( 1000, 40000 ) ) {
			final var map = Map.of( "text", "x".repeat( length ) );
			final var nonDirect = bindsMapAsNativeOson( scope ) ? "setObject" : length > 32767 ? "setBlob(Blob)" : "setBytes";
			final var direct = bindsMapAsNativeOson( scope ) ? "setObject" : "setBytes";
			final Function<Document, Object> plainMap = d -> d.plainMap;
			assertTransport( scope, id++, "plain_map", mapBinder, map, ParameterContext.DIRECT_COLUMN_VALUE, direct, plainMap );
			assertTransport( scope, id++, "plain_map", mapBinder, map, ParameterContext.OTHER, nonDirect, plainMap );
			assertTransport( scope, id++, "plain_map", mapBinder, map, null, nonDirect, plainMap );
		}
	}

	@Test
	void statelessUpsertLargeDocument(SessionFactoryScope scope) {
		for ( int length : List.of( 40000, 50000 ) ) {
			final var document = new Document();
			document.id = 5;
			document.document = "{\"text\":\"" + "x".repeat( length ) + "\"}";
			document.plainMap = Map.of( "text", "y".repeat( length ) );
			// The first iteration inserts the row, the second one updates it
			scope.inStatelessTransaction( session -> session.upsert( document ) );
			scope.inTransaction( session -> {
				final var loaded = session.find( Document.class, 5L );
				assertEquals( document.document, loaded.document );
				assertEquals( document.plainMap, loaded.plainMap );
			} );
		}
	}

	@Test
	void secondaryTableUpdateLargeDocument(SessionFactoryScope scope) {
		final var json = "{\"text\":\"" + "x".repeat( 40000 ) + "\"}";
		scope.inTransaction( session -> {
			final var document = new SecondaryDocument();
			document.id = 1;
			document.document = "{}";
			session.persist( document );
		} );
		scope.inTransaction( session -> session.find( SecondaryDocument.class, 1L ).document = json );
		scope.inTransaction( session -> assertEquals( json, session.find( SecondaryDocument.class, 1L ).document ) );
	}

	private static BasicValuedModelPart documentMapping(SessionFactoryScope scope, String attribute) {
		return (BasicValuedModelPart) scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( Document.class ).findAttributeMapping( attribute );
	}

	/// Binds the value to a real statement and verifies which JDBC setter the binder chose,
	/// whether a temporary LOB was registered for cleanup, and that the value was stored.
	/// A `null` context uses the binding method without context.
	private static <T> void assertTransport(
			SessionFactoryScope scope,
			long id,
			String column,
			ValueBinder<T> binder,
			T value,
			ParameterContext context,
			String expectedSetter,
			Function<Document, Object> attribute) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement(
					"insert into oracle_json_comparison (id," + column + ") values (?,?)" ) ) {
				final List<String> calls = new ArrayList<>();
				final var recording = recording( PreparedStatement.class, statement, calls );
				statement.setLong( 1, id );
				if ( context == null ) {
					binder.bind( recording, value, 2, session );
				}
				else {
					binder.bind( recording, value, 2, session, context );
				}
				assertEquals( List.of( expectedSetter ), calls );
				assertEquals(
						"setBlob(Blob)".equals( expectedSetter ),
						session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry().hasRegisteredResources()
				);
				assertEquals( 1, statement.executeUpdate() );
			}
		} ) );
		scope.inTransaction( session -> assertEquals( value, attribute.apply( session.find( Document.class, id ) ) ) );
	}

	/// Wraps a real statement to record the setters used to bind parameter values.
	private static <S extends Statement> S recording(Class<S> type, S statement, List<String> calls) {
		return type.cast( Proxy.newProxyInstance(
				OracleJsonComparisonTest.class.getClassLoader(),
				new Class<?>[] { type },
				(proxy, method, args) -> {
					final var name = method.getName();
					if ( name.startsWith( "set" ) && args != null && args.length > 1 ) {
						calls.add( "setBlob".equals( name )
								? args[1] instanceof Blob ? "setBlob(Blob)" : "setBlob(stream)"
								: name );
					}
					try {
						return method.invoke( statement, args );
					}
					catch (InvocationTargetException e) {
						throw e.getCause();
					}
				}
		) );
	}

	private static String boundaryJson(int byteCount, boolean multibyte) {
		final int payloadBytes = byteCount - "{\"text\":\"\"}".length();
		final var text = multibyte ? "é".repeat( payloadBytes / 2 ) + (payloadBytes % 2 == 0 ? "" : "x")
				: "x".repeat( payloadBytes );
		return "{\"text\":\"" + text + "\"}";
	}

	@Test
	void largeList(SessionFactoryScope scope) {
		final List<String> values = new ArrayList<>();
		// Exceed the 19c/21c IN-item threshold, even when run on a newer Oracle server.
		for ( int i = 0; i < 1001; i++ ) {
			values.add( "{\"a\":" + i + "}" );
		}
		scope.inTransaction( session -> assertEquals( List.of( 2L ), session.createQuery(
				"select d.id from OracleJsonDocument d where d.document in :values", Long.class )
				.setParameterList( "values", values ).getResultList() ) );
	}

	@Test
	void criteriaComparisons(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var criteria = builder.createQuery( Long.class );
			final var root = criteria.from( Document.class );
			final var value = builder.parameter( String.class, "value" );
			criteria.select( root.get( "id" ) ).where( builder.equal( value, root.get( "document" ) ) );
			assertEquals( List.of( 4L ), session.createQuery( criteria ).setParameter( value, DOCUMENT_WITH_JSON_NULL ).getResultList() );
		} );
	}

	@Test
	void scalarAndLobControls(SessionFactoryScope scope) {
		assertIds( scope, "json_value(d.document, '$.a' returning integer)=2", List.of( 2L ) );
		assertIds( scope, "d.binary=d.otherBinary", List.of( 1L, 2L, 3L, 4L ) );
		assertIds( scope, "d.binary is distinct from d.otherBinary", List.of() );
	}

	@Test
	void booleanProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( List.of( true, false ), session.createQuery(
				"select d.document=d.otherDocument from OracleJsonDocument d where d.id<3 order by d.id",
				Boolean.class ).getResultList() ) );
	}

	@Test
	void malformedJsonRaisesError(SessionFactoryScope scope) {
		// Cast the malformed text to a BLOB so the database, rather than the JSON mapper,
		// evaluates it. Use an independent transaction because the expected error aborts it.
		assertThrows( JDBCException.class, () -> scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var criteria = builder.createQuery( Long.class );
			final var root = criteria.from( Document.class );
			criteria.select( root.get( "id" ) ).where( builder.and(
					builder.equal( root.get( "id" ), 1L ),
					builder.equal( root.get( "document" ), builder.sql(
							"to_blob(utl_raw.cast_to_raw(?))", String.class, builder.literal( "[}" ) ) ) ) );
			session.createQuery( criteria ).getResultList();
		} ) );
	}

	private static void assertIds(SessionFactoryScope scope, String predicate, List<Long> expected) {
		scope.inTransaction( session -> assertEquals( expected, session.createQuery(
				"select d.id from OracleJsonDocument d where " + predicate + " order by d.id", Long.class )
				.getResultList(), predicate ) );
	}

	private static void insert(SessionFactoryScope scope, long id, String json, String otherJson) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement(
					"insert into oracle_json_comparison (id,document,other_document,binary_value,other_binary) values (?,?,?,?,?)" ) ) {
				statement.setLong( 1, id );
				for ( int i = 0; i < 2; i++ ) {
					final var value = i == 0 ? json : otherJson;
					if ( value == null ) {
						statement.setNull( i + 2, Types.BLOB );
					}
					else {
						statement.setBlob( i + 2, new ByteArrayInputStream( value.getBytes( StandardCharsets.UTF_8 ) ) );
					}
				}
				statement.setBytes( 4, new byte[] { 1, 2 } );
				statement.setBytes( 5, new byte[] { 1, 2 } );
				statement.executeUpdate();
			}
		} ) );
	}

	@Entity(name = "OracleJsonDocument")
	@Table(name = "oracle_json_comparison")
	static class Document {
		@Id
		long id;
		@JdbcTypeCode(SqlTypes.JSON)
		String document;
		@JdbcTypeCode(SqlTypes.JSON)
		@Column(name = "other_document")
		String otherDocument;
		@JdbcTypeCode(SqlTypes.JSON)
		@Column(name = "plain_map")
		Map<String, String> plainMap;
		@Lob
		@Column(name = "binary_value")
		byte[] binary;
		@Lob
		@Column(name = "other_binary")
		byte[] otherBinary;
	}

	@Entity(name = "OracleSecondaryJsonDocument")
	@Table(name = "oracle_json_primary")
	@SecondaryTable(name = "oracle_json_secondary")
	static class SecondaryDocument {
		@Id
		long id;
		@JdbcTypeCode(SqlTypes.JSON)
		@Column(table = "oracle_json_secondary")
		String document;
	}
}
