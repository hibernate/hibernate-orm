package org.hibernate.orm.test.jdbc;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;
import org.hibernate.resource.jdbc.internal.LogicalConnectionManagedImpl;
import org.hibernate.resource.jdbc.internal.ResourceRegistryStandardImpl;
import org.hibernate.resource.jdbc.spi.JdbcEventHandler;
import org.hibernate.resource.jdbc.spi.JdbcSessionContext;
import org.hibernate.resource.jdbc.spi.JdbcSessionOwner;
import org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey("HHH-13880")
class ConnectionWarningReleaseTest {
	@Test
	void defaultAccessClearsWarnings() {
		assertEquals( List.of( "warnings", "clear", "release" ), release( false, true, false ) );
	}

	@Test
	void defaultAccessClearsWithoutLogging() {
		assertEquals( List.of( "clear", "release" ), release( false, false, false ) );
	}

	@Test
	void delegatedAccessClearsOnceAfterLogging() {
		assertEquals( List.of( "warnings", "release", "clear" ), release( true, true, false ) );
	}

	@Test
	void delegatedAccessClearsOnceWithoutLogging() {
		assertEquals( List.of( "release", "clear" ), release( true, false, false ) );
	}

	@Test
	void delegatedAccessStillReleasesWhenReadingWarningsFails() {
		assertEquals( List.of( "warnings", "release", "clear" ), release( true, true, true ) );
	}

	private static List<String> release(boolean delegated, boolean logging, boolean warningFailure) {
		List<String> calls = new ArrayList<>();
		Connection connection = proxy( Connection.class, (instance, method, args) -> switch ( method.getName() ) {
			case "isClosed" -> false;
			case "getWarnings" -> {
				calls.add( "warnings" );
				if ( warningFailure ) {
					throw new SQLException( "Could not read warnings" );
				}
				yield new SQLWarning( "test warning" );
			}
			case "clearWarnings" -> {
				calls.add( "clear" );
				yield null;
			}
			default -> throw new AssertionError( method.getName() );
		} );
		JdbcConnectionAccess access = proxy( JdbcConnectionAccess.class, (instance, method, args) -> switch ( method.getName() ) {
			case "obtainConnection" -> connection;
			case "supportsAggressiveRelease" -> false;
			case "handlesConnectionWarnings" -> delegated;
			case "releaseConnection" -> {
				calls.add( "release" );
				if ( delegated ) {
					connection.clearWarnings();
				}
				yield null;
			}
			default -> throw new AssertionError( method.getName() );
		} );
		JdbcEventHandler eventHandler = new JdbcEventHandler();
		JdbcSessionContext context = proxy( JdbcSessionContext.class, (instance, method, args) -> switch ( method.getName() ) {
			case "getPhysicalConnectionHandlingMode" -> PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION;
			case "doesConnectionProviderDisableAutoCommit" -> false;
			case "getEventHandler" -> eventHandler;
			default -> throw new AssertionError( method.getName() );
		} );
		SqlExceptionHelper helper = new SqlExceptionHelper( logging );
		JdbcSessionOwner owner = proxy( JdbcSessionOwner.class, (instance, method, args) -> switch ( method.getName() ) {
			case "getJdbcSessionContext" -> context;
			case "getJdbcConnectionAccess" -> access;
			case "getSqlExceptionHelper" -> helper;
			case "afterObtainConnection", "beforeReleaseConnection" -> null;
			default -> throw new AssertionError( method.getName() );
		} );
		LogicalConnectionManagedImpl logicalConnection = new LogicalConnectionManagedImpl( owner, new ResourceRegistryStandardImpl() );
		logicalConnection.getPhysicalConnection();
		logicalConnection.close();
		return calls;
	}

	private static <T> T proxy(Class<T> type, InvocationHandler handler) {
		return type.cast( Proxy.newProxyInstance( type.getClassLoader(), new Class<?>[] { type }, handler ) );
	}
}
