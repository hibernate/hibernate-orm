package org.hibernate.engine.jdbc.connections.internal;

import java.sql.Connection;

import jakarta.annotation.Nonnull;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.service.UnknownUnwrapTypeException;

/**
 * An implementation of the {@link ConnectionProvider} interface that simply throws an
 * exception when a connection is requested, the assumption being that the application
 * is responsible for handing the connection to use to the session.
 *
 * @author Gavin King
 * @author Steve Ebersole
 */
public class UserSuppliedConnectionProviderImpl implements ConnectionProvider {

	private static final String APPLICATION_SUPPLIED_CONNECTION_ERROR =
			"""
			No source of JDBC connections \
			(set 'jakarta.persistence.jdbc.url', 'jakarta.persistence.jtaDataSource', \
			'jakarta.persistence.nonJtaDataSource', or 'hibernate.connection.provider_class', \
			or supply a connection when opening the session)\
			""";

	@Override
	public boolean isUnwrappableAs(@Nonnull Class<?> unwrapType) {
		return unwrapType.isAssignableFrom( UserSuppliedConnectionProviderImpl.class );
	}

	@Override
	public <T> T unwrap(@Nonnull Class<T> unwrapType) {
		if ( unwrapType.isAssignableFrom( UserSuppliedConnectionProviderImpl.class ) ) {
			return unwrapType.cast( this );
		}
		else {
			throw new UnknownUnwrapTypeException( unwrapType );
		}
	}

	@Override
	@Nonnull
	public Connection getConnection() {
		throw new UnsupportedOperationException( APPLICATION_SUPPLIED_CONNECTION_ERROR );
	}

	@Override
	public void closeConnection(@Nonnull Connection connection) {
		throw new UnsupportedOperationException( APPLICATION_SUPPLIED_CONNECTION_ERROR );
	}

	@Override
	public boolean supportsAggressiveRelease() {
		return false;
	}
}
