package org.hibernate.testing.schema;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;

/// Waits briefly after a test's schema has been created, on databases where a
/// table has been seen to be unavailable to the first statement that follows
/// its creation.
///
/// On Oracle, the first statement of a test class has failed with ORA-00942
/// against a table created moments earlier, while the next test of the same
/// class succeeded. One pause per created schema replaces the delay Hibernate
/// used to apply after every schema statement on Oracle.
///
/// @author Steve Ebersole
public final class SchemaCreationPause {
	/// How long to wait, in milliseconds. The length is a guess: the failure it
	/// guards against is intermittent and the time Oracle needs is not known.
	public static final long PAUSE_MILLIS = 100;

	private SchemaCreationPause() {
	}

	/// Pauses if the database used by the given factory needs it. Call this
	/// after the schema has been created and before the first test runs.
	public static void afterSchemaCreation(SessionFactoryImplementor sessionFactory) {
		if ( sessionFactory.getJdbcServices().getDialect() instanceof OracleDialect ) {
			try {
				Thread.sleep( PAUSE_MILLIS );
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}
}
