package org.hibernate.boot.internal;

import java.sql.Connection;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;

import org.hibernate.HibernateException;
import org.hibernate.SessionFactory;
import org.hibernate.SessionFactoryObserver;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.spi.SessionFactoryImplementor;

import static org.hibernate.engine.jdbc.env.JdbcMetadataOnBoot.DISALLOW;
import static org.hibernate.engine.jdbc.env.internal.JdbcEnvironmentInitiator.jdbcMetadataAccess;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// Checks, when a [SessionFactory] whose mapping has encrypted attributes is
/// created, that the database supports encryption as required by the
/// [EncryptionSupport][org.hibernate.dialect.encryption.spi.EncryptionSupport]
/// of the dialect, unless access to the database during bootstrap is
/// disallowed. A failure to obtain a connection, or to query the database,
/// is ignored.
///
/// @see org.hibernate.dialect.encryption.spi.EncryptionSupport#checkConnection
class SessionFactoryObserverForEncryption implements SessionFactoryObserver {
	@Override
	public void sessionFactoryCreated(@Nonnull SessionFactory factory) {
		final var sessionFactory = (SessionFactoryImplementor) factory;
		final var settings =
				sessionFactory.getServiceRegistry().requireService( ConfigurationService.class ).getSettings();
		if ( jdbcMetadataAccess( settings ) != DISALLOW ) {
			final var jdbcServices = sessionFactory.getJdbcServices();
			// The binder rejects encrypted attributes when there is no support
			final var support = castNonNull( jdbcServices.getDialect().getEncryptionSupport() );
			final var access = jdbcServices.getBootstrapJdbcConnectionAccess();
			final Connection connection;
			try {
				connection = access.obtainConnection();
			}
			catch (SQLException | HibernateException e) {
				// The database cannot be checked
				return;
			}
			try {
				support.checkConnection( connection );
			}
			catch (SQLException e) {
				// The database cannot be checked
			}
			finally {
				try {
					access.releaseConnection( connection );
				}
				catch (SQLException ignored) {
				}
			}
		}
	}
}
