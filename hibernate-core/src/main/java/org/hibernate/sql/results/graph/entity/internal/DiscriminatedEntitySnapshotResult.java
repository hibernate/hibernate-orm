package org.hibernate.sql.results.graph.entity.internal;

import java.util.BitSet;
import java.util.function.BiConsumer;

import org.hibernate.metamodel.mapping.DiscriminatedAssociationModelPart;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.AnyType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectJavaType;

/**
 * The database snapshot of an {@link org.hibernate.annotations.Any @Any} attribute:
 * the name of the associated entity, from the discriminator, and its id, as the
 * {@link AnyType.ObjectTypeCacheEntry} which {@link AnyType#isModified} compares
 * with the current value. It doesn't load the associated entity.
 */
public class DiscriminatedEntitySnapshotResult implements DomainResult<Object> {
	private final DiscriminatedAssociationModelPart modelPart;
	private final DomainResult<?> discriminatorResult;
	private final DomainResult<?> keyResult;

	public DiscriminatedEntitySnapshotResult(
			DiscriminatedAssociationModelPart modelPart,
			DomainResult<?> discriminatorResult,
			DomainResult<?> keyResult) {
		this.modelPart = modelPart;
		this.discriminatorResult = discriminatorResult;
		this.keyResult = keyResult;
	}

	@Override
	public String getResultVariable() {
		return null;
	}

	@Override
	public JavaType<Object> getResultJavaType() {
		return ObjectJavaType.INSTANCE;
	}

	@Override
	public DomainResultAssembler<Object> createResultAssembler(
			InitializerParent<?> parent,
			AssemblerCreationState creationState) {
		return new Assembler(
				modelPart,
				discriminatorResult.createResultAssembler( parent, creationState ),
				keyResult.createResultAssembler( parent, creationState )
		);
	}

	@Override
	public void collectValueIndexesToCache(BitSet valueIndexes) {
		discriminatorResult.collectValueIndexesToCache( valueIndexes );
		keyResult.collectValueIndexesToCache( valueIndexes );
	}

	private record Assembler(
			DiscriminatedAssociationModelPart modelPart,
			DomainResultAssembler<?> discriminatorAssembler,
			DomainResultAssembler<?> keyAssembler)
			implements DomainResultAssembler<Object> {
		@Override
		public Object assemble(RowProcessingState rowProcessingState) {
			final Object discriminatorValue = discriminatorAssembler.assemble( rowProcessingState );
			if ( discriminatorValue == null ) {
				return null;
			}
			final String entityName = modelPart.resolveDiscriminatorValue( discriminatorValue ).getEntityName();
			return new AnyType.ObjectTypeCacheEntry( entityName, keyAssembler.assemble( rowProcessingState ) );
		}

		@Override
		public void resolveState(RowProcessingState rowProcessingState) {
			discriminatorAssembler.resolveState( rowProcessingState );
			keyAssembler.resolveState( rowProcessingState );
		}

		@Override
		public <X> void forEachResultAssembler(BiConsumer<Initializer<?>, X> consumer, X arg) {
			discriminatorAssembler.forEachResultAssembler( consumer, arg );
			keyAssembler.forEachResultAssembler( consumer, arg );
		}

		@Override
		public JavaType<Object> getAssembledJavaType() {
			return ObjectJavaType.INSTANCE;
		}
	}
}
