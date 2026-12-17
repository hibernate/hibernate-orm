package org.hibernate.type.descriptor.jdbc;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.type.descriptor.JdbcBindingLogging;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.USE;

/// Convenience base for a [ValueBinder] which centralizes null handling and
/// JDBC binding diagnostics. Subclasses implement the non-null indexed and
/// named binding operations.
///
/// @param <J> the bound Java value type
/// @author Steve Ebersole
@SPI({ USE, IMPLEMENT })
public abstract class BasicBinder<J> implements ValueBinder<J>, Serializable {

	private final JavaType<J> javaType;
	private final JdbcType jdbcType;
	private final boolean temporalPreservationGuarded;

	public JavaType<J> getJavaType() {
		return javaType;
	}

	public JdbcType getJdbcType() {
		return jdbcType;
	}

	/// Create a binder for the paired Java and JDBC descriptors.
	@SPI(IMPLEMENT)
	public BasicBinder(JavaType<J> javaType, JdbcType jdbcType) {
		this.javaType = javaType;
		this.jdbcType = jdbcType;
		this.temporalPreservationGuarded = TemporalPreservationGuard.appliesTo( javaType );
	}

	@Override
	public final void bind(@Nonnull PreparedStatement st, @Nullable J value, int index, @Nonnull WrapperOptions options)
			throws SQLException {
		bind( st, value, index, options, ParameterContext.OTHER );
	}

	@Override
	public final void bind(
			@Nonnull PreparedStatement st,
			@Nullable J value,
			int index,
			@Nonnull WrapperOptions options,
			@Nonnull ParameterContext context)
			throws SQLException {
		if ( value == null ) {
			if ( JdbcBindingLogging.LOGGER.isTraceEnabled() ) {
				JdbcBindingLogging.logNullBinding(
						index,
						jdbcType.getDefaultSqlTypeCode()
				);
			}
			doBindNull( st, index, options );
		}
		else {
			if ( temporalPreservationGuarded ) {
				TemporalPreservationGuard.checkBind( value, javaType, jdbcType, options );
			}
			if ( JdbcBindingLogging.LOGGER.isTraceEnabled() ) {
				JdbcBindingLogging.logBinding(
						index,
						jdbcType.getDefaultSqlTypeCode(),
						getJavaType().extractLoggableRepresentation( value )
				);
			}
			doBind( st, value, index, options, context );
		}
	}

	@Override
	public final void bind(
			@Nonnull CallableStatement st,
			@Nullable J value,
			@Nonnull String name,
			@Nonnull WrapperOptions options)
			throws SQLException {
		if ( value == null ) {
			if ( JdbcBindingLogging.LOGGER.isTraceEnabled() ) {
				JdbcBindingLogging.logNullBinding(
						name,
						jdbcType.getDefaultSqlTypeCode()
				);
			}
			doBindNull( st, name, options );
		}
		else {
			if ( temporalPreservationGuarded ) {
				TemporalPreservationGuard.checkBind( value, javaType, jdbcType, options );
			}
			if ( JdbcBindingLogging.LOGGER.isTraceEnabled() ) {
				JdbcBindingLogging.logBinding(
						name,
						jdbcType.getDefaultSqlTypeCode(),
						getJavaType().extractLoggableRepresentation( value )
				);
			}
			doBind( st, value, name, options );
		}
	}

	@Override
	@Nullable
	public Object getBindValue(@Nullable J value, @Nonnull WrapperOptions options) throws SQLException {
		if ( value == null ) {
			return null;
		}
		if ( temporalPreservationGuarded ) {
			TemporalPreservationGuard.checkBind( value, javaType, jdbcType, options );
		}
		final var preferredClass = jdbcType.getPreferredJavaTypeClass( options );
		return preferredClass == null ? value : getJavaType().unwrap( value, preferredClass, options );
	}

	/**
	 * Perform the null binding.
	 *
	 * @param st The prepared statement
	 * @param index The index at which to bind
	 * @param options The binding options
	 *
	 * @throws SQLException Indicates a problem binding to the prepared statement.
	 */
	protected void doBindNull(PreparedStatement st, int index, WrapperOptions options)
			throws SQLException {
		st.setNull( index, jdbcType.getJdbcTypeCode() );
	}

	/**
	 * Perform the null binding.
	 *
	 * @param st The CallableStatement
	 * @param name The name at which to bind
	 * @param options The binding options
	 *
	 * @throws SQLException Indicates a problem binding to the callable statement.
	 */
	protected void doBindNull(CallableStatement st, String name, WrapperOptions options)
			throws SQLException {
		st.setNull( name, jdbcType.getJdbcTypeCode() );
	}

	/**
	 * Perform the binding.  Safe to assume that value is not null.
	 *
	 * @param st The prepared statement
	 * @param value The value to bind (not null).
	 * @param index The index at which to bind
	 * @param options The binding options
	 *
	 * @throws SQLException Indicates a problem binding to the prepared statement.
	 */
	protected abstract void doBind(PreparedStatement st, J value, int index, WrapperOptions options)
			throws SQLException;

	/// Perform the binding, taking the context of the parameter into account.
	/// Safe to assume that value is not null.
	/// The default implementation ignores the context.
	///
	/// @param st The prepared statement
	/// @param value The value to bind (not null).
	/// @param index The index at which to bind
	/// @param options The binding options
	/// @param context The context of the parameter in the SQL statement
	///
	/// @throws SQLException Indicates a problem binding to the prepared statement.
	/// @since 8.0
	@Incubating(since = "8.0")
	protected void doBind(
			PreparedStatement st,
			J value,
			int index,
			WrapperOptions options,
			ParameterContext context)
			throws SQLException {
		doBind( st, value, index, options );
	}

	/**
	 * Perform the binding.  Safe to assume that value is not null.
	 *
	 * @param st The CallableStatement
	 * @param value The value to bind (not null).
	 * @param name The name at which to bind
	 * @param options The binding options
	 *
	 * @throws SQLException Indicates a problem binding to the callable statement.
	 */
	protected abstract void doBind(CallableStatement st, J value, String name, WrapperOptions options)
			throws SQLException;
}
