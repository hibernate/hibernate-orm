package org.hibernate.sql.ast.internal.encryption;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.encryption.internal.KeySource;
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
	private final EncryptionPlan plan;
	private final @Nullable VersionedEncryptionOperations sharedOperations;

	// Tenants sharing a schema also share its coordination row.
	private final Rotation rotation = new Rotation();
	private final @Nullable Map<String, Rotation> tenantRotations;

	public EncryptionKeys(SessionFactoryImplementor factory, EncryptionPlan plan) {
		this.plan = plan;
		access = (KeySource.Access) KEY_ACCESS.get( factory.getServiceRegistry().requireService( KeySource.class ) );
		sharedOperations = plan.sharedContexts.isEmpty() ? null : access.open( plan.versions, null, plan.sharedContexts );
		tenantRotations = plan.separateSchemas ? new ConcurrentHashMap<>() : null;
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
				KeyRotationPhase.initialize( connection, context, plan.versions );
			}
			return KeyRotationPhase.resolve( connection, context, plan.versions, LockMode.PESSIMISTIC_READ )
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

	record AttributeOperations(int slot, VersionedEncryptionOperations operations) {}

	static AttributeOperations operations(
			SharedSessionContractImplementor session,
			EncryptionTransformer transformer
	) {
		// Only Hibernate sessions have a validated tenant and a factory fixed at construction.
		if ( !(session instanceof SessionImpl || session instanceof StatelessSessionImpl) ) {
			throw new HibernateException( "Encrypted attributes require a Hibernate session" );
		}
		session.checkOpen();
		final var keys = session.getFactory().getExtension( EncryptionKeys.class );
		assert keys != null;
		final var attribute = keys.plan.attribute( transformer );
		final var operations = attribute.tenantSpecific()
				? SessionEncryptionKeys.get( session ).operations( session, () -> keys.tenantOperations( session ) )
				: keys.sharedOperations;
		return new AttributeOperations( attribute.slot(), operations );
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
		return access.open( plan.versions, tenant, plan.tenantContexts );
	}
}
