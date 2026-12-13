package org.hibernate.sql.ast.internal.encryption;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Nullable;

import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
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

	// Only the version assignment is stable for the lifetime of the factory.
	// Tenants sharing a schema also share its coordination row.
	private final @Nullable Set<String> initializedTenants;
	private volatile boolean rotationInitialized;

	private EncryptionKeys(
			Map<Request, Object> shared,
			Set<String> tenantEntities,
			Set<String> tenantSuperclasses,
			boolean separateSchemas
	) {
		this.shared = shared;
		this.tenantEntities = tenantEntities;
		this.tenantSuperclasses = tenantSuperclasses;
		initializedTenants = separateSchemas ? ConcurrentHashMap.newKeySet() : null;
	}

	public static Set<Request> initialize(SessionFactoryImplementor factory, Set<EncryptionTransformer> transformers) {
		if ( transformers.isEmpty() ) {
			return Set.of();
		}
		final var versions = new KeyVersions( factory.getServiceRegistry().requireService( EncryptionKeyProvider.class ) );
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
		final var provider = factory.getServiceRegistry().requireService( EncryptionKeyProvider.class );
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
					key = new DerivedKeys( provider, null );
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

	boolean isRotationInitialized(@Nullable String tenant) {
		return initializedTenants == null || tenant == null
				? rotationInitialized
				: initializedTenants.contains( tenant );
	}

	void rotationInitialized(@Nullable String tenant) {
		if ( initializedTenants == null || tenant == null ) {
			rotationInitialized = true;
		}
		else {
			initializedTenants.add( tenant );
		}
	}

	@Nullable Object get(Request request) {
		return shared.get( request );
	}
}
