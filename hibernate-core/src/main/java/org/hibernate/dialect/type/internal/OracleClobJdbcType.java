package org.hibernate.dialect.type.internal;

import java.io.StringReader;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.engine.jdbc.CharacterStream;
import org.hibernate.engine.jdbc.ClobImplementer;
import org.hibernate.engine.jdbc.proxy.WrappedClob;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.ClobJdbcType;

/**
 * A {@link ClobJdbcType} for Oracle which chooses how to bind a value based on its size.
 * <p>
 * Oracle accepts a string bound through {@link PreparedStatement#setString(int, String)}
 * or {@link PreparedStatement#setCharacterStream(int, java.io.Reader, long)}
 * which exceeds the maximum size of a {@code VARCHAR2} bind (32767 bytes) only if the parameter
 * is directly the value of a column in the {@code values} clause of an {@code insert}
 * or the {@code set} clause of an {@code update}. In every other position, like the
 * {@code using} clause of a {@code merge} statement, such a bind fails with {@code ORA-01461}.
 * Unless the binder is told that the parameter is a
 * {@linkplain org.hibernate.type.descriptor.ParameterContext#DIRECT_COLUMN_VALUE direct column value},
 * a value exceeding the limit is therefore bound as {@code CLOB}, whereas smaller values are still bound as string or stream,
 * because that allows JDBC batching and avoids the additional round trips which are necessary
 * to create a temporary LOB.
 * <p>
 * A temporary LOB which this type creates is registered with the
 * {@linkplain org.hibernate.resource.jdbc.ResourceRegistry resource registry} of the session
 * for the statement it is bound to, and is freed when that statement is released.
 * If the {@link WrapperOptions} are not a session, nobody could free a locator,
 * so the value is bound as a stream of unknown length instead,
 * for which the driver creates and frees the temporary LOB.
 */
public class OracleClobJdbcType extends ClobJdbcType {

	/**
	 * The maximum size in bytes of a {@code VARCHAR2} bind.
	 */
	public static final int MAX_STRING_BIND_BYTES = 32767;

	/**
	 * The maximum number of chars of a stream which is certainly within {@value #MAX_STRING_BIND_BYTES} bytes,
	 * since a char needs at most 3 bytes in the {@code AL32UTF8} and {@code UTF8} database character sets.
	 */
	public static final int MAX_STREAM_BIND_CHARS = MAX_STRING_BIND_BYTES / 3;

	/**
	 * Variant of {@link ClobJdbcType#MATERIALIZED}
	 */
	public static final OracleClobJdbcType MATERIALIZED = new OracleClobJdbcType( ClobJdbcType.MATERIALIZED );

	/**
	 * Variant of {@link ClobJdbcType#DEFAULT}
	 */
	public static final OracleClobJdbcType DEFAULT = new OracleClobJdbcType( ClobJdbcType.DEFAULT ) {
		@Override
		public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
			final ValueBinder<X> stringBinder = getClobBinder( javaType );
			final ValueBinder<X> lobBinder = getLobBinder( javaType );
			final ValueBinder<X> defaultBinder = ClobJdbcType.DEFAULT.getBinder( javaType );
			return new ValueBinder<>() {
				private ValueBinder<X> binder(X value, WrapperOptions options) {
					if ( value == null || value instanceof String ) {
						return stringBinder;
					}
					else if ( options.useStreamForLobBinding() ) {
						return lobBinder;
					}
					else {
						// Without stream binding, the value is already bound through setClob()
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

	private final ClobJdbcType delegate;

	private OracleClobJdbcType(ClobJdbcType delegate) {
		this.delegate = delegate;
	}

	@Override
	public String toString() {
		return "OracleClobJdbcType(" + delegate + ")";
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
	protected <X> BasicBinder<X> getClobBinder(JavaType<X> javaType) {
		return new BasicBinder<>( javaType, this ) {
			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				final String string = javaType.unwrap( value, String.class, options );
				if ( exceedsStringBindLimit( string ) ) {
					if ( options instanceof SharedSessionContractImplementor session ) {
						st.setClob( index, createTemporaryClob( st, string, session ) );
					}
					else {
						// Nobody could free a locator, so let the driver create and own the temporary LOB,
						// which it only does for a stream of unknown length
						st.setClob( index, new StringReader( string ) );
					}
				}
				else {
					st.setString( index, string );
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
					st.setString( index, javaType.unwrap( value, String.class, options ) );
				}
				else {
					doBind( st, value, index, options );
				}
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				final String string = javaType.unwrap( value, String.class, options );
				if ( exceedsStringBindLimit( string ) ) {
					if ( options instanceof SharedSessionContractImplementor session ) {
						st.setClob( name, createTemporaryClob( st, string, session ) );
					}
					else {
						// Nobody could free a locator, so let the driver create and own the temporary LOB,
						// which it only does for a stream of unknown length
						st.setClob( name, new StringReader( string ) );
					}
				}
				else {
					st.setString( name, string );
				}
			}
		};
	}

	/**
	 * The binder for values which are not strings, i.e. usually {@link Clob}.
	 */
	<X> BasicBinder<X> getLobBinder(JavaType<X> javaType) {
		return new BasicBinder<>( javaType, this ) {
			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				final Clob locator = asLocator( value );
				if ( locator != null ) {
					st.setClob( index, locator );
				}
				else {
					// Decide based on the length only, because the stream must not be materialized,
					// since its reader might be shared and is reset before it is used again
					final CharacterStream stream = asCharacterStream( value, javaType, options );
					final long length = stream.getLength();
					if ( length > MAX_STREAM_BIND_CHARS ) {
						st.setClob( index, stream.asReader(), length );
					}
					else {
						st.setCharacterStream( index, stream.asReader(), length );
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
					st.setCharacterStream( index, stream.asReader(), stream.getLength() );
				}
				else {
					doBind( st, value, index, options );
				}
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				final Clob locator = asLocator( value );
				if ( locator != null ) {
					st.setClob( name, locator );
				}
				else {
					// Decide based on the length only, because the stream must not be materialized,
					// since its reader might be shared and is reset before it is used again
					final CharacterStream stream = asCharacterStream( value, javaType, options );
					final long length = stream.getLength();
					if ( length > MAX_STREAM_BIND_CHARS ) {
						st.setClob( name, stream.asReader(), length );
					}
					else {
						st.setCharacterStream( name, stream.asReader(), length );
					}
				}
			}
		};
	}

	/**
	 * Returns the LOB locator of the driver if the value is one, or {@code null}
	 * if the value is something else, e.g. a {@link Clob} implementation of Hibernate ORM,
	 * which just wraps a string or reader, or any other implementation.
	 */
	static Clob asLocator(Object value) {
		if ( value instanceof WrappedClob wrappedClob ) {
			value = wrappedClob.getWrappedClob();
		}
		// The driver only accepts its own LOB implementations
		return value instanceof Clob clob && value.getClass().getName().startsWith( "oracle." ) ? clob : null;
	}

	static <X> CharacterStream asCharacterStream(X value, JavaType<X> javaType, WrapperOptions options) {
		return value instanceof ClobImplementer clobImplementer
				? clobImplementer.getUnderlyingStream()
				: javaType.unwrap( value, CharacterStream.class, options );
	}

	private static Clob createTemporaryClob(
			PreparedStatement st,
			String string,
			SharedSessionContractImplementor session)
			throws SQLException {
		// Always create a real locator, regardless of the configured LobCreator,
		// because binding a stream of known length fails just like setString()
		final Clob clob = st.getConnection().createClob();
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

	/**
	 * Whether the given string needs more than {@value #MAX_STRING_BIND_BYTES} bytes.
	 *
	 * @implNote The database character set is not known here, so the size is determined conservatively
	 * as the maximum of the sizes in the {@code AL32UTF8} and the {@code UTF8} database character set.
	 * The two only differ for supplementary characters, which need 4 bytes in {@code AL32UTF8},
	 * but 6 bytes in {@code UTF8}, since that encodes every surrogate on its own.
	 */
	public static boolean exceedsStringBindLimit(String string) {
		final int length = string.length();
		if ( length > MAX_STRING_BIND_BYTES ) {
			return true;
		}
		// A char needs at most 3 bytes
		if ( length * 3 <= MAX_STRING_BIND_BYTES ) {
			return false;
		}
		int bytes = length;
		for ( int i = 0; i < length; i++ ) {
			final char c = string.charAt( i );
			if ( c >= 0x80 ) {
				// A surrogate is counted with 3 bytes, which is what the UTF8 character set needs
				bytes += c < 0x800 ? 1 : 2;
				if ( bytes > MAX_STRING_BIND_BYTES ) {
					return true;
				}
			}
		}
		return false;
	}
}
