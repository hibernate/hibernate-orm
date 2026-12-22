package org.hibernate.bytecode.enhance.internal.agent;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

import org.hibernate.bytecode.enhance.internal.bytebuddy.ByteBuddyEnhancementSession;
import org.hibernate.bytecode.enhance.internal.bytebuddy.CorePrefixFilter;
import org.hibernate.bytecode.enhance.spi.DefaultEnhancementModel;
import org.hibernate.bytecode.enhance.spi.EnhancementEnvironment;
import org.hibernate.bytecode.enhance.spi.EnhancementOptions;
import org.hibernate.bytecode.enhance.spi.Enhancer;
import org.hibernate.bytecode.internal.BytecodeProviderInitiator;

import static org.hibernate.bytecode.enhance.internal.agent.EnhancementAgentLogging.ENHANCEMENT_AGENT_LOGGER;


/// Enhances the classes defined by one class loader on behalf of the Java agent,
/// and remembers what happened to each, for [AgentEnhancementReport].
///
/// Classes are chosen from their annotations, since the agent runs before any
/// persistence unit is known. A class used as an embedded attribute without
/// being annotated as embeddable is enhanced once the class which embeds it
/// has been seen.
///
/// The class loader is referenced weakly; this object is kept by a map keyed
/// weakly by that loader.
///
/// @author Steve Ebersole
final class AgentEnhancementDelegate implements BiFunction<String, byte[], byte[]> {
	static final String INCLUDE = "include";
	static final String EXCLUDE = "exclude";
	static final String CLIENT = "client";
	static final String ON_ERROR = "onError";
	private static final Set<String> KEYS = Set.of( INCLUDE, EXCLUDE, CLIENT, ON_ERROR );

	enum Kind {
		ENHANCED,
		DECLINED,
		FAILED
	}

	/// @param client whether the failure happened in client enhancement
	record Outcome(Kind kind, boolean client, Throwable failure) {
		static final Outcome ENHANCED = new Outcome( Kind.ENHANCED, false, null );
		static final Outcome DECLINED = new Outcome( Kind.DECLINED, false, null );
	}

	private final String[] include;
	private final String[] exclude;
	private final boolean client;
	private final boolean failOnError;

	private final EnhancementEnvironment environment;
	private final ByteBuddyEnhancementSession session;
	private final Enhancer managedEnhancer;
	private final Enhancer clientEnhancer;

	private final Map<String, Outcome> outcomes = new ConcurrentHashMap<>();
	// whether a class, or one of its superclasses, is annotated as managed
	private final Map<String, Boolean> annotatedOwners = new ConcurrentHashMap<>();

	AgentEnhancementDelegate(ClassLoader loader, Map<String, String> arguments) {
		for ( var key : arguments.keySet() ) {
			if ( !KEYS.contains( key ) ) {
				ENHANCEMENT_AGENT_LOGGER.ignoringUnknownAgentArgument( key );
			}
		}
		include = prefixes( arguments.get( INCLUDE ) );
		exclude = prefixes( arguments.get( EXCLUDE ) );
		client = "true".equals( arguments.get( CLIENT ) );
		failOnError = !"log".equals( arguments.get( ON_ERROR ) );

		final var loaderReference = new WeakReference<>( loader );
		environment = className -> {
			final var resourceLoader = loaderReference.get();
			if ( resourceLoader == null ) {
				return null;
			}
			try ( var stream = resourceLoader.getResourceAsStream( className.replace( '.', '/' ) + ".class" ) ) {
				return stream == null ? null : stream.readAllBytes();
			}
		};
		if ( !( BytecodeProviderInitiator.buildDefaultBytecodeProvider()
				.createEnhancementSession( new DefaultEnhancementModel(), environment )
				instanceof ByteBuddyEnhancementSession byteBuddySession ) ) {
			throw new IllegalStateException( "The Hibernate agent requires the Byte Buddy bytecode provider" );
		}
		session = byteBuddySession;
		// the options every other path uses by default
		managedEnhancer = session.createEnhancer( EnhancementOptions.of( true, true, false ) );
		clientEnhancer = session.createEnhancer( EnhancementOptions.of( false, false, false ) );

		// Load now what the path taken by every class needs. Later it runs while
		// the calling thread is in the middle of defining some other class.
		ManagedClassProbe.mentionsManagedAnnotation( new byte[0] );
		CorePrefixFilter.DEFAULT_INSTANCE.isCoreClassName( "" );
	}

	private static String[] prefixes(String value) {
		if ( value == null || value.isBlank() ) {
			return new String[0];
		}
		final var items = value.split( "," );
		final var prefixes = new String[items.length];
		for ( int i = 0; i < items.length; i++ ) {
			prefixes[i] = items[i].trim() + '.';
		}
		return prefixes;
	}

	private static boolean matches(String[] prefixes, String className) {
		for ( var prefix : prefixes ) {
			if ( className.startsWith( prefix ) ) {
				return true;
			}
		}
		return false;
	}

	/// Whether a class is within the packages the agent was told to consider.
	private boolean isInScope(String className) {
		return ( include.length == 0 || matches( include, className ) ) && !matches( exclude, className );
	}

	boolean failOnError() {
		return failOnError;
	}

	/// What happened to a class, or null if it was never enhanced, declined or failed.
	Outcome outcomeFor(String className) {
		return outcomes.get( className );
	}

	Map<String, Outcome> outcomes() {
		return outcomes;
	}

	@Override
	public byte[] apply(String internalName, byte[] original) {
		final var name = internalName.replace( '/', '.' );
		if ( CorePrefixFilter.DEFAULT_INSTANCE.isCoreClassName( name ) || !isInScope( name ) ) {
			return null;
		}
		byte[] result = null;
		boolean declined = false;
		boolean inClientEnhancement = false;
		try {
			// a cheap test first: nearly every class stops here
			final boolean annotated = ManagedClassProbe.mentionsManagedAnnotation( original )
					&& ManagedClassProbe.isAnnotatedManaged( original );
			if ( annotated || session.isDiscoveredEmbeddable( name ) ) {
				if ( annotated ) {
					session.discoverTypes( name, original );
				}
				result = managedEnhancer.enhance( name, original );
				outcomes.put( name, result == null ? Outcome.DECLINED : Outcome.ENHANCED );
				// A class enhanced at build time is left as it is too, but has the
				// accessors which a declined class lacks.
				declined = result == null && !ManagedClassProbe.mentionsEnhancementInfo( original );
			}
			// A declined class accesses its own fields, which have no accessors:
			// client enhancement of the class itself could only fail.
			if ( client && !declined ) {
				final var current = result == null ? original : result;
				// Client enhancement has no way of choosing classes, and would otherwise
				// run on every class of the application and its libraries.
				if ( accessesManagedFields( current ) ) {
					inClientEnhancement = true;
					final var rewritten = clientEnhancer.enhanceClient( name, current );
					if ( rewritten != null ) {
						result = rewritten;
					}
				}
			}
		}
		catch (RuntimeException | LinkageError failure) {
			// The JVM discards whatever a transformer throws and defines the class as it was.
			outcomes.put( name, new Outcome( Kind.FAILED, inClientEnhancement, failure ) );
			ENHANCEMENT_AGENT_LOGGER.agentEnhancementFailed( name, failure );
		}
		return result;
	}

	/// Whether a class directly accesses a field of another class which is managed,
	/// and so has something for client enhancement to rewrite.
	///
	/// Also has discovery see each such class. The enhancer rewrites an access only
	/// when the owner of the field has been discovered; without this, whether an
	/// access is rewritten would depend on whether the JVM happened to load the
	/// owner first.
	private boolean accessesManagedFields(byte[] bytes) {
		boolean found = false;
		for ( var owner : ManagedClassProbe.fieldOwnersAccessedBy( bytes ) ) {
			final var name = owner.replace( '/', '.' );
			if ( isAnnotatedOwner( name ) || session.isDiscoveredEmbeddable( name ) ) {
				found = true;
			}
		}
		return found;
	}

	/// Whether a class in scope, or one of its superclasses in scope, is annotated
	/// as managed; a field may be declared by a managed superclass of the class
	/// named in the instruction. Each annotated class found is discovered.
	private boolean isAnnotatedOwner(String name) {
		final var known = annotatedOwners.get( name );
		if ( known != null ) {
			return known;
		}
		boolean annotated = false;
		if ( !isNeverManaged( name ) ) {
			final byte[] bytes = locate( name );
			if ( bytes != null ) {
				if ( isInScope( name )
						&& ManagedClassProbe.mentionsManagedAnnotation( bytes )
						&& ManagedClassProbe.isAnnotatedManaged( bytes ) ) {
					session.discoverTypes( name, null );
					annotated = true;
				}
				final var superclass = ManagedClassProbe.superclassOf( bytes );
				if ( superclass != null && isAnnotatedOwner( superclass.replace( '/', '.' ) ) ) {
					annotated = true;
				}
			}
		}
		annotatedOwners.put( name, annotated );
		return annotated;
	}

	/// Classes of the JDK, of Jakarta, and those Hibernate never enhances. Most
	/// fields a class refers to belong to these; their class files are not read.
	private static boolean isNeverManaged(String name) {
		return name.startsWith( "java." )
			|| name.startsWith( "javax." )
			|| name.startsWith( "jdk." )
			|| name.startsWith( "sun." )
			|| name.startsWith( "com.sun." )
			|| name.startsWith( "jakarta." )
			|| CorePrefixFilter.DEFAULT_INSTANCE.isCoreClassName( name );
	}

	private byte[] locate(String name) {
		try {
			return environment.locate( name );
		}
		catch (IOException e) {
			return null;
		}
	}
}
