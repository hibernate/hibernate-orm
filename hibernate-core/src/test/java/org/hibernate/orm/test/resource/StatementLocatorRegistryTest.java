package org.hibernate.orm.test.resource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.resource.jdbc.ResourceRegistry;
import org.hibernate.resource.jdbc.internal.ResourceRegistryStandardImpl;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Locators registered for a statement are freed along with that statement.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = StatementLocatorRegistryTest.Item.class)
@SessionFactory
class StatementLocatorRegistryTest {

	private static final String QUERY = "select id from statement_locator_item";

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void freedWhenStatementIsReleased(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var registry = new ResourceRegistryStandardImpl();
			final var statement = connection.prepareStatement( QUERY );
			final var freed = new Freed( statement );
			registry.register( statement, false );
			final var blob = freed.blob( session );
			final var clob = freed.clob( session );
			final var nclob = freed.nclob( session );
			registry.registerLocator( blob, statement );
			registry.registerLocator( clob, statement );
			registry.registerLocator( nclob, statement );
			assertTrue( freed.locators.isEmpty() );

			registry.release( statement );

			assertEquals( List.of( blob, clob, nclob ), freed.locators );
			assertTrue( freed.statementWasClosed, "Locators must only be freed after the statement was closed" );
			assertFalse( registry.hasRegisteredResources() );

			registry.releaseResources();
			assertEquals( 3, freed.locators.size(), "Locators must only be freed once" );
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void keptUntilResourcesAreReleasedForUnregisteredStatement(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var registry = new ResourceRegistryStandardImpl();
			try ( var statement = connection.prepareStatement( QUERY ) ) {
				final var freed = new Freed( statement );
				final var blob = freed.blob( session );
				final var clob = freed.clob( session );
				final var nclob = freed.nclob( session );
				registry.registerLocator( blob, statement );
				registry.registerLocator( clob, statement );
				registry.registerLocator( nclob, statement );

				assertTrue( registry.hasRegisteredResources() );
				assertTrue( freed.locators.isEmpty() );

				registry.releaseResources();

				assertEquals( List.of( blob, clob, nclob ), freed.locators );
				assertFalse( registry.hasRegisteredResources() );
			}
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void freedWhenResourcesAreReleased(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var registry = new ResourceRegistryStandardImpl();
			final var first = connection.prepareStatement( QUERY );
			final var second = connection.prepareStatement( QUERY );
			final var freed = new Freed( second );
			registry.register( first, false );
			registry.register( second, false );
			final var firstBlob = freed.blob( session );
			final var secondBlob = freed.blob( session );
			final var secondClob = freed.clob( session );
			registry.registerLocator( firstBlob, first );
			registry.registerLocator( secondBlob, second );
			registry.registerLocator( secondClob, second );

			registry.releaseResources();

			assertEquals( 3, freed.locators.size() );
			assertTrue( freed.locators.containsAll( List.of( firstBlob, secondBlob, secondClob ) ) );
			assertTrue( first.isClosed() );
			assertTrue( second.isClosed() );
			assertFalse( registry.hasRegisteredResources() );
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void freedOnlyForTheReleasedStatement(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var registry = new ResourceRegistryStandardImpl();
			final var first = connection.prepareStatement( QUERY );
			final var second = connection.prepareStatement( QUERY );
			final var freed = new Freed( first );
			registry.register( first, false );
			registry.register( second, false );
			final var firstBlob = freed.blob( session );
			final var secondBlob = freed.blob( session );
			registry.registerLocator( firstBlob, first );
			registry.registerLocator( secondBlob, second );

			registry.release( first );

			assertEquals( List.of( firstBlob ), freed.locators );
			assertTrue( registry.hasRegisteredResources() );

			registry.release( second );

			assertEquals( List.of( firstBlob, secondBlob ), freed.locators );
			assertFalse( registry.hasRegisteredResources() );
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void freedWhenLastResultSetOfClosedStatementIsReleased(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var registry = new ResourceRegistryStandardImpl();
			final var statement = connection.prepareStatement( QUERY );
			final var freed = new Freed( statement );
			registry.register( statement, false );
			final var resultSet = statement.executeQuery();
			registry.register( resultSet, statement );
			final var blob = freed.blob( session );
			registry.registerLocator( blob, statement );

			// The statement is closed behind the back of the registry
			statement.close();
			registry.release( resultSet, statement );

			assertEquals( List.of( blob ), freed.locators );
			assertFalse( registry.hasRegisteredResources() );
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void otherRegistriesKeepLocatorsUntilResourcesAreReleased(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var registry = new OneArgumentRegistry();
			try ( var statement = connection.prepareStatement( QUERY ) ) {
				final var freed = new Freed( statement );
				final var blob = freed.blob( session );
				final var clob = freed.clob( session );
				final var nclob = freed.nclob( session );
				registry.registerLocator( blob, statement );
				registry.registerLocator( clob, statement );
				registry.registerLocator( nclob, statement );

				assertEquals( 3, registry.registered.size() );
				assertSame( blob, registry.registered.get( 0 ) );
				assertSame( clob, registry.registered.get( 1 ) );
				assertSame( nclob, registry.registered.get( 2 ) );
				assertTrue( freed.locators.isEmpty() );
			}
		} ) );
	}

	/// Creates locators which record when they are freed.
	private static class Freed {
		private final Statement statement;
		private final List<Object> locators = new ArrayList<>();
		private boolean statementWasClosed = true;

		private Freed(Statement statement) {
			this.statement = statement;
		}

		private Blob blob(SessionImplementor session) {
			return recording( Blob.class, session.getLobHelper().createBlob( new byte[] { 1, 2, 3 } ) );
		}

		private Clob clob(SessionImplementor session) {
			return recording( Clob.class, session.getLobHelper().createClob( "clob" ) );
		}

		private NClob nclob(SessionImplementor session) {
			return recording( NClob.class, session.getLobHelper().createNClob( "nclob" ) );
		}

		private <T> T recording(Class<T> type, T delegate) {
			return type.cast( Proxy.newProxyInstance(
					type.getClassLoader(),
					new Class<?>[] { type },
					(proxy, method, arguments) -> {
						switch ( method.getName() ) {
							case "equals":
								return proxy == arguments[0];
							case "hashCode":
								return System.identityHashCode( proxy );
							case "toString":
								return type.getSimpleName() + "@" + System.identityHashCode( proxy );
							case "free":
								locators.add( proxy );
								statementWasClosed &= statement.isClosed();
								break;
						}
						try {
							return method.invoke( delegate, arguments );
						}
						catch (InvocationTargetException e) {
							throw e.getCause();
						}
					}
			) );
		}
	}

	/// A registry which only implements what was required before `registerLocator` was added.
	private static class OneArgumentRegistry implements ResourceRegistry {
		private final List<Object> registered = new ArrayList<>();

		@Override
		public boolean hasRegisteredResources() {
			return !registered.isEmpty();
		}

		@Override
		public void releaseResources() {
			registered.clear();
		}

		@Override
		public void register(Statement statement, boolean cancelable) {
		}

		@Override
		public void release(Statement statement) {
		}

		@Override
		public void register(ResultSet resultSet, Statement statement) {
		}

		@Override
		public void release(ResultSet resultSet, Statement statement) {
		}

		@Override
		public void register(Blob blob) {
			registered.add( blob );
		}

		@Override
		public void release(Blob blob) {
		}

		@Override
		public void register(Clob clob) {
			registered.add( clob );
		}

		@Override
		public void release(Clob clob) {
		}

		@Override
		public void register(NClob nclob) {
			registered.add( nclob );
		}

		@Override
		public void release(NClob nclob) {
		}

		@Override
		public void cancelLastQuery() {
		}
	}

	@Entity(name = "StatementLocatorItem")
	@Table(name = "statement_locator_item")
	static class Item {
		@Id
		Integer id;
	}
}
