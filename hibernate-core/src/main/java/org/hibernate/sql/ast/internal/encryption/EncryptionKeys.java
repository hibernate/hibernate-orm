package org.hibernate.sql.ast.internal.encryption;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.internal.VersionedEncryptionOperations;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.SessionImpl;
import org.hibernate.internal.StatelessSessionImpl;

/// Shared key material derived once per session factory. Requests for
/// tenant-specific keys are resolved by the session executing the statement.
public final class EncryptionKeys implements Extension {
	private static final VarHandle KEY_ACCESS;

	static {
		try {
			KEY_ACCESS = MethodHandles.privateLookupIn( KeySource.class, MethodHandles.lookup() )
					.findVarHandle( KeySource.class, "access", KeySource.Access.class );
		}
		catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError( e );
		}
	}

	private final KeySource.Access access;
	private final KeyVersions versions;
	private final @Nullable VersionedEncryptionOperations sharedOperations;
	private final List<String> tenantContexts;
	private final Set<String> tenantEntities;
	private final Set<String> tenantSuperclasses;

	// Tenants sharing a schema also share its coordination row.
	private final Rotation rotation = new Rotation();
	private final @Nullable Map<String, Rotation> tenantRotations;

	private EncryptionKeys(
			KeySource.Access access,
			KeyVersions versions,
			@Nullable VersionedEncryptionOperations sharedOperations,
			List<String> tenantContexts,
			Set<String> tenantEntities,
			Set<String> tenantSuperclasses,
			boolean separateSchemas
	) {
		this.access = access;
		this.versions = versions;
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
		if ( versions.next() != null && dialect.getKeyRotationSupport() == null ) {
			throw new MappingException( "Key rotation is not supported by " + dialect );
		}
		final var options = factory.getSessionFactoryOptions();
		final boolean allTenantSpecific = options.isMultiTenancyEnabled() || options.getTenantSchemaMapper() != null;
		final var tenantEntities = new HashSet<String>();
		final var tenantSuperclasses = new HashSet<String>();
		for ( var transformer : transformers ) {
			final var entity = metadata.getEntityBinding( transformer.entityName() );
			final var contexts = allTenantSpecific || entity.getTenantIdProperty() != null
					? tenantContexts : sharedContexts;
			transformer.initialize( dialect, factory.getTypeConfiguration(), versions, contexts );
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
		}
		final var access = (KeySource.Access) KEY_ACCESS.get( source );
		final var operations = sharedContexts.isEmpty() ? null : access.open(
				versions,
				null,
				List.copyOf( sharedContexts.keySet() )
		);
		return new EncryptionKeys(
				access,
				versions,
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

	static VersionedEncryptionOperations operations(
			SharedSessionContractImplementor session,
			String entityName
	) {
		// Only Hibernate sessions have a validated tenant and a factory fixed at construction.
		if ( !(session instanceof SessionImpl || session instanceof StatelessSessionImpl) ) {
			throw new HibernateException( "Encrypted attributes require a Hibernate session" );
		}
		session.checkOpen();
		final var keys = session.getFactory().getExtension( EncryptionKeys.class );
		assert keys != null;
		return keys.tenantRotations != null || keys.tenantEntities.contains( entityName )
				? SessionEncryptionKeys.get( session ).operations( session, () -> keys.tenantOperations( session ) )
				: keys.sharedOperations;
	}

	private VersionedEncryptionOperations tenantOperations(SharedSessionContractImplementor session) {
		final var id = session.getTenantIdentifierValue();
		final var factory = session.getFactory();
		// A mapped tenant identifier may be mutable. Recheck it on first use,
		// before requesting either version of the tenant key.
		final var resolver = factory.getCurrentTenantIdentifierResolver();
		if ( session.isRootTenant() || resolver != null && id != null && resolver.isRoot( id ) ) {
			throw new HibernateException( "A root tenant cannot access tenant-specific @Encrypted attributes" );
		}
		if ( id != null ) {
			access.validateTenant( id, resolver );
		}
		final var tenant = id == null ? null : factory.getTenantIdentifierJavaType().toString( id );
		if ( tenant == null ) {
			throw new HibernateException( "Tenant-specific encryption requires a tenant identifier" );
		}
		return access.open( versions, tenant, tenantContexts );
	}
}
