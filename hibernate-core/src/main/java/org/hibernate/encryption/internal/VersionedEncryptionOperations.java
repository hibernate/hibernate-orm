package org.hibernate.encryption.internal;

import jakarta.annotation.Nullable;

/// Operations for the current key and, during rotation, its successor.
/// The transaction determines which version to use for writes.
public final class VersionedEncryptionOperations {
	private final EncryptionOperations current;
	private final @Nullable EncryptionOperations next;

	VersionedEncryptionOperations(EncryptionOperations current, @Nullable EncryptionOperations next) {
		this.current = current;
		this.next = next;
	}

	public EncryptionOperations current() {
		return current;
	}

	public boolean hasNext() {
		return next != null;
	}

	public EncryptionOperations next() {
		if ( next == null ) {
			throw new IllegalStateException( "No next encryption key" );
		}
		return next;
	}

	public byte[] decrypt(int slot, byte[] stored) {
		// The header selects a candidate. Decryption authenticates the entire value.
		return next != null && Ciphertext.hasVersion( stored, next.version() )
				? next.decrypt( slot, stored )
				: current.decrypt( slot, stored );
	}
}
