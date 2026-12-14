package org.hibernate.boot.internal;

import java.util.ArrayList;

import org.hibernate.SessionFactoryObserver;
import org.hibernate.bytecode.internal.SessionFactoryObserverForBytecodeEnhancer;
import org.hibernate.bytecode.spi.BytecodeProvider;

/**
 * Creates ORM's built-in SessionFactory lifecycle observers.
 *
 * @author Steve Ebersole
 */
public final class SessionFactoryObserverFactory {
	private SessionFactoryObserverFactory() {
	}

	public static SessionFactoryObserver[] createObservers(MetadataImpl metadata) {
		final var bytecodeProvider = metadata.getMappingResolutionOptions()
				.getServiceRegistry()
				.getService( BytecodeProvider.class );
		final var observers = new ArrayList<SessionFactoryObserver>();
		observers.add( new SessionFactoryObserverForBytecodeEnhancer( bytecodeProvider ) );
		observers.add( new SessionFactoryObserverForNamedQueryValidation( metadata ) );
		if ( metadata.getBootstrapContext().isEncryptionUsed() ) {
			observers.add( new SessionFactoryObserverForEncryption() );
		}
		observers.add( new SessionFactoryObserverForSchemaExport( metadata ) );
		observers.add( new SessionFactoryObserverForRegistration() );
		return observers.toArray( new SessionFactoryObserver[0] );
	}
}
