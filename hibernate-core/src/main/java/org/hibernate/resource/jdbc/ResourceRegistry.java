package org.hibernate.resource.jdbc;

import java.sql.Blob;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * A registry for tracking JDBC resources.
 *
 * @author Steve Ebersole
 */
public interface ResourceRegistry {
	/**
	 * Does this registry currently have any registered resources?
	 *
	 * @return True if the registry does have registered resources; false otherwise.
	 */
	boolean hasRegisteredResources();

	void releaseResources();

	/**
	 * Register a JDBC statement.
	 *
	 * @param statement The statement to register.
	 * @param cancelable Is the statement being registered capable of being cancelled?  In other words,
	 * should we register it to be the target of subsequent {@link #cancelLastQuery()} calls?
	 */
	void register(Statement statement, boolean cancelable);

	/**
	 * Release a previously registered statement.
	 *
	 * @param statement The statement to release.
	 */
	void release(Statement statement);

	/**
	 * Register a JDBC result set.
	 * <p>
	 * Implementation note: Second parameter has been introduced to prevent
	 * multiple registrations of the same statement in case {@link ResultSet#getStatement()}
	 * does not return original {@link Statement} object.
	 *
	 * @param resultSet The result set to register.
	 * @param statement Statement from which {@link ResultSet} has been generated.
	 */
	void register(ResultSet resultSet, Statement statement);

	/**
	 * Release a previously registered result set.
	 *
	 * @param resultSet The result set to release.
	 * @param statement Statement from which {@link ResultSet} has been generated.
	 */
	void release(ResultSet resultSet, Statement statement);

	void register(Blob blob);
	void release(Blob blob);

	void register(Clob clob);
	void release(Clob clob);

	void register(NClob nclob);
	void release(NClob nclob);

	/**
	 * Register a LOB which is only needed by the given statement.
	 * <p>
	 * The registry takes ownership of the LOB and frees it no later than
	 * {@link #releaseResources()}. An implementation may free it earlier,
	 * when the given statement is {@linkplain #release(Statement) released}.
	 * If the statement is not registered with this registry, this is
	 * equivalent to {@link #register(Blob)}.
	 *
	 * @param blob The LOB to register.
	 * @param statement The statement the LOB is bound to.
	 *
	 * @since 8.0
	 */
	default void registerLocator(Blob blob, Statement statement) {
		register( blob );
	}

	/**
	 * Register a LOB which is only needed by the given statement.
	 *
	 * @param clob The LOB to register.
	 * @param statement The statement the LOB is bound to.
	 *
	 * @see #registerLocator(Blob, Statement)
	 * @since 8.0
	 */
	default void registerLocator(Clob clob, Statement statement) {
		register( clob );
	}

	/**
	 * Register a LOB which is only needed by the given statement.
	 *
	 * @param nclob The LOB to register.
	 * @param statement The statement the LOB is bound to.
	 *
	 * @see #registerLocator(Blob, Statement)
	 * @since 8.0
	 */
	default void registerLocator(NClob nclob, Statement statement) {
		register( nclob );
	}

	void cancelLastQuery();

}
