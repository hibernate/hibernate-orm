package org.hibernate.encryption.internal;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.service.Service;
import org.hibernate.type.descriptor.java.JavaType;

/// Bind the key manager to handles which return only versions or operations.
public final class KeySource implements Service {
	private static final @Nonnull MethodHandle VERSIONS;
	private static final @Nonnull MethodHandle REQUEST;

	static {
		try {
			final var lookup = MethodHandles.lookup();
			final var constructor = MethodType.methodType( void.class, KeyManager.class );
			VERSIONS = lookup.findConstructor( KeyVersions.class, constructor );
			final var signature = MethodType.methodType(
					EncryptionOperations.class,
					KeyManager.class,
					String.class,
					int.class,
					List.class
			);
			REQUEST = MethodHandles.privateLookupIn( KeyRequest.class, lookup )
					.findStatic( KeyRequest.class, "request", signature );
		}
		catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError( e );
		}
	}

	private final @Nonnull Access access;
	private final @Nonnull MethodHandle versions;
	private final @Nonnull MethodHandle request;

	public KeySource(
			@Nonnull KeyManager keyManager,
			@Nullable CurrentTenantIdentifierResolver<Object> resolver
	) {
		access = new Access( resolver );
		versions = VERSIONS.bindTo( keyManager );
		request = REQUEST.bindTo( keyManager );
	}

	// Take a fresh snapshot for each factory or standalone rotation.
	public @Nonnull KeyVersions versions() {
		try {
			return (KeyVersions) versions.invokeExact();
		}
		catch (RuntimeException | Error e) {
			throw e;
		}
		catch (Throwable e) {
			throw new HibernateException( "Could not determine encryption key versions", e );
		}
	}

	private @Nonnull EncryptionOperations request(
			@Nullable String tenant,
			int version,
			@Nonnull List<String> contexts
	) {
		try {
			return (EncryptionOperations) request.invokeExact( tenant, version, contexts );
		}
		catch (RuntimeException | Error e) {
			throw e;
		}
		catch (Throwable e) {
			throw new HibernateException( "Could not request an encryption key", e );
		}
	}

	// Only the mapping and schema tooling obtain this object. The service
	// registry exposes versions, never a way to request arbitrary operations.
	public final class Access {
		private final @Nullable CurrentTenantIdentifierResolver<Object> resolver;

		private Access(@Nullable CurrentTenantIdentifierResolver<Object> resolver) {
			this.resolver = resolver;
		}

		public @Nonnull Scope forSharedData() {
			return new Scope( null );
		}

		/// Authorize the mapped identifier and retain its string representation
		/// so that a later mutation cannot redirect a key request.
		@Nonnull
		public <T> Scope forTenant(
				@Nullable T id,
				@Nullable CurrentTenantIdentifierResolver<? super T> current,
				@Nonnull JavaType<T> tenantType
		) {
			final var tenant = id == null ? null : tenantType.toString( id );
			if ( tenant == null ) {
				throw new HibernateException( "Tenant-specific encryption requires a tenant identifier" );
			}
			// A factory sharing the registry may add checks, but cannot disable
			// the policy under which the key source was created.
			if ( resolver != current ) {
				validate( id, resolver );
			}
			validate( id, current );
			if ( !tenant.equals( tenantType.toString( id ) ) ) {
				throw new HibernateException( "Tenant identifier changed during authorization" );
			}
			return new Scope( tenant );
		}

		private static <T> void validate(
				@Nonnull T id,
				@Nullable CurrentTenantIdentifierResolver<? super T> resolver
		) {
			if ( resolver != null ) {
				resolver.validateTenantIdentifier( id );
				if ( resolver.isRoot( id ) ) {
					throw new HibernateException( "A root tenant cannot access tenant-specific keys" );
				}
			}
		}
	}

	/// Access to shared data or to the keys of one authorized tenant.
	public final class Scope {
		private final @Nullable String tenant;

		private Scope(@Nullable String tenant) {
			this.tenant = tenant;
		}

		public @Nonnull VersionedEncryptionOperations open(
				@Nonnull KeyVersions versions,
				@Nonnull List<String> contexts
		) {
			final var current = request( tenant, versions.current(), contexts );
			final var next = versions.next() == null ? null : request( tenant, versions.next(), contexts );
			return new VersionedEncryptionOperations( current, next );
		}
	}
}
