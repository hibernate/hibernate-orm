package org.hibernate.encryption.internal;

import java.io.Serializable;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.SharedSessionContract;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.internal.BasicTypeImpl;

/// The Java type is shared with unencrypted attributes. Only this mapping's
/// cache representation depends on the encryption context.
public final class EncryptedBasicType<T> extends BasicTypeImpl<T> {
	private final @Nonnull EncryptionMapping mapping;
	private final @Nonnull MutabilityPlan<T> plan;

	EncryptedBasicType(@Nonnull JavaType<T> javaType, @Nonnull EncryptionMapping mapping) {
		super( javaType, mapping.jdbcType() );
		this.mapping = mapping;
		plan = new EncryptedMutabilityPlan<>( mapping, javaType );
	}

	@Override
	public @Nonnull MutabilityPlan<T> getMutabilityPlan() {
		return plan;
	}

	public @Nonnull String context() {
		return mapping.context();
	}

	public static @Nullable EncryptedBasicType<?> forSelection(@Nonnull SqlSelection selection) {
		final var type = selection.getExpressionType();
		return type != null && type.getSingleJdbcMapping() instanceof EncryptedBasicType<?> encrypted
				? encrypted
				: null;
	}

	@Override
	public void addToCacheKey(
			@Nonnull MutableCacheKeyBuilder cacheKey,
			@Nullable Object value,
			@Nullable SharedSessionContractImplementor session
	) {
		mapping.addToCacheKey( cacheKey, value, session );
	}

	private record EncryptedMutabilityPlan<T>(@Nonnull EncryptionMapping mapping, @Nonnull JavaType<T> javaType)
			implements MutabilityPlan<T> {
		@Override
		public boolean isMutable() {
			return javaType.getMutabilityPlan().isMutable();
		}

		@Override
		public @Nullable T deepCopy(@Nullable T value) {
			return javaType.getMutabilityPlan().deepCopy( value );
		}

		@Override
		public @Nullable Serializable disassemble(@Nullable T value, SharedSessionContract session) {
			return value == null ? null
					: EncryptionKeys.operations( session, mapping )
							.encryptForCache( mapping.bytes( value ) );
		}

		@Override
		public @Nullable T assemble(@Nullable Serializable cached, SharedSessionContract session) {
			if ( cached == null ) {
				return null;
			}
			final var operations = EncryptionKeys.operations( session, mapping );
			return javaType.cast( mapping.plaintext( operations.decrypt( (byte[]) cached ) ) );
		}
	}
}
