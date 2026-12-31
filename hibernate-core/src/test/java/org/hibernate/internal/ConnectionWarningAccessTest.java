package org.hibernate.internal;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

import org.hibernate.SessionEventListener;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-13880")
class ConnectionWarningAccessTest {
	@Test
	void ordinaryWritableRouteUsesProviderCapability() {
		assertTrue( access( false, null, true ).handlesConnectionWarnings() );
		assertFalse( access( false, null, false ).handlesConnectionWarnings() );
	}

	@Test
	void readOnlyRouteDoesNotUseWriterCapability() {
		assertFalse( access( true, null, true ).handlesConnectionWarnings() );
	}

	@Test
	void tenantRouteDoesNotUseOrdinaryProviderCapability() {
		assertFalse( access( false, "tenant", true ).handlesConnectionWarnings() );
		assertFalse( access( true, "tenant", true ).handlesConnectionWarnings() );
	}

	@Test
	void providerDefaultIsFalse() {
		ConnectionProvider provider = proxy( ConnectionProvider.class, (instance, method, args) ->
				InvocationHandler.invokeDefault( instance, method, args ) );
		assertFalse( provider.handlesConnectionWarnings() );
	}

	private static NonContextualJdbcConnectionAccess access(boolean readOnly, String tenant, boolean delegated) {
		ConnectionProvider provider = proxy( ConnectionProvider.class, (instance, method, args) -> {
			if ( method.getName().equals( "handlesConnectionWarnings" ) ) {
				return delegated;
			}
			throw new AssertionError( method.getName() );
		} );
		SessionEventListener listener = proxy( SessionEventListener.class, (instance, method, args) -> {
			throw new AssertionError( method.getName() );
		} );
		SharedSessionContractImplementor session = proxy( SharedSessionContractImplementor.class, (instance, method, args) -> {
			if ( method.getName().equals( "getTenantIdentifierValue" ) ) {
				return tenant;
			}
			throw new AssertionError( method.getName() );
		} );
		return new NonContextualJdbcConnectionAccess( readOnly, listener, provider, session );
	}

	private static <T> T proxy(Class<T> type, InvocationHandler handler) {
		return type.cast( Proxy.newProxyInstance( type.getClassLoader(), new Class<?>[] { type }, handler ) );
	}
}
