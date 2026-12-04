package org.hibernate.type.descriptor;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.Incubating;
import org.hibernate.SPI;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Binds values to a JDBC [PreparedStatement].
///
/// Providers normally supply a binder from
/// [org.hibernate.type.descriptor.jdbc.JdbcType#getBinder(org.hibernate.type.descriptor.java.JavaType)].
/// A binder must perform JDBC binding only. It must not apply a
/// [org.hibernate.type.descriptor.converter.spi.BasicValueConverter]; the
/// caller coordinates conversion before binding.
///
/// @param <X> the Java value type accepted by this binder
/// @author Steve Ebersole
/// @see org.hibernate.type.descriptor.jdbc.JdbcType#getBinder(org.hibernate.type.descriptor.java.JavaType)
@SPI({ USE, IMPLEMENT, SUPPLY })
public interface ValueBinder<X> {
	/**
	 * Bind a value to a prepared statement by index
	 *
	 * @apiNote Also works for callables since {@link CallableStatement} extends
	 * {@link PreparedStatement}
	 *
	 * @throws SQLException Indicates a JDBC error occurred.
	 */
	void bind(
			@Nonnull PreparedStatement st,
			@Nullable X value,
			int index,
			@Nonnull WrapperOptions options) throws SQLException;

	/// Bind a value to a prepared statement by index, taking the context of the parameter
	/// in the SQL statement into account.
	///
	/// A binder may use the context to choose a more efficient way to bind a value,
	/// when a database restricts how a value may be bound depending on where the parameter occurs.
	/// The default implementation ignores the context.
	///
	/// @param context The context of the parameter; callers which don't know the context
	/// must pass [ParameterContext#OTHER]
	///
	/// @throws SQLException Indicates a JDBC error occurred.
	/// @since 8.0
	@Incubating(since = "8.0")
	default void bind(
			@Nonnull PreparedStatement st,
			@Nullable X value,
			int index,
			@Nonnull WrapperOptions options,
			@Nonnull ParameterContext context) throws SQLException {
		bind( st, value, index, options );
	}

	/**
	 * Bind a value to a callable statement by name
	 *
	 * @throws SQLException Indicates a JDBC error occurred.
	 */
	void bind(
			@Nonnull CallableStatement st,
			@Nullable X value,
			@Nonnull String name,
			@Nonnull WrapperOptions options) throws SQLException;

	/// Obtain the JDBC representation of a value for use in a native container.
	@Nullable
	default Object getBindValue(@Nullable X value, @Nonnull WrapperOptions options) throws SQLException {
		return value;
	}
}
