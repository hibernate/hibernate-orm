package org.hibernate.dialect.type.internal;

import java.io.StringReader;
import java.sql.CallableStatement;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.engine.jdbc.CharacterStream;
import org.hibernate.engine.jdbc.NClobImplementer;
import org.hibernate.engine.jdbc.proxy.WrappedNClob;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.NClobJdbcType;

/**
 * A {@link NClobJdbcType} for Oracle which chooses how to bind a value based on its size.
 * <p>
 * This is the {@code NCLOB} counterpart of {@link OracleClobJdbcType}. A value bound through
 * {@link PreparedStatement#setNString(int, String)} or
 * {@link PreparedStatement#setNCharacterStream(int, java.io.Reader, long)} is encoded in the
 * national character set, which is either {@code AL16UTF16} with 2 bytes per {@code char}
 * or {@code UTF8} with up to 3 bytes per {@code char}. Since the national character set
 * is not known here, the limit is conservatively {@value #MAX_STRING_BIND_CHARS} chars.
 * <p>
 * A temporary LOB which this type creates is registered with the
 * {@linkplain org.hibernate.resource.jdbc.ResourceRegistry resource registry} of the session
 * for the statement it is bound to, and is freed when that statement is released.
 * If the {@link WrapperOptions} are not a session, nobody could free a locator,
 * so the value is bound as a stream of unknown length instead,
 * for which the driver creates and frees the temporary LOB.
 */
public class OracleNClobJdbcType extends NClobJdbcType {

	/**
	 * The maximum number of chars which is certainly within the 32767 bytes of a {@code NVARCHAR2} bind,
	 * since a char needs at most 3 bytes in the {@code AL16UTF16} and {@code UTF8} national character sets.
	 */
	public static final int MAX_STRING_BIND_CHARS = 32767 / 3;

	/**
	 * Variant of {@link ClobJdbcType#MATERIALIZED}
	 */
	public static final OracleNClobJdbcType MATERIALIZED = new OracleNClobJdbcType( NClobJdbcType.MATERIALIZED );

	/**
	 * Variant of {@link ClobJdbcType#DEFAULT}
	 */
	public static final OracleNClobJdbcType DEFAULT = new OracleNClobJdbcType( NClobJdbcType.DEFAULT ) {
		@Override
		public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
			final ValueBinder<X> stringBinder = getNClobBinder( javaType );
			final ValueBinder<X> lobBinder = getLobBinder( javaType );
			final ValueBinder<X> defaultBinder = NClobJdbcType.DEFAULT.getBinder( javaType );
			return new ValueBinder<>() {
				private ValueBinder<X> binder(X value, WrapperOptions options) {
					if ( value == null || value instanceof String ) {
						return stringBinder;
					}
					else if ( options.useStreamForLobBinding() ) {
						return lobBinder;
					}
					else {
						// Without stream binding, the value is already bound through setNClob()
						return defaultBinder;
					}
				}

				@Override
				public void bind(PreparedStatement st, X value, int index, WrapperOptions options) throws SQLException {
					binder( value, options ).bind( st, value, index, options );
				}

				@Override
				public void bind(
						PreparedStatement st,
						X value,
						int index,
						WrapperOptions options,
						ParameterContext context) throws SQLException {
					binder( value, options ).bind( st, value, index, options, context );
				}

				@Override
				public void bind(CallableStatement st, X value, String name, WrapperOptions options)
						throws SQLException {
					binder( value, options ).bind( st, value, name, options );
				}
			};
		}
	};

	private final NClobJdbcType delegate;

	private OracleNClobJdbcType(NClobJdbcType delegate) {
		this.delegate = delegate;
	}

	@Override
	public String toString() {
		return "OracleNClobJdbcType(" + delegate + ")";
	}

	@Override
	public Class<?> getPreferredJavaTypeClass(WrapperOptions options) {
		return delegate.getPreferredJavaTypeClass( options );
	}

	@Override
	public <X> ValueExtractor<X> getExtractor(JavaType<X> javaType) {
		return delegate.getExtractor( javaType );
	}

	@Override
	protected <X> BasicBinder<X> getNClobBinder(JavaType<X> javaType) {
		return new BasicBinder<>( javaType, this ) {
			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				final String string = javaType.unwrap( value, String.class, options );
				if ( string.length() > MAX_STRING_BIND_CHARS ) {
					if ( options instanceof SharedSessionContractImplementor session ) {
						st.setNClob( index, createTemporaryNClob( st, string, session ) );
					}
					else {
						// Nobody could free a locator, so let the driver create and own the temporary LOB,
						// which it only does for a stream of unknown length
						st.setNClob( index, new StringReader( string ) );
					}
				}
				else {
					st.setNString( index, string );
				}
			}

			@Override
			protected void doBind(
					PreparedStatement st,
					X value,
					int index,
					WrapperOptions options,
					ParameterContext context) throws SQLException {
				if ( context == ParameterContext.DIRECT_COLUMN_VALUE ) {
					// Oracle accepts a string of any size as direct column value
					st.setNString( index, javaType.unwrap( value, String.class, options ) );
				}
				else {
					doBind( st, value, index, options );
				}
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				final String string = javaType.unwrap( value, String.class, options );
				if ( string.length() > MAX_STRING_BIND_CHARS ) {
					if ( options instanceof SharedSessionContractImplementor session ) {
						st.setNClob( name, createTemporaryNClob( st, string, session ) );
					}
					else {
						// Nobody could free a locator, so let the driver create and own the temporary LOB,
						// which it only does for a stream of unknown length
						st.setNClob( name, new StringReader( string ) );
					}
				}
				else {
					st.setNString( name, string );
				}
			}
		};
	}

	/**
	 * The binder for values which are not strings, i.e. usually {@link NClob}.
	 */
	<X> BasicBinder<X> getLobBinder(JavaType<X> javaType) {
		return new BasicBinder<>( javaType, this ) {
			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				final NClob locator = asLocator( value );
				if ( locator != null ) {
					st.setNClob( index, locator );
				}
				else {
					// Decide based on the length only, because the stream must not be materialized,
					// since its reader might be shared and is reset before it is used again
					final CharacterStream stream = asCharacterStream( value, javaType, options );
					final long length = stream.getLength();
					if ( length > MAX_STRING_BIND_CHARS ) {
						st.setNClob( index, stream.asReader(), length );
					}
					else {
						st.setNCharacterStream( index, stream.asReader(), length );
					}
				}
			}

			@Override
			protected void doBind(
					PreparedStatement st,
					X value,
					int index,
					WrapperOptions options,
					ParameterContext context) throws SQLException {
				if ( context == ParameterContext.DIRECT_COLUMN_VALUE && asLocator( value ) == null ) {
					// Oracle accepts a stream of any size as direct column value
					final CharacterStream stream = asCharacterStream( value, javaType, options );
					st.setNCharacterStream( index, stream.asReader(), stream.getLength() );
				}
				else {
					doBind( st, value, index, options );
				}
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				final NClob locator = asLocator( value );
				if ( locator != null ) {
					st.setNClob( name, locator );
				}
				else {
					// Decide based on the length only, because the stream must not be materialized,
					// since its reader might be shared and is reset before it is used again
					final CharacterStream stream = asCharacterStream( value, javaType, options );
					final long length = stream.getLength();
					if ( length > MAX_STRING_BIND_CHARS ) {
						st.setNClob( name, stream.asReader(), length );
					}
					else {
						st.setNCharacterStream( name, stream.asReader(), length );
					}
				}
			}
		};
	}

	/**
	 * Returns the LOB locator of the driver if the value is one, or {@code null}
	 * if the value is something else, e.g. a {@link NClob} implementation of Hibernate ORM,
	 * which just wraps a string or reader, or any other implementation.
	 */
	static NClob asLocator(Object value) {
		if ( value instanceof WrappedNClob wrappedNClob ) {
			value = wrappedNClob.getWrappedNClob();
		}
		// The driver only accepts its own LOB implementations
		return value instanceof NClob clob && value.getClass().getName().startsWith( "oracle." ) ? clob : null;
	}

	static <X> CharacterStream asCharacterStream(X value, JavaType<X> javaType, WrapperOptions options) {
		return value instanceof NClobImplementer clobImplementer
				? clobImplementer.getUnderlyingStream()
				: javaType.unwrap( value, CharacterStream.class, options );
	}

	private static NClob createTemporaryNClob(
			PreparedStatement st,
			String string,
			SharedSessionContractImplementor session)
			throws SQLException {
		// Always create a real locator, regardless of the configured LobCreator,
		// because binding a stream of known length fails just like setNString()
		final NClob clob = st.getConnection().createNClob();
		try {
			clob.setString( 1, string );
		}
		catch (SQLException | RuntimeException e) {
			// The locator is not registered yet, so free it to avoid leaking the temporary LOB
			try {
				clob.free();
			}
			catch (SQLException | RuntimeException freeException) {
				e.addSuppressed( freeException );
			}
			throw e;
		}
		// A temporary LOB lives until the end of the database session unless it is freed,
		// and it is only needed until the statement is released
		session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry().registerLocator( clob, st );
		return clob;
	}
}
