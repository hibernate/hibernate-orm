package org.hibernate.engine.internal;

import org.hibernate.Hibernate;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import jakarta.annotation.Nullable;

/**
 * Operations to instantiate and (de)serialize {@link StatefulPersistenceContext}
 * without exposing the class outside this package.
 *
 * @author Gavin King
 */
public class PersistenceContexts {
	public static PersistenceContext createPersistenceContext(SharedSessionContractImplementor session) {
		return new StatefulPersistenceContext( session );
	}

	public static void registerIdentifierForeignKey(
			PersistenceContext context,
			String name,
			Object target,
			Object value
	) {
		if ( context instanceof StatefulPersistenceContext stateful && Hibernate.isInitialized( target ) ) {
			stateful.registerIdentifierForeignKey( name, Hibernate.unproxy( target ), value );
		}
	}

	public static @Nullable Object getIdentifierForeignKey(PersistenceContext context, String name, Object target) {
		return context instanceof StatefulPersistenceContext stateful
				? stateful.getIdentifierForeignKey( name, target )
				: null;
	}

	public static PersistenceContext deserialize(ObjectInputStream ois, SessionImplementor session)
			throws IOException, ClassNotFoundException {
		return StatefulPersistenceContext.deserialize( ois, session );
	}

	public static void serialize(PersistenceContext persistenceContext, ObjectOutputStream oos)
			throws IOException {
		( (StatefulPersistenceContext) persistenceContext ).serialize( oos );
	}
}
