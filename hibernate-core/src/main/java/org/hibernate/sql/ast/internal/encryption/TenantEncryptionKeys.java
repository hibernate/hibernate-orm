package org.hibernate.sql.ast.internal.encryption;

import java.util.HashMap;
import java.util.Map;

import org.hibernate.HibernateException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;

/// Derived keys for the lifetime of a stateful or stateless session.
/// Only the request may be retained by a cached query plan.
public final class TenantEncryptionKeys {
	private final Map<Request, Object> values = new HashMap<>();
	private EncryptionKey tenantKey;

	Object resolve(Request request, SharedSessionContractImplementor session) {
		final var cached = values.get( request );
		if ( cached != null ) {
			return cached;
		}
		final var value = tenantKey( session ).material( request.material(), request.context() );
		values.put( request, value );
		return value;
	}

	private EncryptionKey tenantKey(SharedSessionContractImplementor session) {
		if ( tenantKey == null ) {
			if ( session.isRootTenant() ) {
				throw new HibernateException( "A root tenant cannot access tenant-specific @Encrypted attributes" );
			}
			final var tenantId = session.getTenantIdentifierValue();
			final var tenant = session.getTenantIdentifier();
			if ( tenantId == null || tenant == null ) {
				throw new HibernateException( "Tenant-specific encryption requires a tenant identifier" );
			}
			final var provider = session.getFactory().getServiceRegistry().requireService( EncryptionKeyProvider.class );
			tenantKey = EncryptionKey.of( provider.forTenant( tenantId ) ).forTenant( tenant );
		}
		return tenantKey;
	}
}
