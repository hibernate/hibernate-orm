package org.hibernate.orm.test.mapping.encrypted;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.NaturalId;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.NamingHelper;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.SessionFactoryBuilderService;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.tool.hbm2ddl.KeyRotation;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.internal.ExceptionHandlerHaltImpl;
import org.hibernate.tool.schema.internal.HibernateSchemaManagementTool;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.EncryptionKeyRotator;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaManagementTool;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;

import org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_MANAGER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_VERSION;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY;
import static org.hibernate.cfg.JdbcSettings.CONNECTION_PROVIDER;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_HBM2DDL_CONNECTION;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO;
import static org.hibernate.cfg.SchemaToolingSettings.JAKARTA_HBM2DDL_DATABASE_ACTION;
import static org.hibernate.cfg.SchemaToolingSettings.JAKARTA_HBM2DDL_SCRIPTS_ACTION;
import static org.hibernate.cfg.SchemaToolingSettings.SCHEMA_MANAGEMENT_TOOL;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedAttributeTest.KEY;
import static org.hibernate.pretty.MessageHelper.naturalIdInfoString;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
@ServiceRegistry(settings = @Setting(name = ENCRYPTION_KEY, value = KEY))
@DomainModel(annotatedClasses = { EncryptedKeyRotationTest.Customer.class, EncryptedKeyRotationTest.Contact.class })
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
class EncryptedKeyRotationTest {
	static final String NEW_KEY = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";
	private static final byte[] DATA = { 0, 1, -1, 0, 42 };

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	static org.hibernate.SessionFactory factory(StandardServiceRegistryBuilder builder, Class<?>... entities) {
		return new MetadataSources( builder.build() ).addAnnotatedClasses( entities )
				.buildMetadata().buildSessionFactory();
	}

	static StandardServiceRegistryBuilder rotation() {
		return new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY, KEY )
				.applySetting( ENCRYPTION_NEXT_KEY, NEW_KEY );
	}

	private static org.hibernate.SessionFactory retiredFactory() {
		return factory(
				new StandardServiceRegistryBuilder()
						.applySetting( ENCRYPTION_KEY, NEW_KEY )
						.applySetting( ENCRYPTION_KEY_VERSION, 2 ),
				Customer.class
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void automaticRotation(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var settings = rotation()
				.applySetting( HBM2DDL_AUTO, "execute-key-rotation" );
		try ( var factory = factory( settings, Customer.class ) ) {
			assertThat( stored( factory, "email", 1 )[1] ).isEqualTo( (byte) 2 );
			check( factory, 1 );
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void prepareWithoutKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		// Even a configured key manager must not be instantiated by standalone preparation.
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_MANAGER, "unavailable.KeyManager" )
				.build() ) {
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( Customer.class ).buildMetadata();
			final var export = new SchemaExport();
			export.beginKeyRotation( EnumSet.of( TargetType.DATABASE ), metadata );
			export.beginKeyRotation( EnumSet.of( TargetType.DATABASE ), metadata );
			assertThat( stored( scope.getSessionFactory(), "email_idx_old", 1 ) ).isNull();
			try ( var factory = factory( customKeyManager( 1, 7 ), Customer.class ) ) {
				factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
				assertThat( stored( factory, "email", 1 )[1] ).isEqualTo( (byte) 7 );
			}
			export.endKeyRotation( EnumSet.of( TargetType.DATABASE ), metadata );
		}
	}

	@Test
	void schemaExport(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var tool = new CountingTool();
		try ( var registry = rotation()
				.applySetting( SCHEMA_MANAGEMENT_TOOL, tool )
				.addService( SessionFactoryBuilderService.class, (model, context) -> {
					throw new AssertionError( "Schema export must not build a SessionFactory" );
				} )
				.applySetting( HBM2DDL_AUTO, "execute-key-rotation" )
				.build() ) {
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( Customer.class ).buildMetadata();
			final var export = new SchemaExport();
			assertThatThrownBy( () -> export.executeKeyRotation( EnumSet.of( TargetType.SCRIPT ), metadata ) )
					.isInstanceOf( SchemaManagementException.class );
			assertThat( tool.rotations ).isZero();
			export.executeKeyRotation( EnumSet.of( TargetType.DATABASE ), metadata );
			assertThat( tool.rotations ).isOne();
		}
		assertThat( stored( scope.getSessionFactory(), "email", 1 )[1] ).isEqualTo( (byte) 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void buildToolActions(SessionFactoryScope scope, @TempDir Path directory) throws IOException {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var properties = directory.resolve( "rotation.properties" );
		final var classes = List.of( Customer.class.getName() );
		final var loader = Thread.currentThread().getContextClassLoader();
		// The explicit build task takes precedence over startup schema actions.
		final var settings = JAKARTA_HBM2DDL_DATABASE_ACTION + ".orm=none\n";
		Files.writeString( properties, settings );
		KeyRotation.execute( Action.BEGIN_KEY_ROTATION, null, classes, properties.toFile(), null, List.of() );
		assertThat( stored( scope.getSessionFactory(), "email_idx_old", 1 ) ).isNull();
		Files.writeString( properties, settings + ENCRYPTION_KEY + "=" + KEY + "\n"
				+ ENCRYPTION_NEXT_KEY + "=" + NEW_KEY + "\n" );
		try ( var writer = factory( rotation(), Customer.class ) ) {
			KeyRotation.execute( Action.EXECUTE_KEY_ROTATION, null, classes, properties.toFile(), null, List.of() );
			assertThat( stored( writer, "email", 1 )[1] ).isEqualTo( (byte) 2 );
			assertThat( stored( writer, "email_idx_old", 1 ) ).isNotNull();
		}
		Files.writeString( properties, settings );
		// Resolve a named unit from the build's runtime classpath for cleanup.
		final var metaInf = Files.createDirectories( directory.resolve( "META-INF" ) );
		Files.writeString( metaInf.resolve( "persistence.xml" ), """
				<persistence xmlns="https://jakarta.ee/xml/ns/persistence" version="3.2">
					<persistence-unit name="key-rotation">
						<class>%s</class>
						<exclude-unlisted-classes>true</exclude-unlisted-classes>
					</persistence-unit>
				</persistence>
				""".formatted( Customer.class.getName() ) );
		KeyRotation.execute(
				Action.END_KEY_ROTATION,
				"key-rotation",
				List.of(),
				properties.toFile(),
				null,
				List.of( directory.toFile() )
		);
		assertThat( Thread.currentThread().getContextClassLoader() ).isSameAs( loader );
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement();
					var rows = statement.executeQuery( "select * from encrypted_customer where 1=0" ) ) {
				final var metadata = rows.getMetaData();
				for ( int i = 1; i <= metadata.getColumnCount(); i++ ) {
					assertThat( metadata.getColumnName( i ) ).isNotEqualToIgnoringCase( "email_idx_old" );
				}
			}
		} ) );
		try ( var retired = retiredFactory() ) {
			check( retired, 1 );
		}
	}

	@Test
	void excludedContributor(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		try ( var registry = rotation().build() ) {
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( Customer.class ).buildMetadata();
			final var options = SchemaManagementToolCoordinator.buildExecutionOptions(
					Map.of(),
					ExceptionHandlerHaltImpl.INSTANCE
			);
			assertThatThrownBy( () -> SchemaManagementToolCoordinator.performDatabaseAction(
					Action.EXECUTE_KEY_ROTATION,
					metadata,
					registry.requireService( SchemaManagementTool.class ),
					registry,
					options,
					ContributableMatcher.NONE
			) ).isInstanceOf( SchemaManagementException.class ).hasMessageContaining( "No encrypted columns" );
		}
		check( scope.getSessionFactory(), 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void suppliedConnection(SessionFactoryScope scope) throws SQLException {
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var access = scope.getSessionFactory().getJdbcServices().getBootstrapJdbcConnectionAccess();
		final var connection = access.obtainConnection();
		final boolean initial = connection.getAutoCommit();
		try {
			connection.setAutoCommit( true );
			final var settings = rotation()
					.applySetting( JAKARTA_HBM2DDL_CONNECTION, connection );
			try ( var factory = factory( settings, Customer.class ) ) {
				connection.setAutoCommit( false );
				assertThatThrownBy( () -> factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join() )
						.hasCauseInstanceOf( SchemaManagementException.class )
						.hasMessageContaining( "auto-commit" );
				assertThat( connection.getAutoCommit() ).isFalse();
				connection.setAutoCommit( true );
				factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
				assertThat( connection.getAutoCommit() ).isTrue();
				assertThat( stored( factory, "email", 1 )[1] ).isEqualTo( (byte) 2 );
			}
		}
		finally {
			connection.setAutoCommit( initial );
			access.releaseConnection( connection );
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void explicitRotation(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var tool = new CountingTool();
		final var settings = rotation()
				.applySetting( SCHEMA_MANAGEMENT_TOOL, tool )
				.applySetting( JAKARTA_HBM2DDL_DATABASE_ACTION + ".orm", "none" );
		try ( var factory = factory( settings, Customer.class ) ) {
			assertThat( tool.preparations ).isZero();
			factory.getSchemaManager().beginKeyRotation().toCompletableFuture().join();
			assertThat( tool.preparations ).isOne();
			assertThat( tool.rotations ).isZero();
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( tool.rotations ).isOne();
			assertThat( stored( factory, "email", 1 )[1] ).isEqualTo( (byte) 2 );
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	static class CountingTool extends HibernateSchemaManagementTool {
		int preparations;
		int rotations;

		@Override
		public EncryptionKeyRotator getEncryptionKeyRotator(Map<String, Object> options) {
			final var delegate = super.getEncryptionKeyRotator( options );
			return (action, metadata, execution, matcher, target) -> {
				if ( action == Action.BEGIN_KEY_ROTATION ) {
					preparations++;
				}
				if ( action == Action.EXECUTE_KEY_ROTATION ) {
					rotations++;
				}
				delegate.doRotation( action, metadata, execution, matcher, target );
			};
		}
	}

	@Test
	void rejectScriptRotation() {
		final var settings = rotation()
				.applySetting( JAKARTA_HBM2DDL_SCRIPTS_ACTION, "execute-key-rotation" );
		assertThatThrownBy( () -> factory( settings, Customer.class ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "database target" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rotationIndexesBelongToFactory() {
		try ( var registry = rotation().build() ) {
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( Customer.class ).buildMetadata();
			final var table = metadata.getEntityBinding( Customer.class.getName() ).getTable();
			final var column = table.getColumn( Identifier.toIdentifier( "email" ) );
			final var transformerFactory = column.getValueTransformerFactory();
			assertThat( transformerFactory ).isNotNull().isNotInstanceOf( ColumnValueTransformer.class );
			try ( var factory = metadata.buildSessionFactory() ) {
				final var sessionFactory = factory.unwrap( SessionFactoryImplementor.class );
				final var customer = sessionFactory.getMappingMetamodel().getEntityDescriptor( Customer.class );
				final var email = assertInstanceOf(
						OpaqueColumnValueTransformer.class,
						customer.findAttributeMapping( "email" ).asBasicValuedModelPart().getValueTransformer()
				);
				final var data = assertInstanceOf(
						OpaqueColumnValueTransformer.class,
						customer.findAttributeMapping( "data" ).asBasicValuedModelPart().getValueTransformer()
				);
				assertThat( column.getValueTransformer( sessionFactory ) ).isSameAs( email );
				final var type = sessionFactory.getTypeConfiguration().getBasicTypeForJavaType( String.class );
				final var argument = new QueryLiteral<>( "value", type );
				assertThat( email.getEqualityComparison().values( argument ) ).hasSize( 2 );
				assertThat( email.getAdditionalWrites() ).hasSize( 2 );
				assertThat( data.getEqualityComparison().values( argument ) ).hasSize( 2 );
				assertThat( data.getAdditionalWrites() ).hasSize( 1 );
				assertThat( column.getValueTransformerFactory() ).isSameAs( transformerFactory );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rollingDeployment(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var index = stored( scope.getSessionFactory(), "email_idx", 1 );
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var first = factory( rotation(), Customer.class );
				var second = factory( rotation(), Customer.class ) ) {
			first.inTransaction( session -> session.persist( new Customer( 2 ) ) );
			assertThat( stored( first, "email_idx_old", 2 ) ).isEqualTo( stored( first, "email_idx", 2 ) );
			scope.inTransaction( session -> session.find( Customer.class, 2 ).email = "changed@example.org" );
			final var wrongVersion = rotation().applySetting( ENCRYPTION_KEY_VERSION, 2 );
			rejectWriter( wrongVersion );
			final var stale = stored( first, "email_idx", 2 );
			assertThat( stored( first, "email", 2 )[1] ).isEqualTo( (byte) 1 );
			assertThatThrownBy( () -> manager.endKeyRotation().toCompletableFuture().join() )
					.hasCauseInstanceOf( SchemaManagementException.class );
			second.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( stored( first, "email_idx_old", 2 ) ).isEqualTo( stale );
			assertThat( stored( first, "email_idx_old", 1 ) ).isEqualTo( index );
			assertThat( stored( first, "email_idx", 1 ) ).isNotEqualTo( index );
			first.inTransaction( session -> session.find( Customer.class, 2 ).email = "2@example.org" );
			assertThat( stored( first, "email", 2 )[1] ).isEqualTo( (byte) 2 );
			assertDuplicate( second, 2 );
			assertDuplicate( first, 1 );
			second.inTransaction( session -> session.persist( new Customer( 3 ) ) );
			assertDuplicate( first, 3 );
			final var current = stored( second, "email", 3 );
			assertThat( current[1] ).isEqualTo( (byte) 2 );
			check( first, 3 );
			check( second, 1 );
			assertThatThrownBy( () -> check( scope.getSessionFactory(), 3 ) ).isInstanceOf( PersistenceException.class );
			checkPredicates( second );
			first.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( stored( first, "email", 3 ) ).isEqualTo( current );
			assertThat( stored( first, "email_idx_old", 1 ) ).isEqualTo( index );
			assertThat( stored( first, "data_idx", 1 ) ).isEqualTo( stored( second, "data_idx", 3 ) );
		}
		manager.endKeyRotation().toCompletableFuture().join();
		manager.endKeyRotation().toCompletableFuture().join();
		try ( var retired = retiredFactory() ) {
			check( retired, 1 );
			check( retired, 2 );
			check( retired, 3 );
			checkPredicates( retired );
			assertDuplicate( retired, 1 );
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 255 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void consecutiveRotations(int first, SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		final int second = first == 255 ? 1 : 2;
		final int third = second + 1;
		final var thirdKey = Base64.getEncoder().encodeToString( new byte[32] );
		try ( var factory = factory( rotation().applySetting( ENCRYPTION_KEY_VERSION, first ), Customer.class ) ) {
			factory.inTransaction( session -> session.persist( new Customer( 1 ) ) );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		// Repeating preparation must not switch writes back to the old key.
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		try ( var restart = factory( rotation().applySetting( ENCRYPTION_KEY_VERSION, first ), Customer.class ) ) {
			restart.inTransaction( session -> session.persist( new Customer( 2 ) ) );
			assertThat( stored( restart, "email", 2 )[1] ).isEqualTo( (byte) second );
		}
		final var skipped = rotation().applySetting( ENCRYPTION_KEY_VERSION, third );
		rejectWriter( skipped );

		// A single-key writer leaves a missing hash in the retained column.
		final var current = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY, NEW_KEY )
				.applySetting( ENCRYPTION_KEY_VERSION, second );
		try ( var single = factory( current, Customer.class ) ) {
			single.inTransaction( session -> session.persist( new Customer( 3 ) ) );
		}
		final var next = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY, NEW_KEY )
				.applySetting( ENCRYPTION_KEY_VERSION, second )
				.applySetting( ENCRYPTION_NEXT_KEY, thirdKey );
		try ( var factory = factory( next, Customer.class ) ) {
			final var stale = stored( factory, "email_idx_old", 1 );
			final var index = stored( factory, "email_idx", 1 );
			assertThat( stale ).isNotEqualTo( index );
			final var missing = stored( factory, "email_idx", 3 );
			factory.inTransaction( session -> session.persist( new Customer( 5 ) ) );
			assertThat( stored( factory, "email", 5 )[1] ).isEqualTo( (byte) second );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( stored( factory, "email_idx_old", 1 ) ).isEqualTo( index );
			assertThat( stored( factory, "email_idx_old", 3 ) ).isEqualTo( missing );
		}
		final var retired = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY, thirdKey )
				.applySetting( ENCRYPTION_KEY_VERSION, third );
		try ( var factory = factory( retired, Customer.class ) ) {
			for ( int id : List.of( 1, 2, 3, 5 ) ) {
				assertThat( stored( factory, "email", id )[1] ).isEqualTo( (byte) third );
				check( factory, id );
			}
			assertDuplicate( factory, 1 );
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rollbackOfFirstWriter(SessionFactoryScope scope) {
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var factory = factory( customKeyManager( 1, 7 ), Customer.class ) ) {
			// A rollback must leave the same factory able to initialize the next transaction.
			for ( int attempt = 0; attempt < 2; attempt++ ) {
				try ( var session = factory.openSession() ) {
					final var transaction = session.beginTransaction();
					session.persist( new Customer( 1 ) );
					session.flush();
					transaction.rollback();
				}
			}
		}
		// Neither transaction should have reserved version 7.
		try ( var factory = factory( rotation(), Customer.class ) ) {
			factory.inTransaction( session -> session.persist( new Customer( 1 ) ) );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( stored( factory, "email", 1 )[1] ).isEqualTo( (byte) 2 );
		}
		manager.endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void cacheKeySwitch(SessionFactoryScope scope) {
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		final var provider = new PreparedStatementSpyConnectionProvider();
		final var phaseReads = new ArrayList<String>();
		provider.spyContext.registerCallback( (statement, method, args, result) -> {
			if ( ( method.getName().equals( "executeQuery" ) || method.getName().equals( "prepareCall" ) )
					&& args != null && args.length == 1
					&& args[0] instanceof String sql && sql.contains( "upgrade_phase" ) ) {
				phaseReads.add( sql );
			}
		} );
		final var settings = rotation().applySetting( CONNECTION_PROVIDER, provider );
		try ( var writer = factory( settings, Customer.class );
				var coordinator = factory( rotation(), Customer.class ) ) {
			writer.inTransaction( session -> session.persist( new Customer( 1 ) ) );
			writer.inTransaction( session -> session.persist( new Customer( 2 ) ) );
			assertThat( phaseReads ).hasSize( 2 );

			coordinator.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			try ( var session = writer.openSession() ) {
				final var transaction = session.beginTransaction();
				session.persist( new Customer( 3 ) );
				session.flush();
				transaction.rollback();
			}
			assertThat( phaseReads ).hasSize( 3 );

			writer.inTransaction( session -> session.persist( new Customer( 3 ) ) );
			assertThat( phaseReads ).hasSize( 4 );
			writer.inStatelessTransaction( session -> session.insert( new Customer( 4 ) ) );
			assertThat( phaseReads ).hasSize( 4 );
			assertThat( stored( writer, "email", 4 )[1] ).isEqualTo( (byte) 2 );
		}
		finally {
			manager.endKeyRotation().toCompletableFuture().join();
		}
	}

	@Test
	@RequiresDialect(OracleDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void concurrentWriters(SessionFactoryScope scope) throws Exception {
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var factory = factory( rotation(), Customer.class );
				var session = factory.openSession() ) {
			// Commit the initial version assignment before testing concurrent writes.
			factory.inTransaction( other -> other.persist( new Customer( 1 ) ) );
			final var transaction = session.beginTransaction();
			session.persist( new Customer( 2 ) );
			session.flush();
			final var writer = CompletableFuture.runAsync( () ->
					factory.inTransaction( other -> other.persist( new Customer( 3 ) ) ) );
			try {
				writer.get( 5, TimeUnit.SECONDS );
				assertThat( stored( factory, "email", 3 )[1] ).isEqualTo( (byte) 1 );
			}
			finally {
				transaction.rollback();
				writer.join();
				factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			}
		}
		finally {
			manager.endKeyRotation().toCompletableFuture().join();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void writerSpanningSwitch(SessionFactoryScope scope) {
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var factory = factory( rotation(), Customer.class );
				var session = factory.openSession() ) {
			// The phase lock alone must prevent the switch, even after initialization.
			factory.inTransaction( other -> other.persist( new Customer( 3 ) ) );
			final var transaction = session.beginTransaction();
			session.persist( new Customer( 1 ) );
			session.flush();
			final var rotation = factory.getSchemaManager().executeKeyRotation().toCompletableFuture();
			try {
				assertThatThrownBy( () -> rotation.get( 200, TimeUnit.MILLISECONDS ) )
						.isInstanceOf( TimeoutException.class );
			}
			finally {
				transaction.commit();
			}
			rotation.join();
			assertThat( stored( factory, "email", 1 )[1] ).isEqualTo( (byte) 2 );
			// A session may outlive the transaction that locked the old phase.
			final var next = session.beginTransaction();
			session.persist( new Customer( 2 ) );
			next.commit();
			assertThat( stored( factory, "email", 2 )[1] ).isEqualTo( (byte) 2 );
		}
		manager.endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void concurrentPreparationAtStartup(SessionFactoryScope scope) {
		final var start = new CyclicBarrier( 2 );
		CompletableFuture.allOf( startWriter( start, 1 ), startWriter( start, 2 ) ).join();
		try ( var factory = factory( rotation(), Customer.class ) ) {
			for ( int id = 1; id <= 2; id++ ) {
				assertThat( stored( factory, "email", id )[1] ).isEqualTo( (byte) 1 );
				assertThat( stored( factory, "email_idx_old", id ) ).isEqualTo( stored( factory, "email_idx", id ) );
			}
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	private static CompletableFuture<Void> startWriter(CyclicBarrier start, int id) {
		return CompletableFuture.runAsync( () -> {
			try ( var registry = rotation()
					.applySetting( JAKARTA_HBM2DDL_DATABASE_ACTION, "begin-key-rotation" )
					.build() ) {
				final var metadata = new MetadataSources( registry ).addAnnotatedClass( Customer.class ).buildMetadata();
				start.await( 20, TimeUnit.SECONDS );
				try ( var factory = metadata.buildSessionFactory() ) {
					// Race the first encrypted writes as well as schema preparation.
					start.await( 20, TimeUnit.SECONDS );
					factory.inTransaction( session -> session.persist( new Customer( id ) ) );
				}
			}
			catch (Exception e) {
				throw new CompletionException( e );
			}
		} );
	}

	private static void rejectWriter(StandardServiceRegistryBuilder settings) {
		try ( var factory = factory( settings, Customer.class ) ) {
			assertThatThrownBy( () -> factory.inTransaction( session -> session.persist( new Customer( 99 ) ) ) )
					.hasStackTraceContaining( "Key version differs" );
		}
	}

	private static void assertDuplicate(org.hibernate.SessionFactory factory, int id) {
		assertThatThrownBy( () -> factory.inTransaction( session -> {
			final var duplicate = new Customer( 4 );
			duplicate.email = id + "@example.org";
			session.persist( duplicate );
			session.flush();
		} ) ).isInstanceOf( PersistenceException.class );
	}

	private static void checkPredicates(org.hibernate.SessionFactory factory) {
		factory.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select id from Customer where email in (:emails)", Integer.class )
					.setParameterList( "emails", List.of( "1@example.org", "3@example.org" ) )
					.getResultList() ).containsExactlyInAnyOrder( 1, 3 );
			assertThat( session.createSelectionQuery(
					"select id from Customer where email <> :email", Integer.class )
					.setParameter( "email", "1@example.org" )
					.getResultList() ).containsExactlyInAnyOrder( 2, 3 );
			assertThat( session.createSelectionQuery(
					"select id from Customer where data is distinct from :data", Integer.class )
					.setParameter( "data", DATA )
					.getResultList() ).containsExactly( 2 );
			assertThat( session.createSelectionQuery(
					"select id from Customer where data = :data", Integer.class )
					.setParameter( "data", DATA )
					.getResultList() ).containsExactlyInAnyOrder( 1, 3 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void compositeNaturalIdLogging(SessionFactoryScope scope) {
		final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Contact.class );
		final var contact = new Contact( 1, "EU", "alice" );
		final var naturalId = persister.requireNaturalIdMapping().extractNaturalIdFromEntity( contact );
		assertThat( naturalIdInfoString( persister, naturalId ) )
				.contains( "EU", "****" ).doesNotContain( "alice" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void compositeNaturalId(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Contact( 1, "EU", "alice" ) ) );
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var factory = factory( rotation(), Contact.class );
				var prepared = factory( rotation(), Contact.class ) ) {
			// Neither component is unique on its own.
			factory.inTransaction( session -> {
				session.persist( new Contact( 2, "US", "alice" ) );
				session.persist( new Contact( 3, "EU", "bob" ) );
			} );
			assertThatThrownBy( () -> factory.inTransaction( session ->
					session.find( Contact.class, 3 ).handle = "alice" ) ).isInstanceOf( PersistenceException.class );
			factory.inTransaction( session -> {
				session.find( Contact.class, 3 ).handle = "carol";
				final var ids = session.createSelectionQuery(
						"select id from Contact where handle = 'alice'", Integer.class ).getResultList();
				assertThat( ids ).containsExactlyInAnyOrder( 1, 2 );
			} );
			// The old writer must see the hashes maintained by both insert and update.
			assertThatThrownBy( () -> prepared.inTransaction( session ->
					session.persist( new Contact( 4, "US", "alice" ) ) ) ).isInstanceOf( PersistenceException.class );
			assertThatThrownBy( () -> prepared.inTransaction( session ->
					session.persist( new Contact( 5, "EU", "carol" ) ) ) ).isInstanceOf( PersistenceException.class );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		manager.endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@RequiresDialect(PostgreSQLDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void interruptedConcurrentIndexBuild(SessionFactoryScope scope) throws SQLException {
		scope.inTransaction( session -> {
			session.persist( new Customer( 1 ) );
			session.persist( new Customer( 2 ) );
		} );
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		final var access = scope.getSessionFactory().getJdbcServices().getBootstrapJdbcConnectionAccess();
		final var connection = access.obtainConnection();
		final boolean initial = connection.getAutoCommit();
		try ( var statement = connection.createStatement() ) {
			connection.setAutoCommit( true );
			final var index = NamingHelper.INSTANCE.generateHashedConstraintName(
					"UKR_",
					Identifier.toIdentifier( "encrypted_customer" ),
					List.of( Identifier.toIdentifier( "email_idx_old" ) )
			);
			statement.execute( "update encrypted_customer set email_idx_old="
					+ "(select email_idx from encrypted_customer where id=1)" );
			assertThatThrownBy( () -> statement.execute( "create unique index concurrently " + index
					+ " on encrypted_customer (email_idx_old)" ) ).isInstanceOf( SQLException.class );
			final var query = "select indisvalid from pg_index where indexrelid='" + index + "'::regclass";
			try ( var rows = statement.executeQuery( query ) ) {
				assertThat( rows.next() ).isTrue();
				assertThat( rows.getBoolean( 1 ) ).isFalse();
			}
			// Stop after the switch, before successful migration removes the index.
			statement.execute( "update encrypted_customer set email=set_byte(email,1,3) where id=2" );
			try ( var factory = factory( rotation(), Customer.class ) ) {
				assertThatThrownBy( () -> factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join() )
						.isInstanceOf( CompletionException.class );
				try ( var rows = statement.executeQuery( query ) ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.getBoolean( 1 ) ).isTrue();
				}
				statement.execute( "update encrypted_customer set email=set_byte(email,1,1) where id=2" );
				factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
				try ( var rows = statement.executeQuery( "select to_regclass('" + index + "') is null" ) ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.getBoolean( 1 ) ).isTrue();
				}
			}
		}
		finally {
			connection.setAutoCommit( initial );
			access.releaseConnection( connection );
			manager.endKeyRotation().toCompletableFuture().join();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rotateWithoutSqlCryptography(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		final var provider = new PreparedStatementSpyConnectionProvider();
		final var settings = rotation().applySetting( CONNECTION_PROVIDER, provider );
		try ( var switched = factory( settings, Customer.class ) ) {
			provider.clear();
			switched.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( provider.getPreparedSQLStatements() )
					.filteredOn( sql -> sql.startsWith( "update encrypted_customer set " ) )
					.hasSize( 2 )
					.allSatisfy( sql -> assertThat( sql )
							.doesNotContainIgnoringCase( "encrypt(", "decrypt(", "hmac(", "hashbytes(", "bypassphrase(" ) );
		}
		try ( var retired = retiredFactory() ) {
			check( retired, 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void multipleBatches(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 50 );
			for ( int i = 1; i <= 605; i++ ) {
				session.persist( new Customer( i ) );
			}
		} );
		final var provider = new PreparedStatementSpyConnectionProvider();
		final var settings = rotation().applySetting( CONNECTION_PROVIDER, provider );
		try ( var switched = factory( settings, Customer.class ) ) {
			provider.clear();
			final var batches = new ArrayList<Integer>();
			provider.spyContext.registerCallback( (statement, method, args, result) -> {
				if ( method.getName().equals( "executeBatch" ) ) {
					final var sql = provider.getPreparedStatementsAndSql().get( statement );
					if ( sql != null && sql.startsWith( "update encrypted_customer set " )
							&& sql.contains( "email_idx" ) && !sql.contains( "email_idx_old" ) ) {
						batches.add( ( (int[]) result ).length );
					}
				}
			} );
			switched.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( batches ).containsExactly( 100, 100, 100, 100, 100, 100, 5 );
			assertThat( provider.getPreparedSQLStatements() )
					.filteredOn( sql -> sql.startsWith( "update encrypted_customer set " )
							&& !sql.contains( "email_idx_old" ) )
					.isNotEmpty()
					.allSatisfy( sql -> assertThat( sql ).contains( "id=?" ) );
		}
		try ( var retired = retiredFactory() ) {
			retired.inTransaction( session -> {
				assertThat( session.createSelectionQuery( "from Customer", Customer.class ).getResultList() )
						.hasSize( 605 );
				// All non-null binary values have identical plaintext.
				assertThat( session.createNativeQuery(
						"select data from encrypted_customer where data is not null", byte[].class ).getResultList() )
						.hasSize( 604 )
						.extracting( Base64.getEncoder()::encodeToString )
						.doesNotHaveDuplicates();
			} );
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 100 })
	@RequiresDialect(H2Dialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void concurrentDeleteH2(int count, SessionFactoryScope scope) {
		concurrentDelete( scope, count, "select 1 from information_schema.sessions where blocker_id=session_id()" );
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 100 })
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void concurrentDeletePostgreSQL(int count, SessionFactoryScope scope) {
		concurrentDelete(
				scope,
				count,
				"select 1 from pg_stat_activity where pg_backend_pid()=any(pg_blocking_pids(pid))"
		);
	}

	private static void concurrentDelete(SessionFactoryScope scope, int count, String blocked) {
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 50 );
			for ( int i = 1; i <= 101; i++ ) {
				session.persist( new Customer( i ) );
			}
		} );
		try ( var switched = factory( rotation(), Customer.class ) ) {
			final var rotation = scope.fromTransaction( session -> session.doReturningWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.executeUpdate( "delete from encrypted_customer where id<=" + count );
					final var result = switched.getSchemaManager().executeKeyRotation().toCompletableFuture();
					// Commit the delete only after rotation has selected its first 100 rows.
					final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos( 5 );
					do {
						try ( var rows = statement.executeQuery( blocked ) ) {
							if ( rows.next() ) {
								return result;
							}
						}
					}
					while ( !result.isDone() && System.nanoTime() < deadline );
					throw new AssertionError( "Rotation did not wait for the delete" );
				}
			} ) );
			rotation.join();
		}
		manager.endKeyRotation().toCompletableFuture().join();
		try ( var retired = retiredFactory() ) {
			check( retired, 101 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void interruptedRotation(SessionFactoryScope scope) {
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 101; i++ ) {
				session.persist( new Customer( i ) );
			}
		} );
		final var email = stored( scope.getSessionFactory(), "email", 101 );
		final var unknown = email.clone();
		unknown[1] = 3;
		replaceEmail( scope, unknown );
		try ( var switched = factory( rotation(), Customer.class ) ) {
			assertThatThrownBy( () -> switched.getSchemaManager().executeKeyRotation().toCompletableFuture().join() )
					.isInstanceOf( CompletionException.class );
			assertThat( stored( switched, "email", 101 ) ).isEqualTo( unknown );
			final var committed = stored( switched, "email", 1 );
			assertThat( committed[1] ).isEqualTo( (byte) 2 );
			switched.inTransaction( session -> session.persist( new Customer( 102 ) ) );
			assertThat( stored( switched, "email", 102 )[1] ).isEqualTo( (byte) 2 );
			assertDuplicate( switched, 101 );
			replaceEmail( scope, email );
		}
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var switched = factory( rotation(), Customer.class ) ) {
			final var before = stored( switched, "email", 1 );
			switched.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( stored( switched, "email", 1 ) ).isEqualTo( before );
		}
		try ( var retired = retiredFactory() ) {
			manager.endKeyRotation().toCompletableFuture().join();
			check( retired, 101 );
			check( retired, 102 );
		}
	}

	private static void replaceEmail(SessionFactoryScope scope, byte[] email) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement( "update encrypted_customer set email=? where id=101" ) ) {
				statement.setBytes( 1, email );
				statement.executeUpdate();
			}
		} ) );
	}

	private static StandardServiceRegistryBuilder customKeyManager(int current, Integer next) {
		final var keyManager = new KeyManager() {
			@Override
			public int getCurrentVersion() {
				return current;
			}

			@Override
			public Integer getNextVersion() {
				return next;
			}

			@Override
			public void supplyKey(KeyRequest request) {
				assertThat( request.tenantIdentifier() ).isNull();
				request.supply( switch ( request.version() ) {
					case 1 -> Base64.getDecoder().decode( KEY );
					case 7 -> Base64.getDecoder().decode( NEW_KEY );
					case 22 -> new byte[32];
					default -> throw new AssertionError( request.version() );
				} );
			}
		};
		return new StandardServiceRegistryBuilder().applySetting( ENCRYPTION_KEY_MANAGER, keyManager );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void customKeyManager(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		scope.inTransaction( session -> session.persist( new Customer( 1 ) ) );
		try ( var factory = factory( customKeyManager( 1, 7 ), Customer.class ) ) {
			check( factory, 1 );
			factory.inTransaction( session -> session.persist( new Customer( 2 ) ) );
			rejectWriter( customKeyManager( 1, 22 ) );
			assertThat( stored( factory, "email", 2 )[1] ).isEqualTo( (byte) 1 );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			factory.inTransaction( session -> session.persist( new Customer( 3 ) ) );
			assertThat( stored( factory, "email", 3 )[1] ).isEqualTo( (byte) 7 );
		}
		try ( var factory = factory( customKeyManager( 7, 22 ), Customer.class ) ) {
			check( factory, 1 );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		try ( var factory = factory( customKeyManager( 22, null ), Customer.class ) ) {
			for ( int id : List.of( 1, 2, 3 ) ) {
				assertThat( stored( factory, "email", id )[1] ).isEqualTo( (byte) 22 );
				check( factory, id );
			}
			factory.getSchemaManager().endKeyRotation().toCompletableFuture().join();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectsInvalidConfigurations() {
		assertThatThrownBy( () -> factory( customKeyManager( 1, 1 ), Customer.class ) )
				.hasStackTraceContaining( "distinct versions" );
		for ( int invalid : List.of( 0, 256 ) ) {
			assertThatThrownBy( () -> factory( customKeyManager( 1, invalid ), Customer.class ) )
					.hasStackTraceContaining( "key version" );
			assertThatThrownBy( () -> factory( rotation().applySetting( ENCRYPTION_KEY_VERSION, invalid ), Customer.class ) )
					.hasStackTraceContaining( "key version" )
					.hasMessageNotContaining( KEY );
		}
	}

	private static void check(org.hibernate.SessionFactory factory, int id) {
		factory.inTransaction( session -> {
			final var customer = session.createSelectionQuery(
					"from Customer where email = :email", Customer.class )
					.setParameter( "email", id + "@example.org" ).getSingleResult();
			assertThat( customer.id ).isEqualTo( id );
			assertThat( customer.email ).isEqualTo( id + "@example.org" );
			assertThat( customer.data ).isEqualTo( id == 2 ? null : DATA );
		} );
	}

	private static byte[] stored(org.hibernate.SessionFactory factory, String column, int id) {
		return factory.fromTransaction( session -> session.createNativeQuery(
				"select " + column + " from encrypted_customer where id = :id", byte[].class )
				.setParameter( "id", id ).getSingleResult() );
	}

	@Entity(name = "Contact")
	@Table(name = "encrypted_contact")
	static class Contact {
		@Id int id;
		@NaturalId String region;
		@NaturalId(mutable = true) @Encrypted(indexColumn = "handle_idx") String handle;

		Contact() {
		}

		Contact(int id, String region, String handle) {
			this.id = id;
			this.region = region;
			this.handle = handle;
		}
	}

	@Entity(name = "Customer")
	@Table(name = "encrypted_customer")
	static class Customer {
		@Id
		int id;
		@Encrypted(indexColumn = "email_idx")
		@Column(unique = true)
		String email;
		@Encrypted(indexColumn = "data_idx")
		byte[] data;

		Customer() {
		}

		Customer(int id) {
			this.id = id;
			email = id + "@example.org";
			data = id == 2 ? null : DATA;
		}
	}
}
