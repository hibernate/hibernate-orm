package org.hibernate.persister.state.spi;

import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;

/// Mutation query integration for a state-management strategy.
///
/// A mutation query is an `insert`, `update`, or `delete` statement written in
/// HQL or with the criteria API. It modifies the rows of the tables of an entity, and
/// of the tables of the collections of the entities it deletes, without loading
/// any entity. A strategy which keeps state of its own for an entity or for a
/// collection, such as revisions or an audit log, maintains it through this
/// integration.
///
/// @author Gavin King
/// @since 8.1
@Incubating(since = "8.1")
public interface StateManagementMutationQueryIntegration {
	/// The integration used by the standard state-management model. Mutation
	/// queries modify the rows of entities and collections, and nothing else.
	StateManagementMutationQueryIntegration STANDARD = new StateManagementMutationQueryIntegration() {
	};

	/// Creates the support for mutation queries of the entities of the given
	/// hierarchy, or returns `null` if they need none.
	///
	/// @param rootEntityDescriptor the root entity of the hierarchy
	@Nullable
	default EntityMutationQuerySupport createEntityMutationQuerySupport(
			@Nonnull EntityPersister rootEntityDescriptor,
			@Nonnull RuntimeModelCreationContext creationContext) {
		return null;
	}

	/// Contributes the statements executed, in order, in place of the given
	/// statement, by which a mutation query deletes the rows of the table of the
	/// given collection belonging to the entities which it deletes.
	///
	/// @param statements collects the statements
	default void interpretCollectionTableDelete(
			@Nonnull PluralAttributeMapping attribute,
			@Nonnull DeleteStatement statement,
			@Nonnull Consumer<? super MutationStatement> statements) {
		statements.accept( statement );
	}
}
