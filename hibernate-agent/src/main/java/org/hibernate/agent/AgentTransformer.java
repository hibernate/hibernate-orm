package org.hibernate.agent;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.lang.instrument.ClassFileTransformer;
import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

import static org.hibernate.agent.HibernateAgent.LOGGER;

/// Hands each class which might need enhancement to the Hibernate visible to
/// its defining class loader.
///
/// Nothing of Hibernate is referenced here. For each class loader, the entry
/// class named by [#ENTRY_CLASS] is looked up through that loader and asked for
/// a function from class name and bytes to replacement bytes. That function is
/// referenced weakly; the Hibernate which created it keeps it for as long as
/// the class loader lives.
///
/// Hibernate is looked for through a class loader only once that loader
/// defines a class which shows a need for enhancement. The lookup loads many
/// classes of Hibernate, and a thread defining a class may only wait for a
/// lookup which cannot be loading that very class. A class which is managed,
/// or which accesses fields of a managed class, is never one of Hibernate's own.
///
/// @author Steve Ebersole
final class AgentTransformer implements ClassFileTransformer {
	/// The class of `hibernate-core` which supplies the enhancing function.
	/// Its name, and the signature of its `create` method, are fixed.
	static final String ENTRY_CLASS = "org.hibernate.bytecode.enhance.internal.agent.AgentEnhancement";
	static final String ENTRY_METHOD = "create";

	private static final String[] EXCLUDED_PREFIXES = {
			"java.",
			"javax.",
			"jdk.",
			"sun.",
			"com.sun.",
			"jakarta.",
			"net.bytebuddy.",
			"org.jboss.logging.",
			"org.hibernate.agent.",
			// the classes which perform the lookup, one of which names the annotations
			"org.hibernate.bytecode.enhance.internal.agent.",
			// the names Hibernate's own transformers skip
			"org.hibernate.annotations.",
			"org.hibernate.bytecode.enhance.spi.",
			"org.hibernate.engine.spi."
	};

	private static final Object NO_DELEGATE = new Object();

	private final AgentArguments arguments;
	private final ClassLoader platformLoader = ClassLoader.getPlatformClassLoader();
	private final Map<ClassLoader, LoaderState> states = new WeakHashMap<>();
	private final ThreadLocal<Boolean> active = new ThreadLocal<>();

	AgentTransformer(AgentArguments arguments) {
		this.arguments = arguments;
	}

	@Override
	public byte[] transform(
			ClassLoader loader,
			String className,
			Class<?> classBeingRedefined,
			ProtectionDomain protectionDomain,
			byte[] classfileBuffer) {
		if ( loader == null
				|| loader == platformLoader
				|| className == null
				|| classBeingRedefined != null
				|| active.get() != null ) {
			return null;
		}
		final var name = className.replace( '/', '.' );
		if ( isExcluded( name ) || !arguments.isInScope( name ) ) {
			return null;
		}

		// Loading classes, as looking for Hibernate and enhancing both do, comes back here.
		active.set( Boolean.TRUE );
		try {
			final var state = state( loader );
			var delegate = state.delegate();
			if ( delegate == null && !state.isResolved() && needsEnhancement( state, loader, classfileBuffer ) ) {
				delegate = state.resolve( loader, arguments );
			}
			return delegate == null ? null : delegate.apply( className, classfileBuffer );
		}
		catch (Throwable failure) {
			// the JVM would discard it silently
			LOGGER.log( Level.ERROR, "The Hibernate agent failed for class " + name, failure );
			return null;
		}
		finally {
			active.remove();
		}
	}

	/// Whether defining a class would have the agent look for Hibernate, if it
	/// has not yet done so for the class loader. No class which that lookup
	/// itself loads may answer yes: a thread defining such a class would wait
	/// for a lookup which is waiting for that class.
	///
	/// @param name a binary class name
	boolean triggersLookup(ClassLoader loader, String name, byte[] bytes) {
		return !isExcluded( name )
			&& arguments.isInScope( name )
			&& needsEnhancement( state( loader ), loader, bytes );
	}

	private static boolean isExcluded(String name) {
		for ( var prefix : EXCLUDED_PREFIXES ) {
			if ( name.startsWith( prefix ) ) {
				return true;
			}
		}
		return false;
	}

	private LoaderState state(ClassLoader loader) {
		synchronized ( states ) {
			return states.computeIfAbsent( loader, key -> new LoaderState() );
		}
	}

	/// Whether a class shows a need for enhancement: it mentions one of the
	/// annotations which mark a managed class, or, when client enhancement was
	/// asked for, it refers to a field of a class which does.
	private boolean needsEnhancement(LoaderState state, ClassLoader loader, byte[] bytes) {
		if ( ClassFileReader.mentionsManagedAnnotation( bytes ) ) {
			return true;
		}
		if ( arguments.client() ) {
			for ( var owner : ClassFileReader.fieldOwners( bytes ) ) {
				if ( !isExcluded( owner ) && arguments.isInScope( owner ) && state.looksManaged( loader, owner ) ) {
					return true;
				}
			}
		}
		return false;
	}

	/// What the agent knows about one class loader. It does not refer to the loader.
	private static final class LoaderState {
		// null until Hibernate has been looked for; then NO_DELEGATE or a WeakReference
		private volatile Object result;
		private final Map<String, Boolean> looksManaged = new ConcurrentHashMap<>();

		boolean isResolved() {
			return result != null;
		}

		@SuppressWarnings("unchecked")
		BiFunction<String, byte[], byte[]> delegate() {
			final var current = result;
			return current == null || current == NO_DELEGATE
					? null
					: ( (WeakReference<BiFunction<String, byte[], byte[]>>) current ).get();
		}

		/// Looks for Hibernate once. Threads which need the outcome while it
		/// is being decided wait.
		synchronized BiFunction<String, byte[], byte[]> resolve(ClassLoader loader, AgentArguments arguments) {
			if ( result == null ) {
				final var delegate = lookup( loader, arguments );
				result = delegate == null ? NO_DELEGATE : new WeakReference<>( delegate );
				return delegate;
			}
			return delegate();
		}

		/// Whether the class file of a class, read as a resource, mentions one of
		/// the annotations which mark a managed class. Decided once for each class.
		boolean looksManaged(ClassLoader loader, String className) {
			final var known = looksManaged.get( className );
			if ( known != null ) {
				return known;
			}
			boolean managed = false;
			try ( var stream = loader.getResourceAsStream( className.replace( '.', '/' ) + ".class" ) ) {
				managed = stream != null && ClassFileReader.mentionsManagedAnnotation( stream.readAllBytes() );
			}
			catch (IOException | RuntimeException e) {
				// nothing can be said about a class whose bytes cannot be read
			}
			looksManaged.put( className, managed );
			return managed;
		}

		@SuppressWarnings("unchecked")
		private static BiFunction<String, byte[], byte[]> lookup(ClassLoader loader, AgentArguments arguments) {
			final Class<?> entry;
			try {
				entry = Class.forName( ENTRY_CLASS, true, loader );
			}
			catch (ClassNotFoundException e) {
				LOGGER.log( Level.DEBUG, "No Hibernate with agent support is visible to class loader "
						+ loader + "; its classes are not enhanced" );
				return null;
			}
			catch (LinkageError e) {
				LOGGER.log( Level.ERROR, "The Hibernate visible to class loader "
						+ loader + " could not be loaded; its classes are not enhanced", e );
				return null;
			}
			try {
				return (BiFunction<String, byte[], byte[]>)
						entry.getMethod( ENTRY_METHOD, ClassLoader.class, Map.class )
								.invoke( null, loader, arguments.asMap() );
			}
			catch (InvocationTargetException e) {
				LOGGER.log( Level.ERROR, "Hibernate could not set up enhancement for class loader "
						+ loader + "; its classes are not enhanced", e.getCause() );
				return null;
			}
			catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				LOGGER.log( Level.ERROR, "Hibernate could not set up enhancement for class loader "
						+ loader + "; its classes are not enhanced", e );
				return null;
			}
		}
	}
}
