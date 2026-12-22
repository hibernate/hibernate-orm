package org.hibernate.persister.state.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.persister.entity.EntityPersister;

/// State maintenance requested by an entity hierarchy for HQL and criteria
/// mutations. A [MutationLog] retains affected keys until transaction completion.
/// A [StatementMutationSupport] changes the statements themselves.
///
/// @see StateManagementMutationQueryIntegration#createEntityMutationQuerySupport
/// @since 8.1
@Incubating(since = "8.1")
public sealed interface EntityMutationQuerySupport permits MutationLog, StatementMutationSupport {
	/// Prepares the support when the session factory is created.
	default void prepare(
			@Nonnull MappingModelCreationProcess creationProcess,
			@Nonnull JdbcConnectionAccess connectionAccess
	) {
	}

	/// Releases the support when the session factory is closed.
	default void release(
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nonnull JdbcConnectionAccess connectionAccess
	) {
	}

	/// Whether an update of these attributes needs a new version when the
	/// query does not assign one, for example to identify a new revision.
	default boolean requiresVersionIncrement(@Nonnull EntityPersister entityDescriptor, @Nonnull int[] assignedAttributes) {
		return false;
	}
}
