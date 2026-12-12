package org.hibernate.id.uuid;

import java.util.UUID;

import org.hibernate.engine.spi.SharedSessionContractImplementor;

/**
 * Represents a specific algorithm for producing UUID values.
 * <p>
 * Used in conjunction with {@link UuidGenerator} and
 * {@link org.hibernate.annotations.UuidGenerator @UuidGenerator}.
 *
 * @author Steve Ebersole
 */
public interface UuidValueGenerator {
	/**
	 * Generate the UUID value
	 */
	UUID generateUuid(SharedSessionContractImplementor session);

	/**
	 * Generate the given number of UUID values.
	 * <p>
	 * Only called for batch generation, see {@link #supportsBatchGeneration()}.
	 * The default implementation calls {@link #generateUuid} repeatedly.
	 */
	default UUID[] generateUuids(int count, SharedSessionContractImplementor session) {
		final var uuids = new UUID[count];
		for ( int i = 0; i < count; i++ ) {
			uuids[i] = generateUuid( session );
		}
		return uuids;
	}

	/**
	 * Whether {@link #generateUuids} is more efficient than calling
	 * {@link #generateUuid} repeatedly. Batch generation defers the
	 * generation of identifiers until flush, so generators should only
	 * return {@code true} if bulk generation is actually cheaper.
	 */
	default boolean supportsBatchGeneration() {
		return false;
	}
}
