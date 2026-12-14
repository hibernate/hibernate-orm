package org.hibernate.sql.ast.internal.encryption;

import jakarta.annotation.Nullable;

import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// One immutable snapshot per factory or tenant session.
public final class DerivedKeys {
	private final int currentVersion;
	private final int nextVersion;
	private final EncryptionKey primary;
	private final EncryptionKey secondary;

	public DerivedKeys(KeyManagementService kms, @Nullable String tenant) {
		final var versions = new KeyVersions( kms );
		currentVersion = versions.current();
		nextVersion = versions.next() == null ? 0 : versions.next();
		primary = EncryptionKey.of( kms.getKey( tenant, currentVersion ), tenant );
		secondary = nextVersion == 0 ? primary : EncryptionKey.of( kms.getKey( tenant, nextVersion ), tenant );
	}

	public int currentVersion() {
		return currentVersion;
	}

	public int nextVersion() {
		return nextVersion;
	}

	public Object material(Request request) {
		final var material = request.material();
		final boolean alternate = request.secondary() && nextVersion != 0;
		final int version = alternate ? nextVersion : currentVersion;
		return switch ( material ) {
			case HEADER -> new byte[] { FORMAT_VERSION, (byte) version };
			case KEY_VERSION -> version;
			default -> ( alternate ? secondary : primary ).material( material, request.context() );
		};
	}
}
