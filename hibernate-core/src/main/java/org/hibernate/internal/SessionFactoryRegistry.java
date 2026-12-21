package org.hibernate.internal;

import java.util.Hashtable;
import java.util.concurrent.ConcurrentHashMap;
import javax.naming.Context;
import javax.naming.Name;
import javax.naming.Reference;
import javax.naming.event.NamespaceChangeListener;
import javax.naming.event.NamingEvent;
import javax.naming.event.NamingExceptionEvent;
import javax.naming.spi.ObjectFactory;

import org.hibernate.SessionFactory;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.spi.SessionFactoryOptions;
import org.hibernate.engine.jndi.JndiException;
import org.hibernate.engine.jndi.JndiNameException;
import org.hibernate.engine.jndi.spi.JndiService;
import org.hibernate.engine.spi.SessionFactoryImplementor;

import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import static org.hibernate.internal.SessionFactoryJndiLogging.SESSION_FACTORY_JNDI_LOGGER;
import static org.hibernate.internal.SessionFactoryRegistryLogging.SESSION_FACTORY_REGISTRY_LOGGER;

/**
 * A registry of all {@link SessionFactory} instances for the same classloader as this class.
 * <p>
 * This registry is used for serialization/deserialization as well as JNDI binding.
 *
 * @author Steve Ebersole
 */
public class SessionFactoryRegistry {

	/**
	 * Singleton access
	 */
	public static final SessionFactoryRegistry INSTANCE = new SessionFactoryRegistry();

	/**
	 * A map for mapping the UUID of a SessionFactory to the corresponding SessionFactory instance
	 */
	private final ConcurrentHashMap<String, SessionFactoryImplementor> sessionFactoryMap = new ConcurrentHashMap<>();

	/**
	 * A cross-reference for mapping a SessionFactory name to its UUID.  Not all SessionFactories get named,
	 */
	private final ConcurrentHashMap<String, String> nameUuidXref = new ConcurrentHashMap<>();

	private SessionFactoryRegistry() {
		SESSION_FACTORY_REGISTRY_LOGGER.initializingSessionFactoryRegistry( hashCode() );
	}

	/**
	 * Create a new instance of the package-private class {@link SessionFactoryImpl}.
	 */
	public static SessionFactoryImplementor instantiateSessionFactory(
			MetadataImplementor bootMetamodel,
			SessionFactoryOptions options,
			BootstrapContext bootstrapContext) {
		return new SessionFactoryImpl( bootMetamodel, options, bootstrapContext );
	}

	/**
	 * Adds a SessionFactory to the registry
	 *
	 * @param uuid The uuid under which to register the SessionFactory
	 * @param name The optional name under which to register the SessionFactory
	 * @param jndiName An optional name to use for binding the SessionFactory into JNDI
	 * @param instance The SessionFactory instance
	 * @param jndiService The JNDI service, so we can register a listener if name is a JNDI name
	 */
	public void addSessionFactory(
			String uuid,
			String name,
			String jndiName,
			SessionFactoryImplementor instance,
			JndiService jndiService) {
		if ( uuid == null ) {
			throw new IllegalArgumentException( "SessionFactory UUID cannot be null" );
		}

		SESSION_FACTORY_REGISTRY_LOGGER.registeringSessionFactory( uuid, name == null ? "<unnamed>" : name );
		sessionFactoryMap.put( uuid, instance );
		if ( name != null ) {
			nameUuidXref.put( name, uuid );
		}

		if ( jndiName == null ) {
			SESSION_FACTORY_JNDI_LOGGER.skippingSessionFactoryBindingWithoutJndiName();
			return;
		}

		bindToJndi( jndiName, instance, jndiService );
	}

	private void bindToJndi(String jndiName, SessionFactoryImplementor instance, JndiService jndiService) {
		try {
			SESSION_FACTORY_JNDI_LOGGER.bindingSessionFactoryToJndi( jndiName );
			jndiService.bind( jndiName, instance );
			SESSION_FACTORY_JNDI_LOGGER.sessionFactoryBoundToJndi( jndiName );
			try {
				jndiService.addListener( jndiName, listener );
			}
			catch (Exception e) {
				SESSION_FACTORY_JNDI_LOGGER.unableToBindJndiListener();
			}
		}
		catch (JndiNameException e) {
			SESSION_FACTORY_JNDI_LOGGER.invalidJndiName( jndiName, e );
		}
		catch (JndiException e) {
			SESSION_FACTORY_JNDI_LOGGER.unableToBindSessionFactoryToJndi( e );
		}
	}

	/**
	 * Remove a previously added SessionFactory
	 *
	 * @param uuid The uuid
	 * @param name The optional name
	 * @param jndiName An optional name to use for binding the SessionFactory nto JNDI
	 * @param jndiService The JNDI service
	 */
	public void removeSessionFactory(
			String uuid,
			String name,
			String jndiName,
			JndiService jndiService) {
		if ( name != null ) {
			nameUuidXref.remove( name );
		}

		if ( jndiName != null ) {
			try {
				SESSION_FACTORY_JNDI_LOGGER.unbindingSessionFactoryFromJndi( jndiName );
				jndiService.unbind( jndiName );
				SESSION_FACTORY_JNDI_LOGGER.sessionFactoryUnboundFromJndi( jndiName );
			}
			catch (JndiNameException e) {
				SESSION_FACTORY_JNDI_LOGGER.invalidJndiName( jndiName, e );
			}
			catch (JndiException e) {
				SESSION_FACTORY_JNDI_LOGGER.unableToUnbindSessionFactoryFromJndi( e );
			}
		}

		sessionFactoryMap.remove( uuid );
	}

	/**
	 * Get a registered SessionFactory by name
	 *
	 * @param name The name
	 *
	 * @return The SessionFactory
	 */
	public SessionFactoryImplementor getNamedSessionFactory(String name) {
		SESSION_FACTORY_REGISTRY_LOGGER.lookingUpSessionFactoryByName( name );
		final String uuid = nameUuidXref.get( name );
		// protect against NPE -- see HHH-8428
		return uuid == null ? null : getSessionFactory( uuid );
	}

	public SessionFactoryImplementor getSessionFactory(String uuid) {
		SESSION_FACTORY_REGISTRY_LOGGER.lookingUpSessionFactoryByUuid( uuid );
		final var sessionFactory = sessionFactoryMap.get( uuid );
		if ( sessionFactory == null && SESSION_FACTORY_REGISTRY_LOGGER.isDebugEnabled() ) {
			SESSION_FACTORY_REGISTRY_LOGGER.debugf( "Not found [%s]", uuid );
			SESSION_FACTORY_REGISTRY_LOGGER.debug( sessionFactoryMap.toString() );
		}
		return sessionFactory;
	}

	public SessionFactoryImplementor findSessionFactory(String uuid, String name) {
		final var sessionFactory = getSessionFactory( uuid );
		return sessionFactory == null && isNotEmpty( name )
				? getNamedSessionFactory( name )
				: sessionFactory;

	}

	/**
	 * Does this registry currently contain registrations?
	 */
	public boolean hasRegistrations() {
		return !sessionFactoryMap.isEmpty();
	}

	public void clearRegistrations() {
		nameUuidXref.clear();
		for ( var factory : sessionFactoryMap.values() ) {
			try {
				factory.close();
			}
			catch (Exception ignore) {
			}
		}
		sessionFactoryMap.clear();
	}

	/**
	 * Implementation of {@literal JNDI} {@link NamespaceChangeListener} contract to listener for context events
	 * and react accordingly if necessary
	 */
	private final NamespaceChangeListener listener = new NamespaceChangeListener() {
		@Override
		public void objectAdded(NamingEvent evt) {
			if ( SESSION_FACTORY_JNDI_LOGGER.isDebugEnabled() ) {
				SESSION_FACTORY_JNDI_LOGGER.sessionFactoryBindingObserved( evt.getNewBinding().getName() );
			}
		}

		@Override
		public void objectRemoved(NamingEvent evt) {
			final String jndiName = evt.getOldBinding().getName();
			SESSION_FACTORY_JNDI_LOGGER.sessionFactoryUnbindingObserved( jndiName );

			final String uuid = nameUuidXref.remove( jndiName );
			//noinspection StatementWithEmptyBody
			if ( uuid == null ) {
				// serious problem... but not sure what to do yet
			}
			else {
				sessionFactoryMap.remove( uuid );
			}
		}

		@Override
		public void objectRenamed(NamingEvent namingEvent) {
			final String oldJndiName = namingEvent.getOldBinding().getName();
			final String newJndiName = namingEvent.getNewBinding().getName();
			SESSION_FACTORY_JNDI_LOGGER.sessionFactoryRenameObserved( oldJndiName, newJndiName );
			final String uuid = nameUuidXref.remove( oldJndiName );
			nameUuidXref.put( newJndiName, uuid );
		}

		@Override
		public void namingExceptionThrown(NamingExceptionEvent namingExceptionEvent) {
			SESSION_FACTORY_JNDI_LOGGER.namingExceptionAccessingSessionFactory( namingExceptionEvent.getException() );
		}
	};

	public static class ObjectFactoryImpl implements ObjectFactory {
		@Override
		public Object getObjectInstance(Object reference, Name name, Context nameCtx, Hashtable<?, ?> environment) {
			SESSION_FACTORY_REGISTRY_LOGGER.lookingUpSessionFactoryByName( String.valueOf( name ) );
			final var refAddr = ((Reference) reference).get( 0 );
			final String uuid = (String) refAddr.getContent();
			SESSION_FACTORY_JNDI_LOGGER.sessionFactoryReferenceResolvedToUuid( uuid );
			return INSTANCE.getSessionFactory( uuid );
		}
	}
}
