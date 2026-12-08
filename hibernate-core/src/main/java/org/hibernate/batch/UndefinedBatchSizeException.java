package org.hibernate.batch;

import jakarta.annotation.Nonnull;
import org.hibernate.HibernateException;

/// Thrown when a [org.hibernate.Batch] is created without a batch size, and
/// no JDBC batch size is defined for the session.
///
/// @see org.hibernate.Batch.Size
/// @see org.hibernate.SharedSessionContract#setJdbcBatchSize(Integer)
/// @see org.hibernate.cfg.BatchSettings#STATEMENT_BATCH_SIZE
///
/// @since 8.1
///
/// @author Steve Ebersole
public class UndefinedBatchSizeException extends HibernateException {
	public UndefinedBatchSizeException(@Nonnull String message) {
		super( message );
	}
}
