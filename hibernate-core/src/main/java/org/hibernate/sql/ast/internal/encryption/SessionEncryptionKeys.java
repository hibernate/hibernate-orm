package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.function.Supplier;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;

import org.hibernate.HibernateException;
import org.hibernate.SessionEventListener;
import org.hibernate.encryption.internal.VersionedEncryptionOperations;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

/// Derived keys for the lifetime of a stateful or stateless session.
/// Only the request may be retained by a cached query plan.
final class SessionEncryptionKeys implements Extension, SessionEventListener {
	static SessionEncryptionKeys get(SharedSessionContractImplementor session) {
		return session.getOrCreateExtension( SessionEncryptionKeys.class, SessionEncryptionKeys::new );
	}

	private transient VersionedEncryptionOperations operations;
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

	VersionedEncryptionOperations operations(
			SharedSessionContractImplementor session,
			Supplier<VersionedEncryptionOperations> creator
	) {
		if ( operations == null ) {
			operations = creator.get();
			session.getEventListenerManager().addListener( this );
		}
		return operations;
	}

	@Override
	public void end() {
		operations = null;
	}
}
