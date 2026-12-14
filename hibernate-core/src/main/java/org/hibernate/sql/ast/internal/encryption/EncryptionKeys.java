package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Nullable;

import org.hibernate.LockMode;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.engine.spi.SessionFactoryImplementor;

/// Shared key material derived once per session factory. Requests for
/// tenant-specific keys are resolved by the session executing the statement.
public final class EncryptionKeys {
	public record Request(String entityName, String context, KeyMaterial material, boolean secondary) {
		Request alternate() {
			return new Request( entityName, context, material, true );
		}
	}

	public static final EncryptionKeys NONE = new EncryptionKeys( Map.of(), Set.of(), Set.of(), false );

	private final Map<Request, Object> shared;
	private final Set<String> tenantEntities;
	private final Set<String> tenantSuperclasses;

	// Tenants sharing a schema also share its coordination row.
	private final Rotation rotation = new Rotation();
	private final @Nullable Map<String, Rotation> tenantRotations;

	private EncryptionKeys(
			Map<Request, Object> shared,
			Set<String> tenantEntities,
			Set<String> tenantSuperclasses,
			boolean separateSchemas
	) {
		this.shared = shared;
		this.tenantEntities = tenantEntities;
		this.tenantSuperclasses = tenantSuperclasses;
		tenantRotations = separateSchemas ? new ConcurrentHashMap<>() : null;
	}

	public static Set<Request> initialize(SessionFactoryImplementor factory, Set<EncryptionTransformer> transformers) {
		if ( transformers.isEmpty() ) {
			return Set.of();
		}
		final var versions = new KeyVersions( factory.getServiceRegistry().requireService( KeyManagementService.class ) );
		final var dialect = factory.getJdbcServices().getDialect();
		final var requests = new HashSet<Request>();
		for ( var transformer : transformers ) {
			requests.addAll( transformer.initialize( dialect, factory.getTypeConfiguration(), versions ) );
		}
		return requests;
	}

	public static EncryptionKeys create(SessionFactoryImplementor factory, Set<Request> requests) {
		if ( requests.isEmpty() ) {
			return NONE;
		}
		final var kms = factory.getServiceRegistry().requireService( KeyManagementService.class );
		final var options = factory.getSessionFactoryOptions();
		final boolean allTenantSpecific = options.isMultiTenancyEnabled() || options.getTenantSchemaMapper() != null;
		final var shared = new HashMap<Request, Object>();
		final var tenantEntities = new HashSet<String>();
		final var tenantSuperclasses = new HashSet<String>();
		DerivedKeys key = null;
		for ( var request : requests ) {
			final var entity = factory.getMappingMetamodel().getEntityDescriptor( request.entityName() );
			if ( entity.getTenantIdMapping() != null ) {
				// Bulk mutations of a subclass also affect inherited encrypted attributes.
				if ( tenantEntities.add( request.entityName() ) ) {
					tenantEntities.addAll( entity.getSubclassEntityNames() );
					// Updates are polymorphic, but inserts only target the named entity.
					for ( var type = entity.getSuperMappingType(); type != null; type = type.getSuperMappingType() ) {
						if ( type.getTenantIdMapping() != null ) {
							tenantSuperclasses.add( type.getEntityName() );
						}
					}
				}
			}
			else if ( !allTenantSpecific ) {
				if ( key == null ) {
					key = new DerivedKeys( kms, null );
				}
				shared.put( request, key.material( request ) );
			}
		}
		return new EncryptionKeys(
				shared,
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

	static final class Rotation {
		private volatile boolean initialized;
		private volatile boolean switched;

		boolean useNextKey(Connection connection, SessionFactoryImplementor factory) throws SQLException {
			if ( switched ) {
				return true;
			}
			final var context = factory.getSqlStringGenerationContext();
			final var versions = new KeyVersions( factory.getServiceRegistry().requireService( KeyManagementService.class ) );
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

	@Nullable Object get(Request request) {
		return shared.get( request );
	}
}
