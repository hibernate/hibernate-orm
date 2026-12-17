package org.hibernate.context.spi;


import jakarta.annotation.Nullable;

/**
 * A callback registered with the {@link org.hibernate.SessionFactory} that is
 * responsible for resolving the current tenant identifier.
 * <p>
 * An implementation may be selected by setting the configuration property
 * {@value org.hibernate.cfg.AvailableSettings#MULTI_TENANT_IDENTIFIER_RESOLVER}.
 *
 * @see org.hibernate.cfg.Configuration#setCurrentTenantIdentifierResolver
 * @see org.hibernate.annotations.TenantId
 * @see org.hibernate.cfg.AvailableSettings#MULTI_TENANT_IDENTIFIER_RESOLVER
 *
 * @author Steve Ebersole
 */
public interface CurrentTenantIdentifierResolver<T> {
	/**
	 * Resolve the current tenant identifier.
	 *
	 * @return The current tenant identifier
	 */
	@Nullable
	T resolveCurrentTenantIdentifier();

	/**
	 * Check that the caller may access the selected tenant.
	 * Hibernate calls this method when opening a stateful or stateless
	 * session, including an entity manager, after applying any explicit
	 * tenant identifier supplied by the caller. It also checks the
	 * identifier when deserializing a session.
	 * <p>
	 * For tenant-specific encrypted attributes, Hibernate checks the
	 * identifier again when first requesting keys for a session, and
	 * for each tenant during key rotation. Rotation via the schema
	 * manager runs on a worker thread.
	 * <p>
	 * The default implementation accepts every tenant identifier.
	 *
	 * @param tenantId the selected tenant identifier, possibly null if
	 *                 the session does not require a tenant
	 * @throws SecurityException if the caller may not access the tenant
	 *
	 * @since 8.1
	 */
	default void validateTenantIdentifier(@Nullable T tenantId) {
	}

	/**
	 * Should we validate that the tenant identifier of a "current session" that
	 * already exists when {@link CurrentSessionContext#currentSession()} is called
	 * matches the value returned here from {@link #resolveCurrentTenantIdentifier()}?
	 *
	 * @return {@code true} indicates that the extra validation will be performed;
	 *                      {@code false} indicates it will not.
	 *
	 * @see org.hibernate.context.TenantIdentifierMismatchException
	 */
	boolean validateExistingCurrentSessions();

	/**
	 * Does the given tenant id represent a "root" tenant with access to all partitions?
	 *
	 * @param tenantId a tenant id produced by {@link #resolveCurrentTenantIdentifier()}
	 *
	 * @return true is this is root tenant
	 */
	default boolean isRoot(T tenantId) {
		return false;
	}
}
