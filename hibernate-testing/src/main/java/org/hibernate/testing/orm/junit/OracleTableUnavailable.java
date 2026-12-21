package org.hibernate.testing.orm.junit;

/// On Oracle 21 and older, a table has been seen to be unavailable (ORA-00942)
/// to the first statement that follows its creation, and available moments later.
///
/// @since 8.0
///
/// @author Steve Ebersole
public class OracleTableUnavailable implements RetryCondition {
	private static final int TABLE_OR_VIEW_DOES_NOT_EXIST = 942;

	@Override
	public boolean shouldRetry(Throwable failure) {
		return RetryCondition.hasSqlErrorCode( failure, TABLE_OR_VIEW_DOES_NOT_EXIST );
	}
}
