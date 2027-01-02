package org.hibernate.engine.jdbc.proxy;

import org.hibernate.Internal;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Clob;
import java.sql.NClob;

/**
 * Manages aspects of proxying {@link NClob}s to add serializability.
 *
 * @author Steve Ebersole
 */
@Internal
public class SerializableNClobProxy extends SerializableClobProxy {
	private static final Class<?>[] PROXY_INTERFACES = new Class[] { NClob.class, WrappedNClob.class };
	private static final Class<?>[] CLOB_PROXY_INTERFACES = new Class[] { NClob.class, WrappedClob.class };

	/**
	 * Builds a serializable {@link Clob} wrapper around the given {@link Clob}.
	 *
	 * @param clob The {@link Clob} to be wrapped.
	 *
	 * @see #generateProxy(NClob)
	 */
	protected SerializableNClobProxy(Clob clob) {
		super( clob );
	}

	/**
	 * Access to the wrapped NClob reference
	 *
	 * @return The wrapped NClob reference
	 */
	public NClob getWrappedNClob() {
		return (NClob) getWrappedClob();
	}

	@Override
	public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
		if ( "getWrappedNClob".equals( method.getName() ) ) {
			return getWrappedNClob();
		}
		return super.invoke( proxy, method, args );
	}

	/**
	 * Generates a SerializableNClobProxy proxy wrapping the provided NClob object.
	 *
	 * @param nclob The NClob to wrap.
	 * @return The generated proxy.
	 */
	public static NClob generateProxy(NClob nclob) {
		return (NClob) Proxy.newProxyInstance( getProxyClassLoader(), PROXY_INTERFACES, new SerializableNClobProxy( nclob ) );
	}

	/**
	 * Generates a proxy which exposes the provided Clob object as an {@link NClob},
	 * for JDBC drivers which do not implement {@link NClob}.
	 *
	 * @param clob The Clob to wrap.
	 * @return The generated proxy.
	 */
	public static NClob generateProxy(Clob clob) {
		return (NClob) Proxy.newProxyInstance( getProxyClassLoader(), CLOB_PROXY_INTERFACES, new SerializableClobProxy( clob ) );
	}

	/**
	 * Determines the appropriate class loader to which the generated proxy
	 * should be scoped.
	 *
	 * @return The class loader appropriate for proxy construction.
	 */
	public static ClassLoader getProxyClassLoader() {
		return SerializableClobProxy.getProxyClassLoader();
	}
}
