package org.hibernate.orm.test.dialect;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Nationalized;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.ValueBinder;

import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.jta.TestingJtaPlatformImpl;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingConfiguration;
import org.hibernate.testing.orm.junit.SettingProvider;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.Table;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/// A temporary LOB which is created to bind a large value somewhere other than directly
/// as the value of a column is only needed by its statement, and is freed along with it.
///
/// @author Steve Ebersole
@RequiresDialect(OracleDialect.class)
@DomainModel(annotatedClasses = {OracleTemporaryLobScopeTest.Lobs.class, OracleTemporaryLobScopeTest.TransformedLobs.class})
@SessionFactory
@ServiceRegistry(settings = @Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "10"))
public class OracleTemporaryLobScopeTest {
	// Larger than any bind which Oracle accepts as bytes or string in every position
	private static final int SIZE = 40000;
	static final byte[] BYTES = bytes( SIZE, 0 );
	static final String TEXT = text( SIZE, 0 );

	private static final String LENGTH_PROCEDURE = "oracle_temporary_lob_length";

	@BeforeEach
	void seed(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Lobs( 1, new byte[] { 1 }, "a", "b" ) ) );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void upsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( statelessSession -> {
			final var session = (SharedSessionContractImplementor) statelessSession;
			statelessSession.upsert( new Lobs( 1, BYTES, null, null ) );
			assertNoRegisteredResources( session );
			statelessSession.upsert( new Lobs( 2, null, TEXT, null ) );
			assertNoRegisteredResources( session );
			statelessSession.upsert( new Lobs( 3, null, null, TEXT ) );
			assertNoRegisteredResources( session );
		} );
		scope.inTransaction( session -> {
			assertArrayEquals( BYTES, session.find( Lobs.class, 1 ).bytes );
			assertEquals( TEXT, session.find( Lobs.class, 2 ).text );
			assertEquals( TEXT, session.find( Lobs.class, 3 ).nationalText );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void mutationQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( var attribute : List.of( "bytes", "text", "nationalText" ) ) {
				final int updated = session.createMutationQuery(
								"update OracleTemporaryLobs set " + attribute + "=coalesce(:value," + attribute + ") where id=1" )
						.setParameter( "value", "bytes".equals( attribute ) ? BYTES : TEXT )
						.executeUpdate();
				assertEquals( 1, updated );
				assertNoRegisteredResources( session );
			}
		} );
		scope.inTransaction( session -> {
			final var lobs = session.find( Lobs.class, 1 );
			assertArrayEquals( BYTES, lobs.bytes );
			assertEquals( TEXT, lobs.text );
			assertEquals( TEXT, lobs.nationalText );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void severalStatementsInOneTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 0; i < 5; i++ ) {
				session.createMutationQuery( "update OracleTemporaryLobs set bytes=coalesce(:value,bytes) where id=1" )
						.setParameter( "value", bytes( SIZE, i ) )
						.executeUpdate();
				assertNoRegisteredResources( session );
			}
		} );
		scope.inTransaction( session -> assertArrayEquals( bytes( SIZE, 4 ), session.find( Lobs.class, 1 ).bytes ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void batch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 3; i++ ) {
				session.persist( new TransformedLobs( i, bytes( SIZE, i ), text( SIZE, i ), text( SIZE, i + 10 ) ) );
			}
			session.flush();
			assertNoRegisteredResources( session );
		} );
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 3; i++ ) {
				final var lobs = session.find( TransformedLobs.class, i );
				assertArrayEquals( bytes( SIZE, i ), lobs.bytes );
				assertEquals( text( SIZE, i ), lobs.text );
				assertEquals( text( SIZE, i + 10 ), lobs.nationalText );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void procedureCall(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute( "create or replace procedure " + LENGTH_PROCEDURE
						+ "(p_value in clob, p_length out number) as begin p_length := dbms_lob.getlength(p_value); end;" );
			}
		} ) );
		try {
			scope.inTransaction( session -> {
				final var call = session.createStoredProcedureCall( LENGTH_PROCEDURE );
				call.registerParameter( 1, (BasicType<String>) Lobs.textMapping( scope ).getJdbcMapping(), ParameterMode.IN );
				call.registerParameter( 2, Integer.class, ParameterMode.OUT );
				call.setParameter( 1, TEXT );
				assertEquals( SIZE, call.getOutputParameterValue( 2 ) );
				call.close();
				assertNoRegisteredResources( session );
			} );
		}
		finally {
			scope.inTransaction( session -> session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "drop procedure " + LENGTH_PROCEDURE );
				}
			} ) );
		}
	}

	/// Nobody could free a locator when the options are not a session,
	/// so the driver must create and own the temporary LOB.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
	void bindWithoutSession(SessionFactoryScope scope) {
		final var options = scope.getSessionFactory().getWrapperOptions();
		assertFalse( options instanceof SharedSessionContractImplementor );
		scope.inTransaction( session -> session.doWork( connection -> {
			for ( var attribute : List.of( "bytes", "text", "nationalText" ) ) {
				final boolean binary = "bytes".equals( attribute );
				final var calls = new ArrayList<String>();
				try ( var statement = connection.prepareStatement( "select dbms_lob.getlength(?) from dual" ) ) {
					//noinspection unchecked
					final var binder = (ValueBinder<Object>) Lobs.mapping( scope, attribute ).getJdbcMapping().getJdbcValueBinder();
					binder.bind( recording( statement, calls ), binary ? BYTES : TEXT, 1, options );
					assertEquals(
							List.of( switch ( attribute ) {
								case "bytes" -> "setBlob(int,InputStream)";
								case "text" -> "setClob(int,Reader)";
								default -> "setNClob(int,Reader)";
							} ),
							calls,
							attribute
					);
					try ( var resultSet = statement.executeQuery() ) {
						resultSet.next();
						assertEquals( SIZE, resultSet.getInt( 1 ), attribute );
					}
				}
			}
		} ) );
	}

	static void assertNoRegisteredResources(SharedSessionContractImplementor session) {
		assertFalse(
				session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry().hasRegisteredResources(),
				"The temporary LOB should have been freed along with its statement"
		);
	}

	private static PreparedStatement recording(PreparedStatement statement, List<String> calls) {
		return (PreparedStatement) Proxy.newProxyInstance(
				PreparedStatement.class.getClassLoader(),
				new Class<?>[] { PreparedStatement.class },
				(proxy, method, arguments) -> {
					if ( method.getName().startsWith( "set" ) ) {
						calls.add( method.getName() + Arrays.stream( method.getParameterTypes() )
								.map( Class::getSimpleName )
								.collect( Collectors.joining( ",", "(", ")" ) ) );
					}
					try {
						return method.invoke( statement, arguments );
					}
					catch (InvocationTargetException e) {
						throw e.getCause();
					}
				}
		);
	}

	static byte[] bytes(int size, int seed) {
		final var bytes = new byte[size];
		for ( int i = 0; i < size; i++ ) {
			bytes[i] = (byte) ( i + seed );
		}
		return bytes;
	}

	static String text(int size, int seed) {
		final var text = new StringBuilder( size );
		for ( int i = 0; i < size; i++ ) {
			text.append( (char) ( 'a' + ( i + seed ) % 26 ) );
		}
		return text.toString();
	}

	/// With aggressive release, a statement which needed a temporary LOB
	/// must not keep the connection from being released.
	///
	/// @author Steve Ebersole
	@RequiresDialect(OracleDialect.class)
	@DomainModel(annotatedClasses = Lobs.class)
	@SessionFactory
	@ServiceRegistry(
			settings = @Setting(name = AvailableSettings.TRANSACTION_COORDINATOR_STRATEGY, value = "jta"),
			settingProviders = @SettingProvider(
					settingName = AvailableSettings.CONNECTION_HANDLING,
					provider = AfterStatement.HandlingMode.class
			),
			settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class)
	)
	public static class AfterStatement {
		public static class HandlingMode implements SettingProvider.Provider<String> {
			@Override
			public String getSetting() {
				return PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT.toString();
			}
		}

		@AfterEach
		void cleanup(SessionFactoryScope scope) {
			scope.dropData();
		}

		@Test
		@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
		void connectionIsReleased(SessionFactoryScope scope) throws Exception {
			scope.inTransaction( session -> session.persist( new Lobs( 1, new byte[] { 1 }, "a", "b" ) ) );
			final var transactionManager = TestingJtaPlatformImpl.INSTANCE.getTransactionManager();
			transactionManager.begin();
			try ( var session = (SessionImplementor) scope.getSessionFactory().openSession() ) {
				for ( var attribute : List.of( "bytes", "text", "nationalText" ) ) {
					session.createMutationQuery(
									"update OracleTemporaryLobs set " + attribute + "=coalesce(:value," + attribute + ") where id=1" )
							.setParameter( "value", "bytes".equals( attribute ) ? BYTES : TEXT )
							.executeUpdate();
					assertNoRegisteredResources( session );
					assertFalse(
							session.getJdbcCoordinator().getLogicalConnection().isPhysicallyConnected(),
							"The connection should have been released after the statement"
					);
				}
				transactionManager.commit();
			}
			catch (Throwable t) {
				if ( transactionManager.getTransaction() != null ) {
					transactionManager.rollback();
				}
				throw t;
			}
			scope.inTransaction( session -> {
				final var lobs = session.find( Lobs.class, 1 );
				assertArrayEquals( BYTES, lobs.bytes );
				assertEquals( TEXT, lobs.text );
				assertEquals( TEXT, lobs.nationalText );
			} );
		}
	}

	/// When the connection is held until the session is closed, temporary LOBs
	/// must not accumulate over the transactions of that session.
	///
	/// @author Steve Ebersole
	@RequiresDialect(OracleDialect.class)
	@DomainModel(annotatedClasses = Lobs.class)
	@SessionFactory
	@ServiceRegistry(
			settings = @Setting(name = AvailableSettings.TRANSACTION_COORDINATOR_STRATEGY, value = "jta"),
			settingProviders = @SettingProvider(
					settingName = AvailableSettings.CONNECTION_HANDLING,
					provider = OnClose.HandlingMode.class
			),
			settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class)
	)
	public static class OnClose {
		public static class HandlingMode implements SettingProvider.Provider<String> {
			@Override
			public String getSetting() {
				return PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_HOLD.toString();
			}
		}

		@AfterEach
		void cleanup(SessionFactoryScope scope) {
			scope.dropData();
		}

		@Test
		@Jira("https://hibernate.atlassian.net/browse/HHH-21401")
		void nothingAccumulatesOverTransactions(SessionFactoryScope scope) throws Exception {
			scope.inTransaction( session -> session.persist( new Lobs( 1, new byte[] { 1 }, "a", "b" ) ) );
			final var transactionManager = TestingJtaPlatformImpl.INSTANCE.getTransactionManager();
			try ( var session = (SessionImplementor) scope.getSessionFactory().openSession() ) {
				for ( int i = 0; i < 2; i++ ) {
					transactionManager.begin();
					try {
						session.joinTransaction();
						session.createMutationQuery( "update OracleTemporaryLobs set bytes=coalesce(:value,bytes) where id=1" )
								.setParameter( "value", bytes( SIZE, i ) )
								.executeUpdate();
						assertNoRegisteredResources( session );
						transactionManager.commit();
					}
					catch (Throwable t) {
						if ( transactionManager.getTransaction() != null ) {
							transactionManager.rollback();
						}
						throw t;
					}
					assertNoRegisteredResources( session );
				}
			}
			scope.inTransaction( session -> assertArrayEquals( bytes( SIZE, 1 ), session.find( Lobs.class, 1 ).bytes ) );
		}
	}

	@Entity(name = "OracleTemporaryLobs")
	@Table(name = "oracle_temporary_lobs")
	static class Lobs {
		@Id
		Integer id;
		@Lob
		byte[] bytes;
		@Lob
		String text;
		@Lob
		@Nationalized
		@Column(name = "national_text")
		String nationalText;

		Lobs() {
		}

		Lobs(Integer id, byte[] bytes, String text, String nationalText) {
			this.id = id;
			this.bytes = bytes;
			this.text = text;
			this.nationalText = nationalText;
		}

		static BasicValuedModelPart mapping(SessionFactoryScope scope, String attribute) {
			return (BasicValuedModelPart) scope.getSessionFactory().getMappingMetamodel()
					.getEntityDescriptor( Lobs.class ).findAttributeMapping( attribute );
		}

		static BasicValuedModelPart textMapping(SessionFactoryScope scope) {
			return mapping( scope, "text" );
		}
	}

	/// The write expressions keep the parameters from being direct column values,
	/// so that large values need a temporary LOB even in an insert.
	@Entity(name = "OracleTransformedTemporaryLobs")
	@Table(name = "oracle_transformed_temporary_lobs")
	static class TransformedLobs {
		@Id
		Integer id;
		@Lob
		@ColumnTransformer(write = "nvl(?,empty_blob())")
		byte[] bytes;
		@Lob
		@ColumnTransformer(write = "nvl(?,empty_clob())")
		String text;
		@Lob
		@Nationalized
		@Column(name = "national_text")
		@ColumnTransformer(write = "nvl(?,to_nclob('-'))")
		String nationalText;

		TransformedLobs() {
		}

		TransformedLobs(Integer id, byte[] bytes, String text, String nationalText) {
			this.id = id;
			this.bytes = bytes;
			this.text = text;
			this.nationalText = nationalText;
		}
	}
}
