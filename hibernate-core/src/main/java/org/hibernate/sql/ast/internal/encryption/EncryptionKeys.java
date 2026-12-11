package org.hibernate.sql.ast.internal.encryption;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.sql.ast.internal.encryption.EncryptionKey.hmacSha256;
import static org.hibernate.sql.ast.internal.encryption.EncryptionKey.pad;

/// The encryption keys, supplied by the [EncryptionKeyProvider] once at boot:
/// the current key, the earlier keys, and the key from which the keys of blind
/// indexes are derived, which is obtained only if there is a blind index.
public final class EncryptionKeys {
	private static final String INDEX_KEY_INFO = "org.hibernate.encryption.index:";

	private final EncryptionKeyProvider provider;
	private final List<EncryptionKey> keys;
	private @Nullable byte[] indexKey;

	private EncryptionKeys(@Nonnull EncryptionKeyProvider provider, @Nonnull List<EncryptionKey> keys) {
		this.provider = provider;
		this.keys = keys;
	}

	/// The keys supplied by the given provider
	public static @Nonnull EncryptionKeys of(@Nonnull EncryptionKeyProvider provider) {
		final int version = provider.getKeyVersion();
		final List<EncryptionKey> keys = new ArrayList<>();
		keys.add( new EncryptionKey( checkVersion( version, provider ), checkKey( provider.getKey(), provider ) ) );
		final List<EncryptionKey> earlierKeys = new ArrayList<>();
		provider.getEarlierKeys().forEach( (earlierVersion, key) -> {
			if ( checkVersion( earlierVersion, provider ) == version ) {
				throw new MappingException( provider.getClass().getName()
						+ " supplied an earlier key with the version of the current key" );
			}
			earlierKeys.add( new EncryptionKey( earlierVersion, checkKey( key, provider ) ) );
		} );
		// The most recent earlier key is tried first
		earlierKeys.sort( Comparator.comparingInt( EncryptionKey::version ).reversed() );
		keys.addAll( earlierKeys );
		return new EncryptionKeys( provider, List.copyOf( keys ) );
	}

	private static int checkVersion(@Nullable Integer version, @Nonnull EncryptionKeyProvider provider) {
		if ( version == null || version < 1 || version > 255 ) {
			throw new MappingException( "@Encrypted requires key versions between 1 and 255, but "
					+ provider.getClass().getName() + " supplied version " + version );
		}
		return version;
	}

	private static @Nonnull byte[] checkKey(@Nullable byte[] key, @Nonnull EncryptionKeyProvider provider) {
		if ( key == null || key.length != 32 ) {
			throw new MappingException( "@Encrypted requires a 32-byte key, but " + provider.getClass().getName()
					+ " supplied " + ( key == null ? "no key" : "a " + key.length + "-byte key" ) );
		}
		return key.clone();
	}

	/// The current key, used to encrypt values
	@Nonnull EncryptionKey current() {
		return keys.get( 0 );
	}

	/// Every key, used to decrypt values, the current key first
	@Nonnull List<EncryptionKey> all() {
		return keys;
	}

	/// The given key material of the blind index of the given column. The
	/// names are lowercased, so that the key does not change when the mapping
	/// changes only the case of a name.
	@Nonnull byte[] indexBytes(@Nonnull KeyMaterial material, @Nonnull String table, @Nonnull String column) {
		final String info = INDEX_KEY_INFO + table.toLowerCase( Locale.ROOT ) + ':' + column.toLowerCase( Locale.ROOT );
		final byte[] key = hmacSha256( indexKey(), info.getBytes( UTF_8 ) );
		return switch ( material ) {
			case INDEX_KEY -> key;
			case INDEX_INNER_KEY -> pad( key, (byte) 0x36 );
			case INDEX_OUTER_KEY -> pad( key, (byte) 0x5c );
			default -> throw new IllegalArgumentException( material + " is not index key material" );
		};
	}

	private @Nonnull byte[] indexKey() {
		if ( indexKey == null ) {
			indexKey = checkKey( provider.getIndexKey(), provider );
		}
		return indexKey;
	}

	@Override
	public @Nonnull String toString() {
		return "EncryptionKeys[****]";
	}
}
