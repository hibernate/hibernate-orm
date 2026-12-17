package org.hibernate.test.ucp;

import java.util.Properties;

import oracle.ucp.jdbc.PoolDataSource;
import oracle.ucp.jdbc.PoolDataSourceFactory;
import org.hibernate.ucp.internal.UCPConnectionProvider;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Checks the documented UCP driver-property representation without an Oracle server.
///
/// @author Steve Ebersole
@BaseUnitTest
public class DatabaseAccessUcpTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21470")
	void driverProperties() throws Exception {
		// tag::database-ucp-properties[]
		String connectionProperties = "{oracle.jdbc.implicitStatementCacheSize=50, defaultRowPrefetch=20}";
		// end::database-ucp-properties[]
		var properties = configure( "connectionProperties", connectionProperties ).getConnectionProperties();
		assertThat( properties.getProperty( "oracle.jdbc.implicitStatementCacheSize" ) ).isEqualTo( "50" );
		assertThat( properties.getProperty( "defaultRowPrefetch" ) ).isEqualTo( "20" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21470")
	void propertyValuesContainingEquals() throws Exception {
		var dataSource = configure(
				"connectionProperties",
				"{oracle.jdbc.sessionFixUpParams=CURSOR_BIND_CAPTURE_DESTINATION=off, defaultRowPrefetch=20}"
		);
		var properties = dataSource.getConnectionProperties();
		assertThat( properties.getProperty( "oracle.jdbc.sessionFixUpParams" ) )
				.isEqualTo( "CURSOR_BIND_CAPTURE_DESTINATION=off" );
		assertThat( properties.getProperty( "defaultRowPrefetch" ) ).isEqualTo( "20" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21470")
	void emptyPropertyValue() throws Exception {
		var dataSource = configure( "connectionFactoryProperties", "{connectionLabel=}" );
		assertThat( dataSource.getConnectionFactoryProperties().getProperty( "connectionLabel" ) ).isEmpty();
	}

	private static PoolDataSource configure(String name, String value) throws Exception {
		var provider = new UCPConnectionProvider();
		var settings = new Properties();
		settings.setProperty( name, value );
		var dataSource = PoolDataSourceFactory.getPoolDataSource();
		// Exercise Hibernate's configuration path without starting a pool or contacting Oracle.
		var configure = UCPConnectionProvider.class.getDeclaredMethod(
				"configureDataSource",
				PoolDataSource.class,
				Properties.class
		);
		configure.setAccessible( true );
		configure.invoke( provider, dataSource, settings );
		return dataSource;
	}
}
