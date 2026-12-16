package org.hibernate.bytecode.enhance.internal.agent;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiFunction;

import org.hibernate.Internal;

/// The one point at which the Hibernate Java agent enters `hibernate-core`.
///
/// The agent is a separate artifact without dependencies. It finds this class by
/// name through the class loader of a class being loaded, and calls [#create]
/// reflectively. Only JDK types cross that boundary, so an agent of one version
/// works with a `hibernate-core` of another.
///
/// **The name of this class and the signature of [#create] must not change.**
///
/// @author Steve Ebersole
@Internal
public final class AgentEnhancement {
	// Values must not strongly reference their key.
	private static final Map<ClassLoader, AgentEnhancementDelegate> DELEGATES = new WeakHashMap<>();
	private static volatile boolean active;

	private AgentEnhancement() {
	}

	/// Creates the function which enhances the classes defined by a class loader.
	/// It lives for as long as that class loader does.
	///
	/// @param loader the defining class loader
	/// @param arguments the arguments given to the agent, by key; a key unknown to
	///                  this version is ignored with a warning
	/// @return a function from a class name in JVM internal form and the bytes
	///         of that class to replacement bytes, or to null for no change.
	///         It never throws.
	public static BiFunction<String, byte[], byte[]> create(ClassLoader loader, Map<String, String> arguments) {
		synchronized ( DELEGATES ) {
			var delegate = DELEGATES.get( loader );
			if ( delegate == null ) {
				delegate = new AgentEnhancementDelegate( loader, arguments );
				DELEGATES.put( loader, delegate );
				active = true;
			}
			return delegate;
		}
	}

	/// Whether the agent has asked for enhancement in this JVM.
	static boolean isActive() {
		return active;
	}

	/// What the agent did for the classes defined by a class loader, or null if
	/// it did nothing for them.
	static AgentEnhancementDelegate delegateFor(ClassLoader loader) {
		if ( loader == null ) {
			return null;
		}
		synchronized ( DELEGATES ) {
			return DELEGATES.get( loader );
		}
	}
}
