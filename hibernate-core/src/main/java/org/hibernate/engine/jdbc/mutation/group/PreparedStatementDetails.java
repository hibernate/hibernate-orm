package org.hibernate.engine.jdbc.mutation.group;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.function.IntFunction;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.spi.mutation.TableMapping;

import static org.hibernate.SPI.Role.USE;

/**
 * Descriptor for details about a {@link PreparedStatement}
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.2")
public interface PreparedStatementDetails {
	/**
	 * The name of the mutating table
	 */
	TableMapping getMutatingTableDetails();

	/**
	 * The SQL used to mutate the table
	 */
	String getSqlString();

	/**
	 * If present, renders a single statement for a batch of the given size.
	 * The parameters of each row occur in the same order as in the original
	 * statement. Binding null keys for unused rows must affect no records.
	 * Only used for operations which need no per-row counts.
	 */
	@SPI(USE)
	default @Nullable IntFunction<String> getBatchSqlRenderer() {
		return null;
	}

	/** Parameters in SQL order, including execution-time session parameters. */
	@SPI(USE)
	default List<? extends JdbcParameterBinder> getParameterBinders() {
		return List.of();
	}

	/**
	 * The {@link PreparedStatement} generated from the SQL.  May return null.
	 *
	 * @see #resolveStatement()
	 */
	PreparedStatement getStatement();

	/**
	 * The {@link PreparedStatement} generated from the SQL.
	 * <p>
	 * Unlike {@link #getStatement()}, this method will attempt to create the PreparedStatement
	 */
	PreparedStatement resolveStatement();

	/**
	 * The expectation used to validate the outcome of the execution
	 */
	Expectation getExpectation();

	/**
	 * Whether the statement is callable
	 */
	default boolean isCallable() {
		return getStatement() instanceof CallableStatement;
	}

	void releaseStatement(SharedSessionContractImplementor session);

	default boolean toRelease(){
		return false;
	}
}
