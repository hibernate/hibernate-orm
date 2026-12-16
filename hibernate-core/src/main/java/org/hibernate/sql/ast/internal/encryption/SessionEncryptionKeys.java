package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;

import org.hibernate.HibernateException;
import org.hibernate.SessionEventListener;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.EncryptionOperations;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

/// Derived keys for the lifetime of a stateful or stateless session.
/// Only the request may be retained by a cached query plan.
final class SessionEncryptionKeys implements Extension, SessionEventListener {
	static SessionEncryptionKeys get(SharedSessionContractImplementor session) {
		return session.getOrCreateExtension( SessionEncryptionKeys.class, SessionEncryptionKeys::new );
	}

	private transient DerivedKeys tenantKey;
	private transient EncryptionOperations[] operations;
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

	private static String tenant(SharedSessionContractImplementor session) {
		if ( session.isRootTenant() ) {
			throw new HibernateException( "A root tenant cannot access tenant-specific @Encrypted attributes" );
		}
		final var tenant = session.getTenantIdentifier();
		if ( tenant == null ) {
			throw new HibernateException( "Tenant-specific encryption requires a tenant identifier" );
		}
		return tenant;
	}

	EncryptionOperations[] operations(
			SharedSessionContractImplementor session,
			KeyVersions versions,
			CiphertextFormat format,
			List<String> contexts
	) {
		if ( operations == null ) {
			final var source = session.getFactory().getServiceRegistry().requireService( KeySource.class );
			operations = source.open( versions, tenant( session ), format, contexts );
			session.getEventListenerManager().addListener( this );
		}
		return operations;
	}

	DerivedKeys tenantKey(SharedSessionContractImplementor session, KeyVersions versions) {
		if ( tenantKey == null ) {
			final var tenant = tenant( session );
			final var source = session.getFactory().getServiceRegistry().requireService( KeySource.class );
			tenantKey = new DerivedKeys( source, versions, tenant );
			session.getEventListenerManager().addListener( this );
		}
		return tenantKey;
	}

	@Override
	public void end() {
		tenantKey = null;
		operations = null;
	}
}
