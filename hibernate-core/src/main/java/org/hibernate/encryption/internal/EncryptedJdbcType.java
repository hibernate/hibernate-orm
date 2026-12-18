package org.hibernate.encryption.internal;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.Dialect;
import org.hibernate.encryption.internal.EncryptionKeys.Binding;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcLiteralFormatter;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.type.SqlTypes.VARBINARY;
import static org.hibernate.type.SqlTypes.VARCHAR;

/// Bind ciphertext or a blind index and authenticate ciphertext on extraction.
/// The ciphertext is read and written as binary data of the given storage type.
/// Binders resolve the attribute's keys in the session executing the statement.
final class EncryptedJdbcType implements JdbcType {
	private final @Nonnull EncryptionMapping mapping;
	private final @Nonnull BasicType<byte[]> storage;
	private final boolean emptyIsNull;

	EncryptedJdbcType(
			@Nonnull EncryptionMapping mapping,
			@Nonnull BasicType<byte[]> storage,
			@Nonnull Dialect dialect
	) {
		this.mapping = mapping;
		this.storage = storage;
		emptyIsNull = dialect.getStringValueSemantics().treatsEmptyStringAsNull();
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
		return mapping.binary() ? VARBINARY : VARCHAR;
	}

	@Override
	public boolean isStringLike() {
		return !mapping.binary();
	}

	@Override
	public boolean isString() {
		return !mapping.binary();
	}

	@Override
	public boolean isBinary() {
		return mapping.binary();
	}

	@Override
	@Nullable
	public <T> JdbcLiteralFormatter<T> getJdbcLiteralFormatter(@Nonnull JavaType<T> type) {
		return null;
	}

	private @Nullable byte[] bytes(@Nullable Object value) {
		if ( value == null ) {
			return null;
		}
		final var bytes = mapping.binary() ? (byte[]) value : ( (String) value ).getBytes( UTF_8 );
		return emptyIsNull && bytes.length == 0 ? null : bytes;
	}

	private @Nullable Object decrypt(@Nullable byte[] stored, @Nonnull WrapperOptions options) {
		if ( stored == null ) {
			return null;
		}
		final var attribute = EncryptionKeys.operations( options.getSession(), mapping );
		final var value = attribute.decrypt( stored );
		return mapping.binary() ? value : new String( value, UTF_8 );
	}

	@Override
	@Nonnull
	public <T> ValueExtractor<T> getExtractor(@Nonnull JavaType<T> type) {
		final var extractor = storage.getJdbcValueExtractor();
		return new ValueExtractor<>() {
			@Override
			public @Nullable T extract(@Nonnull ResultSet rs, int index, @Nonnull WrapperOptions options)
					throws SQLException {
				return type.cast( decrypt( extractor.extract( rs, index, options ), options ) );
			}

			@Override
			public @Nullable T extract(
					@Nonnull CallableStatement statement,
					int index,
					@Nonnull WrapperOptions options
			) throws SQLException {
				return type.cast( decrypt( extractor.extract( statement, index, options ), options ) );
			}

			@Override
			public @Nullable T extract(
					@Nonnull CallableStatement statement,
					@Nonnull String name,
					@Nonnull WrapperOptions options
			) throws SQLException {
				return type.cast( decrypt( extractor.extract( statement, name, options ), options ) );
			}
		};
	}

	@Override
	@Nonnull
	public <T> ValueBinder<T> getBinder(@Nonnull JavaType<T> type) {
		return new Binder<>( Binding.CIPHERTEXT, storage.getJdbcValueBinder() );
	}

	@Nonnull
	ValueBinder<Object> getIndexBinder(@Nonnull BasicType<byte[]> binaryType, @Nonnull Binding binding) {
		return new Binder<>( binding, binaryType.getJdbcValueBinder() );
	}

	private final class Binder<T> implements ValueBinder<T> {
		private final @Nonnull Binding binding;
		private final @Nonnull ValueBinder<byte[]> binder;

		private Binder(@Nonnull Binding binding, @Nonnull ValueBinder<byte[]> binder) {
			this.binding = binding;
			this.binder = binder;
		}

		private @Nullable byte[] transform(
				@Nonnull PreparedStatement statement,
				@Nullable T value,
				@Nonnull WrapperOptions options
		) throws SQLException {
			return EncryptionKeys.operations( options.getSession(), mapping )
					.transform( binding, bytes( value ), statement );
		}

		@Override
		public void bind(
				@Nonnull PreparedStatement statement,
				@Nullable T value,
				int position,
				@Nonnull WrapperOptions options
		) throws SQLException {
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
		public void bind(
				@Nonnull CallableStatement statement,
				@Nullable T value,
				@Nonnull String name,
				@Nonnull WrapperOptions options
		) throws SQLException {
			binder.bind( statement, transform( statement, value, options ), name, options );
		}
	}
}
