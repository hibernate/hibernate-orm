package org.hibernate.orm.test.mapping.generics;

import java.io.IOException;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;

import org.hibernate.TypeMismatchException;
import org.hibernate.Batch;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.Parameter;
import org.hibernate.annotations.Type;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.boot.mapping.internal.PersistentValueSerialization;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.mapping.BasicValue;
import org.hibernate.query.QueryArgumentException;
import org.hibernate.query.SemanticException;
import org.hibernate.type.SerializationException;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.usertype.ParameterizedType;
import org.hibernate.usertype.UserTypeSupport;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Verifies specialized domain values sharing one inherited relational mapping.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
@DomainModel(annotatedClasses = {
		SharedGenericRelationalMappingTest.Root.class,
		SharedGenericRelationalMappingTest.Text.class,
		SharedGenericRelationalMappingTest.Number.class,
		SharedGenericRelationalMappingTest.ConvertedRoot.class,
		SharedGenericRelationalMappingTest.ConvertedText.class,
		SharedGenericRelationalMappingTest.ConvertedNumber.class,
		SharedGenericRelationalMappingTest.CustomRoot.class,
		SharedGenericRelationalMappingTest.CustomText.class,
		SharedGenericRelationalMappingTest.CustomNumber.class,
		SharedGenericRelationalMappingTest.SqlRoot.class,
		SharedGenericRelationalMappingTest.SqlText.class
})
@ServiceRegistry(settings = {
		@Setting(name = MappingSettings.METADATA_SERIALIZATION_ENABLED, value = "true"),
		// These fixtures verify the canonical Serializable representation and its SQL transformations.
		@Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow")
})
@SessionFactory(useCollectingStatementObserver = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SharedGenericRelationalMappingTest {
	@Test
	void diagnosticsExplainCanonicalStorage(DomainModelScope scope) {
		assertThat( PersistentValueSerialization.analyze( scope.getDomainModel() ) )
				.anySatisfy( finding -> {
					assertThat( finding.explanation() ).contains( "generic_value", "canonical relational declaration", "JavaType", "nonserialized" );
					assertThat( finding.roles() ).hasSizeGreaterThan( 1 );
					assertThat( finding.serializedType() ).isEqualTo( Serializable.class.getName() );
				} );
	}

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var text = new Text();
			text.id = 1L;
			text.payload = "42";
			session.persist( text );
			final var number = new Number();
			number.id = 2L;
			number.payload = 42;
			session.persist( number );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void specializedJavaTypesShareDeclarationStorage(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var root = (BasicValue) metadata.getEntityBinding( Root.class.getName() ).getProperty( "payload" ).getValue();
		final var text = (BasicValue) metadata.getEntityBinding( Text.class.getName() ).getProperty( "payload" ).getValue();
		final var number = (BasicValue) metadata.getEntityBinding( Number.class.getName() ).getProperty( "payload" ).getValue();
		assertThat( text.requireResolution().getDomainJavaType().getJavaTypeClass() ).isEqualTo( String.class );
		assertThat( number.requireResolution().getDomainJavaType().getJavaTypeClass() ).isEqualTo( Integer.class );
		assertThat( text.requireResolution().getRelationalJavaType() ).isSameAs( root.requireResolution().getRelationalJavaType() );
		assertThat( number.requireResolution().getRelationalJavaType() ).isSameAs( root.requireResolution().getRelationalJavaType() );
		assertThat( text.requireResolution().getJdbcType() ).isSameAs( root.requireResolution().getJdbcType() );
		assertThat( number.requireResolution().getJdbcType() ).isSameAs( root.requireResolution().getJdbcType() );
	}

	@Test
	void concreteAndPolymorphicEntityReads(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.find( Text.class, 1L ).payload ).isEqualTo( "42" );
			assertThat( session.find( Number.class, 2L ).payload ).isEqualTo( 42 );
			session.clear();
			final var rows = session.createSelectionQuery( "from SharedGenericRoot g order by g.id", Root.class ).getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows.get( 0 ) ).isInstanceOf( Text.class );
			assertThat( rows.get( 0 ).payload ).isEqualTo( "42" );
			assertThat( rows.get( 1 ) ).isInstanceOf( Number.class );
			assertThat( rows.get( 1 ).payload ).isEqualTo( 42 );
		} );
	}

	@Test
	void rootScalarProjectionsAndPredicates(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var values = session.createSelectionQuery(
					"select g.payload from SharedGenericRoot g order by g.id", Serializable.class
			).getResultList();
			assertThat( values ).containsExactly( "42", 42 );
			// This is the canonical serialized-byte order, not Java numeric or String ordering.
			assertThat( session.createSelectionQuery(
					"select g.payload from SharedGenericRoot g order by g.payload",
					Serializable.class
			).getResultList() ).containsExactly( 42, "42" );
			for ( var value : List.of( "42", 42 ) ) {
				final var matches = session.createSelectionQuery(
						"select g.id from SharedGenericRoot g where g.payload = :value", Long.class
				).setParameter( "value", value ).getResultList();
				assertThat( matches ).containsExactly( value instanceof String ? 1L : 2L );
			}
			assertThat( session.createSelectionQuery(
					"select g.id from SharedGenericRoot g where g.payload = '42'",
					Long.class
			).getResultList() ).containsExactly( 1L );
			assertThat( session.createSelectionQuery(
					"select g.id from SharedGenericRoot g where g.payload = 42",
					Long.class
			).getResultList() ).containsExactly( 2L );
			assertThat( session.createSelectionQuery(
					"select g.id from SharedGenericRoot g where g.payload = :value",
					Long.class
			).setParameter( "value", 42, Integer.class ).getResultList() ).containsExactly( 2L );
		} );
	}

	@Test
	void customTypeRetainsItsJdbcEndpoints(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var text = new CustomText();
			text.id = 5L;
			text.payload = "custom";
			session.persist( text );
			final var number = new CustomNumber();
			number.id = 6L;
			number.payload = 52;
			session.persist( number );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( CustomText.class, 5L ).payload ).isEqualTo( "custom" );
			assertThat( session.createSelectionQuery(
					"select e.payload from CustomGenericRoot e order by e.id",
					Serializable.class
			).getResultList() ).containsExactly( "custom", 52 );
			assertThat( session.createSelectionQuery(
					"select e.id from CustomGenericRoot e where e.payload = :value",
					Long.class
			).setParameter( "value", 52 ).getResultList() ).containsExactly( 6L );
			session.doWork( connection -> {
				try ( var statement = connection.prepareStatement( "select payload from custom_generic_text where id = 5" );
						var rows = statement.executeQuery() ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.getBytes( 1 )[0] ).isEqualTo( (byte) 90 );
				}
			} );
		} );
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update CustomGenericRoot e set e.payload = null"
		).executeUpdate() ).isEqualTo( 2 ) );
		scope.inTransaction( session -> {
			assertThat( session.find( CustomText.class, 5L ).payload ).isNull();
			session.doWork( connection -> {
				try ( var statement = connection.prepareStatement( "select payload from custom_generic_text where id = 5" );
						var rows = statement.executeQuery() ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.getBytes( 1 )[0] ).isEqualTo( (byte) 90 );
				}
			} );
		} );
	}

	@Test
	void treatedScalarAndConcreteLiterals(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var criteria = session.getCriteriaBuilder().createQuery( String.class );
			final var textRoot = criteria.from( Text.class );
			final var payload = textRoot.<String>get( "payload" );
			assertThat( payload.getJavaType() ).isEqualTo( String.class );
			criteria.select( payload );
			assertThat( session.createSelectionQuery( criteria ).getResultList() ).containsExactly( "42" );
			assertThat( session.createSelectionQuery(
					"select treat(g as SharedGenericText).payload from SharedGenericRoot g where type(g) = SharedGenericText",
					String.class
			).getResultList() ).containsExactly( "42" );
			assertThat( session.createSelectionQuery(
					"select g.id from SharedGenericText g where g.payload = '42'",
					Long.class
			).getResultList() ).containsExactly( 1L );
			assertThat( session.createSelectionQuery(
					"select g.id from SharedGenericNumber g where g.payload = 42",
					Long.class
			).getResultList() ).containsExactly( 2L );
			assertThat( session.createSelectionQuery(
					"select g.id from SharedGenericText g where g.payload = :value",
					Long.class
			).setParameter( "value", "42", String.class ).getResultList() ).containsExactly( 1L );
		} );
	}

	@Test
	void explicitSqlReadTransformationAllowsStringOperations(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var text = new SqlText();
			text.id = 7L;
			text.payload = "VALUE";
			session.persist( text );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( SqlText.class, 7L ).payload ).isEqualTo( "VALUE" );
			assertThat( session.createSelectionQuery(
					"select concat(e.payload, '!') from SqlGenericText e",
					String.class
			).getResultList() ).containsExactly( "VALUE!" );
			assertThat( session.createSelectionQuery(
					"select length(e.payload) from SqlGenericText e",
					Integer.class
			).getResultList() ).containsExactly( 5 );
		} );
	}

	@Test
	void decodingDependentOperationsFailBeforeSql(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			for ( var hql : List.of(
					"select upper(g.payload) from SharedGenericText g",
					"select length(g.payload) from SharedGenericText g",
					"select concat(g.payload, 'suffix') from SharedGenericText g",
					"select concat(g.payload, 'suffix') from SharedGenericRoot g",
					"select g.payload + 1 from SharedGenericNumber g",
					"select abs(g.payload) from SharedGenericNumber g",
					"select -g.payload from SharedGenericNumber g"
			) ) {
				assertThatThrownBy( () -> session.createSelectionQuery( hql, Object.class ).getResultList() )
						.as( hql )
						.satisfies( failure -> assertThat( failure instanceof IllegalArgumentException
								&& failure.getCause() != null ? failure.getCause() : failure )
								.isInstanceOf( SemanticException.class ) );
			}
			assertThat( observer.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void storedBytesUseTheDeclarationCodec(SessionFactoryScope scope) throws IOException {
		final var fixture = encodingFixtures();
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement( "select generic_value from shared_generic_text where id = 1" );
					var rows = statement.executeQuery() ) {
				assertThat( rows.next() ).isTrue();
				assertThat( rows.getBytes( 1 ) ).containsExactly(
						Base64.getDecoder().decode( fixture.getProperty( "canonical.serializable.string.bytes" ) )
				);
			}
			try ( var statement = connection.prepareStatement( "select generic_value from shared_generic_number where id = 2" );
					var rows = statement.executeQuery() ) {
				assertThat( rows.next() ).isTrue();
				assertThat( rows.getBytes( 1 ) ).containsExactly( SerializationHelper.serialize( 42 ) );
			}
		} ) );
	}

	@Test
	void legacyStringBytesRequireExplicitMigration(SessionFactoryScope scope) throws IOException {
		final var fixture = encodingFixtures();
		final var legacy = Base64.getDecoder().decode( fixture.getProperty( "main.string.bytes" ) );
		assertThat( legacy ).containsExactly( Base64.getDecoder().decode( fixture.getProperty( "original.string.bytes" ) ) );
		writeTextBytes( scope, legacy );
		scope.inSession( session -> assertThatThrownBy( () -> session.find( Text.class, 1L ) )
				.isInstanceOf( SerializationException.class ) );
		// This explicit transformation knows the old concrete table stored UTF-8 strings.
		writeTextBytes( scope, SerializationHelper.serialize( new String( legacy, StandardCharsets.UTF_8 ) ) );
		scope.inTransaction( session -> assertThat( session.createSelectionQuery(
				"select e.payload from SharedGenericRoot e order by e.id",
				Serializable.class
		).getResultList() ).containsExactly( "42", 42 ) );
	}

	private static Properties encodingFixtures() throws IOException {
		final var fixture = new Properties();
		try ( var input = SharedGenericRelationalMappingTest.class.getResourceAsStream( "legacy-generic-encodings.properties" ) ) {
			assertThat( input ).isNotNull();
			fixture.load( input );
		}
		return fixture;
	}

	private static void writeTextBytes(SessionFactoryScope scope, byte[] bytes) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement( "update shared_generic_text set generic_value = ? where id = 1" ) ) {
				statement.setBytes( 1, bytes );
				assertThat( statement.executeUpdate() ).isEqualTo( 1 );
			}
		} ) );
	}

	@Test
	void incompatibleDecodedValueFailsAsTypeMismatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement( "update shared_generic_text set generic_value = ? where id = 1" ) ) {
				statement.setBytes( 1, SerializationHelper.serialize( 42 ) );
				assertThat( statement.executeUpdate() ).isEqualTo( 1 );
			}
		} ) );
		scope.inTransaction( session -> assertThatThrownBy( () -> session.find( Text.class, 1L ) )
				.isInstanceOf( IllegalArgumentException.class ).hasCauseInstanceOf( TypeMismatchException.class ) );
	}

	@Test
	void inheritedConverterPreservesItsEncodingAndNullRule(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var text = new ConvertedText();
			text.id = 3L;
			text.payload = "42";
			session.persist( text );
			final var number = new ConvertedNumber();
			number.id = 4L;
			number.payload = 42;
			session.persist( number );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select g.payload from ConvertedGenericRoot g order by g.id",
					Serializable.class
			).getResultList() ).containsExactly( "42", 42 );
			assertThat( session.createSelectionQuery(
					"select g.id from ConvertedGenericRoot g where g.payload = :value",
					Long.class
			).setParameter( "value", 42 ).getResultList() ).containsExactly( 4L );
			session.find( ConvertedText.class, 3L ).payload = null;
		} );
		scope.inTransaction( session -> assertThat( session.find( ConvertedText.class, 3L ).payload ).isNull() );
		for ( boolean parameter : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				final var update = session.createMutationQuery( "update ConvertedGenericRoot e set e.payload = "
						+ ( parameter ? ":value" : "null" ) );
				if ( parameter ) {
					update.setParameter( "value", null );
				}
				assertThat( update.executeUpdate() ).isEqualTo( 2 );
			} );
			scope.inTransaction( session -> session.doWork( connection -> {
				try ( var statement = connection.prepareStatement( "select payload from converted_generic_number where id = 4" );
						var rows = statement.executeQuery() ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.getString( 1 ) ).isEqualTo( "null-value" );
				}
			} ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void batchConcreteAssignmentsKeepSpecializedView(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			try ( var batch = session.createBatch(
					"update SharedGenericText g set g.payload = :value",
					new Batch.Size( 2 )
			) ) {
				batch.add( row -> row.setParameter( "value", "updated" ) ).execute();
			}
			session.clear();
			assertThat( session.find( Text.class, 1L ).payload ).isEqualTo( "updated" );
			assertThat( session.find( Number.class, 2L ).payload ).isEqualTo( 42 );
		} );
	}

	@Test
	void rootBulkAssignmentsValidateEveryConcreteApplication(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementObserver();
			inspector.clear();
			for ( var restriction : List.of( "", " where type(g) = SharedGenericText" ) ) {
				assertThatThrownBy( () -> session.createMutationQuery(
						"update SharedGenericRoot g set g.payload = :value" + restriction
				).setParameter( "value", "invalid for Number" ).executeUpdate() )
						.isInstanceOf( QueryArgumentException.class );
			}
			assertThatThrownBy( () -> session.createMutationQuery(
					"update SharedGenericRoot g set g.payload = g.payload"
			).executeUpdate() ).isInstanceOf( IllegalArgumentException.class ).hasCauseInstanceOf( SemanticException.class );
			assertThat( inspector.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void concreteBulkAssignmentAndRootNull(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"update SharedGenericText g set g.payload = :value"
			).setParameter( "value", "changed" ).executeUpdate() ).isEqualTo( 1 );
			assertThat( session.find( Text.class, 1L ).payload ).isEqualTo( "changed" );
			assertThat( session.createMutationQuery(
					"update SharedGenericRoot g set g.payload = null"
			).executeUpdate() ).isEqualTo( 2 );
			session.clear();
			assertThat( session.find( Text.class, 1L ).payload ).isNull();
			assertThat( session.find( Number.class, 2L ).payload ).isNull();
		} );
	}

	@Test
	@SuppressWarnings({ "rawtypes", "unchecked" })
	void rawEntityValueCannotBypassTheSpecializedDomain(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var transaction = session.beginTransaction();
			try {
				final var invalid = new ConvertedText();
				invalid.id = 8L;
				((ConvertedRoot) invalid).payload = 42;
				assertThatThrownBy( () -> {
					session.persist( invalid );
					session.flush();
				} ).isInstanceOf( TypeMismatchException.class );
			}
			finally {
				transaction.rollback();
			}
		} );
		scope.inTransaction( session -> assertThat( session.createSelectionQuery(
				"select count(e) from ConvertedGenericRoot e", Long.class
		).getSingleResult() ).isZero() );
	}

	@Test
	void concreteParameterRejectsJavaCoercion(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThatThrownBy( () -> session.createSelectionQuery(
					"from SharedGenericText g where g.payload = :value", Text.class
			).setParameter( "value", 42 ).getResultList() )
					.isInstanceOf( QueryArgumentException.class );
		} );
	}

	@Test
	void criteriaParameterKeepsTheConcreteDomainOnColdAndReusedQueries(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var criteria = builder.createQuery( Text.class );
			final var root = criteria.from( Text.class );
			criteria.select( root );
			final var parameter = builder.parameter( Serializable.class, "value" );
			criteria.where( builder.equal( root.get( "payload" ), parameter ) );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThatThrownBy( () -> session.createSelectionQuery( criteria )
					.setParameter( parameter, 42 ).getResultList() ).isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
			final var query = session.createSelectionQuery( criteria );
			assertThat( query.setParameter( parameter, "42" ).getResultList() ).hasSize( 1 );
			observer.clear();
			assertThatThrownBy( () -> query.setParameter( parameter, 42 ).getResultList() )
					.isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void parameterReuseValidatesEveryOccurrence(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			final var hql = "select g.id from SharedGenericRoot g where g.payload = :value"
					+ " and exists (select t.id from SharedGenericText t where t.payload = :value)";
			observer.clear();
			assertThatThrownBy( () -> session.createSelectionQuery( hql, Long.class )
					.setParameter( "value", 42 ).getResultList() ).isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
			assertThat( session.createSelectionQuery( hql, Long.class )
					.setParameter( "value", "42" ).getResultList() ).containsExactly( 1L );
			observer.clear();
			assertThatThrownBy( () -> session.createSelectionQuery( hql, Long.class )
					.setParameter( "value", 42 ).getResultList() ).isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void multivaluedParametersRetainOriginalElementTypes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			final var hql = "select g.id from SharedGenericRoot g where g.payload in :values"
					+ " and exists (select t.id from SharedGenericText t where t.payload in :values)";
			observer.clear();
			assertThatThrownBy( () -> session.createSelectionQuery( hql, Long.class )
					.setParameterList( "values", List.of( "42", 42 ) ).getResultList() )
					.isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
			assertThat( session.createSelectionQuery( hql, Long.class )
					.setParameterList( "values", List.of( "42" ) ).getResultList() ).containsExactly( 1L );
		} );
	}

	@Test
	void criteriaMutationDoesNotParseStringsIntoTheSpecializedNumber(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var update = builder.createCriteriaUpdate( Number.class );
			final var root = update.from( Number.class );
			update.set( root.<Integer>get( "payload" ), builder.parameter( Integer.class, "value" ) );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThatThrownBy( () -> session.createMutationQuery( update )
					.setParameter( "value", "42" ).executeUpdate() ).isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void reusedParameterUsesEachOccurrencesCanonicalCodec(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var converted = new ConvertedText();
			converted.id = 3L;
			converted.payload = "42";
			session.persist( converted );
		} );
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"select t.id from SharedGenericText t where t.payload = :value "
							+ "and exists (select c.id from ConvertedGenericText c where c.payload = :value)",
					Long.class
			);
			assertThat( query.setParameter( "value", "42" ).getResultList() ).containsExactly( 1L );
			assertThat( query.setParameter( "value", "42" ).getResultList() ).containsExactly( 1L );
		} );
	}

	@Test
	void anonymousCriteriaMutationValidatesTheOriginalValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var update = builder.createCriteriaUpdate( Number.class );
			final var root = update.from( Number.class );
			final var parameter = builder.parameter( Integer.class );
			update.set( root.<Integer>get( "payload" ), parameter );
			final var query = session.createMutationQuery( update );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThatThrownBy( () -> query.setParameter( (jakarta.persistence.Parameter) parameter, "42" ).executeUpdate() )
					.isInstanceOf( QueryArgumentException.class );
			assertThat( observer.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void naturalIdConstraintAndIndexUseTheSharedColumn(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var metadata = connection.getMetaData();
			final var table = metadata.storesUpperCaseIdentifiers()
					? "shared_generic_text".toUpperCase( Locale.ROOT ) : "shared_generic_text";
			final var columns = new ArrayList<String>();
			try ( var indexes = metadata.getIndexInfo( connection.getCatalog(), connection.getSchema(), table, false, false ) ) {
				while ( indexes.next() ) {
					if ( "idx_shared_text_payload".equalsIgnoreCase( indexes.getString( "INDEX_NAME" ) ) ) {
						columns.add( indexes.getString( "COLUMN_NAME" ).toLowerCase( Locale.ROOT ) );
					}
				}
			}
			assertThat( columns ).containsExactly( "generic_value", "id" );
		} ) );
		assertThatThrownBy( () -> scope.inTransaction( session -> {
			final var duplicate = new Text();
			duplicate.id = 3L;
			duplicate.payload = "42";
			session.persist( duplicate );
			session.flush();
		} ) ).isInstanceOf( ConstraintViolationException.class );
	}

	@Test
	void concreteUpdatesKeepTheCommonCodec(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.find( Text.class, 1L ).payload = "updated";
			session.find( Number.class, 2L ).payload = 73;
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select g.payload from SharedGenericRoot g order by g.id", Serializable.class
			).getResultList() ).containsExactly( "updated", 73 );
		} );
	}

	@Entity(name = "SharedGenericRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class Root<T extends Serializable> {
		@Id
		Long id;
		@Column(name = "generic_value", length = 1024)
		@NaturalId(mutable = true)
		T payload;
	}

	@Entity(name = "SharedGenericText")
	@Table(name = "shared_generic_text", indexes = @Index(name = "idx_shared_text_payload", columnList = "generic_value, id"))
	static class Text extends Root<String> {
	}

	@Entity(name = "SharedGenericNumber")
	@Table(name = "shared_generic_number")
	static class Number extends Root<Integer> {
	}

	@Entity(name = "ConvertedGenericRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class ConvertedRoot<T extends Serializable> {
		@Id
		Long id;
		@Convert(converter = SerialTextConverter.class)
		@Column(length = 2048)
		T payload;
	}

	@Entity(name = "ConvertedGenericText")
	@Table(name = "converted_generic_text")
	static class ConvertedText extends ConvertedRoot<String> {
	}

	@Entity(name = "ConvertedGenericNumber")
	@Table(name = "converted_generic_number")
	static class ConvertedNumber extends ConvertedRoot<Integer> {
	}

	@Converter
	public static class SerialTextConverter implements AttributeConverter<Serializable, String> {
		@Override
		public String convertToDatabaseColumn(Serializable value) {
			return value == null ? "null-value" : Base64.getEncoder().encodeToString( SerializationHelper.serialize( value ) );
		}

		@Override
		public Serializable convertToEntityAttribute(String value) {
			return value == null || value.equals( "null-value" ) ? null
					: (Serializable) SerializationHelper.deserialize( Base64.getDecoder().decode( value ) );
		}
	}

	@Entity(name = "CustomGenericRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class CustomRoot<T extends Serializable> {
		@Id
		Long id;
		@Type(value = PrefixedSerialType.class, parameters = @Parameter(name = "prefix", value = "90"))
		T payload;
	}

	@Entity(name = "CustomGenericText")
	@Table(name = "custom_generic_text")
	static class CustomText extends CustomRoot<String> {
	}

	@Entity(name = "CustomGenericNumber")
	static class CustomNumber extends CustomRoot<Integer> {
	}

	public static class PrefixedSerialType extends UserTypeSupport<Serializable> implements ParameterizedType {
		private byte prefix = 17;

		public PrefixedSerialType() {
			super( Serializable.class, SqlTypes.VARBINARY );
		}

		@Override
		public void setParameterValues(Properties parameters) {
			prefix = Byte.parseByte( parameters.getProperty( "prefix", "17" ) );
		}

		@Override
		public Serializable nullSafeGet(ResultSet rows, int position, WrapperOptions options) throws SQLException {
			final var bytes = rows.getBytes( position );
			if ( bytes == null ) {
				return null;
			}
			assertThat( bytes[0] ).isEqualTo( prefix );
			return (Serializable) SerializationHelper.deserialize( Arrays.copyOfRange( bytes, 1, bytes.length ) );
		}

		@Override
		public void nullSafeSet(
				PreparedStatement statement,
				Serializable value,
				int position,
				WrapperOptions options
		) throws SQLException {
			final var encoded = SerializationHelper.serialize( value );
			final var bytes = new byte[encoded.length + 1];
			bytes[0] = prefix;
			System.arraycopy( encoded, 0, bytes, 1, encoded.length );
			statement.setBytes( position, bytes );
		}
	}

	@Entity(name = "SqlGenericRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class SqlRoot<T extends String> {
		@Id
		Long id;
		@Type(SqlStringType.class)
		@ColumnTransformer(read = "upper(payload)", write = "lower(?)")
		T payload;
	}

	@Entity(name = "SqlGenericText")
	static class SqlText extends SqlRoot<String> {
	}

	public static class SqlStringType extends UserTypeSupport<String> {
		public SqlStringType() {
			super( String.class, SqlTypes.VARCHAR );
		}
	}
}
