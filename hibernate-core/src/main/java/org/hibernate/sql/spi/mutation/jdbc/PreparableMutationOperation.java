package org.hibernate.sql.spi.mutation.jdbc;

import java.util.List;
import java.util.function.IntFunction;

import jakarta.annotation.Nullable;

import org.hibernate.engine.jdbc.batch.spi.BatchKey;
import org.hibernate.jdbc.Expectation;
import org.hibernate.persister.entity.mutation.EntityMutationTarget;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.MutationType;

/**
 * MutationOperation that is capable of being handled as a
 * JDBC {@link java.sql.PreparedStatement}
 *
 * Person ( PERSON, PERSON_SUPP )
 *
 * 		- PERSON_SUPP is optional secondary table
 *
 * @author Steve Ebersole
 */
public interface PreparableMutationOperation extends MutationOperation {
	/**
	 * The SQL to be used when creating the PreparedStatement
	 */
	String getSqlString();

	/**
	 * Optional renderer for executing multiple rows as one SQL statement
	 * when the driver cannot batch the single-row statement. Each row must
	 * use the same sequence of parameters, in row order. Binding null to
	 * the key restrictions of an unused row must affect no records. Only
	 * suitable for non-callable mutations without individual outcome checks.
	 */
	default @Nullable IntFunction<String> getBatchSqlRenderer() {
		return null;
	}

	/**
	 * Get the list of parameter binders for the generated PreparedStatement
	 */
	List<? extends JdbcParameterBinder> getParameterBinders();

	/**
	 * Whether the operation is callable
	 */
	boolean isCallable();

	/**
	 * The expected outcome of execution
	 */
	Expectation getExpectation();

	/**
	 * Series of opt-out checks for whether the operation can be
	 * handled as part of a batch.
	 *
	 * @implNote This does not account for whether batching is enabled
	 * or not on the factory, just whether we can potentially batch it
	 * relative to the operation itself
	 */
	default boolean canBeBatched(BatchKey batchKey, int batchSize) {
		if ( batchKey == null || batchSize < 2 ) {
			return false;
		}

		// This should already be guaranteed by the batchKey being null
		assert !( getMutationTarget() instanceof EntityMutationTarget entityMutationTarget
				&& entityMutationTarget.getMutationDelegate( getMutationType() ) != null
				&& entityMutationTarget.getIdentifierTableName().equals( getTableDetails().getTableName() ) );

		if ( getMutationType() == MutationType.UPDATE ) {
			// we cannot batch updates against optional tables
			if ( getTableDetails().isOptional() ) {
				return false;
			}
		}

		return getExpectation().canBeBatched();
	}
}
