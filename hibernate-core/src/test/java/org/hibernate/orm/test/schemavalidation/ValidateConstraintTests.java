package org.hibernate.orm.test.schemavalidation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.NaturalId;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.ImplicitConstraintNameSource;
import org.hibernate.boot.model.naming.ImplicitForeignKeyNameSource;
import org.hibernate.boot.model.naming.ImplicitIndexNameSource;
import org.hibernate.boot.model.naming.ImplicitNamingStrategy;
import org.hibernate.boot.model.naming.ImplicitNamingStrategyJpaCompliantImpl;
import org.hibernate.boot.model.naming.ImplicitUniqueKeyNameSource;
import org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.SybaseDialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.service.spi.ServiceRegistryImplementor;
import org.hibernate.testing.jdbc.JdbcUtils;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistryFunctionalTesting;
import org.hibernate.testing.orm.junit.ServiceRegistryProducer;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.JdbcMetadataAccessStrategy;
import org.hibernate.tool.schema.internal.ConstraintValidationType;
import org.hibernate.tool.schema.internal.HibernateSchemaManagementTool;
import org.hibernate.tool.schema.spi.CommandAcceptanceException;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExceptionHandler;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;
import org.hibernate.tool.schema.spi.SchemaValidationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.hibernate.cfg.SchemaToolingSettings.FOREIGN_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;

/**
 * @author Steve Ebersole
 */
@ParameterizedClass
@MethodSource("validationTypes")
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
@ServiceRegistryFunctionalTesting
public class ValidateConstraintTests implements ServiceRegistryProducer {
	public static List<ConstraintValidationType> validationTypes() {
		return List.of( ConstraintValidationType.NONE, ConstraintValidationType.NAMED, ConstraintValidationType.ALL );
	}

	private final ConstraintValidationType validationType;
	private Metadata schemaToDrop;

	public ValidateConstraintTests(ConstraintValidationType validationType) {
		this.validationType = validationType;
	}

	@Override
	public StandardServiceRegistry produceServiceRegistry(StandardServiceRegistryBuilder builder) {
		return builder.applySetting( INDEX_VALIDATION, validationType )
				.applySetting( UNIQUE_KEY_VALIDATION, validationType )
				.applySetting( FOREIGN_KEY_VALIDATION, validationType )
				.build();
	}

	@AfterEach
	void tearDown(ServiceRegistryScope registryScope) {
		if ( schemaToDrop == null ) {
			return;
		}
		final ServiceRegistryImplementor registry = (ServiceRegistryImplementor) registryScope.getRegistry();

		final HibernateSchemaManagementTool schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		dropSchema( schemaToDrop, schemaTooling, registry );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void testValidationOfConstraints(ServiceRegistryScope registryScope) {
		final ServiceRegistryImplementor registry = (ServiceRegistryImplementor) registryScope.getRegistry();

		final Metadata schema1 = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, Person1.class )
				.buildMetadata();
		final Metadata schema2 = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, Person2.class )
				.buildMetadata();
		final Metadata schema3 = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, Person3.class )
				.buildMetadata();
		final Metadata schema4 = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, Person4.class )
				.buildMetadata();
		final Metadata schema5 = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, Person5.class )
				.buildMetadata();

		final HibernateSchemaManagementTool schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		// create the initial schema
		System.out.println( "> Creation" );
		createSchema( schema1, schemaTooling, registry );
		schemaToDrop = schema1;

		// validate the first schema change
		System.out.println( "> Migration #1" );
		// the index on name has a generated name
		assertValidation(
				false,
				null,
				() -> validateSchema( schema2, schemaTooling, registry )
		);
		dropSchema( schema1, schemaTooling, registry );
		createSchema( schema2, schemaTooling, registry );
		schemaToDrop = schema2;

		// validate the second schema change
		System.out.println( "> Migration #2" );
		// the unique key of the natural id has a generated name
		assertValidation(
				false,
				null,
				() -> validateSchema( schema3, schemaTooling, registry )
		);
		dropSchema( schema2, schemaTooling, registry );
		createSchema( schema3, schemaTooling, registry );
		schemaToDrop = schema3;

		// validate the 3rd schema change
		System.out.println( "> Migration #3" );
		// the index on gender has a generated name
		assertValidation(
				false,
				null,
				() -> validateSchema( schema4, schemaTooling, registry )
		);
		dropSchema( schema3, schemaTooling, registry );
		createSchema( schema4, schemaTooling, registry );
		schemaToDrop = schema4;

		// validate the 4th schema change
		System.out.println( "> Migration #4" );
		// the indexes are explicitly named
		assertValidation(
				true,
				null,
				() -> validateSchema( schema5, schemaTooling, registry )
		);
		dropSchema( schema4, schemaTooling, registry );
		createSchema( schema5, schemaTooling, registry );
		schemaToDrop = schema5;

	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	void testValidationOfIndexCreatedByHibernate(ServiceRegistryScope registryScope) {
		final ServiceRegistryImplementor registry = (ServiceRegistryImplementor) registryScope.getRegistry();

		final Metadata schema = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, Person2.class )
				.buildMetadata();

		final HibernateSchemaManagementTool schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// the database may report the indexed column in a different case than the mapping
		validateSchema( schema, schemaTooling, registry );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	void testValidationOfUniqueKeyCreatedByHibernate(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSchema( registryScope, Person6.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// the database may name the index backing the unique key differently than the constraint
		validateSchema( schema, schemaTooling, registry );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(SybaseDialect.class)
	void testValidationOfNullableUniqueKey(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSchema( registryScope, Person1.class );
		final var nullable = buildSchema( registryScope, Person6.class );
		final var required = buildSchema( registryScope, Person8.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// Sybase omits a unique key on nullable columns, but creates it on non-null columns.
		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			validateSchema( nullable, schemaTooling, registry, strategy );
			assertValidation(
					true,
					"Missing unique constraint",
					() -> validateSchema( required, schemaTooling, registry, strategy )
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void testValidationOfUniqueKeyWithReorderedColumns(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSchema( registryScope, Person8.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// the order of the columns does not affect uniqueness
		validateSchema( buildSchema( registryScope, Person9.class ), schemaTooling, registry );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	void testValidationOfUniqueKeyRequiresUniqueIndex(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSchema( registryScope, Person7.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// a plain index with the name of the unique key does not enforce uniqueness
		assertValidation(
				true,
				"is not unique",
				() -> validateSchema( buildSchema( registryScope, Person8.class ), schemaTooling, registry )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	@RequiresDialect(H2Dialect.class)
	void testValidationOfUniqueKeyWithSameNamedNonUniqueIndex(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSchema( registryScope, Person8.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;
		// H2 names the unique index backing the constraint differently,
		// so a plain index may have the name of the constraint
		executeStatements( registry, "create index person_ssn_name_uk on persons (ssn, name)" );

		// the unique index backing the constraint is found by its columns
		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			validateSchema( schema, schemaTooling, registry, strategy );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void testValidationOfUniqueKeyRequiresUnconditionalIndex(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSchema( registryScope, Person1.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;
		executeStatements(
				registry,
				"create unique index active_person_uk on persons (ssn, name) where dob is not null",
				"create unique index person_ssn_name_uk on persons (ssn, name) where dob is not null",
				// a partial unique index does not prevent duplicates outside its predicate
				"insert into persons (id, ssn, name) values (1, '123', 'John')",
				"insert into persons (id, ssn, name) values (2, '123', 'John')"
		);

		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			// a differently named partial unique index does not back the unique key,
			// which has a generated name
			assertValidation(
					false,
					"Missing unique constraint",
					() -> validateSchema(
							buildSchema( registryScope, Person6.class ),
							schemaTooling,
							registry,
							strategy
					)
			);
			// nor does a partial unique index with the name of the unique key
			assertValidation(
					true,
					"is partial",
					() -> validateSchema(
							buildSchema( registryScope, Person8.class ),
							schemaTooling,
							registry,
							strategy
					)
			);
		}
	}

	/**
	 * Assert that the validation fails if the validation type covers the invalid
	 * constraint: {@link ConstraintValidationType#NAMED} only covers constraints
	 * with an explicit name.
	 */
	private void assertValidation(boolean explicitlyNamed, String expectedMessage, Runnable validation) {
		final boolean expectFailure = validationType == ConstraintValidationType.ALL
				|| validationType == ConstraintValidationType.NAMED && explicitlyNamed;
		try {
			validation.run();
			if ( expectFailure ) {
				fail( "Expecting an exception" );
			}
		}
		catch (SchemaManagementException expected) {
			if ( !expectFailure ) {
				fail( "Not expecting an exception", expected );
			}
			if ( expectedMessage != null ) {
				assertThat( expected.getMessage() ).contains( expectedMessage );
			}
		}
	}

	private static void executeStatements(ServiceRegistryImplementor registry, String... statements) {
		JdbcUtils.withConnection( registry, connection -> {
			try ( var statement = connection.createStatement() ) {
				for ( var sql : statements ) {
					statement.execute( sql );
				}
			}
			if ( !connection.getAutoCommit() ) {
				connection.commit();
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21461")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void testValidationOfUniqueKeyOnUnknownColumn(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildSnakeCaseSchema( registryScope, Badge.class );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// the unique constraint names the column [badgenumber], which does not exist
		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			for ( var badge : List.of( BadgeWithUnknownColumn.class, BadgeWithPrefixedUnknownColumn.class ) ) {
				// the unique constraint is explicitly named, even if its name starts with UK
				assertValidation(
						true,
						"refers to columns [badgenumber], which are not columns of the table",
						() -> validateSchema(
								buildSnakeCaseSchema( registryScope, badge ),
								schemaTooling,
								registry,
								strategy
						)
				);
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void testNamedValidationOfExplicitlyNamedConstraints(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildShelfSchema( registryScope, UnconstrainedShelf.class, null );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// the names are explicit, although they start like the names Hibernate generates
		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			assertShelfConstraintsValidated(
					validationType != ConstraintValidationType.NONE,
					List.of( "IDX_explicit", "UK_explicit", "FK_shelf_library" ),
					registry,
					strategy,
					() -> validateSchema(
							buildShelfSchema( registryScope, ExplicitlyNamedShelf.class, null ),
							schemaTooling,
							registry,
							strategy
					)
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void testNamedValidationOfConstraintsWithGeneratedNames(ServiceRegistryScope registryScope) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = buildShelfSchema( registryScope, UnconstrainedShelf.class, null );
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		// the names are generated, although they do not start like the names Hibernate generates
		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			assertShelfConstraintsValidated(
					validationType == ConstraintValidationType.ALL,
					List.of( "custom_generated_index", "custom_generated_unique", "custom_generated_fk" ),
					registry,
					strategy,
					() -> validateSchema(
							buildShelfSchema( registryScope, ImplicitlyNamedShelf.class, new CustomGeneratedNames() ),
							schemaTooling,
							registry,
							strategy
					)
			);
		}
	}

	/**
	 * Assert that validation reports the missing index, unique key, and foreign key
	 * with the given names, or nothing if the constraints are not validated. The
	 * foreign key is only expected on databases where it is created by
	 * {@code alter table}, since it is not validated on the others.
	 *
	 * @param strategy the strategy for reading JDBC metadata which the validation uses
	 */
	private static void assertShelfConstraintsValidated(
			boolean validated,
			List<String> names,
			ServiceRegistryImplementor registry,
			JdbcMetadataAccessStrategy strategy,
			Runnable validation) {
		final boolean foreignKeysValidated = registry.requireService( JdbcEnvironment.class ).getDialect()
				.getForeignKeySupport().supportsAlterTableConstraints();
		final var expectedNames = foreignKeysValidated ? names : names.subList( 0, 2 );
		if ( validated ) {
			assertThatThrownBy( validation::run )
					.as( "with %s", strategy )
					.isInstanceOfSatisfying( SchemaValidationException.class, e -> {
						assertThat( e.getProblems() ).as( "with %s", strategy ).hasSize( expectedNames.size() );
						for ( var name : expectedNames ) {
							assertThat( e.getProblems() ).as( "with %s", strategy ).anyMatch( p -> p.contains( name ) );
						}
					} );
		}
		else {
			assertThatCode( validation::run ).as( "with %s", strategy ).doesNotThrowAnyException();
		}
	}

	private static Metadata buildShelfSchema(
			ServiceRegistryScope registryScope,
			Class<?> shelf,
			ImplicitNamingStrategy implicitNamingStrategy) {
		final var metadataBuilder = new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Library.class, shelf )
				.getMetadataBuilder();
		if ( implicitNamingStrategy != null ) {
			metadataBuilder.applyImplicitNamingStrategy( implicitNamingStrategy );
		}
		return metadataBuilder.build();
	}

	/**
	 * Generates names which do not start like the names Hibernate generates.
	 */
	public static class CustomGeneratedNames extends ImplicitNamingStrategyJpaCompliantImpl {
		@Override
		public Identifier determineIndexName(ImplicitIndexNameSource source) {
			if ( source.getUserProvidedIdentifier() != null ) {
				return super.determineIndexName( source );
			}
			// a dialect may represent a unique key as a unique index, as Spanner does
			return Identifier.toIdentifier( source.kind() == ImplicitConstraintNameSource.Kind.UNIQUE_KEY
					? "custom_generated_unique"
					: "custom_generated_index" );
		}

		@Override
		public Identifier determineUniqueKeyName(ImplicitUniqueKeyNameSource source) {
			return source.getUserProvidedIdentifier() == null
					? Identifier.toIdentifier( "custom_generated_unique" )
					: super.determineUniqueKeyName( source );
		}

		@Override
		public Identifier determineForeignKeyName(ImplicitForeignKeyNameSource source) {
			return source.getUserProvidedIdentifier() == null
					? Identifier.toIdentifier( "custom_generated_fk" )
					: super.determineForeignKeyName( source );
		}
	}

	private static Metadata buildSnakeCaseSchema(ServiceRegistryScope registryScope, Class<?> badge) {
		return new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClass( badge )
				.getMetadataBuilder()
				.applyPhysicalNamingStrategy( new PhysicalNamingStrategySnakeCaseImpl() )
				.build();
	}

	private static Metadata buildSchema(ServiceRegistryScope registryScope, Class<?> person) {
		return new MetadataSources( registryScope.getRegistry() )
				.addAnnotatedClasses( Gender.class, person )
				.buildMetadata();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void testValidationOfIndexOnQuotedColumn(ServiceRegistryScope registryScope) {
		assertQuotedColumnsDistinguished( registryScope, QuotedColumns1.class, QuotedColumns2.class, "quoted_idx" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void testValidationOfUniqueKeyOnQuotedColumn(ServiceRegistryScope registryScope) {
		assertQuotedColumnsDistinguished( registryScope, QuotedColumns3.class, QuotedColumns4.class, "quoted_uk" );
	}

	/**
	 * Create the schema of the first entity, which has an index or unique key
	 * on the quoted column {@code "code"}, and validate it against the second,
	 * which has the same index or unique key on the distinct quoted column
	 * {@code "Code"}.
	 */
	private void assertQuotedColumnsDistinguished(
			ServiceRegistryScope registryScope,
			Class<?> created,
			Class<?> mismatched,
			String constraintName) {
		final var registry = (ServiceRegistryImplementor) registryScope.getRegistry();
		final var schema = new MetadataSources( registry ).addAnnotatedClass( created ).buildMetadata();
		final var schemaTooling = new HibernateSchemaManagementTool();
		schemaTooling.injectServices( registry );

		createSchema( schema, schemaTooling, registry );
		schemaToDrop = schema;

		for ( var strategy : JdbcMetadataAccessStrategy.values() ) {
			validateSchema( schema, schemaTooling, registry, strategy );
			// the index or unique key is explicitly named
			assertValidation(
					true,
					constraintName,
					() -> validateSchema(
							new MetadataSources( registry ).addAnnotatedClass( mismatched ).buildMetadata(),
							schemaTooling,
							registry,
							strategy
					)
			);
		}
	}

	private void validateSchema(
			Metadata schema,
			HibernateSchemaManagementTool schemaTooling,
			ServiceRegistryImplementor registry) {
		SchemaManagementToolCoordinator.performDatabaseAction(
				Action.VALIDATE,
				schema,
				schemaTooling,
				registry,
				new Options( registry ),
				ContributableMatcher.ALL
		);
	}

	private void validateSchema(
			Metadata schema,
			HibernateSchemaManagementTool schemaTooling,
			ServiceRegistryImplementor registry,
			JdbcMetadataAccessStrategy strategy) {
		final var settings = new HashMap<>( registry.requireService( ConfigurationService.class ).getSettings() );
		settings.put( HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY, strategy );
		SchemaManagementToolCoordinator.performDatabaseAction(
				Action.VALIDATE,
				schema,
				schemaTooling,
				registry,
				new Options( settings ),
				ContributableMatcher.ALL
		);
	}

	private void updateSchema(
			Metadata schema,
			HibernateSchemaManagementTool schemaTooling,
			ServiceRegistryImplementor registry) {
		SchemaManagementToolCoordinator.performDatabaseAction(
				Action.UPDATE,
				schema,
				schemaTooling,
				registry,
				new Options( registry ),
				ContributableMatcher.ALL
		);
	}

	private static void createSchema(
			Metadata schema,
			HibernateSchemaManagementTool schemaTooling,
			ServiceRegistryImplementor registry) {
		SchemaManagementToolCoordinator.performDatabaseAction(
				Action.CREATE_ONLY,
				schema,
				schemaTooling,
				registry,
				new Options( registry ),
				ContributableMatcher.ALL
		);
	}

	private static void dropSchema(
			Metadata metadata,
			HibernateSchemaManagementTool schemaTooling,
			ServiceRegistryImplementor registry) {
		SchemaManagementToolCoordinator.performDatabaseAction(
				Action.DROP,
				metadata,
				schemaTooling,
				registry,
				new Options( registry ),
				ContributableMatcher.ALL
		);
	}

	enum Gender { MALE, FEMALE }

	@Entity(name="Person1")
	@Table(name="persons")
	public static class Person1 {
		@Id
		private Integer id;
		@Column(nullable = false)
		private String ssn;
		@Column(nullable = false)
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person2")
	@Table(name="persons",
			indexes = @Index(columnList = "name"))
	public static class Person2 {
		@Id
		private Integer id;
		@Column(nullable = false)
		private String ssn;
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person3")
	@Table(name="persons",
			indexes = @Index(columnList = "name"))
	public static class Person3 {
		@Id
		private Integer id;
		@NaturalId
		@Column(nullable = false)
		private String ssn;
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person4")
	@Table(name="persons",
			indexes = {
				@Index(columnList = "name"),
				@Index(columnList = "gender")
			}
	)
	public static class Person4 {
		@Id
		private Integer id;
		@NaturalId
		@Column(nullable = false)
		private String ssn;
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person5")
	@Table(name="persons",
			indexes = {
				@Index(name = "person_name", columnList = "name"),
				@Index(name = "person_gender", columnList = "gender")
			}
	)
	public static class Person5 {
		@Id
		private Integer id;
		@NaturalId
		@Column(nullable = false)
		private String ssn;
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person6")
	@Table(name="persons",
			uniqueConstraints = @UniqueConstraint(columnNames = {"ssn", "name"}))
	public static class Person6 {
		@Id
		private Integer id;
		private String ssn;
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person7")
	@Table(name="persons",
			indexes = @Index(name = "person_ssn_name_uk", columnList = "ssn, name"))
	public static class Person7 {
		@Id
		private Integer id;
		@Column(nullable = false)
		private String ssn;
		@Column(nullable = false)
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person8")
	@Table(name="persons",
			uniqueConstraints = @UniqueConstraint(name = "person_ssn_name_uk", columnNames = {"ssn", "name"}))
	public static class Person8 {
		@Id
		private Integer id;
		@Column(nullable = false)
		private String ssn;
		@Column(nullable = false)
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="Person9")
	@Table(name="persons",
			uniqueConstraints = @UniqueConstraint(name = "person_ssn_name_uk", columnNames = {"name", "ssn"}))
	public static class Person9 {
		@Id
		private Integer id;
		@Column(nullable = false)
		private String ssn;
		@Column(nullable = false)
		private String name;
		private Gender gender;
		private Instant dob;
	}

	@Entity(name="QuotedColumns1")
	@Table(name="quoted_columns",
			indexes = @Index(name = "quoted_idx", columnList = "`code`"))
	public static class QuotedColumns1 {
		@Id
		private Integer id;
		@Column(name = "`Code`")
		private String upperCode;
		@Column(name = "`code`")
		private String lowerCode;
	}

	@Entity(name="QuotedColumns2")
	@Table(name="quoted_columns",
			indexes = @Index(name = "quoted_idx", columnList = "`Code`"))
	public static class QuotedColumns2 {
		@Id
		private Integer id;
		@Column(name = "`Code`")
		private String upperCode;
		@Column(name = "`code`")
		private String lowerCode;
	}

	@Entity(name="QuotedColumns3")
	@Table(name="quoted_columns",
			uniqueConstraints = @UniqueConstraint(name = "quoted_uk", columnNames = "`code`"))
	public static class QuotedColumns3 {
		@Id
		private Integer id;
		@Column(name = "`Code`")
		private String upperCode;
		@Column(name = "`code`")
		private String lowerCode;
	}

	@Entity(name="QuotedColumns4")
	@Table(name="quoted_columns",
			uniqueConstraints = @UniqueConstraint(name = "quoted_uk", columnNames = "`Code`"))
	public static class QuotedColumns4 {
		@Id
		private Integer id;
		@Column(name = "`Code`")
		private String upperCode;
		@Column(name = "`code`")
		private String lowerCode;
	}

	@Entity(name="Badge")
	@Table(name="badges")
	public static class Badge {
		@Id
		private Integer id;
		private String badgeNumber;
	}

	@Entity(name="BadgeWithUnknownColumn")
	@Table(name="badges",
			uniqueConstraints = @UniqueConstraint(name = "badge_number_uk", columnNames = "badgenumber"))
	public static class BadgeWithUnknownColumn {
		@Id
		private Integer id;
		private String badgeNumber;
	}

	@Entity(name="BadgeWithPrefixedUnknownColumn")
	@Table(name="badges",
			uniqueConstraints = @UniqueConstraint(name = "UK_badge_number", columnNames = "badgenumber"))
	public static class BadgeWithPrefixedUnknownColumn {
		@Id
		private Integer id;
		private String badgeNumber;
	}

	@Entity(name="Library")
	@Table(name="libraries")
	public static class Library {
		@Id
		private Integer id;
	}

	/**
	 * Creates the table of shelves without an index, a unique key, or a foreign key.
	 */
	@Entity(name="UnconstrainedShelf")
	@Table(name="shelves")
	public static class UnconstrainedShelf {
		@Id
		private Integer id;
		private String code;
		@Column(nullable = false)
		private String label;
		@Column(name = "library_id")
		private Integer libraryId;
	}

	@Entity(name="ExplicitlyNamedShelf")
	@Table(name="shelves",
			indexes = @Index(name = "IDX_explicit", columnList = "code"),
			uniqueConstraints = @UniqueConstraint(name = "UK_explicit", columnNames = "label"))
	public static class ExplicitlyNamedShelf {
		@Id
		private Integer id;
		private String code;
		@Column(nullable = false)
		private String label;
		@ManyToOne
		@JoinColumn(name = "library_id", foreignKey = @ForeignKey(name = "FK_shelf_library"))
		private Library library;
	}

	@Entity(name="ImplicitlyNamedShelf")
	@Table(name="shelves",
			indexes = @Index(columnList = "code"),
			uniqueConstraints = @UniqueConstraint(columnNames = "label"))
	public static class ImplicitlyNamedShelf {
		@Id
		private Integer id;
		private String code;
		@Column(nullable = false)
		private String label;
		@ManyToOne
		@JoinColumn(name = "library_id")
		private Library library;
	}

	private static class Options implements ExecutionOptions, ExceptionHandler {
		private final Map<String, Object> settings;

		public Options(Map<String, Object> settings) {
			this.settings = settings;
		}

		public Options(ServiceRegistryImplementor registry) {
			this( registry.requireService( ConfigurationService.class ).getSettings() );
		}

		@Override
		public void handleException(CommandAcceptanceException exception) {
			throw exception;
		}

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
			return this;
		}
	}
}
