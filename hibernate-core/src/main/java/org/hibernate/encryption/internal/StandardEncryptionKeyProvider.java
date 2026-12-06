package org.hibernate.encryption.internal;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_INDEX_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;

/// Supplies the Base64-encoded keys given by
/// [hibernate.encryption.key][org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY]
/// and [hibernate.encryption.index_key][org.hibernate.cfg.EncryptionSettings#ENCRYPTION_INDEX_KEY].
public final class StandardEncryptionKeyProvider implements EncryptionKeyProvider {
	private final @Nullable Object keys;
	private final @Nullable Object indexKey;

	public StandardEncryptionKeyProvider(@Nullable Object keys, @Nullable Object indexKey) {
		this.keys = keys;
		this.indexKey = indexKey;
	}

	@Override
	public @Nonnull byte[] getKey() {
		return parseEntry( entries()[0] ).key();
	}

	@Override
	public int getKeyVersion() {
		return parseEntry( entries()[0] ).version();
	}

	@Override
	public @Nonnull Map<Integer, byte[]> getEarlierKeys() {
		final String[] entries = entries();
		final Map<Integer, byte[]> earlierKeys = new HashMap<>();
		final int currentVersion = parseEntry( entries[0] ).version();
		for ( int i = 1; i < entries.length; i++ ) {
			final var entry = parseEntry( entries[i] );
			if ( entry.version() == currentVersion || earlierKeys.put( entry.version(), entry.key() ) != null ) {
				throw new MappingException( "'" + ENCRYPTION_KEY + "' contains more than one key with version "
						+ entry.version() );
			}
		}
		return earlierKeys;
	}

	@Override
	public @Nonnull byte[] getIndexKey() {
		if ( indexKey == null ) {
			return EncryptionKeyProvider.super.getIndexKey();
		}
		final byte[] key = indexKey instanceof String text ? decode( text.trim() ) : null;
		if ( key == null ) {
			throw new MappingException( "'" + ENCRYPTION_INDEX_KEY
					+ "' must contain a Base64-encoded random 32-byte key" );
		}
		return key;
	}

	/// The entries of the list of keys, the current key first
	private @Nonnull String[] entries() {
		if ( keys instanceof String text && !text.isBlank() ) {
			return text.split( "," );
		}
		throw invalidKeys();
	}

	/// An entry of the list of keys: either `version:key`, or just the key,
	/// whose version is 1
	private static @Nonnull Entry parseEntry(@Nonnull String entry) {
		final String trimmed = entry.trim();
		final int colon = trimmed.indexOf( ':' );
		final int version;
		if ( colon < 0 ) {
			version = 1;
		}
		else {
			try {
				version = Integer.parseInt( trimmed.substring( 0, colon ).trim() );
			}
			catch (NumberFormatException e) {
				throw invalidKeys();
			}
			if ( version < 1 || version > 255 ) {
				throw new MappingException( "The version of a key in '" + ENCRYPTION_KEY
						+ "' must be between 1 and 255" );
			}
		}
		final byte[] key = decode( trimmed.substring( colon + 1 ).trim() );
		if ( key == null ) {
			throw invalidKeys();
		}
		return new Entry( version, key );
	}

	/// The decoded key, or `null` if the text is not a Base64-encoded 32-byte key
	private static @Nullable byte[] decode(@Nonnull String text) {
		if ( text.length() == 44 ) {
			try {
				final byte[] bytes = Base64.getDecoder().decode( text );
				if ( bytes.length == 32 ) {
					return bytes;
				}
			}
			catch (IllegalArgumentException ignored) {
				// Do not include the key or the decoder exception in diagnostics.
			}
		}
		return null;
	}

	private static @Nonnull MappingException invalidKeys() {
		return new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY
				+ "' to contain a Base64-encoded random 32-byte key, or a comma-separated list"
				+ " of versioned keys of the form 'version:key', the current key first" );
	}

	private record Entry(int version, @Nonnull byte[] key) {
	}

	@Override
	public @Nonnull String toString() {
		return "StandardEncryptionKeyProvider[****]";
	}
}
