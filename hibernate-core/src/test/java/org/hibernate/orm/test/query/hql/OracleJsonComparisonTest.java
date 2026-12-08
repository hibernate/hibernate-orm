package org.hibernate.orm.test.query.hql;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.hibernate.JDBCException;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.java.StringJavaType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Structural JSON comparisons retain SQL null semantics on Oracle.
///
/// @author Steve Ebersole
@RequiresDialect(OracleDialect.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-21270")
@DomainModel(annotatedClasses = OracleJsonComparisonTest.Document.class)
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
		assertIds( scope, "d.id=5 and d.document is not distinct from d.otherDocument", List.of( 5L ) );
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
					for ( var value : Arrays.asList( "{}", json, null, json ) ) {
						binder.bind( statement, value, "value", session );
						statement.registerOutParameter( "result", Types.INTEGER );
						statement.execute();
						assertEquals( json.equals( value ) ? 1 : 0, statement.getInt( "result" ) );
					}
					final var mapMapping = (BasicValuedModelPart) session.getSessionFactory().getMappingMetamodel()
							.getEntityDescriptor( Document.class ).findAttributeMapping( "plainMap" );
					final var mapBinder = mapMapping.getJdbcMapping().getJdbcValueBinder();
					final var map = Map.of( "text", json.substring( "{\"text\":\"".length(), json.length() - "\"}".length() ) );
					for ( var value : Arrays.asList( Map.of(), map, null, map ) ) {
						mapBinder.bind( statement, value, "value", session );
						statement.execute();
						assertEquals( map.equals( value ) ? 1 : 0, statement.getInt( "result" ) );
					}
				}
			} );
		} );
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
}
