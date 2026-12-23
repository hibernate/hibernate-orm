package org.hibernate.orm.test.type.temporal.preservation;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.Map;
import java.util.TimeZone;

import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.engine.jdbc.connections.internal.ConnectionProviderInitiator;
import org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.internal.util.config.ConfigurationHelper;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import org.hibernate.testing.jdbc.GradleParallelTestingConnectionCreatorFactoryImpl;
import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.testing.util.ServiceRegistryUtil;

import static org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_HOLD;

/// Opens one caller-owned physical connection after selecting the JVM zone,
/// so a reader cannot reuse a writer's connection or driver initialization.
/// Factory bootstrap uses the established dialect without opening metadata
/// connections or allocating a pool.
///
/// @author Steve Ebersole
final class TemporalPreservationJdbcSupport {

	static final String[] ZONES = { "UTC", "America/New_York", "Asia/Kathmandu" };

	private TemporalPreservationJdbcSupport() {
	}

	@FunctionalInterface
	interface Work {
		void execute(Connection connection, WrapperOptions options) throws SQLException;
	}

	static void inConnection(String jvmZone, String databaseZone, Work work) {
		final var original = TimeZone.getDefault();
		TimeZone.setDefault( TimeZone.getTimeZone( jvmZone ) );
		try {
			final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
			builder.applySetting( JdbcSettings.CONNECTION_PROVIDER, UserSuppliedConnectionProviderImpl.class );
			builder.applySetting( JdbcSettings.ALLOW_METADATA_ON_BOOT, false );
			builder.applySetting( JdbcSettings.DIALECT, DialectContext.getDialect() );
			builder.applySetting( JdbcSettings.AUTOCOMMIT, false );
			builder.applySetting( MappingSettings.TEMPORAL_PRESERVATION, true );
			builder.applySetting( "hibernate.hbm2ddl.auto", "none" );
			try ( var registry = builder.build();
					var factory = (SessionFactoryImplementor) SessionFactoryUtil.buildSessionFactory( MetadataBuildingHelper.buildMetadata( registry, new MappingSources() ) );
					var connection = openConnection( registry, builder.getSettings() );
					var session = factory.withOptions()
							.connection( connection )
							.connectionHandlingMode( DELAYED_ACQUISITION_AND_HOLD ).openSession() ) {
				session.inTransaction( transaction -> session.doWork( jdbcConnection -> {
					final String restore;
					if ( databaseZone != null ) {
						restore = scalar( connection, "select sessiontimezone from dual" );
						execute( connection, "alter session set time_zone = '" + databaseZone + "'" );
					}
					else {
						restore = null;
					}
					Throwable failure = null;
					try {
						work.execute( jdbcConnection, session.unwrap( SessionImplementor.class ) );
					}
					catch (SQLException | RuntimeException | Error e) {
						failure = e;
						throw e;
					}
					finally {
						if ( restore != null ) {
							try {
								execute( connection, "alter session set time_zone = '" + restore + "'" );
							}
							catch (SQLException e) {
								if ( failure == null ) {
									throw e;
								}
								failure.addSuppressed( e );
							}
						}
					}
				} ) );
			}
		}
		catch (SQLException e) {
			throw new IllegalStateException( "Could not close independent JDBC connection", e );
		}
		finally {
			TimeZone.setDefault( original );
		}
	}

	private static Connection openConnection(ServiceRegistry registry, Map<String, Object> settings) {
		try {
			var driverClass = registry.requireService( ClassLoaderService.class )
					.<Driver>classForName( (String) settings.get( JdbcSettings.DRIVER ) );
			var driver = driverClass.getDeclaredConstructor().newInstance();
			return new GradleParallelTestingConnectionCreatorFactoryImpl().create(
					driver,
					registry,
					(String) settings.get( JdbcSettings.URL ),
					ConnectionProviderInitiator.getConnectionProperties( settings ),
					false,
					ConfigurationHelper.getInteger( JdbcSettings.ISOLATION, settings ),
					(String) settings.get( "hibernate.connection.init_sql" ),
					settings
			).createConnection();
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException( "Could not initialize independent JDBC driver", e );
		}
	}

	static void execute(Connection connection, String sql) throws SQLException {
		try ( var statement = connection.createStatement() ) {
			statement.execute( sql );
		}
	}

	static String scalar(Connection connection, String sql) throws SQLException {
		try ( var statement = connection.createStatement(); var results = statement.executeQuery( sql ) ) {
			if ( !results.next() ) {
				throw new SQLException( "No result for " + sql );
			}
			return results.getString( 1 );
		}
	}

	static String writeExpression(JdbcType type) {
		final var appender = new StringBuilderSqlAppender();
		type.appendWriteExpression( "?", null, appender, DialectContext.getDialect() );
		return appender.toString();
	}

	/// Render the descriptor's selection wrapper without maintaining a
	/// separate copy of its SQL in the low-level driver tests.
	static String readExpression(JdbcType type, String expression) {
		final var appender = new StringBuilderSqlAppender();
		final var walker = (SqlAstTranslator<?>) Proxy.newProxyInstance(
				TemporalPreservationJdbcSupport.class.getClassLoader(), new Class<?>[] { SqlAstTranslator.class },
				(proxy, method, arguments) -> {
					if ( method.getName().equals( "visitSelfRenderingExpression" ) ) {
						( (SelfRenderingExpression) arguments[0] ).renderToSql( appender, (SqlAstTranslator<?>) proxy, null );
						return null;
					}
					throw new UnsupportedOperationException( "Unexpected selection rendering: " + method.getName() );
				} );
		type.wrapTopLevelSelectionExpression( new SelfRenderingSqlFragmentExpression( expression, null ) ).accept( walker );
		return appender.toString();
	}
}
