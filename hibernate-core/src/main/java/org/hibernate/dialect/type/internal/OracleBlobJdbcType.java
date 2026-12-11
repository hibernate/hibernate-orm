package org.hibernate.dialect.type.internal;

import java.io.ByteArrayInputStream;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.engine.jdbc.BinaryStream;
import org.hibernate.engine.jdbc.BlobImplementer;
import org.hibernate.engine.jdbc.proxy.WrappedBlob;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.BlobJdbcType;

/**
 * A {@link BlobJdbcType} for Oracle which chooses how to bind a value based on its size.
 * <p>
 * Oracle accepts bytes bound through {@link PreparedStatement#setBytes(int, byte[])}
 * or {@link PreparedStatement#setBinaryStream(int, java.io.InputStream, long)}
 * which exceed the maximum size of a {@code RAW} bind (32767 bytes) only if the parameter
 * is directly the value of a column in the {@code values} clause of an {@code insert}
 * or the {@code set} clause of an {@code update}. In every other position, like the
 * {@code using} clause of a {@code merge} statement, such a bind fails with {@code ORA-01461}.
 * Unless the binder is told that the parameter is a
 * {@linkplain org.hibernate.type.descriptor.ParameterContext#DIRECT_COLUMN_VALUE direct column value},
 * a value exceeding the limit is therefore bound as {@code BLOB}, whereas smaller values are still bound as bytes or stream,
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
public class OracleBlobJdbcType extends BlobJdbcType {

	/**
	 * The maximum size in bytes of a {@code RAW} bind.
	 */
	public static final int MAX_BYTES_BIND_LENGTH = 32767;

	/**
	 * Variant of {@link BlobJdbcType#MATERIALIZED}
	 */
	public static final OracleBlobJdbcType MATERIALIZED = new OracleBlobJdbcType( BlobJdbcType.MATERIALIZED );

	/**
	 * Variant of {@link BlobJdbcType#DEFAULT}
	 */
	public static final OracleBlobJdbcType DEFAULT = new OracleBlobJdbcType( BlobJdbcType.DEFAULT );

	private final BlobJdbcType delegate;

	private OracleBlobJdbcType(BlobJdbcType delegate) {
		this.delegate = delegate;
	}

	@Override
	public String toString() {
		return "OracleBlobJdbcType(" + delegate + ")";
	}

	@Override
	public Class<?> getPreferredJavaTypeClass(WrapperOptions options) {
		return delegate.getPreferredJavaTypeClass( options );
	}

	@Override
	public <X> ValueExtractor<X> getExtractor(JavaType<X> javaType) {
		return delegate.getExtractor( javaType );
	}

	private boolean bindAsBytes(Object value) {
		return delegate == BlobJdbcType.MATERIALIZED || value instanceof byte[];
	}

	@Override
	protected <X> BasicBinder<X> getBlobBinder(JavaType<X> javaType) {
		return new BasicBinder<>( javaType, this ) {
			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				if ( bindAsBytes( value ) ) {
					final byte[] bytes = javaType.unwrap( value, byte[].class, options );
					if ( bytes.length > MAX_BYTES_BIND_LENGTH ) {
						if ( options instanceof SharedSessionContractImplementor session ) {
							st.setBlob( index, createTemporaryBlob( st, bytes, session ) );
						}
						else {
							// Nobody could free a locator, so let the driver create and own the temporary LOB,
							// which it only does for a stream of unknown length
							st.setBlob( index, new ByteArrayInputStream( bytes ) );
						}
					}
					else {
						st.setBytes( index, bytes );
					}
				}
				else if ( options.useStreamForLobBinding() ) {
					final Blob locator = asLocator( value );
					if ( locator != null ) {
						st.setBlob( index, locator );
					}
					else {
						// Decide based on the length only, because the stream must not be materialized,
						// since it might be shared and is reset before it is used again
						final BinaryStream stream = asBinaryStream( value, javaType, options );
						final long length = stream.getLength();
						if ( length > MAX_BYTES_BIND_LENGTH ) {
							st.setBlob( index, stream.getInputStream(), length );
						}
						else {
							st.setBinaryStream( index, stream.getInputStream(), length );
						}
					}
				}
				else {
					st.setBlob( index, javaType.unwrap( value, Blob.class, options ) );
				}
			}

			@Override
			protected void doBind(
					PreparedStatement st,
					X value,
					int index,
					WrapperOptions options,
					ParameterContext context) throws SQLException {
				if ( context != ParameterContext.DIRECT_COLUMN_VALUE ) {
					doBind( st, value, index, options );
				}
				// Oracle accepts bytes or a stream of any size as direct column value
				else if ( bindAsBytes( value ) ) {
					st.setBytes( index, javaType.unwrap( value, byte[].class, options ) );
				}
				else if ( options.useStreamForLobBinding() && asLocator( value ) == null ) {
					final BinaryStream stream = asBinaryStream( value, javaType, options );
					st.setBinaryStream( index, stream.getInputStream(), stream.getLength() );
				}
				else {
					doBind( st, value, index, options );
				}
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				if ( bindAsBytes( value ) ) {
					final byte[] bytes = javaType.unwrap( value, byte[].class, options );
					if ( bytes.length > MAX_BYTES_BIND_LENGTH ) {
						if ( options instanceof SharedSessionContractImplementor session ) {
							st.setBlob( name, createTemporaryBlob( st, bytes, session ) );
						}
						else {
							// Nobody could free a locator, so let the driver create and own the temporary LOB,
							// which it only does for a stream of unknown length
							st.setBlob( name, new ByteArrayInputStream( bytes ) );
						}
					}
					else {
						st.setBytes( name, bytes );
					}
				}
				else if ( options.useStreamForLobBinding() ) {
					final Blob locator = asLocator( value );
					if ( locator != null ) {
						st.setBlob( name, locator );
					}
					else {
						// Decide based on the length only, because the stream must not be materialized,
						// since it might be shared and is reset before it is used again
						final BinaryStream stream = asBinaryStream( value, javaType, options );
						final long length = stream.getLength();
						if ( length > MAX_BYTES_BIND_LENGTH ) {
							st.setBlob( name, stream.getInputStream(), length );
						}
						else {
							st.setBinaryStream( name, stream.getInputStream(), length );
						}
					}
				}
				else {
					st.setBlob( name, javaType.unwrap( value, Blob.class, options ) );
				}
			}
		};
	}

	/**
	 * Returns the LOB locator of the driver if the value is one, or {@code null}
	 * if the value is something else, e.g. a {@link Blob} implementation of Hibernate ORM,
	 * which just wraps bytes or a stream, or any other implementation.
	 */
	private static Blob asLocator(Object value) {
		if ( value instanceof WrappedBlob wrappedBlob ) {
			value = wrappedBlob.getWrappedBlob();
		}
		// The driver only accepts its own LOB implementations
		return value instanceof Blob blob && value.getClass().getName().startsWith( "oracle." ) ? blob : null;
	}

	private static <X> BinaryStream asBinaryStream(X value, JavaType<X> javaType, WrapperOptions options)
			throws SQLException {
		return value instanceof BlobImplementer blobImplementer
				? blobImplementer.getUnderlyingStream()
				: javaType.unwrap( value, BinaryStream.class, options );
	}

	private static Blob createTemporaryBlob(
			PreparedStatement st,
			byte[] bytes,
			SharedSessionContractImplementor session)
			throws SQLException {
		// Always create a real locator, regardless of the configured LobCreator,
		// because binding a stream of known length fails just like setBytes()
		final Blob blob = st.getConnection().createBlob();
		try {
			blob.setBytes( 1, bytes );
		}
		catch (SQLException | RuntimeException e) {
			// The locator is not registered yet, so free it to avoid leaking the temporary LOB
			try {
				blob.free();
			}
			catch (SQLException | RuntimeException freeException) {
				e.addSuppressed( freeException );
			}
			throw e;
		}
		// A temporary LOB lives until the end of the database session unless it is freed,
		// and it is only needed until the statement is released
		session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry().registerLocator( blob, st );
		return blob;
	}
}
