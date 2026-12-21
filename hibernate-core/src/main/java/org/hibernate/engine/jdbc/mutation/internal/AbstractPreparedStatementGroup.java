package org.hibernate.engine.jdbc.mutation.internal;

import org.hibernate.engine.jdbc.mutation.group.PreparedStatementDetails;
import org.hibernate.engine.jdbc.mutation.group.PreparedStatementGroup;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import static org.hibernate.engine.jdbc.batch.internal.JdbcBatchLogging.JDBC_BATCH_LOGGER;


public abstract class AbstractPreparedStatementGroup implements PreparedStatementGroup {
	private final SharedSessionContractImplementor session;

	public AbstractPreparedStatementGroup(SharedSessionContractImplementor session) {
		this.session = session;
	}

	protected void clearBatch(PreparedStatementDetails statementDetails) {
		final PreparedStatement statement = statementDetails.getStatement();
		assert statement != null;

		try {
			// This code can be called after the connection is released
			// and the statement is closed. If the statement is closed,
			// then SQLException will be thrown when PreparedStatement#clearBatch
			// is called.
			// Ensure the statement is not closed before
			// calling PreparedStatement#clearBatch.
			if ( !statement.isClosed() ) {
				statement.clearBatch();
			}
		}
		catch ( SQLException e ) {
			JDBC_BATCH_LOGGER.unableToReleaseBatchStatement();
		}
	}

	protected void release(PreparedStatementDetails statementDetails) {
		if ( statementDetails.toRelease() ) {
			if ( statementDetails.getStatement() == null ) {
				JDBC_BATCH_LOGGER.missingPreparedStatementOnRelease( statementDetails.getSqlString() );
			}
			else {
				clearBatch( statementDetails );
			}
			statementDetails.releaseStatement( session );
		}
	}
}
