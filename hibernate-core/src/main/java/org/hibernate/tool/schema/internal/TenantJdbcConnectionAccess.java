package org.hibernate.tool.schema.internal;

import java.sql.Connection;
import java.sql.SQLException;

import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.jdbc.connections.spi.MultiTenantConnectionProvider;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.tool.schema.spi.SchemaManagementException;

/// Schema tooling usually uses a bootstrap connection. For tenant data the
/// connection must come from the selected tenant's provider or data source.
final class TenantJdbcConnectionAccess implements JdbcConnectionAccess {
	private final Object tenant;
	private final MultiTenancy tenancy;
	private final MultiTenantConnectionProvider<Object> multi;
	private final ConnectionProvider provider;

	TenantJdbcConnectionAccess(ServiceRegistry registry, Object tenant) {
		this.tenant = tenant;
		tenancy = registry.requireService( MultiTenancy.class );
		multi = registry.getService( MultiTenantConnectionProvider.class );
		provider = multi == null ? registry.requireService( ConnectionProvider.class ) : null;
	}

	@Override
	public Connection obtainConnection() throws SQLException {
		if ( multi != null ) {
			return multi.getConnection( tenant );
		}
		final var sources = tenancy.getTenantDataSourceMapper();
		final var credentials = tenancy.getTenantCredentialsMapper();
		if ( sources == null ) {
			return credentials == null ? provider.getConnection()
					: provider.getConnection( credentials.user( tenant ), credentials.password( tenant ) );
		}
		final var source = sources.dataSourceName( tenant );
		if ( source == null ) {
			throw new SchemaManagementException( "Tenant data source name cannot be null" );
		}
		return credentials == null ? provider.getConnection( source )
				: provider.getConnection( source, credentials.user( tenant ), credentials.password( tenant ) );
	}

	boolean handlesConnectionSchema() {
		return multi == null ? provider.handlesConnectionSchema() : multi.handlesConnectionSchema();
	}

	@Override
	public void releaseConnection(Connection connection) throws SQLException {
		if ( multi == null ) {
			provider.closeConnection( connection );
		}
		else {
			multi.releaseConnection( tenant, connection );
		}
	}

	@Override
	public boolean supportsAggressiveRelease() {
		return false;
	}
}
