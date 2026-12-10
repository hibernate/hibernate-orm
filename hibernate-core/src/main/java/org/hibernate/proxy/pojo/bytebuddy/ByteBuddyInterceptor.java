package org.hibernate.proxy.pojo.bytebuddy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.hibernate.Internal;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.proxy.ProxyConfiguration;
import org.hibernate.proxy.pojo.BasicLazyInitializer;
import org.hibernate.type.CompositeType;

import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;
import static org.hibernate.internal.util.ReflectHelper.isPublic;

public class ByteBuddyInterceptor
		extends BasicLazyInitializer
		implements ProxyConfiguration.Interceptor {

	private final Class<?>[] interfaces;

	public ByteBuddyInterceptor(
			String entityName,
			Class<?> persistentClass,
			Class<?>[] interfaces,
			Object id,
			Method getIdentifierMethod,
			Method setIdentifierMethod,
			CompositeType componentIdType,
			SharedSessionContractImplementor session,
			boolean overridesEquals) {
		super( entityName, persistentClass, id, getIdentifierMethod, setIdentifierMethod, componentIdType, session, overridesEquals );
		this.interfaces = interfaces;
	}

	@Override
	public Object intercept(Object proxy, Method method, Object[] args) throws Throwable {
		return invoke( method, args, proxy );
	}

	@Override
	protected Object call(Object proxy, Method method, Object[] args) throws Throwable {
		final Object target = getImplementation();
		final Object returnValue;
		try {
			if ( isPublic( persistentClass, method ) ) {
				if ( !method.getDeclaringClass().isInstance( target ) ) {
					throw new ClassCastException(
							target.getClass().getName()
							+ " incompatible with "
							+ method.getDeclaringClass().getName()
					);
				}
				returnValue = method.invoke( target, args );
			}
			else {
				method.setAccessible( true );
				returnValue = method.invoke( target, args );
			}

			return replaceTargetByProxy( returnValue, target, proxy );
		}
		catch (InvocationTargetException ite) {
			throw ite.getTargetException();
		}
	}

	/**
	 * The loaded entity, if a proxy may call the method with the given name on it directly
	 * instead of going through {@link #intercept}, or {@code null} if it must not.
	 * <p>
	 * Before initialization, {@link #invoke} answers some methods without loading the entity.
	 * Calls to the identifier setter also update the identifier held by this initializer,
	 * and methods of a virtual embedded identifier run against the identifier.
	 *
	 * @see DirectEntityMethodCall
	 */
	@Internal
	public final Object getTargetForDirectCall(String methodName) {
		final boolean requiresInterception = isUninitialized()
				|| componentIdType != null
				|| isIdentifierSetter( methodName );
		return requiresInterception ? null : getImplementation();
	}

	private boolean isIdentifierSetter(String methodName) {
		return setIdentifierMethod != null && setIdentifierMethod.getName().equals( methodName );
	}

	/**
	 * Hands out the proxy instead of the entity when a method returns {@code this},
	 * so that the entity does not escape its proxy.
	 */
	@Internal
	public static Object replaceTargetByProxy(Object returnValue, Object target, Object proxy) {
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

	@Override
	protected Object serializableProxy() {
		return new SerializableProxy(
				getEntityName(),
				persistentClass,
				interfaces,
				getInternalIdentifier(),
				isReadOnlySettingAvailable()
						? Boolean.valueOf( isReadOnly() )
						: isReadOnlyBeforeAttachedToSession(),
				getSessionFactoryUuid(),
				getSessionFactoryName(),
				isAllowLoadOutsideTransaction(),
				getIdentifierMethod,
				setIdentifierMethod,
				componentIdType
		);
	}
}
