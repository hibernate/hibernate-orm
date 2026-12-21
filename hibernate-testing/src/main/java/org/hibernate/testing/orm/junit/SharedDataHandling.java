package org.hibernate.testing.orm.junit;

/// How to prepare mapped data before a [RetryOnFailure] attempt.
/// Truncation requires exclusive access to the mapped tables.
///
/// @since 8.0
///
/// @author Steve Ebersole
public enum SharedDataHandling {
	/// Keep the data and caches as they were when the invocation failed.
	NONE,
	/// Truncate mapped tables, including the usual import scripts, and evict cache regions.
	TRUNCATE,
	/// Perform [#TRUNCATE] and then invoke the [OnRetry] method.
	RECREATE
}
