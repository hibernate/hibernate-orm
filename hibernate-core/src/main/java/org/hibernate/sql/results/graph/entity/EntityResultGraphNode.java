package org.hibernate.sql.results.graph.entity;

import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.graph.spi.GraphHelper;
import org.hibernate.graph.spi.GraphImplementor;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.model.domain.JpaMetamodel;
import org.hibernate.sql.results.graph.DomainResultGraphNode;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.spi.NavigablePath;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * Represents a reference to an entity either as a return, fetch, or collection element or index.
 *
 * @author Steve Ebersole
 */
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface EntityResultGraphNode extends DomainResultGraphNode, FetchParent {
	/** The nearest entity in the fetch's parent hierarchy. */
	static @Nullable EntityResultGraphNode findContainingEntity(FetchParent parent) {
		while ( !( parent instanceof EntityResultGraphNode ) ) {
			if ( parent instanceof Fetch fetch ) {
				parent = fetch.getFetchParent();
			}
			else {
				return null;
			}
		}
		return (EntityResultGraphNode) parent;
	}

	@Override
	NavigablePath getNavigablePath();

	EntityValuedModelPart getEntityValuedModelPart();

	default FetchOptions getFetchOptions() {
		return FetchOptions.NONE;
	}

	@Override
	default boolean containsAnyNonScalarResults() {
		return true;
	}

	@Override
	default JavaType<?> getResultJavaType() {
		return getEntityValuedModelPart().getEntityMappingType().getMappedJavaType();
	}

	@Override
	default EntityMappingType getReferencedMappingContainer() {
		return getEntityValuedModelPart().getEntityMappingType();
	}

	/**
	 * Whether this audited entity is read as its current state in an
	 * all-changesets session, rather than as a snapshot at a changeset.
	 */
	default boolean readsCurrentState() {
		return false;
	}

	/** Whether attribute values are read using the auxiliary mapping's inclusion policy. */
	default boolean readsAuxiliaryState() {
		return false;
	}

	@Override
	default boolean appliesTo(GraphImplementor<?> graphImplementor, JpaMetamodel metamodel) {
		final String entityName = getEntityValuedModelPart().getEntityMappingType().getEntityName();
		return GraphHelper.appliesTo( graphImplementor, metamodel.entity( entityName ) );
	}
}
