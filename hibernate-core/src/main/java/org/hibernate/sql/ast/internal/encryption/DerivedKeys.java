package org.hibernate.sql.ast.internal.encryption;

import java.util.HashMap;
import java.util.Map;

import jakarta.annotation.Nullable;

import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// Derive each requested value once per factory, tenant session, or tenant migration.
public final class DerivedKeys {
	private final KeyVersions versions;
	private final EncryptionKey primary;
	private final EncryptionKey secondary;
	private final Map<Request, Object> values = new HashMap<>();

	public DerivedKeys(KeySource source, KeyVersions versions, @Nullable String tenant) {
		this.versions = versions;
		primary = source.request( new KeyRequest.Database( tenant, versions.current() ) );
		secondary = versions.next() == null ? primary
				: source.request( new KeyRequest.Database( tenant, versions.next() ) );
	}

	public int currentVersion() {
		return versions.current();
	}

	public int nextVersion() {
		return versions.next() == null ? 0 : versions.next();
	}

	/// Keep the shared values without retaining the master keys.
	Map<Request, Object> snapshot() {
		return Map.copyOf( values );
	}

	public Object material(Request request) {
		return values.computeIfAbsent( request, this::derive );
	}

	private Object derive(Request request) {
		final var material = request.material();
		final boolean alternate = request.secondary() && versions.next() != null;
		final int version = alternate ? versions.next() : versions.current();
		return switch ( material ) {
			case HEADER -> new byte[] { FORMAT_VERSION, (byte) version };
			case KEY_VERSION -> version;
			default -> ( alternate ? secondary : primary ).material( material, request.context() );
		};
	}
}
