package org.hibernate.boot.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.hibernate.HibernateException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.serial.internal.MappingModelGraphIndex;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.mapping.Column;
import org.hibernate.metamodel.internal.RuntimeMappingHandoff;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;
import org.hibernate.sql.ast.internal.encryption.JvmEncryption;

import static org.hibernate.engine.jdbc.env.JdbcMetadataOnBoot.DISALLOW;
import static org.hibernate.engine.jdbc.env.internal.JdbcEnvironmentInitiator.jdbcMetadataAccess;
import static org.hibernate.dialect.encryption.internal.EncryptionLogging.ENCRYPTION_LOGGER;

/// Collect encrypted attributes during binding. Initialize their SQL and derive
/// shared keys when building a session factory, before creating the runtime model.
public final class EncryptionIntegrator implements Integrator {
	/// Prepare runtime transformers from the explicit completed mapping declarations.
	public static Map<Class<? extends Extension>, Extension> prepare(
			MetadataImplementor metadata,
			RuntimeMappingHandoff handoff,
			Map<Class<? extends Extension>, Extension> bootstrapExtensions
	) {
		final var extensions = new HashMap<>( bootstrapExtensions );
		extensions.remove( EncryptionMetadata.class );
		final var encryption = new EncryptionMetadata();
		final var graph = MappingModelGraphIndex.from( metadata );
		final var remaining = new HashMap<>( handoff.encryptionDeclarations() );
		for ( var entry : graph.basicValuesByRole().entrySet().stream()
				.sorted( Comparator.comparing( item -> item.getKey().getFullPath() ) ).toList() ) {
			final var role = entry.getKey();
			final var values = entry.getValue();
			for ( var value : values ) {
				if ( value.getColumn() instanceof Column column
						&& column.getValueTransformer() instanceof EncryptionTransformer transformer ) {
					final var indexColumn = transformer.indexColumn();
					if ( value.getColumnSpan() != 1 || column.getIndexColumn() != indexColumn
							|| indexColumn != null && value.getColumnContainer().requireTable().getColumns().stream()
									.noneMatch( candidate -> candidate == indexColumn ) ) {
						throw new IllegalStateException( "Encryption application has a noncanonical index column for role " + role );
					}
					if ( ( value.getResolution().getJdbcType() instanceof JvmEncryption ) != transformer.isJvmEncryption() ) {
						throw new IllegalStateException( "Encryption JDBC type does not match mapping role " + role );
					}
					final var declaration = handoff.encryptionDeclarations().get( role );
					if ( !transformer.declaration().equals( declaration ) ) {
						throw new IllegalStateException( "Encryption declaration does not match mapping role " + role );
					}
					remaining.remove( role );
					encryption.transformers.add( transformer );
				}
			}
		}
		if ( !remaining.isEmpty() ) {
			throw new IllegalStateException( "Encryption declarations reference missing mappings: " + remaining.keySet() );
		}
		if ( !encryption.transformers.isEmpty() ) {
			extensions.put( EncryptionMetadata.class, new EncryptionMetadata( encryption.transformers ) );
		}
		return Map.copyOf( extensions );
	}

	private static final class EncryptionMetadata implements Extension {
		private final Set<EncryptionTransformer> transformers;

		private EncryptionMetadata() {
			transformers = new LinkedHashSet<>();
		}

		private EncryptionMetadata(Set<EncryptionTransformer> transformers) {
			this.transformers = Collections.unmodifiableSet( new LinkedHashSet<>( transformers ) );
		}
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
			ENCRYPTION_LOGGER.unableToVerifyEncryptionSettings( e );
			return;
		}
		try {
			check.execute( connection );
		}
		catch (SQLException e) {
			ENCRYPTION_LOGGER.unableToVerifyEncryptionSettings( e );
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
