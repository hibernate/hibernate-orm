package org.hibernate.orm.test.type.temporal.preservation;

import java.sql.Connection;
import java.sql.SQLException;
import java.lang.reflect.Proxy;
import java.util.TimeZone;

import org.hibernate.boot.MetadataSources;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.engine.jdbc.connections.internal.DriverManagerConnectionProvider;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.testing.util.ServiceRegistryUtil;

import static org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_HOLD;

/// Opens a private connection pool after selecting the JVM zone, so a reader
/// cannot reuse a writer's physical connection or driver initialization.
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
			builder.applySetting( JdbcSettings.CONNECTION_PROVIDER, DriverManagerConnectionProvider.class );
			builder.applySetting( JdbcSettings.POOL_SIZE, 1 );
			builder.applySetting( DriverManagerConnectionProvider.INITIAL_SIZE, 1 );
			builder.applySetting( JdbcSettings.AUTOCOMMIT, false );
			builder.applySetting( MappingSettings.TEMPORAL_PRESERVATION, true );
			builder.applySetting( "hibernate.hbm2ddl.auto", "none" );
			try ( var registry = builder.build();
					var factory = (SessionFactoryImplementor) new MetadataSources( registry )
							.buildMetadata().buildSessionFactory();
					var session = factory.withOptions().connectionHandlingMode( DELAYED_ACQUISITION_AND_HOLD ).openSession() ) {
				session.inTransaction( transaction -> session.doWork( connection -> {
					final String restore;
					if ( databaseZone != null ) {
						restore = scalar( connection, "select sessiontimezone from dual" );
						execute( connection, "alter session set time_zone = '" + databaseZone + "'" );
					}
					else {
						restore = null;
					}
					try {
						work.execute( connection, session.unwrap( SessionImplementor.class ) );
					}
					finally {
						if ( restore != null ) {
							execute( connection, "alter session set time_zone = '" + restore + "'" );
						}
					}
				} ) );
			}
		}
		finally {
			TimeZone.setDefault( original );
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
