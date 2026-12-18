package org.hibernate.encryption.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/// Operations for the current key and, during rotation, its successor.
/// The transaction determines which version to use for writes.
public final class VersionedEncryptionOperations {
	private final @Nonnull EncryptionOperations current;
	private final @Nullable EncryptionOperations next;

	VersionedEncryptionOperations(
			@Nonnull EncryptionOperations current,
			@Nullable EncryptionOperations next
	) {
		this.current = current;
		this.next = next;
	}

	public @Nonnull EncryptionOperations current() {
		return current;
	}

	public boolean hasNext() {
		return next != null;
	}

	public @Nonnull EncryptionOperations next() {
		if ( next == null ) {
			throw new IllegalStateException( "No next encryption key" );
		}
		return next;
	}

	public @Nonnull byte[] decrypt(int slot, @Nonnull byte[] stored) {
		// The header selects a candidate. Decryption authenticates the entire value.
		return next != null && Ciphertext.hasVersion( stored, next.version() )
				? next.decrypt( slot, stored )
				: current.decrypt( slot, stored );
	}
}
