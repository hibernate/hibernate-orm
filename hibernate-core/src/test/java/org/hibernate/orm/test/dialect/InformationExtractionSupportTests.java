package org.hibernate.orm.test.dialect;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.tool.schema.extract.internal.InformationExtractorJdbcDatabaseMetaDataImpl;
import org.hibernate.tool.schema.extract.internal.InformationExtractorSybaseJtdsImpl;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;
import org.hibernate.tool.schema.extract.spi.ForeignKeyMetadataPolicy;
import org.hibernate.tool.schema.extract.spi.InformationExtractors;
import org.hibernate.tool.schema.extract.spi.TableInformation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/// Verifies supported information-extractor construction and foreign-key policy.
///
/// @author Steve Ebersole
public class InformationExtractionSupportTests {
	@Test
	void policyRejectsImpossibleCombinations() {
		assertThat( ForeignKeyMetadataPolicy.importedKeysOnly() )
				.isSameAs( ForeignKeyMetadataPolicy.importedKeysOnly() );
		assertThatIllegalArgumentException()
				.isThrownBy( () -> new ForeignKeyMetadataPolicy( null, null ) );
		assertThatIllegalArgumentException()
				.isThrownBy( () -> new ForeignKeyMetadataPolicy(
						ForeignKeyMetadataPolicy.Mode.IMPORTED_KEYS_ONLY,
						"%"
				) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	void quotedColumnNamesAreNotCaseSensitiveWithoutJdbcMetadata() {
		// like the connection of Hibernate Reactive, the context has no JDBC metadata,
		// which the H2 dialect would otherwise read
		final ExtractionContext context = extractionContext();
		assertThat( context.getJdbcDatabaseMetaData() ).isNull();
		assertThat( new QuotedColumnCaseSensitivityExtractor( context ).quotedColumnNamesCaseSensitive() )
				.isFalse();
	}

	@Test
	void facadeRejectsMissingConstructionInputs() {
		assertThatIllegalArgumentException()
				.isThrownBy( () -> InformationExtractors.jdbcMetadata( null ) );
		assertThatIllegalArgumentException()
				.isThrownBy( () -> InformationExtractors.jdbcMetadata( extractionContext(), null ) );
	}

	@Test
	void facadeReturnsFreshContextBoundStockProfiles() {
		final ExtractionContext context = extractionContext();
		assertThat( InformationExtractors.jdbcMetadata( context ) )
				.isNotSameAs( InformationExtractors.jdbcMetadata( context ) )
				.hasSameClassAs( InformationExtractors.jdbcMetadata( extractionContext() ) );
		assertThat( InformationExtractors.mysql( context ).getClass().getSimpleName() )
				.isEqualTo( "InformationExtractorMySQLImpl" );
		assertThat( InformationExtractors.postgresql( context ).getClass().getSimpleName() )
				.isEqualTo( "InformationExtractorPostgreSQLImpl" );
		assertThat( InformationExtractors.oracle( context ).getClass().getSimpleName() )
				.isEqualTo( "InformationExtractorOracleImpl" );
	}

	@Test
	void crossReferenceFactoryPreservesEveryJdbcFilterMeaning() {
		assertThat( ForeignKeyMetadataPolicy.importedKeysAndCrossReference( null )
				.crossReferenceParentTableFilter() ).isNull();
		assertThat( ForeignKeyMetadataPolicy.importedKeysAndCrossReference( "" )
				.crossReferenceParentTableFilter() ).isEmpty();
		assertThat( ForeignKeyMetadataPolicy.importedKeysAndCrossReference( "%" )
				.crossReferenceParentTableFilter() ).isEqualTo( "%" );
		assertThat( ForeignKeyMetadataPolicy.importedKeysAndCrossReference( "parent" )
				.crossReferenceParentTableFilter() ).isEqualTo( "parent" );
	}

	@Test
	void importedKeysOnlyDoesNotInvokeCrossReference() {
		final RecordingInformationExtractor extractor = new RecordingInformationExtractor(
				extractionContext(),
				ForeignKeyMetadataPolicy.importedKeysOnly()
		);

		extractor.getForeignKeys( tableInformation() );

		assertThat( extractor.importedKeysArguments ).containsExactly( "catalog", "schema", "child" );
		assertThat( extractor.crossReferenceArguments ).isNull();
	}

	@ParameterizedTest
	@CsvSource({ "'', ''", ", schema", "catalog,", "catalog, schema" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void sybasePreservesImportedKeyFilters(String catalog, String schema) throws SQLException {
		final var context = extractionContext();
		final var statement = importedKeyStatement( context );
		final var rows = mock( ResultSet.class );
		when( statement.executeQuery() ).thenReturn( rows );
		final var extractor = new SybaseExtractor( context );

		assertThat( extractor.readKeys( catalog, schema ) ).isFalse();
		verify( statement ).setString( 1, catalog );
		verify( statement ).setString( 2, schema );
		verify( statement ).setString( 3, "child" );
		verify( rows ).close();
		verify( statement ).close();
	}

	@ParameterizedTest
	@CsvSource({ "'', schema", "catalog, ''", ",", "catalog, schema" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void sybaseFallsBackWhenProcedureExecutionIsDenied(String catalog, String schema) throws SQLException {
		final var context = extractionContext();
		final var statement = importedKeyStatement( context );
		when( statement.executeQuery() ).thenThrow( new SQLException( "Permission denied" ) );
		final var metadata = mock( DatabaseMetaData.class );
		when( context.getJdbcDatabaseMetaData() ).thenReturn( metadata );
		final var rows = mock( ResultSet.class );
		when( metadata.getImportedKeys( catalog, schema, "child" ) ).thenReturn( rows );
		when( rows.next() ).thenReturn( true );

		assertThat( new SybaseExtractor( context ).readKeys( catalog, schema ) ).isTrue();
		verify( statement ).close();
		verify( rows ).next();
		verify( rows ).close();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void sybaseDoesNotRetryAfterProcessingStarts() throws SQLException {
		final var context = extractionContext();
		final var statement = importedKeyStatement( context );
		final var rows = mock( ResultSet.class );
		when( statement.executeQuery() ).thenReturn( rows );
		final var failure = new SQLException( "Failed to read the result set" );
		when( rows.next() ).thenThrow( failure );
		final var metadata = mock( DatabaseMetaData.class );
		when( context.getJdbcDatabaseMetaData() ).thenReturn( metadata );

		assertThatThrownBy( () -> new SybaseExtractor( context ).readKeys( "catalog", "schema" ) )
				.isSameAs( failure );
		verifyNoInteractions( metadata );
		verify( rows ).close();
		verify( statement ).close();
	}

	private static CallableStatement importedKeyStatement(ExtractionContext context) throws SQLException {
		final var connection = mock( Connection.class );
		when( context.getJdbcConnection() ).thenReturn( connection );
		final var statement = mock( CallableStatement.class );
		when( connection.prepareCall( anyString() ) ).thenReturn( statement );
		return statement;
	}

	private static class SybaseExtractor extends InformationExtractorSybaseJtdsImpl {
		SybaseExtractor(ExtractionContext context) {
			super( context );
		}

		boolean readKeys(String catalog, String schema) throws SQLException {
			return processImportedKeysResultSet( catalog, schema, "child", ResultSet::next );
		}
	}

	@Test
	void crossReferencePolicyUsesTheExactParentFilterAndChildCoordinates() {
		final RecordingInformationExtractor extractor = new RecordingInformationExtractor(
				extractionContext(),
				ForeignKeyMetadataPolicy.importedKeysAndCrossReference( "%" )
		);

		extractor.getForeignKeys( tableInformation() );

		assertThat( extractor.importedKeysArguments ).containsExactly( "catalog", "schema", "child" );
		assertThat( extractor.crossReferenceArguments )
				.containsExactly( null, null, "%", "catalog", "schema", "child" );
	}

	private static ExtractionContext extractionContext() {
		final ConfigurationService configurationService = new ConfigurationService() {
			@Override
			@Nonnull
			public Map<String, Object> getSettings() {
				return Map.of();
			}

			@Override
			public <T> @Nullable T getSetting(@Nonnull String name, @Nonnull Converter<T> converter) {
				return null;
			}

			@Override
			@Nonnull
			public <T> T getSetting(
					@Nonnull String name,
					@Nonnull Converter<T> converter,
					@Nonnull T defaultValue) {
				return defaultValue;
			}

			@Override
			@Nonnull
			public <T> T getSetting(
					@Nonnull String name,
					@Nonnull Class<T> expected,
					@Nonnull T defaultValue) {
				return defaultValue;
			}
		};
		final ServiceRegistry serviceRegistry = mock( ServiceRegistry.class );
		when( serviceRegistry.requireService( ConfigurationService.class ) ).thenReturn( configurationService );
		final JdbcEnvironment jdbcEnvironment = mock( JdbcEnvironment.class );
		when( jdbcEnvironment.getDialect() ).thenReturn( new H2Dialect() );
		final ExtractionContext.DatabaseObjectAccess databaseObjectAccess =
				mock( ExtractionContext.DatabaseObjectAccess.class );
		when( databaseObjectAccess.isCaching() ).thenReturn( false );

		final ExtractionContext context = mock( ExtractionContext.class );
		when( context.getServiceRegistry() ).thenReturn( serviceRegistry );
		when( context.getJdbcEnvironment() ).thenReturn( jdbcEnvironment );
		when( context.getDatabaseObjectAccess() ).thenReturn( databaseObjectAccess );
		return context;
	}

	private static TableInformation tableInformation() {
		final TableInformation tableInformation = mock( TableInformation.class );
		when( tableInformation.getName() ).thenReturn(
				new QualifiedTableName(
						Identifier.toIdentifier( "catalog" ),
						Identifier.toIdentifier( "schema" ),
						Identifier.toIdentifier( "child" )
				)
		);
		return tableInformation;
	}

	private static class QuotedColumnCaseSensitivityExtractor extends InformationExtractorJdbcDatabaseMetaDataImpl {
		private QuotedColumnCaseSensitivityExtractor(ExtractionContext extractionContext) {
			super( extractionContext );
		}

		boolean quotedColumnNamesCaseSensitive() {
			return areQuotedColumnNamesCaseSensitive();
		}
	}

	private static class RecordingInformationExtractor extends InformationExtractorJdbcDatabaseMetaDataImpl {
		private List<String> importedKeysArguments;
		private List<String> crossReferenceArguments;

		private RecordingInformationExtractor(
				ExtractionContext extractionContext,
				ForeignKeyMetadataPolicy foreignKeyMetadataPolicy) {
			super( extractionContext, foreignKeyMetadataPolicy );
		}

		@Override
		protected <T> T processImportedKeysResultSet(
				String catalog,
				String schema,
				String table,
				ExtractionContext.ResultSetProcessor<T> processor) throws SQLException {
			importedKeysArguments = List.of( catalog, schema, table );
			return processor.process( mock( ResultSet.class ) );
		}

		@Override
		protected <T> T processCrossReferenceResultSet(
				String parentCatalog,
				String parentSchema,
				String parentTable,
				String foreignCatalog,
				String foreignSchema,
				String foreignTable,
				ExtractionContext.ResultSetProcessor<T> processor) throws SQLException {
			crossReferenceArguments = java.util.Arrays.asList(
					parentCatalog,
					parentSchema,
					parentTable,
					foreignCatalog,
					foreignSchema,
					foreignTable
			);
			return processor.process( mock( ResultSet.class ) );
		}
	}
}
