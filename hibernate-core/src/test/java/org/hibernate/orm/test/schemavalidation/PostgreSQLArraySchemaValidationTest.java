/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.schemavalidation;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.JdbcMetadataAccessStrategy;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.internal.ExceptionHandlerLoggedImpl;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExceptionHandler;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaManagementTool;
import org.hibernate.type.SqlTypes;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistryFunctionalTesting;
import org.hibernate.testing.orm.junit.ServiceRegistryProducer;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.MethodSource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Test that schema validation correctly detects incompatible PostgreSQL array element types.
 */
@JiraKey(value = "HHH-20887")
@TestInstance( TestInstance.Lifecycle.PER_METHOD )
@ParameterizedClass
@MethodSource("extractorStrategies")
@ServiceRegistryFunctionalTesting
@RequiresDialect( value = PostgreSQLDialect.class )
@DomainModel(annotatedClasses = PostgreSQLArraySchemaValidationTest.IntegerArrayEntity.class)
public class PostgreSQLArraySchemaValidationTest implements ServiceRegistryProducer {
	static List<JdbcMetadataAccessStrategy> extractorStrategies() {
		return List.of(
				JdbcMetadataAccessStrategy.GROUPED,
				JdbcMetadataAccessStrategy.INDIVIDUALLY
		);
	}

	private final JdbcMetadataAccessStrategy jdbcMetadataExtractorStrategy;

	public PostgreSQLArraySchemaValidationTest(JdbcMetadataAccessStrategy jdbcMetadataExtractorStrategy) {
		this.jdbcMetadataExtractorStrategy = jdbcMetadataExtractorStrategy;
	}

	@Override
	public StandardServiceRegistry produceServiceRegistry(StandardServiceRegistryBuilder builder) {
		return builder
				.applySetting( HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY, jdbcMetadataExtractorStrategy )
				.build();
	}

	@BeforeEach
	void setUp(DomainModelScope modelScope) {
		final var model = modelScope.getDomainModel();
		model.orderColumns( false );
		model.validate();

		dropSchema( model );
		createSchema( model );
	}

	private void createSchema(MetadataImplementor model) {
		new SchemaExport().create( EnumSet.of( TargetType.DATABASE ), model );
	}

	@AfterEach
	void tearDown(DomainModelScope modelScope) {
		final var model = modelScope.getDomainModel();
		model.orderColumns( false );
		model.validate();

		dropSchema( model );
	}

	private void dropSchema(MetadataImplementor model) {
		new SchemaExport().drop( EnumSet.of( TargetType.DATABASE ), model );
	}

	@Test
	public void testIncompatibleArrayElementTypeValidationFails(ServiceRegistryScope registryScope) {
		// Database has INTEGER[] but entity expects VARCHAR[]
		final var newModel = (MetadataImplementor) new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( VarcharArrayEntity.class )
				.buildMetadata();
		newModel.orderColumns( false );
		newModel.validate();

		final var tool = registryScope.getRegistry().requireService( SchemaManagementTool.class );

		final var execOptions = new ExecutionOptions() {
			final Map<String, Object> settings = registryScope.getRegistry().requireService( ConfigurationService.class ).getSettings();

			@Override
			public Map<String, Object> getConfigurationValues() {
				return settings;
			}

			@Override
			public boolean shouldManageNamespaces() {
				return false;
			}

			@Override
			public ExceptionHandler getExceptionHandler() {
				return ExceptionHandlerLoggedImpl.INSTANCE;
			}
		};

		// Validation should fail because the array element types are incompatible
		assertThrows( SchemaManagementException.class,
				() -> tool.getSchemaValidator( null ).doValidation( newModel, execOptions, ContributableMatcher.ALL ) );
	}

	@Test
	public void testMatchingIntegerArrayValidationSucceeds(ServiceRegistryScope registryScope) {
		// Database has INTEGER[] and entity also expects INTEGER[]
		final var newModel = (MetadataImplementor) new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( IntegerArrayEntity.class )
				.buildMetadata();
		newModel.orderColumns( false );
		newModel.validate();

		final var tool = registryScope.getRegistry().requireService( SchemaManagementTool.class );

		final var execOptions = new ExecutionOptions() {
			final Map<String, Object> settings = registryScope.getRegistry().requireService( ConfigurationService.class ).getSettings();

			@Override
			public Map<String, Object> getConfigurationValues() {
				return settings;
			}

			@Override
			public boolean shouldManageNamespaces() {
				return false;
			}

			@Override
			public ExceptionHandler getExceptionHandler() {
				return ExceptionHandlerLoggedImpl.INSTANCE;
			}
		};

		// Validation should succeed because the array element types match
		assertDoesNotThrow( () -> tool.getSchemaValidator( null ).doValidation( newModel, execOptions, ContributableMatcher.ALL ) );
	}

	@SuppressWarnings("unused")
	@Entity(name = "TestEntity")
	public static class IntegerArrayEntity {
		@Id
		public Long id;

		@JdbcTypeCode(SqlTypes.ARRAY)
		@Column(name = "values")
		List<Integer> values;
	}

	@SuppressWarnings("unused")
	@Entity(name = "TestEntity")
	public static class VarcharArrayEntity {
		@Id
		public Long id;

		@JdbcTypeCode(SqlTypes.ARRAY)
		@Column(name = "values")
		List<String> values;
	}
}
