package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;

import jakarta.annotation.Nullable;

import java.util.function.Consumer;

import org.hibernate.cache.spi.access.NaturalIdDataAccess;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.NaturalIdMapping;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.spi.IndexedConsumer;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.FetchableContainer;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * @author Steve Ebersole
 */
public abstract class AbstractNaturalIdMapping implements NaturalIdMapping, FetchableContainer {
	private final EntityMappingType declaringType;
	private final boolean mutable;
	@Nullable
	private final NaturalIdDataAccess cachesAccess;

	private final NavigableRole role;

	public AbstractNaturalIdMapping(
			EntityMappingType declaringType,
			boolean mutable) {
		this.declaringType = declaringType;
		this.mutable = mutable;
		this.cachesAccess = declaringType.getEntityPersister().getNaturalIdCacheAccessStrategy();
		this.role = declaringType.getNavigableRole().append( PART_NAME );
	}

	public EntityMappingType getDeclaringType() {
		return declaringType;
	}

	@Nonnull
	@Override
	public NavigableRole getNavigableRole() {
		return role;
	}

	@Override
	public boolean isMutable() {
		return mutable;
	}

	@Nullable
	@Override
	public NaturalIdDataAccess getCacheAccess() {
		return cachesAccess;
	}

	@Nonnull
	@Override
	public EntityMappingType findContainingEntityMapping() {
		return declaringType;
	}

	@Nonnull
	@Override
	public <T> DomainResult<T> createDomainResult(
			@Nonnull NavigablePath navigablePath,
			@Nonnull TableGroup tableGroup,
			@Nullable String resultVariable,
			@Nonnull DomainResultCreationState creationState) {
		assert navigablePath.getLocalName().equals( PART_NAME );

		// Register the table group under `...{natural-id}` as well.
		creationState.getSqlAstCreationState().getFromClauseAccess()
				.resolveTableGroup( navigablePath, np -> tableGroup );

		final JavaType<?> resultJavaType = getNumberOfFetchables() == 1
				? getJavaType()
				: creationState.getSqlAstCreationState().getCreationContext()
						.getTypeConfiguration().getJavaTypeRegistry()
						.resolveDescriptor( Object[].class );
		return new NaturalIdResult<>(
				navigablePath, this, (JavaType<T>) resultJavaType, resultVariable, creationState );
	}

	@Override
	public int getNumberOfFetchables() {
		return getNaturalIdAttributes().size();
	}

	@Override
	public Fetchable getFetchable(int position) {
		return getNaturalIdAttributes().get( position );
	}

	@Override
	public int getNumberOfFetchableKeys() {
		// Fetchable keys are positions in the entity, including attributes outside the natural id.
		int maxIndex = 0;
		for ( var attribute : getNaturalIdAttributes() ) {
			maxIndex = Math.max( maxIndex, attribute.getFetchableKey() );
		}
		return maxIndex + 1;
	}

	@Nullable
	@Override
	public ModelPart findSubPart(@Nonnull String name, @Nullable EntityMappingType treatTargetType) {
		for ( var attribute : getNaturalIdAttributes() ) {
			if ( name.equals( attribute.getAttributeName() ) ) {
				return attribute;
			}
		}
		return null;
	}

	@Override
	public void forEachSubPart(@Nonnull IndexedConsumer<ModelPart> consumer, @Nullable EntityMappingType treatTarget) {
		final var attributes = getNaturalIdAttributes();
		for ( int i = 0; i < attributes.size(); i++ ) {
			consumer.accept( i, attributes.get( i ) );
		}
	}

	@Override
	public void visitSubParts(@Nonnull Consumer<ModelPart> consumer, @Nullable EntityMappingType treatTargetType) {
		getNaturalIdAttributes().forEach( consumer );
	}
}
