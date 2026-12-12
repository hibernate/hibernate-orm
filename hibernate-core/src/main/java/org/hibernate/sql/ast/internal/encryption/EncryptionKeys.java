package org.hibernate.sql.ast.internal.encryption;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;

import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.engine.spi.SessionFactoryImplementor;

/// Shared key material derived once per session factory. Requests for
/// tenant-specific keys are resolved by the session executing the statement.
public final class EncryptionKeys {
	public record Request(String entityName, String context, KeyMaterial material) {}

	public static final EncryptionKeys NONE = new EncryptionKeys( Map.of() );

	private final Map<Request, Object> shared;

	private EncryptionKeys(Map<Request, Object> shared) {
		this.shared = shared;
	}

	public static EncryptionKeys create(SessionFactoryImplementor factory, Set<Request> requests) {
		if ( requests.isEmpty() ) {
			return NONE;
		}
		final var provider = factory.getServiceRegistry().requireService( EncryptionKeyProvider.class );
		final var options = factory.getSessionFactoryOptions();
		if ( options.isMultiTenancyEnabled() || options.getTenantSchemaMapper() != null ) {
			// Database and schema selection apply to every entity.
			return NONE;
		}
		final var shared = new HashMap<Request, Object>();
		EncryptionKey key = null;
		for ( var request : requests ) {
			final var entity = factory.getMappingMetamodel().getEntityDescriptor( request.entityName() );
			if ( entity.getTenantIdMapping() == null ) {
				if ( key == null ) {
					key = EncryptionKey.of( provider );
				}
				shared.put( request, key.material( request.material(), request.context() ) );
			}
		}
		return new EncryptionKeys( shared );
	}

	@Nullable Object get(Request request) {
		return shared.get( request );
	}
}
