package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;

import org.hibernate.HibernateException;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;

/// Derived keys for the lifetime of a stateful or stateless session.
/// Only the request may be retained by a cached query plan.
final class SessionEncryptionKeys implements Extension {
	static SessionEncryptionKeys get(SharedSessionContractImplementor session) {
		return session.getOrCreateExtension( SessionEncryptionKeys.class, SessionEncryptionKeys::new );
	}

	private final Map<Request, Object> values = new HashMap<>();
	private DerivedKeys tenantKey;
	private Boolean useNext;

	// All encrypted writes in a transaction must use the same key.
	boolean useNextKey(Connection connection, SharedSessionContractImplementor session) throws SQLException {
		if ( useNext == null ) {
			if ( !session.isTransactionInProgress() || connection.getAutoCommit() ) {
				throw new HibernateException( "Encrypted writes during a key rotation require a transaction" );
			}
			final var factory = session.getFactory();
			final var keys = factory.getExtension( EncryptionKeys.class );
			assert keys != null;
			final var rotation = keys.rotation( session.getTenantIdentifier() );
			final boolean next = rotation.useNextKey( connection, factory );
			session.getTransactionCoordinator().getLocalSynchronizations()
					.registerSynchronization( new Synchronization() {
						@Override
						public void beforeCompletion() {
						}

						@Override
						public void afterCompletion(int status) {
							useNext = null;
							if ( status == Status.STATUS_COMMITTED ) {
								rotation.afterCommit( next );
							}
						}
					} );
			useNext = next;
		}
		return useNext;
	}

	Object resolve(Request request, SharedSessionContractImplementor session) {
		final var cached = values.get( request );
		if ( cached != null ) {
			return cached;
		}
		final var value = tenantKey( session ).material( request );
		values.put( request, value );
		return value;
	}

	private DerivedKeys tenantKey(SharedSessionContractImplementor session) {
		if ( tenantKey == null ) {
			if ( session.isRootTenant() ) {
				throw new HibernateException( "A root tenant cannot access tenant-specific @Encrypted attributes" );
			}
			final var tenant = session.getTenantIdentifier();
			if ( tenant == null ) {
				throw new HibernateException( "Tenant-specific encryption requires a tenant identifier" );
			}
			final var kms = session.getFactory().getServiceRegistry().requireService( KeyManagementService.class );
			tenantKey = new DerivedKeys( kms, tenant );
		}
		return tenantKey;
	}
}
