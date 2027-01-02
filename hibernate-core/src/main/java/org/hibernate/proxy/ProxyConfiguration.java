package org.hibernate.proxy;

import java.lang.reflect.Method;

import org.hibernate.engine.spi.PrimeAmongSecondarySupertypes;

import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;

import net.bytebuddy.implementation.bind.annotation.AllArguments;
import net.bytebuddy.implementation.bind.annotation.FieldValue;
import net.bytebuddy.implementation.bind.annotation.Origin;
import net.bytebuddy.implementation.bind.annotation.RuntimeType;
import net.bytebuddy.implementation.bind.annotation.StubValue;
import net.bytebuddy.implementation.bind.annotation.This;

/**
 * A proxy configuration allows the definition of an interceptor object that decides on the behavior of a proxy.
 * This interface is meant for internal use but is in a public package in order to provide code generation.
 * <p>
 * While this interface depends on Byte Buddy types, this is only true for annotation types which are silently
 * suppressed by the runtime if they are not available on a class loader. This allows using this interceptor
 * and configuration with for example OSGi without any export of Byte Buddy when using Hibernate.
 */
public interface ProxyConfiguration extends PrimeAmongSecondarySupertypes {

	/**
	 * The canonical field name for an interceptor object stored in a proxied object.
	 */
	String INTERCEPTOR_FIELD_NAME = "$$_hibernate_interceptor";

	/**
	 * Defines an interceptor object that specifies the behavior of the proxy object.
	 *
	 * @param interceptor The interceptor object.
	 */
	void $$_hibernate_set_interceptor(Interceptor interceptor);

	@Override
	default ProxyConfiguration asProxyConfiguration() {
		return this;
	}

	/**
	 * Hands out the proxy instead of the proxied object when a method returns {@code this},
	 * so that the proxied object does not escape its proxy.
	 * <p>
	 * Generated proxy classes call this method after invoking a method of the proxied object directly,
	 * see {@link Interceptor#getTargetForDirectCall(String)}.
	 *
	 * @param returnValue The value returned by the method.
	 * @param target The proxied object the method was invoked on.
	 * @param proxy The proxy.
	 *
	 * @return The proxy if the method returned the proxied object and the proxy can stand in for it,
	 * the returned value otherwise.
	 */
	static Object replaceTargetByProxy(Object returnValue, Object target, Object proxy) {
		if ( returnValue == target ) {
			final var returnValueClass = returnValue.getClass();
			if ( returnValueClass.isInstance( proxy ) ) {
				return proxy;
			}
			else {
				CORE_LOGGER.narrowingProxy( returnValueClass );
			}
		}
		return returnValue;
	}

	/**
	 * An interceptor object that is responsible for invoking a proxy's method.
	 */
	interface Interceptor {

		/**
		 * Intercepts a method call to a proxy.
		 *
		 * @param instance The proxied instance.
		 * @param method The invoked method.
		 * @param arguments The intercepted method arguments.
		 *
		 * @return The method's return value.
		 *
		 * @throws Throwable If the intercepted method raises an exception.
		 */
		@RuntimeType
		Object intercept(@This Object instance, @Origin Method method, @AllArguments Object[] arguments) throws Throwable;

		/**
		 * The object on which a proxy may invoke the public method with the given name directly,
		 * without calling {@link #intercept}, or {@code null} if the call must be intercepted.
		 * <p>
		 * Proxy classes which extend the proxied class ask before calling one of its public methods,
		 * and invoke the method on the returned object, which must be an instance of the proxied class.
		 * A direct call skips {@link #intercept}, so an interceptor may only return an object for methods
		 * whose interception would merely invoke the same method on that object.
		 * {@link ProxyConfiguration#replaceTargetByProxy} is applied to the result.
		 *
		 * @param methodName The name of the invoked method.
		 *
		 * @return The object to invoke the method on, or {@code null} to intercept the call.
		 */
		default Object getTargetForDirectCall(String methodName) {
			return null;
		}
	}

	/**
	 * A static interceptor that guards against method calls before the interceptor is set.
	 */
	class InterceptorDispatcher {

		/**
		 * Intercepts a method call to a proxy.
		 *
		 * @param instance The proxied instance.
		 * @param method The invoked method.
		 * @param arguments The method arguments.
		 * @param stubValue The intercepted method's default value.
		 * @param interceptor The proxy object's interceptor instance.
		 *
		 * @return The intercepted method's return value.
		 *
		 * @throws Throwable If the intercepted method raises an exception.
		 */
		@RuntimeType
		public static Object intercept(
				@This final Object instance,
				@Origin final Method method,
				@AllArguments final Object[] arguments,
				@StubValue final Object stubValue,
				@FieldValue(INTERCEPTOR_FIELD_NAME) Interceptor interceptor
		) throws Throwable {
			if ( interceptor == null ) {
				return method.getName().equals( "getHibernateLazyInitializer" ) ? instance : stubValue;
			}
			else {
				return interceptor.intercept( instance, method, arguments );
			}
		}
	}
}
