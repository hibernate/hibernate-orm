package org.hibernate.boot.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Set;

import org.hibernate.HibernateException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;

import static org.hibernate.engine.jdbc.JdbcLogging.JDBC_LOGGER;
import static org.hibernate.engine.jdbc.env.JdbcMetadataOnBoot.DISALLOW;
import static org.hibernate.engine.jdbc.env.internal.JdbcEnvironmentInitiator.jdbcMetadataAccess;

/// Collect encrypted attributes during binding. Initialize their SQL and derive
/// shared keys when building a session factory, before creating the runtime model.
public final class EncryptionIntegrator implements Integrator {
	private static final class EncryptionMetadata implements Extension {
		// A second factory built from this metadata must assign the same JVM slots.
		private final Set<EncryptionTransformer> transformers = new LinkedHashSet<>();
	}

	public static void registerTransformer(BootstrapContext context, EncryptionTransformer transformer) {
		context.getOrCreateExtension( EncryptionMetadata.class, EncryptionMetadata::new )
				.transformers.add( transformer );
	}

	@Override
	public void integrate(Metadata metadata, Context context, SessionFactoryImplementor factory) {
		final var encryption = context.getExtension( EncryptionMetadata.class );
		if ( encryption != null ) {
			factory.getOrCreateExtension(
					EncryptionKeys.class,
					() -> EncryptionKeys.create( metadata, factory, encryption.transformers )
			);
			if ( encryption.transformers.stream().anyMatch( transformer -> transformer.jvm() == null ) ) {
				checkConnection( factory );
			}
		}
	}

	// Report JDBC failures, but propagate a mapping error raised by the dialect.
	private static void checkConnection(SessionFactoryImplementor factory) {
		final var jdbcServices = factory.getJdbcServices();
		final var check = jdbcServices.getDialect().getEncryptionSupport().getConnectionCheck();
		if ( check == null || jdbcMetadataAccess( factory.getProperties() ) == DISALLOW ) {
			return;
		}
		final var access = jdbcServices.getBootstrapJdbcConnectionAccess();
		final Connection connection;
		try {
			connection = access.obtainConnection();
		}
		catch (SQLException | HibernateException e) {
			JDBC_LOGGER.couldNotCheckEncryptionSettings( e );
			return;
		}
		try {
			check.execute( connection );
		}
		catch (SQLException e) {
			JDBC_LOGGER.couldNotCheckEncryptionSettings( e );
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
