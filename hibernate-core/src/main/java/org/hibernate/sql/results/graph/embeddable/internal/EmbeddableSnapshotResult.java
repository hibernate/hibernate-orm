package org.hibernate.sql.results.graph.embeddable.internal;

import java.util.BitSet;
import java.util.List;
import java.util.function.BiConsumer;

import jakarta.annotation.Nullable;

import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.basic.BasicResultAssembler;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectArrayJavaType;

/**
 * The database snapshot of an embedded attribute: the snapshot values of its
 * attributes, as the {@code Object[]} which
 * {@link org.hibernate.type.ComponentType#isModified} compares with the current
 * value. Like the entity snapshot itself, it holds the foreign key of a to-one
 * association instead of the associated entity, and no collections.
 * A polymorphic snapshot also holds the concrete class as its last value.
 * When all the values are null, so is the snapshot.
 */
public class EmbeddableSnapshotResult implements DomainResult<Object[]> {
	private final List<DomainResult<?>> attributeResults;
	private final @Nullable DomainResult<Class<?>> discriminatorResult;
	private final JavaType<Object[]> javaType;
	private final EmbeddableMappingType embeddableMappingType;

	public EmbeddableSnapshotResult(
			List<DomainResult<?>> attributeResults,
			@Nullable DomainResult<Class<?>> discriminatorResult,
			EmbeddableMappingType embeddableMappingType) {
		this.attributeResults = attributeResults;
		this.discriminatorResult = discriminatorResult;
		this.embeddableMappingType = embeddableMappingType;
		final int attributeCount = attributeResults.size();
		final JavaType<?>[] javaTypes = new JavaType<?>[attributeCount + ( discriminatorResult == null ? 0 : 1 )];
		for ( int i = 0; i < attributeCount; i++ ) {
			javaTypes[i] = attributeResults.get( i ).getResultJavaType();
		}
		if ( discriminatorResult != null ) {
			javaTypes[attributeCount] = discriminatorResult.getResultJavaType();
		}
		this.javaType = new ObjectArrayJavaType( javaTypes );
	}

	@Override
	public String getResultVariable() {
		return null;
	}

	@Override
	public JavaType<Object[]> getResultJavaType() {
		return javaType;
	}

	@Override
	public DomainResultAssembler<Object[]> createResultAssembler(
			InitializerParent<?> parent,
			AssemblerCreationState creationState) {
		final DomainResultAssembler<?>[] attributeAssemblers = new DomainResultAssembler<?>[attributeResults.size()];
		for ( int i = 0; i < attributeAssemblers.length; i++ ) {
			attributeAssemblers[i] = attributeResults.get( i ).createResultAssembler( parent, creationState );
		}
		final var discriminatorAssembler = discriminatorResult == null ? null
				: (BasicResultAssembler<Class<?>>) discriminatorResult.createResultAssembler( parent, creationState );
		return new Assembler( attributeAssemblers, discriminatorAssembler, javaType, embeddableMappingType );
	}

	@Override
	public void collectValueIndexesToCache(BitSet valueIndexes) {
		for ( var attributeResult : attributeResults ) {
			attributeResult.collectValueIndexesToCache( valueIndexes );
		}
		if ( discriminatorResult != null ) {
			discriminatorResult.collectValueIndexesToCache( valueIndexes );
		}
	}

	private record Assembler(
			DomainResultAssembler<?>[] attributeAssemblers,
			@Nullable BasicResultAssembler<Class<?>> discriminatorAssembler,
			JavaType<Object[]> javaType,
			EmbeddableMappingType embeddableMappingType)
			implements DomainResultAssembler<Object[]> {
		@Override
		public Object[] assemble(RowProcessingState rowProcessingState) {
			final int attributeCount = attributeAssemblers.length;
			final Object[] values = new Object[attributeCount + ( discriminatorAssembler == null ? 0 : 1 )];
			boolean allNull = true;
			EmbeddableMappingType.ConcreteEmbeddableType concreteType = null;
			if ( discriminatorAssembler != null ) {
				// Check the raw value before converting it, just as an embeddable initializer does.
				if ( discriminatorAssembler.extractRawValue( rowProcessingState ) == null ) {
					return null;
				}
				final var concreteClass = discriminatorAssembler.assemble( rowProcessingState );
				values[attributeCount] = concreteClass;
				concreteType = embeddableMappingType.findSubtypeBySubclass( concreteClass.getName() );
				allNull = false;
			}
			for ( int i = 0; i < attributeCount; i++ ) {
				if ( concreteType == null || concreteType.declaresAttribute( i ) ) {
					values[i] = attributeAssemblers[i].assemble( rowProcessingState );
					if ( values[i] != null ) {
						allNull = false;
					}
				}
			}
			return allNull ? null : values;
		}

		@Override
		public void resolveState(RowProcessingState rowProcessingState) {
			for ( var assembler : attributeAssemblers ) {
				assembler.resolveState( rowProcessingState );
			}
			if ( discriminatorAssembler != null ) {
				discriminatorAssembler.resolveState( rowProcessingState );
			}
		}

		@Override
		public <X> void forEachResultAssembler(BiConsumer<Initializer<?>, X> consumer, X arg) {
			for ( var assembler : attributeAssemblers ) {
				assembler.forEachResultAssembler( consumer, arg );
			}
			if ( discriminatorAssembler != null ) {
				discriminatorAssembler.forEachResultAssembler( consumer, arg );
			}
		}

		@Override
		public JavaType<Object[]> getAssembledJavaType() {
			return javaType;
		}
	}
}
