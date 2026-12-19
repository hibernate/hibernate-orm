package org.hibernate.orm.test.jpa.boot;

import java.util.HashMap;
import java.util.Map;

import org.hibernate.HibernateException;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.jpa.boot.internal.EntityManagerFactoryBuilderImpl;
import org.hibernate.jpa.boot.spi.PersistenceConfigurationDescriptor;
import org.hibernate.orm.test.jpa.connection.FakeDataSource;
import org.hibernate.resource.transaction.backend.jdbc.internal.JdbcResourceLocalTransactionCoordinatorBuilderImpl;
import org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionCoordinatorBuilderImpl;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SchemaManagementAction;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.ValidationMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.AvailableSettings.ALLOW_METADATA_ON_BOOT;
import static org.hibernate.cfg.AvailableSettings.CLASS_CACHE_PREFIX;
import static org.hibernate.cfg.AvailableSettings.CFG_XML_FILE;
import static org.hibernate.cfg.AvailableSettings.CONNECTION_PROVIDER;
import static org.hibernate.cfg.AvailableSettings.DATASOURCE;
import static org.hibernate.cfg.AvailableSettings.DIALECT;
import static org.hibernate.cfg.AvailableSettings.DRIVER;
import static org.hibernate.cfg.AvailableSettings.FLUSH_BEFORE_COMPLETION;
import static org.hibernate.cfg.AvailableSettings.GENERATE_STATISTICS;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_DATASOURCE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_HBM2DDL_DATABASE_ACTION;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_JDBC_DRIVER;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_JDBC_URL;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_JDBC_USER;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_JTA_DATASOURCE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_NON_JTA_DATASOURCE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_SHARED_CACHE_MODE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_TRANSACTION_TYPE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_VALIDATION_MODE;
import static org.hibernate.cfg.AvailableSettings.JPA_JDBC_URL;
import static org.hibernate.cfg.AvailableSettings.TRANSACTION_COORDINATOR_STRATEGY;
import static org.hibernate.cfg.AvailableSettings.URL;
import static org.hibernate.cfg.AvailableSettings.USER;
import static org.hibernate.cfg.MappingSettings.XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES;

/// Characterizes JPA source precedence independently of registry alias normalization.
///
/// @author Steve Ebersole
@BaseUnitTest
class JpaSettingsAssemblyTest {
	private static final String DTD_ENTITY_CFG_XML = "org/hibernate/orm/test/boot/cfgXml/dtd-entity.cfg.xml";
	private static final String DTD_ENTITY_PROPERTY = "hibernate.test.entity.property";

	@ParameterizedTest
	@EnumSource(PersistenceUnitTransactionType.class)
	@JiraKey("HHH-21323")
	void standardDatasourceOverrideUsesConfiguredTransactionType(PersistenceUnitTransactionType transactionType) {
		final var dataSource = new FakeDataSource();
		final var configuration = configuration( false ).transactionType( transactionType )
				.nonJtaDataSource( "java:comp/env/unused" );
		final var overrides = Map.<String, Object>of(
				JAKARTA_DATASOURCE, dataSource, JAKARTA_JDBC_URL, "jdbc:unused" );
		final var builder = new EntityManagerFactoryBuilderImpl( new PersistenceConfigurationDescriptor( configuration ), overrides );
		try {
			assertThat( builder.getConfigurationValues() )
					.containsEntry( DATASOURCE, dataSource ).containsEntry( JAKARTA_DATASOURCE, dataSource )
					.containsEntry( transactionType == PersistenceUnitTransactionType.JTA
							? JAKARTA_JTA_DATASOURCE : JAKARTA_NON_JTA_DATASOURCE, dataSource )
					.doesNotContainKeys( URL, JAKARTA_JDBC_URL, DRIVER, JAKARTA_JDBC_DRIVER );
			assertThat( overrides ).containsEntry( JAKARTA_DATASOURCE, dataSource )
					.containsEntry( JAKARTA_JDBC_URL, "jdbc:unused" );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@JiraKey("HHH-21323")
	void standardDatasourcePropertyOverridesJdbcProperties(boolean hibernateConfiguration) {
		final var dataSource = new FakeDataSource();
		final var builder = builder( configuration( hibernateConfiguration ).property( JAKARTA_DATASOURCE, dataSource ) );
		try {
			assertThat( builder.getConfigurationValues() )
					.containsEntry( DATASOURCE, dataSource ).containsEntry( JAKARTA_NON_JTA_DATASOURCE, dataSource )
					.doesNotContainKeys( URL, JAKARTA_JDBC_URL, DRIVER, JAKARTA_JDBC_DRIVER );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { URL, JAKARTA_JDBC_URL })
	@JiraKey("HHH-21323")
	void jdbcOverrideRemovesStandardDatasourceProperty(String setting) {
		final var configuration = configuration( false ).property( JAKARTA_DATASOURCE, new FakeDataSource() );
		final var builder = new EntityManagerFactoryBuilderImpl(
				new PersistenceConfigurationDescriptor( configuration ), Map.of( setting, "jdbc:override" ) );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( URL, "jdbc:override" )
					.doesNotContainKeys( DATASOURCE, JAKARTA_DATASOURCE );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { DATASOURCE, JAKARTA_NON_JTA_DATASOURCE })
	@JiraKey("HHH-21323")
	void datasourceOverrideReplacesStandardDatasourceProperty(String setting) {
		final var dataSource = new FakeDataSource();
		final var configuration = configuration( false ).property( JAKARTA_DATASOURCE, new FakeDataSource() );
		final var builder = new EntityManagerFactoryBuilderImpl(
				new PersistenceConfigurationDescriptor( configuration ), Map.of( setting, dataSource ) );
		try {
			assertThat( builder.getConfigurationValues() )
					.containsEntry( DATASOURCE, dataSource ).containsEntry( JAKARTA_DATASOURCE, dataSource );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@Test
	void integrationOverridesAreCopiedAndAppliedAfterSpecializedResolution() {
		final var configuration = configuration( false )
				.property( URL, "jdbc:unit" ).property( JAKARTA_JDBC_URL, "jdbc:unit" )
				.property( USER, "unit-user" ).property( DATASOURCE, "unit-datasource" )
				.property( "test.remove", "unit" ).property( "test.override", "unit" );
		final var overrides = new HashMap<String, Object>();
		overrides.put( JAKARTA_JDBC_URL, "jdbc:integration" );
		overrides.put( JAKARTA_JDBC_USER, "integration-user" );
		overrides.put( JAKARTA_VALIDATION_MODE, ValidationMode.NONE );
		overrides.put( JAKARTA_SHARED_CACHE_MODE, SharedCacheMode.NONE );
		overrides.put( "test.remove", null );
		overrides.put( "test.override", "integration" );
		overrides.put( null, "ignored" );
		final var originalOverrides = new HashMap<>( overrides );
		final var originalProperties = new HashMap<>( configuration.properties() );
		final var builder = new EntityManagerFactoryBuilderImpl( new PersistenceConfigurationDescriptor( configuration ), overrides );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( URL, "jdbc:integration" )
					.containsEntry( JAKARTA_JDBC_URL, "jdbc:integration" ).containsEntry( JPA_JDBC_URL, "jdbc:integration" )
					.containsEntry( USER, "integration-user" )
					.containsEntry( JAKARTA_VALIDATION_MODE, ValidationMode.NONE )
					.containsEntry( JAKARTA_SHARED_CACHE_MODE, SharedCacheMode.NONE )
					.containsEntry( "test.override", "integration" ).doesNotContainKeys( "test.remove", DATASOURCE );
			assertThat( overrides ).isEqualTo( originalOverrides );
			assertThat( configuration.properties() ).isEqualTo( originalProperties );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void retainsEntrySpecificTypedValuesAndSchemaActionPrecedence(boolean hibernateConfiguration) {
		final var configuration = configuration( hibernateConfiguration )
				.transactionType( PersistenceUnitTransactionType.JTA )
				.validationMode( ValidationMode.NONE ).sharedCacheMode( SharedCacheMode.ALL )
				.schemaManagementDatabaseAction( SchemaManagementAction.CREATE )
				.property( JAKARTA_TRANSACTION_TYPE, PersistenceUnitTransactionType.RESOURCE_LOCAL )
				.property( JAKARTA_VALIDATION_MODE, ValidationMode.AUTO )
				.property( JAKARTA_SHARED_CACHE_MODE, SharedCacheMode.NONE )
				.property( FLUSH_BEFORE_COMPLETION, true )
				.property( JAKARTA_HBM2DDL_DATABASE_ACTION, "none" );
		final var builder = builder( configuration );
		try {
			assertThat( builder.getConfigurationValues() )
					.containsEntry( TRANSACTION_COORDINATOR_STRATEGY, hibernateConfiguration
							? JdbcResourceLocalTransactionCoordinatorBuilderImpl.class : JtaTransactionCoordinatorBuilderImpl.class )
					.containsEntry( JAKARTA_VALIDATION_MODE, hibernateConfiguration ? ValidationMode.AUTO : ValidationMode.NONE )
					.containsEntry( JAKARTA_SHARED_CACHE_MODE, hibernateConfiguration ? SharedCacheMode.NONE : SharedCacheMode.ALL )
					.containsEntry( JAKARTA_HBM2DDL_DATABASE_ACTION, "none" );
			assertThat( builder.getConfigurationValues() ).containsEntry( FLUSH_BEFORE_COMPLETION, "false" );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@Test
	void baselineCustomizerPrecedesUnitPropertiesAndIntegrationOverrides() {
		final var configuration = configuration( false ).property( "test.unit", "unit" )
				.property( "test.integration", "unit" );
		final var builder = new EntityManagerFactoryBuilderImpl(
				new PersistenceConfigurationDescriptor( configuration ), Map.of( "test.integration", "integration" ),
				baseline -> {
					baseline.getConfigurationValues().put( "test.unit", "baseline" );
					baseline.getConfigurationValues().put( "test.integration", "baseline" );
					baseline.getConfigurationValues().put( "test.baseline", "baseline" );
				} );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( "test.unit", "unit" )
					.containsEntry( "test.integration", "integration" ).containsEntry( "test.baseline", "baseline" );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void selectedHibernateXmlOverridesUnitProperties(boolean hibernateConfiguration) {
		final var configuration = configuration( hibernateConfiguration )
				.property( GENERATE_STATISTICS, false )
				.property( CFG_XML_FILE, "org/hibernate/orm/test/bootstrap/guide/settings.cfg.xml" );
		final var builder = builder( configuration );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( GENERATE_STATISTICS, "true" );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@Test
	void integrationOverridesSelectedHibernateXml() {
		final var configuration = configuration( false )
				.property( GENERATE_STATISTICS, false )
				.property( CFG_XML_FILE, "org/hibernate/orm/test/bootstrap/guide/settings.cfg.xml" );
		final var builder = new EntityManagerFactoryBuilderImpl(
				new PersistenceConfigurationDescriptor( configuration ), Map.of( GENERATE_STATISTICS, false ) );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( GENERATE_STATISTICS, false );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void explicitTransactionCoordinatorIsRetained(boolean hibernateConfiguration) {
		final var coordinator = new JdbcResourceLocalTransactionCoordinatorBuilderImpl();
		final var builder = builder( configuration( hibernateConfiguration )
				.property( JAKARTA_TRANSACTION_TYPE, PersistenceUnitTransactionType.JTA )
				.property( TRANSACTION_COORDINATOR_STRATEGY, coordinator ) );
		try {
			assertThat( builder.getConfigurationValues().get( TRANSACTION_COORDINATOR_STRATEGY ) ).isSameAs( coordinator );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void malformedTransactionTypeRetainsItsFailure(boolean hibernateConfiguration) {
		assertThatThrownBy( () -> {
			if ( hibernateConfiguration ) {
				builder( configuration( true ).property( JAKARTA_TRANSACTION_TYPE, "bogus" ) );
			}
			else {
				new EntityManagerFactoryBuilderImpl( new PersistenceConfigurationDescriptor( configuration( false ) ),
						Map.of( JAKARTA_TRANSACTION_TYPE, "bogus" ) );
			}
		} )
				.isInstanceOf( PersistenceException.class ).hasMessage( "Unknown TransactionType: 'bogus'" );
	}

	@Test
	void malformedCacheDefinitionRetainsPersistenceUnitDiagnostic() {
		assertThatThrownBy( () -> builder( configuration( false ).property( CLASS_CACHE_PREFIX + ".Entity", "" ) ) )
				.isInstanceOf( PersistenceException.class ).hasMessageContaining( "Cache region configuration" )
				.hasMessageContaining( "[persistence unit: assembly]" );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void selectedHibernateXmlRejectsDtdAndExternalEntitiesByDefault(boolean hibernateConfiguration) {
		final var configuration = configuration( hibernateConfiguration ).property( CFG_XML_FILE, DTD_ENTITY_CFG_XML );
		assertThatThrownBy( () -> builder( configuration ) ).isInstanceOf( HibernateException.class );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void unitPropertyAllowsDtdAndExternalEntitiesInSelectedHibernateXml(boolean hibernateConfiguration) {
		final var configuration = configuration( hibernateConfiguration )
				.property( XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES, "true" )
				.property( CFG_XML_FILE, DTD_ENTITY_CFG_XML );
		final var builder = builder( configuration );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( DTD_ENTITY_PROPERTY, "resolved" );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@Test
	void integrationSettingAllowsDtdAndExternalEntitiesInSelectedHibernateXml() {
		final var builder = new EntityManagerFactoryBuilderImpl(
				new PersistenceConfigurationDescriptor( configuration( false ) ),
				Map.of( CFG_XML_FILE, DTD_ENTITY_CFG_XML, XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES, true ) );
		try {
			assertThat( builder.getConfigurationValues() ).containsEntry( DTD_ENTITY_PROPERTY, "resolved" );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( builder.getStandardServiceRegistry() );
		}
	}

	@Test
	void integrationSettingOverridesUnitPropertyForSelectedHibernateXml() {
		final var configuration = configuration( false )
				.property( XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES, "true" )
				.property( CFG_XML_FILE, DTD_ENTITY_CFG_XML );
		assertThatThrownBy( () -> new EntityManagerFactoryBuilderImpl(
				new PersistenceConfigurationDescriptor( configuration ),
				Map.of( XML_ALLOW_DTD_AND_EXTERNAL_ENTITIES, false ) ) )
				.isInstanceOf( HibernateException.class );
	}

	private static PersistenceConfiguration configuration(boolean hibernateConfiguration) {
		final PersistenceConfiguration configuration = hibernateConfiguration
				? new HibernatePersistenceConfiguration( "assembly" ) : new PersistenceConfiguration( "assembly" );
		return configuration.property( DIALECT, H2Dialect.class.getName() )
				.property( ALLOW_METADATA_ON_BOOT, false )
				.property( CONNECTION_PROVIDER, new UserSuppliedConnectionProviderImpl() )
				.property( URL, "jdbc:unit" ).property( DRIVER, "unit-driver" );
	}

	private static EntityManagerFactoryBuilderImpl builder(PersistenceConfiguration configuration) {
		return configuration instanceof HibernatePersistenceConfiguration hibernateConfiguration
				? new EntityManagerFactoryBuilderImpl( hibernateConfiguration )
				: new EntityManagerFactoryBuilderImpl( new PersistenceConfigurationDescriptor( configuration ), Map.of() );
	}
}
