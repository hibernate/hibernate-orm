package org.hibernate.encryption.internal;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.SharedSessionContract;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.SessionImpl;
import org.hibernate.internal.StatelessSessionImpl;

/// Shared key material derived once per session factory. Requests for
/// tenant-specific keys are resolved by the session executing the statement.
public final class EncryptionKeys implements Extension {
	private static final @Nonnull VarHandle KEY_ACCESS;

	static {
		try {
			KEY_ACCESS = MethodHandles.privateLookupIn( KeySource.class, MethodHandles.lookup() )
					.findVarHandle( KeySource.class, "access", KeySource.Access.class );
		}
		catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError( e );
		}
	}

	private final @Nonnull KeySource.Access access;
	private final @Nonnull EncryptionPlan plan;
	private final @Nullable VersionedEncryptionOperations sharedOperations;

	// Tenants sharing a schema also share its coordination row.
	private final @Nonnull Rotation rotation = new Rotation();
	private final @Nullable Map<String, Rotation> tenantRotations;

	public EncryptionKeys(@Nonnull SessionFactoryImplementor factory, @Nonnull EncryptionPlan plan) {
		this.plan = plan;
		access = (KeySource.Access)
				KEY_ACCESS.get( factory.getServiceRegistry().requireService( KeySource.class ) );
		sharedOperations = plan.sharedContexts.isEmpty() ? null
				: access.forSharedData().open( plan.versions, plan.sharedContexts );
		tenantRotations = plan.separateSchemas ? new ConcurrentHashMap<>() : null;
	}

	@Nonnull Rotation rotation(@Nullable String tenant) {
		return tenantRotations == null || tenant == null
				? rotation
				: tenantRotations.computeIfAbsent( tenant, key -> new Rotation() );
	}

	final class Rotation {
		private volatile boolean initialized;
		private volatile boolean switched;

		boolean useNextKey(@Nonnull Connection connection, @Nonnull SessionFactoryImplementor factory)
				throws SQLException {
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

	enum Binding {
		CIPHERTEXT, WRITE_INDEX, CURRENT_INDEX, NEXT_INDEX
	}

	/// Operations for one attribute in the session executing the statement.
	static final class AttributeOperations {
		private final @Nonnull SharedSessionContractImplementor session;
		private final int slot;
		private final @Nonnull VersionedEncryptionOperations keys;

		private AttributeOperations(
				@Nonnull SharedSessionContractImplementor session,
				int slot,
				@Nonnull VersionedEncryptionOperations keys
		) {
			this.session = session;
			this.slot = slot;
			this.keys = keys;
		}

		@Nonnull byte[] decrypt(@Nonnull byte[] stored) {
			return keys.decrypt( slot, stored );
		}

		// Cache puts can occur on a read outside a transaction. Use the newest
		// configured key without consulting or locking the database rotation row.
		@Nullable byte[] encryptForCache(@Nullable byte[] value) {
			return forCache().encrypt( slot, value );
		}

		@Nullable byte[] cacheIndex(@Nullable byte[] value) {
			return forCache().index( slot, value );
		}

		private @Nonnull EncryptionOperations forCache() {
			return keys.hasNext() ? keys.next() : keys.current();
		}

		@Nullable byte[] transform(
				@Nonnull Binding binding,
				@Nullable byte[] plaintext,
				@Nonnull PreparedStatement statement
		) throws SQLException {
			return switch ( binding ) {
				case CIPHERTEXT -> forWrite( statement ).encrypt( slot, plaintext );
				case WRITE_INDEX -> forWrite( statement ).index( slot, plaintext );
				case CURRENT_INDEX -> keys.current().index( slot, plaintext );
				case NEXT_INDEX -> keys.next().index( slot, plaintext );
			};
		}

		// The ciphertext and its permanent index must use the same key throughout the transaction.
		private @Nonnull EncryptionOperations forWrite(@Nonnull PreparedStatement statement) throws SQLException {
			return keys.hasNext()
					&& SessionEncryptionKeys.get( session ).useNextKey( statement.getConnection(), session )
					? keys.next()
					: keys.current();
		}
	}

	static @Nonnull AttributeOperations operations(
			@Nullable SharedSessionContract contract,
			@Nonnull EncryptionMapping mapping
	) {
		// Only Hibernate sessions have a validated tenant and a factory fixed at construction.
		if ( !(contract instanceof SharedSessionContractImplementor session)
				|| !(session instanceof SessionImpl || session instanceof StatelessSessionImpl) ) {
			throw new HibernateException( "Encrypted attributes require a Hibernate session" );
		}
		session.checkOpen();
		final var keys = session.getFactory().getExtension( EncryptionKeys.class );
		assert keys != null;
		final var attribute = keys.plan.attribute( mapping );
		final var operations = attribute.tenantSpecific()
				? SessionEncryptionKeys.get( session ).operations( session, () -> keys.tenantOperations( session ) )
				: keys.sharedOperations;
		return new AttributeOperations( session, attribute.slot(), operations );
	}

	private @Nonnull VersionedEncryptionOperations tenantOperations(
			@Nonnull SharedSessionContractImplementor session
	) {
		if ( session.isRootTenant() ) {
			throw new HibernateException( "A root tenant cannot access tenant-specific @Encrypted attributes" );
		}
		// A mapped identifier may have changed since the session was opened.
		final var factory = session.getFactory();
		return access.forTenant(
				session.getTenantIdentifierValue(),
				factory.getCurrentTenantIdentifierResolver(),
				factory.getTenantIdentifierJavaType()
		).open( plan.versions, plan.tenantContexts );
	}
}
