package org.hibernate.batch;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;

/// Thrown when a [org.hibernate.Batch] cannot be created because the given
/// statement cannot be executed as a batch. The message explains why.
///
/// @since 8.1
///
/// @author Steve Ebersole
public class UnbatchableStatementException extends HibernateException {
	private final @Nullable String statement;

	public UnbatchableStatementException(@Nonnull String message, @Nullable String statement) {
		super( statement == null ? message : message + " [" + statement + "]" );
		this.statement = statement;
	}

	/// The HQL of the statement, or `null` if it was a criteria statement.
	public @Nullable String getStatement() {
		return statement;
	}
}
