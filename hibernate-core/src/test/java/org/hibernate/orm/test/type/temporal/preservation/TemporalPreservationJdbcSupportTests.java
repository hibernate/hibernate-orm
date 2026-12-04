package org.hibernate.orm.test.type.temporal.preservation;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.TimeZone;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Verifies ownership of independent driver connections on success and failure.
///
/// @author Steve Ebersole
@RequiresDialect(H2Dialect.class)
@RequiresDialect(OracleDialect.class)
class TemporalPreservationJdbcSupportTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void closesIndependentPhysicalConnections() throws Exception {
		var original = TimeZone.getDefault();
		var connections = new ArrayList<Connection>();
		for ( var zone : TemporalPreservationJdbcSupport.ZONES ) {
			TemporalPreservationJdbcSupport.inConnection( zone, null, (connection, options) -> {
				assertThat( TimeZone.getDefault().getID() ).isEqualTo( zone );
				assertThat( connection.isClosed() ).isFalse();
				assertThat( connection.getAutoCommit() ).isFalse();
				assertThat( options.getSessionFactory().getSessionFactoryOptions().isTemporalPreservationEnabled() ).isTrue();
				assertThat( options.getSessionFactory().getServiceRegistry().getService( ConnectionProvider.class ) )
						.isInstanceOf( UserSuppliedConnectionProviderImpl.class );
				assertThat( connections ).noneMatch( previous -> previous == connection );
				connections.add( connection );
			} );
			assertThat( connections.get( connections.size() - 1 ).isClosed() ).isTrue();
			assertThat( TimeZone.getDefault() ).isEqualTo( original );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void closesPhysicalConnectionAndRestoresZoneWhenWorkFails() throws Exception {
		var original = TimeZone.getDefault();
		var failure = new AssertionError( "deliberate work failure" );
		var connections = new ArrayList<Connection>();
		assertThatThrownBy( () -> TemporalPreservationJdbcSupport.inConnection(
				"Pacific/Chatham",
				null,
				(connection, options) -> {
					connections.add( connection );
					throw failure;
				}
		) ).isSameAs( failure );
		assertThat( connections ).hasSize( 1 );
		assertThat( connections.get( 0 ).isClosed() ).isTrue();
		assertThat( TimeZone.getDefault() ).isEqualTo( original );
	}
}
