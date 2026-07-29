package org.hibernate.metamodel.spi;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.EntityNameResolver;
import org.hibernate.Incubating;
import org.hibernate.generator.Generator;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.query.spi.QueryParameterBindingTypeResolver;

/**
 * @author Steve Ebersole
 */
public interface MappingMetamodelImplementor extends MappingMetamodel, QueryParameterBindingTypeResolver {

	/**
	 * Retrieves a set of all the collection roles in which the given entity is a participant, as either an
	 * index or an element.
	 *
	 * @param entityName The entity name for which to get the collection roles.
	 *
	 * @return set of all the collection roles in which the given entityName participates.
	 */
	@Nullable
	Set<String> getCollectionRolesByEntityParticipant(@Nonnull String entityName);

	/**
	 * Access to the EntityNameResolver instance that Hibernate is configured to
	 * use for determining the entity descriptor from an instance of an entity
	 */
	@Nonnull
	Collection<EntityNameResolver> getEntityNameResolvers();

	/**
	 * Returns the topological execution order for the given generator,
	 * as computed during boot from
	 * {@link org.hibernate.generator.BeforeExecutionGenerator#resolveGenerationDependencies}.
	 * <p>
	 * Generators with lower order values must execute before generators
	 * with higher values. Independent generators return {@code 0}.
	 *
	 * @param generator the generator to query
	 * @return the execution order (0 = independent, higher = depends on lower-order generators)
	 *
	 * @since 8.0
	 */
	default int getGeneratorOrder(Generator generator) {
		return 0;
	}

	/**
	 * Get the names of all entities known to this Metamodel
	 *
	 * @return All the entity names
	 */
	@Nonnull
	default String[] getAllEntityNames() {
		final var entityNames = new ArrayList<String>();
		forEachEntityDescriptor( entityPersister -> entityNames.add( entityPersister.getEntityName() ) );
		return entityNames.toArray( String[]::new );
	}

	/**
	 * Get the names of all collections known to this Metamodel
	 *
	 * @return All the entity names
	 */
	@Nonnull
	default String[] getAllCollectionRoles() {
		final var collectionRoles = new ArrayList<String>();
		forEachCollectionDescriptor( collectionPersister -> collectionRoles.add( collectionPersister.getRole() ) );
		return collectionRoles.toArray( String[]::new );
	}

	/// Whether any column of the mapping model has a
	/// [value transformer][org.hibernate.metamodel.mapping.ColumnValueTransformer].
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	default boolean hasColumnValueTransformers() {
		return true;
	}
}
