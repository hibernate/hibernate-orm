package org.hibernate.persister.state.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.persister.entity.EntityPersister;

/// Maintains the state which a state-management strategy keeps for the
/// entities of a hierarchy when a mutation query, that is, an `update` or
/// `delete` statement written in HQL or with the criteria API, modifies their
/// rows.
///
/// A mutation query of an entity whose hierarchy has such support saves the
/// identifiers of the entities whose rows it modifies in a [MatchingIdTable]
/// before it modifies any row, even if the entity has a single table, and
/// notifies its support before and after it modifies the rows. Each statement
/// which updates or deletes rows of a table of the entity is also restricted
/// by the [null restrictions][RowRestrictionCollector#addNullRestriction] the
/// strategy contributes for that table.
///
/// A support may need tables of its own, which it creates when it is
/// [prepared][#prepare] and drops when it is [released][#release].
///
/// @see StateManagementMutationQueryIntegration#createEntityMutationQuerySupport
///
/// @author Gavin King
/// @since 8.1
@Incubating(since = "8.1")
public interface EntityMutationQuerySupport {
	/// Prepares the support when the session factory is created.
	default void prepare(
			@Nonnull MappingModelCreationProcess creationProcess,
			@Nonnull JdbcConnectionAccess connectionAccess) {
	}

	/// Releases the support when the session factory is closed.
	default void release(
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nonnull JdbcConnectionAccess connectionAccess) {
	}

	/// Called when a mutation query has saved the identifiers of the entities
	/// it updates, before it updates any row.
	///
	/// @param entityDescriptor the entity which the query updates
	/// @param ids the table holding the identifiers of the entities it updates
	/// @param assignedAttributes the [positions][org.hibernate.metamodel.mapping.AttributeMapping#getStateArrayPosition]
	///                           of the attributes the query assigns
	default void beforeUpdate(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull int[] assignedAttributes,
			@Nonnull SharedSessionContractImplementor session) {
	}

	/// Called when a mutation query has updated the rows of the entities whose
	/// identifiers it saved.
	///
	/// @param entityDescriptor the entity which the query updates
	/// @param ids the table holding the identifiers of the entities it updated
	/// @param assignedAttributes the [positions][org.hibernate.metamodel.mapping.AttributeMapping#getStateArrayPosition]
	///                           of the attributes the query assigns
	default void afterUpdate(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull int[] assignedAttributes,
			@Nonnull SharedSessionContractImplementor session) {
	}

	/// Called when a mutation query has saved the identifiers of the entities
	/// it deletes, before it deletes any row of the entities or of their
	/// collections.
	///
	/// @param entityDescriptor the entity which the query deletes
	/// @param ids the table holding the identifiers of the entities it deletes
	default void beforeDelete(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull SharedSessionContractImplementor session) {
	}
}
