package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;

import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;

/// Derived keys for the lifetime of a stateful or stateless session.
/// Only the request may be retained by a cached query plan.
public final class TenantEncryptionKeys {
	private final Map<Request, Object> values = new HashMap<>();
	private DerivedKeys tenantKey;
	private Boolean useNext;

	// Called for shared and tenant-specific writes. The keys live for the
	// session, but the decision to use a key lives for just one transaction.
	boolean useNextKey(Connection connection, SharedSessionContractImplementor session) throws SQLException {
		if ( useNext == null ) {
			if ( !session.isTransactionInProgress() || connection.getAutoCommit() ) {
				throw new HibernateException( "Encrypted writes during a key rotation require a transaction" );
			}
			final var factory = session.getFactory();
			final var keys = factory.getEncryptionKeys();
			final var tenant = session.getTenantIdentifier();
			final var context = factory.getSqlStringGenerationContext();
			final var versions = new KeyVersions( factory.getServiceRegistry().requireService( EncryptionKeyProvider.class ) );
			final boolean initialize = !keys.isRotationInitialized( tenant );
			if ( initialize ) {
				KeyRotationPhase.initialize( connection, context, versions );
			}
			final var phase = KeyRotationPhase.resolve( connection, context, versions, LockMode.PESSIMISTIC_READ );
			session.getTransactionCoordinator().getLocalSynchronizations()
					.registerSynchronization( new Synchronization() {
						@Override
						public void beforeCompletion() {
						}

						@Override
						public void afterCompletion(int status) {
							useNext = null;
							if ( initialize && status == Status.STATUS_COMMITTED ) {
								keys.rotationInitialized( tenant );
							}
						}
					} );
			useNext = phase != KeyRotationPhase.PREPARED;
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
			final var provider = session.getFactory().getServiceRegistry().requireService( EncryptionKeyProvider.class );
			tenantKey = new DerivedKeys( provider, tenant );
		}
		return tenantKey;
	}
}
