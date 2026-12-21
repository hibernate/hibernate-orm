package org.hibernate.testing.orm.junit;

import java.sql.SQLException;

/// Decides whether a failed test method should be run again.
///
/// Implementations name one known intermittent failure and recognize it as
/// narrowly as possible, so that an unrelated failure is never retried.
/// They need a public no-argument constructor.
///
/// @see RetryOnFailure
///
/// @since 8.0
///
/// @author Steve Ebersole
@FunctionalInterface
public interface RetryCondition {
	/// Whether the given failure is the intermittent failure this condition describes.
	boolean shouldRetry(Throwable failure);

	/// Whether the failure, or one of its causes, is a [SQLException] carrying
	/// the given vendor error code.
	static boolean hasSqlErrorCode(Throwable failure, int errorCode) {
		// bounded, as a guard against a cause chain which loops
		int depth = 0;
		for ( var cause = failure; cause != null && depth < 50; cause = cause.getCause(), depth++ ) {
			if ( cause instanceof SQLException sqlException && sqlException.getErrorCode() == errorCode ) {
				return true;
			}
		}
		return false;
	}
}
