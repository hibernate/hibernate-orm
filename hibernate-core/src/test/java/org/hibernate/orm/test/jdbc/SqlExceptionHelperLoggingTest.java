package org.hibernate.orm.test.jdbc;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;

import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.logger.LoggerInspectionExtension;
import org.jboss.logging.Logger.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.engine.jdbc.spi.SQLExceptionLogging.ERROR_LOG;

/// Tests the logging of a chain of [SQLException]s by [SqlExceptionHelper].
@JiraKey("HHH-21345")
public class SqlExceptionHelperLoggingTest {

	@RegisterExtension
	public LoggerInspectionExtension logInspection =
			LoggerInspectionExtension.builder().setLogger( ERROR_LOG ).build();

	private final List<String> warnings = new ArrayList<>();

	@BeforeEach
	public void listen() {
		logInspection.registerListener( (level, renderedMessage, thrown) -> {
			if ( level == Level.WARN ) {
				warnings.add( renderedMessage );
			}
		} );
	}

	@Test
	void logsEachDistinctExceptionOfTheChain() {
		final SQLException head = new SQLException( "head problem", "ZZ001", 101 );
		head.setNextException( new SQLException( "next problem", "ZZ002", 202 ) );

		new SqlExceptionHelper( false ).logExceptions( head, "JDBC operation failed" );

		assertThat( warnings ).containsExactly(
				"HHH000247: ErrorCode: 101, SQLState: ZZ001",
				"head problem",
				"HHH000247: ErrorCode: 202, SQLState: ZZ002",
				"next problem"
		);
	}

	@Test
	void logsAnExceptionRepeatedInTheChainOnce() {
		final SQLException head = new SQLException( "same problem", "ZZ001", 101 );
		head.setNextException( new SQLException( "same problem", "ZZ001", 101 ) );

		new SqlExceptionHelper( false ).logExceptions( head, "JDBC operation failed" );

		assertThat( warnings ).containsExactly(
				"HHH000247: ErrorCode: 101, SQLState: ZZ001",
				"same problem"
		);
	}
}
