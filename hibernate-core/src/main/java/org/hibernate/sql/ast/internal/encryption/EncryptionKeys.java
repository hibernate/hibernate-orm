package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Nullable;

import org.hibernate.LockMode;
import org.hibernate.boot.Metadata;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.EncryptionOperations;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

/// Shared key material derived once per session factory. Requests for
/// tenant-specific keys are resolved by the session executing the statement.
public final class EncryptionKeys implements Extension {
	public record Request(String entityName, String context, KeyMaterial material, boolean secondary) {
		Request alternate() {
			return new Request( entityName, context, material, true );
		}
	}

	private final KeyVersions versions;
	private final Map<Request, Object> shared;
	private final @Nullable EncryptionOperations[] sharedOperations;
	private final List<String> tenantContexts;
	private final Set<String> tenantEntities;
	private final Set<String> tenantSuperclasses;

	// Tenants sharing a schema also share its coordination row.
	private final Rotation rotation = new Rotation();
	private final @Nullable Map<String, Rotation> tenantRotations;

	private EncryptionKeys(
			KeyVersions versions,
			Map<Request, Object> shared,
			@Nullable EncryptionOperations[] sharedOperations,
			List<String> tenantContexts,
			Set<String> tenantEntities,
			Set<String> tenantSuperclasses,
			boolean separateSchemas
	) {
		this.versions = versions;
		this.shared = shared;
		this.sharedOperations = sharedOperations;
		this.tenantContexts = tenantContexts;
		this.tenantEntities = tenantEntities;
		this.tenantSuperclasses = tenantSuperclasses;
		tenantRotations = separateSchemas ? new ConcurrentHashMap<>() : null;
	}

	public static EncryptionKeys create(
			Metadata metadata,
			SessionFactoryImplementor factory,
			Set<EncryptionTransformer> transformers
	) {
		final var source = factory.getServiceRegistry().requireService( KeySource.class );
		final var versions = source.versions();
		final var sharedContexts = new LinkedHashMap<String, Integer>();
		final var tenantContexts = new LinkedHashMap<String, Integer>();
		final var dialect = factory.getJdbcServices().getDialect();
		final var options = factory.getSessionFactoryOptions();
		final boolean allTenantSpecific = options.isMultiTenancyEnabled() || options.getTenantSchemaMapper() != null;
		final var tenantEntities = new HashSet<String>();
		final var tenantSuperclasses = new HashSet<String>();
		DerivedKeys shared = null;
		for ( var transformer : transformers ) {
			final var entity = metadata.getEntityBinding( transformer.entityName() );
			final var contexts = allTenantSpecific || entity.getTenantIdProperty() != null
					? tenantContexts : sharedContexts;
			final var requests = transformer.initialize(
					dialect,
					factory.getTypeConfiguration(),
					versions,
					contexts,
					metadata.getDatabase().getJdbcEnvironment().getIdentifierHelper().getPhysicalNameFactory()
			);
			if ( entity.getTenantIdProperty() != null ) {
				// Bulk mutations of a subclass also affect inherited encrypted attributes.
				if ( tenantEntities.add( entity.getEntityName() ) ) {
					for ( var subclass : entity.getSubclasses() ) {
						tenantEntities.add( subclass.getEntityName() );
					}
					// Updates are polymorphic, but inserts only target the named entity.
					for ( var type = entity.getSuperclass(); type != null; type = type.getSuperclass() ) {
						if ( type.getTenantIdProperty() != null ) {
							tenantSuperclasses.add( type.getEntityName() );
						}
					}
				}
			}
			else if ( transformer.jvm() == null && !allTenantSpecific ) {
				if ( shared == null ) {
					shared = new DerivedKeys( source, versions, null );
				}
				for ( var request : requests ) {
					shared.material( request );
				}
			}
		}
		final var operations = sharedContexts.isEmpty() ? null : source.open(
				versions,
				null,
				dialect.getEncryptionSupport().getCiphertextFormat(),
				List.copyOf( sharedContexts.keySet() )
		);
		return new EncryptionKeys(
				versions,
				shared == null ? Map.of() : shared.snapshot(),
				operations,
				List.copyOf( tenantContexts.keySet() ),
				Set.copyOf( tenantEntities ),
				Set.copyOf( tenantSuperclasses ),
				allTenantSpecific
		);
	}

	/// Can this mutation affect tenant-specific encrypted attributes?
	public boolean requiresTenantValidation(String entityName, boolean polymorphic) {
		return tenantEntities.contains( entityName ) || polymorphic && tenantSuperclasses.contains( entityName );
	}

	Rotation rotation(@Nullable String tenant) {
		return tenantRotations == null || tenant == null
				? rotation
				: tenantRotations.computeIfAbsent( tenant, key -> new Rotation() );
	}

	final class Rotation {
		private volatile boolean initialized;
		private volatile boolean switched;

		boolean useNextKey(Connection connection, SessionFactoryImplementor factory) throws SQLException {
			if ( switched ) {
				return true;
			}
			final var context = factory.getSqlStringGenerationContext();
			if ( !initialized ) {
				KeyRotationPhase.initialize( connection, context, versions );
			}
			return KeyRotationPhase.resolve( connection, context, versions, LockMode.PESSIMISTIC_READ )
					!= KeyRotationPhase.PREPARED;
		}

		// A late callback from a PREPARED writer must never undo the switch.
		void afterCommit(boolean next) {
			if ( !initialized ) {
				initialized = true;
			}
			if ( next && !switched ) {
				switched = true;
			}
		}
	}

	static EncryptionOperations[] operations(
			SharedSessionContractImplementor session,
			String entityName,
			CiphertextFormat format
	) {
		final var keys = session.getFactory().getExtension( EncryptionKeys.class );
		assert keys != null;
		return keys.tenantRotations != null || keys.tenantEntities.contains( entityName )
				? SessionEncryptionKeys.get( session ).operations( session, keys.versions, format, keys.tenantContexts )
				: keys.sharedOperations;
	}

	static Object resolve(SharedSessionContractImplementor session, Request request) {
		final var keys = session.getFactory().getExtension( EncryptionKeys.class );
		assert keys != null;
		final var value = keys.shared.get( request );
		return value != null ? value
				: SessionEncryptionKeys.get( session ).tenantKey( session, keys.versions ).material( request );
	}
}
