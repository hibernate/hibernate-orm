package org.hibernate.sql.ast.internal.encryption;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.internal.H2EncryptionSupport;
import org.hibernate.dialect.encryption.internal.NativeEncryptionSupport;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.internal.Ciphertext;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.exec.internal.AbstractJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcLiteralFormatter;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.internal.BasicTypeImpl;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_EXECUTION;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;
import static org.hibernate.sql.ast.internal.encryption.EncryptionKeyParameter.resolve;
import static org.hibernate.type.SqlTypes.VARBINARY;
import static org.hibernate.type.SqlTypes.VARCHAR;

/// Bind ciphertext or a blind index and authenticate ciphertext on extraction.
/// Only key requests, never session keys, belong to the mapping or query plan.
public final class JvmEncryption implements JdbcType {
	public static boolean enabled(Map<String, Object> settings) {
		final var execution = settings.get( ENCRYPTION_EXECUTION );
		if ( execution == null || "database".equalsIgnoreCase( execution.toString() ) ) {
			return false;
		}
		if ( "jvm".equalsIgnoreCase( execution.toString() ) ) {
			return true;
		}
		throw new MappingException( "Expected 'database' or 'jvm' for " + ENCRYPTION_EXECUTION );
	}

	private final EncryptionTransformer transformer;
	private final Ciphertext format;
	private final boolean emptyIsNull;
	private KeyVersions versions;

	JvmEncryption(EncryptionTransformer transformer, EncryptionSupport support) {
		this.transformer = transformer;
		if ( !(support instanceof NativeEncryptionSupport) && support != H2EncryptionSupport.INSTANCE ) {
			throw new MappingException( "Unknown ciphertext format for JVM encryption" );
		}
		format = support == NativeEncryptionSupport.SQL_SERVER ? Ciphertext.SQL_SERVER : Ciphertext.STANDARD;
		emptyIsNull = support == NativeEncryptionSupport.ORACLE;
	}

	public Ciphertext format() {
		return format;
	}

	private Request request(KeyMaterial material, boolean next) {
		return new Request( transformer.entityName(), transformer.context(), material, next );
	}

	Set<Request> initialize(KeyVersions versions) {
		this.versions = versions;
		final var requests = new HashSet<Request>();
		requests.add( request( KEY, false ) );
		requests.add( request( MAC_KEY, false ) );
		if ( transformer.indexColumn() != null ) {
			requests.add( request( INDEX_KEY, false ) );
		}
		if ( versions.next() != null ) {
			requests.addAll( requests.stream().map( Request::alternate ).toList() );
		}
		return Set.copyOf( requests );
	}

	@Override
	public int getJdbcTypeCode() {
		return VARBINARY;
	}

	// A cast of a write parameter must preserve the ciphertext bytes.
	@Override
	public int getDdlTypeCode() {
		return VARBINARY;
	}

	// Preserve the domain type during HQL validation. Reject unsupported
	// operations when translating the query, with the attribute context.
	@Override
	public int getDefaultSqlTypeCode() {
		return transformer.binary() ? VARBINARY : VARCHAR;
	}

	@Override
	public boolean isStringLike() {
		return !transformer.binary();
	}

	@Override
	public boolean isString() {
		return !transformer.binary();
	}

	@Override
	public boolean isBinary() {
		return transformer.binary();
	}

	@Override
	public <T> JdbcLiteralFormatter<T> getJdbcLiteralFormatter(JavaType<T> type) {
		return null;
	}

	private byte[] key(SharedSessionContractImplementor session, KeyMaterial material, boolean next) {
		return (byte[]) resolve( session, request( material, next ) );
	}

	private byte[] bytes(Object value) {
		if ( value == null ) {
			return null;
		}
		final var bytes = transformer.binary() ? (byte[]) value : ( (String) value ).getBytes( format.charset );
		return emptyIsNull && bytes.length == 0 ? null : bytes;
	}

	private int version(boolean next) {
		return next ? versions.next() : versions.current();
	}

	private Object decrypt(byte[] stored, WrapperOptions options) {
		if ( stored == null ) {
			return null;
		}
		final var session = options.getSession();
		final boolean next = versions.next() != null && stored.length >= 2 && stored[1] == versions.next().byteValue();
		final var value = format.decrypt(
				stored,
				key( session, KEY, next ),
				key( session, MAC_KEY, next ),
				version( next )
		);
		return transformer.binary() ? value : new String( value, format.charset );
	}

	@Override
	public <T> ValueExtractor<T> getExtractor(JavaType<T> type) {
		return new ValueExtractor<>() {
			@Override
			public T extract(ResultSet rs, int index, WrapperOptions options) throws SQLException {
				return type.cast( decrypt( rs.getBytes( index ), options ) );
			}

			@Override
			public T extract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
				return type.cast( decrypt( statement.getBytes( index ), options ) );
			}

			@Override
			public T extract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
				return type.cast( decrypt( statement.getBytes( name ), options ) );
			}
		};
	}

	@Override
	public <T> ValueBinder<T> getBinder(JavaType<T> type) {
		return new Binder<>( Binding.CIPHERTEXT );
	}

	enum Binding {
		CIPHERTEXT, WRITE_INDEX, CURRENT_INDEX, NEXT_INDEX
	}

	private final class Binder<T> implements ValueBinder<T> {
		private final Binding binding;

		Binder(Binding binding) {
			this.binding = binding;
		}

		private byte[] transform(PreparedStatement statement, T value, WrapperOptions options) throws SQLException {
			final var session = options.getSession();
			final boolean next = switch ( binding ) {
				case CURRENT_INDEX -> false;
				case NEXT_INDEX -> true;
				case CIPHERTEXT, WRITE_INDEX -> versions.next() != null
						&& SessionEncryptionKeys.get( session ).useNextKey( statement.getConnection(), session );
			};
			final var plaintext = bytes( value );
			return binding == Binding.CIPHERTEXT
					? format.encrypt(
							plaintext,
							key( session, KEY, next ),
							key( session, MAC_KEY, next ),
							version( next )
					)
					: Ciphertext.hmac( plaintext, key( session, INDEX_KEY, next ) );
		}

		@Override
		public void bind(PreparedStatement statement, T value, int position, WrapperOptions options) throws SQLException {
			statement.setBytes( position, transform( statement, value, options ) );
		}

		@Override
		public void bind(CallableStatement statement, T value, String name, WrapperOptions options) throws SQLException {
			statement.setBytes( name, transform( statement, value, options ) );
		}
	}

	Expression index(Expression value, JdbcMapping binaryType, Binding binding) {
		final var binder = new Binder<Object>( binding );
		if ( value instanceof ColumnValueParameter parameter ) {
			// Share the source column's binding slot, but bind its HMAC at this position.
			final var column = parameter.getColumnReference();
			final var mapping = new BasicTypeImpl<>( ObjectJavaType.INSTANCE, binaryType.getJdbcType() ) {
				@Override
				public ValueBinder<Object> getJdbcValueBinder() {
					return binder;
				}
			};
			return new ColumnValueParameter(
					new ColumnReference( column.getQualifier(), column.getColumnExpression(), false, null, mapping ),
					parameter.getUsage()
			);
		}
		final var source = value instanceof SqmParameterInterpretation sqm ? sqm.getResolvedExpression() : value;
		if ( !(source instanceof JdbcParameter || source instanceof Literal) ) {
			throw new SemanticException( "A JVM blind index requires a parameter or literal" );
		}
		return new AbstractJdbcParameter( binaryType ) {
			@Override
			public void bindParameterValue(
					PreparedStatement statement,
					int position,
					JdbcParameterBindings bindings,
					ExecutionContext executionContext
			) throws SQLException {
				final var argument = source instanceof Literal literal
						? literal.getLiteralValue()
						: bindings.getBinding( (JdbcParameter) source ).getBindValue();
				binder.bind( statement, argument, position, executionContext.getSession() );
			}
		};
	}
}
