package org.hibernate.sql.ast.internal.encryption;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.Dialect;
import org.hibernate.encryption.internal.EncryptionOperations;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.exec.internal.AbstractJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcLiteralFormatter;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.internal.BasicTypeImpl;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.type.SqlTypes.VARBINARY;
import static org.hibernate.type.SqlTypes.VARCHAR;

/// Bind ciphertext or a blind index and authenticate ciphertext on extraction.
/// The ciphertext is read and written as binary data of the given storage type.
/// Only key requests, never session keys, belong to the mapping or query plan.
final class EncryptedJdbcType implements JdbcType {
	private final EncryptionTransformer transformer;
	private final BasicType<byte[]> storage;
	private final boolean emptyIsNull;
	private KeyVersions versions;
	private int slot;

	EncryptedJdbcType(
			@Nonnull EncryptionTransformer transformer,
			@Nonnull BasicType<byte[]> storage,
			@Nonnull Dialect dialect
	) {
		this.transformer = transformer;
		this.storage = storage;
		emptyIsNull = dialect.getStringValueSemantics().treatsEmptyStringAsNull();
	}

	void initialize(KeyVersions versions, int slot) {
		this.versions = versions;
		this.slot = slot;
	}

	private EncryptionOperations operations(SharedSessionContractImplementor session, boolean next) {
		return EncryptionKeys.operations( session, transformer.entityName() )[next ? 1 : 0];
	}

	@Override
	public int getJdbcTypeCode() {
		return storage.getJdbcType().getJdbcTypeCode();
	}

	// A cast of a write parameter must preserve the ciphertext bytes.
	@Override
	public int getDdlTypeCode() {
		return storage.getJdbcType().getDdlTypeCode();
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

	private byte[] bytes(Object value) {
		if ( value == null ) {
			return null;
		}
		final var bytes = transformer.binary() ? (byte[]) value : ( (String) value ).getBytes( UTF_8 );
		return emptyIsNull && bytes.length == 0 ? null : bytes;
	}

	private Object decrypt(byte[] stored, WrapperOptions options) {
		if ( stored == null ) {
			return null;
		}
		final var session = options.getSession();
		final boolean next = versions.next() != null && stored.length >= 2 && stored[1] == versions.next().byteValue();
		final var value = operations( session, next ).decrypt( slot, stored );
		return transformer.binary() ? value : new String( value, UTF_8 );
	}

	@Override
	public <T> ValueExtractor<T> getExtractor(JavaType<T> type) {
		final var extractor = storage.getJdbcValueExtractor();
		return new ValueExtractor<>() {
			@Override
			public T extract(ResultSet rs, int index, WrapperOptions options) throws SQLException {
				return type.cast( decrypt( extractor.extract( rs, index, options ), options ) );
			}

			@Override
			public T extract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
				return type.cast( decrypt( extractor.extract( statement, index, options ), options ) );
			}

			@Override
			public T extract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
				return type.cast( decrypt( extractor.extract( statement, name, options ), options ) );
			}
		};
	}

	@Override
	public <T> ValueBinder<T> getBinder(JavaType<T> type) {
		return new Binder<>( Binding.CIPHERTEXT, storage.getJdbcValueBinder() );
	}

	enum Binding {
		CIPHERTEXT, WRITE_INDEX, CURRENT_INDEX, NEXT_INDEX
	}

	private final class Binder<T> implements ValueBinder<T> {
		private final Binding binding;
		private final ValueBinder<byte[]> binder;

		Binder(@Nonnull Binding binding, @Nonnull ValueBinder<byte[]> binder) {
			this.binding = binding;
			this.binder = binder;
		}

		private byte[] transform(PreparedStatement statement, T value, WrapperOptions options) throws SQLException {
			final var session = options.getSession();
			final boolean next = switch ( binding ) {
				case CURRENT_INDEX -> false;
				case NEXT_INDEX -> true;
				case CIPHERTEXT, WRITE_INDEX -> versions.next() != null
						&& SessionEncryptionKeys.get( session ).useNextKey( statement.getConnection(), session );
			};
			final var operations = operations( session, next );
			final var plaintext = bytes( value );
			return binding == Binding.CIPHERTEXT
					? operations.encrypt( slot, plaintext )
					: operations.index( slot, plaintext );
		}

		@Override
		public void bind(PreparedStatement statement, T value, int position, WrapperOptions options) throws SQLException {
			bind( statement, value, position, options, ParameterContext.OTHER );
		}

		@Override
		public void bind(
				@Nonnull PreparedStatement statement,
				@Nullable T value,
				int position,
				@Nonnull WrapperOptions options,
				@Nonnull ParameterContext context
		) throws SQLException {
			binder.bind( statement, transform( statement, value, options ), position, options, context );
		}

		@Override
		public void bind(CallableStatement statement, T value, String name, WrapperOptions options) throws SQLException {
			binder.bind( statement, transform( statement, value, options ), name, options );
		}
	}

	@Nonnull Expression index(
			@Nonnull Expression value,
			@Nonnull BasicType<byte[]> binaryType,
			@Nonnull Binding binding
	) {
		final var binder = new Binder<Object>( binding, binaryType.getJdbcValueBinder() );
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
			throw new SemanticException( "A blind index requires a parameter or literal" );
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
