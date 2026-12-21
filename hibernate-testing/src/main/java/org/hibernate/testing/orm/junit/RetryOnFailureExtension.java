package org.hibernate.testing.orm.junit;

import org.hibernate.dialect.Dialect;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.platform.commons.support.AnnotationSupport;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.platform.commons.support.ReflectionSupport;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/// JUnit Jupiter extension which implements [RetryOnFailure].
///
/// JUnit allows an intercepted invocation to proceed only once, so a retry
/// invokes the method reflectively, with the same target and arguments.
///
/// @since 8.0
///
/// @author Steve Ebersole
public class RetryOnFailureExtension implements InvocationInterceptor {
	private static final Logger log = Logger.getLogger( RetryOnFailureExtension.class );

	@Override
	public void interceptTestMethod(
			Invocation<Void> invocation,
			ReflectiveInvocationContext<Method> invocationContext,
			ExtensionContext extensionContext
	) throws Throwable {
		intercept( invocation, invocationContext, extensionContext, true );
	}

	@Override
	public void interceptTestTemplateMethod(
			Invocation<Void> invocation,
			ReflectiveInvocationContext<Method> invocationContext,
			ExtensionContext extensionContext
	) throws Throwable {
		intercept( invocation, invocationContext, extensionContext, true );
	}

	@Override
	public void interceptBeforeAllMethod(
			Invocation<Void> invocation,
			ReflectiveInvocationContext<Method> invocationContext,
			ExtensionContext extensionContext
	) throws Throwable {
		intercept( invocation, invocationContext, extensionContext, false );
	}

	@Override
	public void interceptBeforeEachMethod(
			Invocation<Void> invocation,
			ReflectiveInvocationContext<Method> invocationContext,
			ExtensionContext extensionContext
	) throws Throwable {
		intercept( invocation, invocationContext, extensionContext, false );
	}

	private static void intercept(
			Invocation<Void> invocation,
			ReflectiveInvocationContext<Method> invocationContext,
			ExtensionContext extensionContext,
			boolean testMethod
	) throws Throwable {
		final var method = invocationContext.getExecutable();
		final var retries = collectRetries( method, extensionContext, testMethod );
		if ( retries.isEmpty() ) {
			invocation.proceed();
			return;
		}

		// checked before the method runs, so that a misplaced annotation is
		// reported on every run instead of only when the method happens to fail
		final SessionFactoryScope scope;
		try {
			scope = requireSessionFactoryScope( method, extensionContext );
		}
		catch (IllegalStateException e) {
			invocation.skip();
			throw e;
		}

		Throwable failure;
		try {
			invocation.proceed();
			return;
		}
		catch (Throwable t) {
			failure = t;
		}

		for ( int attempt = 1; ; attempt++ ) {
			final RetryOnFailure retry;
			try {
				final var dialect = scope.getMetadataImplementor().getDatabase().getDialect();
				retry = findMatch( retries, dialect, failure, attempt );
				if ( retry != null ) {
					log.warnf(
							"Retrying %s.%s (retry %s of %s) after [%s] - %s",
							method.getDeclaringClass().getName(),
							method.getName(),
							attempt,
							retry.maxRetries(),
							failure,
							retry.reason()
					);
					prepareRetry( retry, scope, method, extensionContext );
				}
			}
			catch (Throwable recoveryFailure) {
				if ( recoveryFailure instanceof InterruptedException ) {
					Thread.currentThread().interrupt();
				}
				if ( recoveryFailure != failure ) {
					failure.addSuppressed( recoveryFailure );
				}
				throw failure;
			}
			if ( retry == null ) {
				throw failure;
			}

			try {
				ReflectionSupport.invokeMethod(
						method,
						invocationContext.getTarget().orElse( null ),
						invocationContext.getArguments().toArray()
				);
				return;
			}
			catch (Throwable t) {
				failure = t;
			}
		}
	}

	private static SessionFactoryScope requireSessionFactoryScope(Method method, ExtensionContext extensionContext) {
		try {
			return SessionFactoryExtension.findSessionFactoryScope(
					extensionContext.getRequiredTestInstance(),
					extensionContext
			);
		}
		catch (RuntimeException e) {
			throw new IllegalStateException(
					"@RetryOnFailure applies to " + method.getDeclaringClass().getName() + "." + method.getName()
							+ ", but no SessionFactoryScope is available: @RetryOnFailure requires the test class"
							+ " or method to be annotated with @SessionFactory",
					e
			);
		}
	}

	private static void prepareRetry(
			RetryOnFailure retry,
			SessionFactoryScope scope,
			Method method,
			ExtensionContext context
	) throws InterruptedException {
		final var callback = retry.sharedData() == SharedDataHandling.RECREATE
				? findCallback( method, context )
				: null;
		if ( retry.delayMillis() > 0 ) {
			Thread.sleep( retry.delayMillis() );
		}
		if ( retry.sharedData() != SharedDataHandling.NONE ) {
			final var factory = scope.getSessionFactory();
			scope.dropData();
			factory.getCache().evictAllRegions();
		}
		// When setup itself failed, the pending invocation will recreate the data.
		if ( callback != null && !callback.equals( method ) ) {
			context.getExecutableInvoker().invoke(
					callback,
					Modifier.isStatic( callback.getModifiers() ) ? null : context.getRequiredTestInstance()
			);
		}
	}

	private static Method findCallback(Method method, ExtensionContext context) {
		final var callbacks = AnnotationSupport.findAnnotatedMethods(
				context.getRequiredTestClass(),
				OnRetry.class,
				HierarchyTraversalMode.BOTTOM_UP
		);
		if ( callbacks.size() != 1 ) {
			throw new IllegalStateException( "RECREATE requires exactly one @OnRetry method, found " + callbacks.size() );
		}
		final var callback = callbacks.get( 0 );
		if ( !callback.equals( method ) && AnnotationSupport.isAnnotated( method, BeforeAll.class ) ) {
			throw new IllegalStateException( "Cannot recreate shared data for a different @BeforeAll method" );
		}
		return callback;
	}

	private static List<RetryOnFailure> collectRetries(
			Method method,
			ExtensionContext extensionContext,
			boolean testMethod
	) {
		final var retries = new ArrayList<RetryOnFailure>();
		if ( testMethod ) {
			retries.addAll( AnnotationSupport.findRepeatableAnnotations( method, RetryOnFailure.class ) );
		}
		retries.addAll( AnnotationSupport.findRepeatableAnnotations(
				extensionContext.getRequiredTestClass(),
				RetryOnFailure.class
		) );
		return retries;
	}

	private static RetryOnFailure findMatch(
			List<RetryOnFailure> retries,
			Dialect dialect,
			Throwable failure,
			int attempt
	) {
		for ( var retry : retries ) {
			if ( attempt <= retry.maxRetries()
					&& matchesDialect( retry, dialect )
					&& matches( retry, failure ) ) {
				return retry;
			}
		}
		return null;
	}

	static boolean matchesDialect(RetryOnFailure retry, Dialect dialect) {
		final var matchesType = retry.matchSubTypes()
				? retry.dialect().isInstance( dialect )
				: retry.dialect() == dialect.getClass();
		return matchesType && ( retry.majorVersion() < 0
				|| DialectFilterExtension.versionsMatch(
						retry.majorVersion(),
						retry.minorVersion(),
						retry.microVersion(),
						dialect,
						retry.versionMatchMode()
				) );
	}

	private static boolean matches(RetryOnFailure retry, Throwable failure) {
		final RetryCondition condition;
		try {
			condition = retry.condition().getDeclaredConstructor().newInstance();
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException( "Could not instantiate RetryCondition " + retry.condition().getName(), e );
		}
		return condition.shouldRetry( failure );
	}
}
