package org.hibernate.orm.test.jdbc;

import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.logger.LoggerInspectionExtension;
import org.jboss.logging.Logger.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.engine.jdbc.internal.JdbcErrorLogging.JDBC_ERROR_LOGGER;
import static org.hibernate.engine.jdbc.internal.JdbcWarningLogging.JDBC_WARNING_LOGGER;

/// Tests the logging of a chain of [SQLException]s or [SQLWarning]s by [SqlExceptionHelper].
@JiraKey("HHH-21345")
public class SqlExceptionHelperLoggingTest {

	@RegisterExtension
	public LoggerInspectionExtension logInspection =
			LoggerInspectionExtension.builder().setLogger( JDBC_ERROR_LOGGER ).build();

	@RegisterExtension
	public LoggerInspectionExtension warningInspection =
			LoggerInspectionExtension.builder().setLogger( JDBC_WARNING_LOGGER ).build();

	private final List<String> warnings = new ArrayList<>();
	private final List<String> sqlWarnings = new ArrayList<>();

	@BeforeEach
	public void listen() {
		logInspection.registerListener( (level, renderedMessage, thrown) -> {
			if ( level == Level.WARN ) {
				warnings.add( renderedMessage );
			}
		} );
		warningInspection.registerListener( (level, renderedMessage, thrown) -> {
			if ( level == Level.WARN ) {
				sqlWarnings.add( renderedMessage );
			}
		} );
	}

	@Test
	void logsEachDistinctExceptionOfTheChain() {
		final SQLException head = new SQLException( "head problem", "ZZ001", 101 );
		head.setNextException( new SQLException( "next problem", "ZZ002", 202 ) );

		new SqlExceptionHelper( false ).logExceptions( head, "JDBC operation failed" );

		assertThat( warnings ).containsExactly(
				"ORM426001: ErrorCode: 101, SQLState: ZZ001",
				"head problem",
				"ORM426001: ErrorCode: 202, SQLState: ZZ002",
				"next problem"
		);
		assertThat( sqlWarnings ).isEmpty();
	}

	@Test
	void logsAnExceptionRepeatedInTheChainOnce() {
		final SQLException head = new SQLException( "same problem", "ZZ001", 101 );
		head.setNextException( new SQLException( "same problem", "ZZ001", 101 ) );

		new SqlExceptionHelper( false ).logExceptions( head, "JDBC operation failed" );

		assertThat( warnings ).containsExactly(
				"ORM426001: ErrorCode: 101, SQLState: ZZ001",
				"same problem"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void logsEachWarningOfTheChainOnTheWarningLogger() {
		final SQLWarning head = new SQLWarning( "head warning", "ZZ001", 101 );
		head.setNextWarning( new SQLWarning( "next warning", "ZZ002", 202 ) );

		new SqlExceptionHelper( true ).walkWarnings( head, SqlExceptionHelper.STANDARD_WARNING_HANDLER );

		assertThat( sqlWarnings ).containsExactly(
				"ORM427001: ErrorCode: 101, SQLState: ZZ001",
				"head warning",
				"ORM427001: ErrorCode: 202, SQLState: ZZ002",
				"next warning"
		);
		assertThat( warnings ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void logsAWarningRepeatedInTheChainEachTime() {
		final SQLWarning head = new SQLWarning( "same warning", "ZZ001", 101 );
		head.setNextWarning( new SQLWarning( "same warning", "ZZ001", 101 ) );

		new SqlExceptionHelper( true ).walkWarnings( head, SqlExceptionHelper.STANDARD_WARNING_HANDLER );

		assertThat( sqlWarnings ).containsExactly(
				"ORM427001: ErrorCode: 101, SQLState: ZZ001",
				"same warning",
				"ORM427001: ErrorCode: 101, SQLState: ZZ001",
				"same warning"
		);
		assertThat( warnings ).isEmpty();
	}
}
