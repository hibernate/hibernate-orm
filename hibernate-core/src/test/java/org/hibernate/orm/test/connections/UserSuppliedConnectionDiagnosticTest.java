package org.hibernate.orm.test.connections;

import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey("HHH-11940")
class UserSuppliedConnectionDiagnosticTest {
	@Test
	void missingConfigurationExplainsHowToSupplyConnections() {
		try ( var registry = new StandardServiceRegistryBuilder().clearSettings().build() ) {
			final var provider = registry.getService( ConnectionProvider.class );
			assertThat( provider ).isInstanceOf( UserSuppliedConnectionProviderImpl.class );
			assertThat( assertThrows( UnsupportedOperationException.class, provider::getConnection ) )
					.hasMessageContaining( JdbcSettings.JAKARTA_JDBC_URL )
					.hasMessageContaining( JdbcSettings.JAKARTA_JTA_DATASOURCE )
					.hasMessageContaining( JdbcSettings.JAKARTA_NON_JTA_DATASOURCE )
					.hasMessageContaining( JdbcSettings.CONNECTION_PROVIDER );
		}
	}
}
