package org.hibernate.agent;

import java.lang.System.Logger.Level;
import java.lang.instrument.Instrumentation;
import java.util.concurrent.atomic.AtomicBoolean;

/// A Java agent which enhances the entities, embeddables and mapped superclasses
/// of an application as the JVM loads them. It is started with the JVM:
///
/// ```
/// java -javaagent:hibernate-agent.jar -cp ... com.acme.Main
/// java -javaagent:hibernate-agent.jar=include=com.acme.model;onError=log -jar app.jar
/// ```
///
/// Arguments follow the path of the jar after `=`, as `key=value` pairs separated
/// by `;`. A value is a comma-separated list.
///
/// - `include` - package names; when given, the agent considers only classes of
///   these packages and of their subpackages
/// - `exclude` - package names whose classes, and those of their subpackages, the
///   agent never considers; takes precedence over `include`
/// - `client` - `true` to also give the classes considered client enhancement,
///   which rewrites direct access to the persistent fields of other classes;
///   `false` by default
/// - `onError` - `fail` (the default) to have Hibernate refuse to start when a
///   class could not be enhanced, or `log` to have it warn
///
/// An invalid argument prevents the JVM from starting.
///
/// This jar has no dependencies. The enhancement itself is performed by the
/// Hibernate found through the class loader of each class being loaded, so it
/// always matches the version of Hibernate the application runs with.
///
/// The agent cannot be attached to a JVM which is already running.
///
/// @author Steve Ebersole
public final class HibernateAgent {
	static final System.Logger LOGGER = System.getLogger( "org.hibernate.agent" );

	private static final AtomicBoolean INSTALLED = new AtomicBoolean();

	private HibernateAgent() {
	}

	/// Invoked by the JVM before the application's `main` method.
	///
	/// @param arguments the text following `=` in the `-javaagent` option, or null
	/// @param instrumentation the JVM's instrumentation services
	/// @throws IllegalArgumentException if the arguments are invalid
	public static void premain(String arguments, Instrumentation instrumentation) {
		final var parsed = AgentArguments.parse( arguments );
		if ( INSTALLED.compareAndSet( false, true ) ) {
			instrumentation.addTransformer( new AgentTransformer( parsed ), false );
		}
		else {
			LOGGER.log( Level.WARNING, "The Hibernate agent was given more than once; only the first is used" );
		}
	}
}
