package org.hibernate.bytecode.enhance.internal.agent;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.TreeMap;

import org.hibernate.bytecode.enhance.internal.agent.AgentEnhancementDelegate.Kind;
import org.hibernate.bytecode.enhance.spi.EnhancementException;

import static org.hibernate.engine.internal.ManagedTypeHelper.isManagedType;
import static org.hibernate.bytecode.enhance.internal.agent.EnhancementAgentLogging.ENHANCEMENT_AGENT_LOGGER;

/// Reports, when a `SessionFactory` is built, what the Java agent did to the
/// classes of its model.
///
/// The JVM discards an exception thrown while a class is being transformed and
/// defines the class as it was. Without this report, a class the agent failed
/// to enhance would quietly be used without enhancement.
///
/// @author Steve Ebersole
public final class AgentEnhancementReport {
	private AgentEnhancementReport() {
	}

	/// Whether the agent has enhanced, or tried to enhance, anything in this JVM.
	/// When it has not, there is nothing to report.
	public static boolean isAgentActive() {
		return AgentEnhancement.isActive();
	}

	/// Reports on the given classes, and on the client classes which failed in
	/// the class loaders of those classes.
	///
	/// @param managedClasses the entity, mapped superclass and embeddable classes of a boot model
	/// @throws EnhancementException if the agent failed to enhance any of them and
	///                              was not started with `onError=log`
	public static void report(Collection<Class<?>> managedClasses) {
		if ( !isAgentActive() ) {
			return;
		}
		final var failures = new TreeMap<String, Throwable>();
		final var delegates = Collections.newSetFromMap( new IdentityHashMap<AgentEnhancementDelegate, Boolean>() );
		for ( var managedClass : managedClasses ) {
			final var name = managedClass.getName();
			final var delegate = AgentEnhancement.delegateFor( managedClass.getClassLoader() );
			final var outcome = delegate == null ? null : delegate.outcomeFor( name );
			if ( delegate != null ) {
				delegates.add( delegate );
			}
			if ( outcome == null ) {
				// enhanced anyway means enhanced at build time
				if ( !isManagedType( managedClass ) ) {
					ENHANCEMENT_AGENT_LOGGER.noAgentEnhancementOutcome( name );
				}
			}
			else if ( outcome.kind() == Kind.DECLINED ) {
				if ( !isManagedType( managedClass ) ) {
					ENHANCEMENT_AGENT_LOGGER.agentEnhancementDeclined( name );
				}
			}
			else if ( outcome.kind() == Kind.FAILED ) {
				failed( name, outcome.failure(), delegate, failures );
			}
		}
		// A client class is not part of the model, but its failure leaves field
		// accesses which bypass the enhancement of classes which are.
		for ( var delegate : delegates ) {
			delegate.outcomes().forEach( (name, outcome) -> {
				if ( outcome.kind() == Kind.FAILED && outcome.client() ) {
					failed( name, outcome.failure(), delegate, failures );
				}
			} );
		}
		if ( !failures.isEmpty() ) {
			throw combine( failures );
		}
	}

	private static void failed(
			String name,
			Throwable failure,
			AgentEnhancementDelegate delegate,
			TreeMap<String, Throwable> failures) {
		if ( delegate.failOnError() ) {
			failures.put( name, failure );
		}
		else {
			ENHANCEMENT_AGENT_LOGGER.agentEnhancementFailureIgnored( name, failure );
		}
	}

	private static EnhancementException combine(TreeMap<String, Throwable> failures) {
		final var exception = new EnhancementException(
				"The Hibernate agent could not enhance " + failures.keySet()
						+ ". Resolve the cause, or start the agent with 'onError=log' to use these classes without enhancement.",
				failures.firstEntry().getValue()
		);
		failures.values().stream().skip( 1 ).forEach( exception::addSuppressed );
		return exception;
	}
}
