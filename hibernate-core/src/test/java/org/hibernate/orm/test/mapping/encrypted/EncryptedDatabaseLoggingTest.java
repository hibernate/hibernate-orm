package org.hibernate.orm.test.mapping.encrypted;

import java.sql.SQLException;
import java.util.EnumSet;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.encryption.internal.EncryptionLogging;
import org.hibernate.engine.jdbc.connections.internal.DriverManagerConnectionProvider;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY;
import static org.hibernate.cfg.JdbcSettings.CONNECTION_PROVIDER;
import static org.hibernate.cfg.JdbcSettings.POOL_SIZE;
import static org.hibernate.testing.jdbc.JdbcUtils.withConnection;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
class EncryptedDatabaseLoggingTest {
	// db.sh grants this role to the MySQL and Oracle test users, disabled by default.
	private static final String LOGGING_ROLE = "set role hibernate_test_logging";

	@Test
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void simpleQueryMode() {
		try ( var registry = builder().applySetting( "hibernate.connection.preferQueryMode", "simple" ).build() ) {
			assertRejected( metadata( registry ), "preferQueryMode=extended" );
		}
	}

	@ParameterizedTest
	@CsvSource({
			"log_statement,all",
			"log_statement,mod",
			"log_min_duration_statement,1s",
			"log_min_duration_sample,0",
			"log_transaction_sample_rate,0.01"
	})
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void statementLogging(String name, String value) {
		final var sql = "set " + name + " = '" + value + "'";
		try ( var registry = builder().build() ) {
			final var metadata = metadata( registry, sql, "set log_parameter_max_length = -1" );
			assertRejected( metadata, name, "log_parameter_max_length=0" );
		}
		accepts( sql, "set log_parameter_max_length = 0" );
	}

	@Test
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void inactiveLogging() {
		accepts(
				"set log_statement = 'ddl'",
				"set log_parameter_max_length = -1",
				"set log_min_duration_sample = 0",
				"set log_statement_sample_rate = 0"
		);
	}

	@Test
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void parametersOnError() {
		rejects( "log_parameter_max_length_on_error=0", "set log_parameter_max_length_on_error = 1" );
	}

	@Test
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyRotation() {
		try ( var registry = builder().applySetting( ENCRYPTION_NEXT_KEY, EncryptedKeyRotationTest.NEW_KEY ).build() ) {
			final var metadata = metadata( registry, "set log_parameter_max_length_on_error = 1" );
			final var export = new SchemaExport();
			assertThatThrownBy( () -> export.executeKeyRotation( EnumSet.of( TargetType.DATABASE ), metadata ) )
					.isInstanceOf( MappingException.class )
					.hasMessageContaining( "log_parameter_max_length_on_error=0" );
		}
	}

	@Test
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void explainPlans() {
		rejects(
				"auto_explain.log_min_duration=-1",
				"load 'auto_explain'",
				"set log_parameter_max_length = 0",
				"set auto_explain.log_min_duration = 0"
		);
	}

	@Test
	@RequiresDialect(MariaDBDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void slowQueryLog() {
		rejects( "slow_query_log=OFF", "set session slow_query_log = on" );
		accepts( "set session slow_query_log = off" );
	}

	@Test
	@RequiresDialect(MariaDBDialect.class)
	@EnabledIfSystemProperty(named = "hibernate.test.mariadb.audit", matches = "true")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void mariaDBAudit() {
		// The plugin settings are global. CI runs this test alone before the parallel suite.
		try ( var registry = builder().build() ) {
			withConnection( registry, connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "install plugin server_audit soname 'server_audit'" );
					try {
						statement.execute( "set global server_audit_events = 'QUERY'" );
						accepts();
						statement.execute( "set global server_audit_logging = on" );
						for ( var events : new String[] { "", "QUERY", "CONNECT,QUERY_DML", "QUERY_DML_NO_SELECT" } ) {
							statement.execute( "set global server_audit_events = '" + events + "'" );
							rejects( "server_audit_events" );
						}
						statement.execute( "set global server_audit_events = 'CONNECT,TABLE,QUERY_DDL,QUERY_DCL'" );
						accepts();
					}
					finally {
						statement.execute( "uninstall plugin server_audit" );
					}
				}
			} );
		}
	}

	@ParameterizedTest
	@CsvSource({
			"binlog_rows_query_log_events = on,binlog_rows_query_log_events=OFF",
			"binlog_format = 'MIXED',binlog_format=ROW"
	})
	@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void binaryLog(String setting, String remedy) {
		try ( var registry = builder().build() ) {
			withConnection( registry, connection -> {
				try ( var statement = connection.createStatement();
						var result = statement.executeQuery( "select @@log_bin" ) ) {
					assumeTrue( result.next() && result.getBoolean( 1 ), "Requires MySQL binary logging" );
				}
			} );
			final var metadata = metadata( registry, LOGGING_ROLE, "set session " + setting );
			assertRejected( metadata, remedy );
		}
	}

	@Test
	@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void generalLog() {
		// The container enables the general log but sets sql_log_off for new connections.
		rejects( "general_log=OFF", LOGGING_ROLE, "set session sql_log_off = off" );
		accepts( LOGGING_ROLE, "set session sql_log_off = on" );
	}

	@Test
	@RequiresDialect(value = SQLServerDialect.class, majorVersion = 16)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void runtimeParameterCollection() {
		try ( var registry = builder().build() ) {
			withConnection( registry, connection -> {
				try ( var statement = connection.createStatement();
						var result = statement.executeQuery( "select is_srvrolemember('sysadmin')" ) ) {
					assumeTrue( result.next() && result.getBoolean( 1 ), "DBCC TRACEON requires sysadmin" );
				}
			} );
			// Without -1 the flag applies only to this connection.
			assertRejected( metadata( registry, "dbcc traceon (2446) with no_infomsgs" ), "trace flag 2446" );
		}
	}

	@Test
	@RequiresDialect(OracleDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void oracleBindCapture() {
		final var capture = "alter session set cursor_bind_capture_destination = memory";
		final var typical = "alter session set statistics_level = typical";
		rejects( "cursor_bind_capture_destination=off", LOGGING_ROLE, typical, capture );
		accepts( LOGGING_ROLE, typical, "alter session set cursor_bind_capture_destination = off" );
		accepts( LOGGING_ROLE, "alter session set statistics_level = basic", capture );
	}

	@Test
	@RequiresDialect(OracleDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void oracleBindTracing() {
		// BASIC disables automatic capture, but explicit tracing can still record binds.
		rejects(
				"SQL tracing with binds",
				LOGGING_ROLE,
				"alter session set statistics_level = basic",
				"begin dbms_session.session_trace_enable(binds => true); end;"
		);
	}

	@ParameterizedTest
	@ValueSource(strings = { "V$SESSION", "V$PARAMETER" })
	@RequiresDialect(OracleDialect.class)
	@MessageKeyInspection(logger = @Logger(loggerName = EncryptionLogging.NAME), messageKey = "ORM440002")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void inaccessibleOracleView(String view, MessageKeyWatcher warning) {
		try ( var registry = builder().build() ) {
			withConnection( registry, connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "select 1 from " + view + " where 1=0" );
					abort( "Requires a user without access to " + view );
				}
				catch (SQLException e) {
					assertThat( e.getErrorCode() ).isIn( 942, 1031 );
				}
			} );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata( registry ) ) ) {
				assertThat( factory.isOpen() ).isTrue();
				assertThat( warning.getTriggeredMessages() ).anyMatch( message -> message.contains( view ) );
			}
		}
	}

	private static StandardServiceRegistryBuilder builder() {
		// Configure the very connection used at bootstrap, without touching the shared pool.
		return new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY, EncryptedAttributeTest.KEY )
				.applySetting( CONNECTION_PROVIDER, DriverManagerConnectionProvider.class )
				.applySetting( POOL_SIZE, 1 );
	}

	private static void assertRejected(Metadata metadata, String... reasons) {
		assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( metadata ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContainingAll( reasons );
	}

	private static void rejects(String remedy, String... statements) {
		try ( var registry = builder().build() ) {
			final var metadata = metadata( registry, statements );
			assertRejected( metadata, remedy );
		}
	}

	private static void accepts(String... statements) {
		try ( var registry = builder().build();
				var factory = SessionFactoryUtil.buildSessionFactory( metadata( registry, statements ) ) ) {
			assertThat( factory.isOpen() ).isTrue();
		}
	}

	private static Metadata metadata(StandardServiceRegistry registry, String... statements) {
		withConnection( registry, connection -> {
			connection.setAutoCommit( true );
			try ( var statement = connection.createStatement() ) {
				for ( var sql : statements ) {
					statement.execute( sql );
				}
			}
			catch (SQLException e) {
				// Changing logging settings may require extra privileges on the test database.
				assumeTrue( !"42501".equals( e.getSQLState() ), e.getMessage() );
				// Oracle Test Pilot does not provision the test role.
				assumeTrue( e.getErrorCode() != 1924 && e.getErrorCode() != 1919, e.getMessage() );
				assumeTrue( !"58P01".equals( e.getSQLState() ), "Requires the auto_explain module" );
				throw e;
			}
		} );
		return MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
	}
}
