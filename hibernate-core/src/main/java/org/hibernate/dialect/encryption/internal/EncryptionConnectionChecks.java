package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import org.hibernate.MappingException;

import static org.hibernate.engine.jdbc.JdbcLogging.JDBC_LOGGER;

/// Inspect the effective settings of one connection without changing them.
/// Never send real key material to test whether it would be logged.
final class EncryptionConnectionChecks {
	private EncryptionConnectionChecks() {
	}

	static void checkPostgreSQL(Connection connection) throws SQLException {
		// In simple query mode the driver substitutes literals before sending the SQL.
		// Bind logging limits can't protect these, even in error reports.
		try ( var statement = connection.prepareStatement( "select pg_catalog.current_query(), ?" ) ) {
			statement.setInt( 1, 1 );
			try ( var result = statement.executeQuery() ) {
				if ( result.next() && !result.getString( 1 ).contains( "$1" ) ) {
					throw new MappingException( "@Encrypted requires the PostgreSQL extended query protocol"
							+ " (use preferQueryMode=extended)" );
				}
			}
		}

		// pg_settings reports durations in base units and omits unloaded extensions.
		final var settings = settings( connection, """
				select name, setting from pg_catalog.pg_settings
				where name in ('log_parameter_max_length', 'log_parameter_max_length_on_error',
							'log_statement', 'log_min_duration_statement', 'log_min_duration_sample',
							'log_statement_sample_rate', 'log_transaction_sample_rate',
							'auto_explain.log_min_duration', 'auto_explain.sample_rate',
							'pgaudit.log_parameter')
				""" );
		if ( !"0".equals( settings.get( "log_parameter_max_length_on_error" ) ) ) {
			throw unsafe( "log_parameter_max_length_on_error", "log_parameter_max_length_on_error=0" );
		}
		if ( !"0".equals( settings.get( "log_parameter_max_length" ) ) ) {
			final String remedy = "log_parameter_max_length=0";
			final var statements = settings.get( "log_statement" );
			if ( "mod".equals( statements ) || "all".equals( statements ) ) {
				throw unsafe( "log_statement", remedy );
			}
			if ( !"-1".equals( settings.get( "log_min_duration_statement" ) ) ) {
				throw unsafe( "log_min_duration_statement", remedy );
			}
			if ( !"-1".equals( settings.get( "log_min_duration_sample" ) )
					&& !"0".equals( settings.get( "log_statement_sample_rate" ) ) ) {
				throw unsafe( "log_min_duration_sample", remedy );
			}
			if ( !"0".equals( settings.get( "log_transaction_sample_rate" ) ) ) {
				throw unsafe( "log_transaction_sample_rate", remedy );
			}
		}
		// Custom plans may contain the values even when the parameter list is omitted.
		if ( !"-1".equals( settings.getOrDefault( "auto_explain.log_min_duration", "-1" ) )
				&& !"0".equals( settings.get( "auto_explain.sample_rate" ) ) ) {
			throw unsafe( "auto_explain", "auto_explain.log_min_duration=-1" );
		}
		if ( "on".equals( settings.get( "pgaudit.log_parameter" ) ) ) {
			throw unsafe( "pgaudit.log_parameter", "pgaudit.log_parameter=off" );
		}
	}

	// SHOW returns the global value for variables without a session value.
	// Only MariaDB has binlog_annotate_row_events, and only MySQL has binlog_rows_query_log_events.
	static void checkMySQLLogging(Connection connection) throws SQLException {
		final var settings = settings( connection, """
				show session variables where Variable_name in
					('general_log', 'sql_log_off', 'slow_query_log', 'log_output',
					'log_bin', 'sql_log_bin', 'binlog_format',
					'binlog_rows_query_log_events', 'binlog_annotate_row_events',
					'server_audit_logging', 'server_audit_events')
				""" );
		// NONE takes precedence even when combined with TABLE or FILE.
		if ( !settings.getOrDefault( "log_output", "" ).contains( "NONE" ) ) {
			if ( "ON".equals( settings.get( "general_log" ) ) && !"ON".equals( settings.get( "sql_log_off" ) ) ) {
				throw unsafe( "general_log", "general_log=OFF or sql_log_off=ON" );
			}
			if ( "ON".equals( settings.get( "slow_query_log" ) ) ) {
				throw unsafe( "slow_query_log", "slow_query_log=OFF" );
			}
		}
		// The MariaDB audit plugin logs SQL independently of log_output and sql_log_off.
		if ( "ON".equals( settings.get( "server_audit_logging" ) )
				&& auditsDml( settings.get( "server_audit_events" ) ) ) {
			throw unsafe(
					"server_audit_logging",
					"a nonempty server_audit_events list without QUERY, QUERY_DML or QUERY_DML_NO_SELECT"
			);
		}
		if ( "ON".equals( settings.get( "log_bin" ) ) && !"OFF".equals( settings.get( "sql_log_bin" ) ) ) {
			if ( !"ROW".equals( settings.get( "binlog_format" ) ) ) {
				throw unsafe( "binlog_format", "binlog_format=ROW" );
			}
			if ( "ON".equals( settings.get( "binlog_rows_query_log_events" ) ) ) {
				throw unsafe( "binlog_rows_query_log_events", "binlog_rows_query_log_events=OFF" );
			}
			if ( "ON".equals( settings.get( "binlog_annotate_row_events" ) ) ) {
				throw unsafe( "binlog_annotate_row_events", "binlog_annotate_row_events=OFF" );
			}
		}
	}

	private static boolean auditsDml(String events) {
		// An empty list selects all events.
		if ( events == null || events.isBlank() ) {
			return true;
		}
		for ( var event : events.split( "," ) ) {
			final var name = event.trim();
			if ( "QUERY".equalsIgnoreCase( name )
					|| "QUERY_DML".equalsIgnoreCase( name )
					|| "QUERY_DML_NO_SELECT".equalsIgnoreCase( name ) ) {
				return true;
			}
		}
		return false;
	}

	static void checkOracle(Connection connection) throws SQLException {
		// Access to one view does not imply access to the other.
		final var session = oracleSettings( connection, """
				select 'sql_trace_binds', case when sql_trace = 'ENABLED' then sql_trace_binds else 'FALSE' end
				from v$session where sid = sys_context('USERENV','SID')
				""" );
		final var traceBinds = session.get( "sql_trace_binds" );
		if ( "TRUE".equals( traceBinds ) ) {
			throw new MappingException( "@Encrypted requires Oracle SQL tracing with binds to be disabled" );
		}
		if ( traceBinds == null ) {
			JDBC_LOGGER.incompleteOracleEncryptionSettings( "V$SESSION" );
		}
		final var parameters = oracleSettings( connection, """
				select name, value from v$parameter
				where name in ('cursor_bind_capture_destination', 'statistics_level')
				""" );
		final var destination = parameters.get( "cursor_bind_capture_destination" );
		final var level = parameters.get( "statistics_level" );
		if ( !"off".equalsIgnoreCase( destination ) && !"basic".equalsIgnoreCase( level ) ) {
			if ( destination != null && level != null ) {
				throw unsafe( "cursor_bind_capture_destination", "cursor_bind_capture_destination=off" );
			}
			JDBC_LOGGER.incompleteOracleEncryptionSettings( "V$PARAMETER" );
		}
	}

	private static Map<String, String> oracleSettings(Connection connection, String sql) throws SQLException {
		try {
			return settings( connection, sql );
		}
		catch (SQLException e) {
			if ( e.getErrorCode() != 942 && e.getErrorCode() != 1031 ) {
				throw e;
			}
			return Map.of();
		}
	}

	static void checkSQLServer(Connection connection) throws SQLException {
		// The database option was added in SQL Server 2022. Earlier releases
		// may still collect runtime parameter values via trace flag 2446.
		final var configuration = settings( connection, """
				select name, cast(value as int) from sys.database_scoped_configurations
				where name = 'FORCE_SHOWPLAN_RUNTIME_PARAMETER_COLLECTION'
				union all select 'EngineEdition', cast(serverproperty('EngineEdition') as int)
				""" );
		final String option = "FORCE_SHOWPLAN_RUNTIME_PARAMETER_COLLECTION";
		if ( "1".equals( configuration.get( option ) ) ) {
			throw unsafe( option, option + "=OFF" );
		}
		// Azure SQL Database does not support DBCC TRACESTATUS.
		if ( !"5".equals( configuration.get( "EngineEdition" ) ) ) {
			// The first two columns are TraceFlag and Status.
			final var flags = settings( connection, "dbcc tracestatus (2446, -1) with no_infomsgs" );
			if ( "1".equals( flags.get( "2446" ) ) ) {
				throw new MappingException( "@Encrypted requires SQL Server trace flag 2446 to be disabled" );
			}
		}
	}

	private static Map<String, String> settings(Connection connection, String sql) throws SQLException {
		final var settings = new HashMap<String, String>();
		try ( var statement = connection.createStatement();
				var result = statement.executeQuery( sql ) ) {
			while ( result.next() ) {
				settings.put( result.getString( 1 ), result.getString( 2 ) );
			}
		}
		return settings;
	}

	private static MappingException unsafe(String setting, String remedy) {
		return new MappingException( "@Encrypted key material may be recorded by " + setting
				+ ". Configure " + remedy + " for the application." );
	}
}
