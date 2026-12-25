package org.hibernate.sql.results.graph;

import java.util.BitSet;

import jakarta.annotation.Nullable;

import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.results.internal.DefaultValueAssembler;
import org.hibernate.type.descriptor.java.JavaType;

import static org.hibernate.metamodel.mapping.internal.CurrentState.readsCurrentState;
import static org.hibernate.sql.results.graph.entity.EntityResultGraphNode.findContainingEntity;

/// An attribute whose value is supplied without reading a SQL selection.
public class DefaultValueFetch implements Fetch {
	private final FetchParent parent;
	private final Fetchable mapping;

	private DefaultValueFetch(FetchParent parent, Fetchable mapping) {
		this.parent = parent;
		this.mapping = mapping;
	}

	/// Returns a default fetch when the active auxiliary mapping omits the attribute.
	@Nullable
	public static Fetch forAuxiliaryMapping(
			FetchParent parent,
			Fetchable fetchable,
			SqlAstCreationState creationState
	) {
		final var attribute = fetchable.asAttributeMapping();
		if ( attribute == null || readsCurrentState(
				creationState.getFromClauseAccess().findTableGroup( parent.getNavigablePath() ),
				creationState
		) ) {
			return null;
		}
		final var declaringType = attribute.findContainingEntityMapping();
		if ( declaringType == null || declaringType.getAuxiliaryMapping() == null ) {
			return null;
		}
		final var entityParent = findContainingEntity( parent );
		final var parentType = entityParent == null ? null : entityParent.getReferencedMappingContainer();
		final var owner = parentType != null && parentType.isTypeOrSuperType( declaringType )
				? parentType : declaringType;
		final var influencers = creationState.getLoadQueryInfluencers();
		if ( includesAttribute( owner, attribute, influencers ) ) {
			return null;
		}
		for ( var subtype : owner.getSubMappingTypes() ) {
			if ( includesAttribute( subtype, attribute, influencers ) ) {
				return null;
			}
		}
		return new DefaultValueFetch( parent, fetchable );
	}

	private static boolean includesAttribute(
			EntityMappingType entity,
			AttributeMapping attribute,
			LoadQueryInfluencers influencers
	) {
		final var auxiliary = entity.getAuxiliaryMapping();
		return !entity.getEntityPersister().isAbstract()
				&& ( auxiliary == null || !auxiliary.useAuxiliaryTable( influencers )
						|| auxiliary.isAttributeIncluded( attribute ) );
	}

	@Override
	public FetchParent getFetchParent() {
		return parent;
	}

	@Override
	public Fetchable getFetchedMapping() {
		return mapping;
	}

	@Override
	public NavigablePath getNavigablePath() {
		return parent.resolveNavigablePath( mapping );
	}

	@Override
	public FetchTiming getTiming() {
		return FetchTiming.IMMEDIATE;
	}

	@Override
	public boolean hasTableGroup() {
		return false;
	}

	@Override
	public boolean containsAnyNonScalarResults() {
		return false;
	}

	@Override
	public JavaType<?> getResultJavaType() {
		return mapping.getJavaType();
	}

	@Override
	public void collectValueIndexesToCache(BitSet valueIndexes) {
	}

	@Override
	public DomainResultAssembler<?> createAssembler(
			InitializerParent<?> parent,
			AssemblerCreationState creationState
	) {
		return DefaultValueAssembler.forUnfetchedAttribute( mapping.asAttributeMapping() );
	}
}
