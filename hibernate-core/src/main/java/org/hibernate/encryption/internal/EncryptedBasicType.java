package org.hibernate.encryption.internal;

import java.io.Serializable;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.SharedSessionContract;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.internal.BasicTypeImpl;
import org.hibernate.type.internal.CustomCacheType;

/// The Java type is shared with unencrypted attributes. Only this mapping's
/// cache representation depends on the encryption context.
public final class EncryptedBasicType<T> extends BasicTypeImpl<T> implements CustomCacheType<T> {
	private final @Nonnull EncryptionMapping mapping;
	private final @Nonnull MutabilityPlan<T> plan;

	@SuppressWarnings("unchecked")
	EncryptedBasicType(
			@Nonnull JavaType<T> javaType,
			@Nonnull EncryptionMapping mapping,
			@Nullable MutabilityPlan<?> explicitPlan
	) {
		super( javaType, mapping.jdbcType() );
		this.mapping = mapping;
		plan = new EncryptedMutabilityPlan<>(
				mapping,
				javaType,
				explicitPlan == null ? javaType.getMutabilityPlan() : (MutabilityPlan<T>) explicitPlan
		);
	}

	@Override
	public @Nonnull String toLoggableString(@Nullable Object value, SessionFactoryImplementor factory) {
		return value == null ? "null" : "****";
	}

	@Override
	public @Nonnull MutabilityPlan<T> getMutabilityPlan() {
		return plan;
	}

	private record CacheMetadata(@Nonnull String context, int keyVersion) implements Serializable {
	}

	@Override
	public boolean canAssemble(@Nonnull Object cached, @Nonnull SessionFactoryImplementor factory) {
		return cached instanceof byte[] bytes && plan( factory ).canRead( Ciphertext.keyVersion( bytes ) );
	}

	@Override
	public @Nonnull Serializable getCacheMetadata(@Nonnull SessionFactoryImplementor factory) {
		return new CacheMetadata( mapping.context(), plan( factory ).cacheKeyVersion() );
	}

	@Override
	public boolean isCacheCompatible(@Nonnull Serializable metadata, @Nonnull SessionFactoryImplementor factory) {
		return metadata instanceof CacheMetadata stored
				&& mapping.context().equals( stored.context() )
				&& plan( factory ).canRead( stored.keyVersion() );
	}

	private static @Nonnull EncryptionPlan plan(@Nonnull SessionFactoryImplementor factory) {
		final var plan = factory.getExtension( EncryptionPlan.class );
		assert plan != null;
		return plan;
	}

	@Override
	public void addToCacheKey(
			@Nonnull MutableCacheKeyBuilder cacheKey,
			@Nullable Object value,
			@Nullable SharedSessionContractImplementor session
	) {
		mapping.addToCacheKey( cacheKey, value, session );
	}

	private record EncryptedMutabilityPlan<T>(
			@Nonnull EncryptionMapping mapping,
			@Nonnull JavaType<T> javaType,
			@Nonnull MutabilityPlan<T> delegate
	) implements MutabilityPlan<T> {
		@Override
		public boolean isMutable() {
			return delegate.isMutable();
		}

		@Override
		public @Nullable T deepCopy(@Nullable T value) {
			return delegate.deepCopy( value );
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
