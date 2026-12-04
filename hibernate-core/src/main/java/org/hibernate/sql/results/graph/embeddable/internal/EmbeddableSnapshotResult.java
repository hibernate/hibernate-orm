package org.hibernate.sql.results.graph.embeddable.internal;

import java.util.BitSet;
import java.util.List;
import java.util.function.BiConsumer;

import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectArrayJavaType;

/**
 * The database snapshot of an embedded attribute: the snapshot values of its
 * attributes, as the {@code Object[]} which
 * {@link org.hibernate.type.ComponentType#isModified} compares with the current
 * value. Like the entity snapshot itself, it holds the foreign key of a to-one
 * association instead of the associated entity, and no collections.
 * When all the values are null, so is the snapshot.
 */
public class EmbeddableSnapshotResult implements DomainResult<Object[]> {
	private final List<DomainResult<?>> attributeResults;
	private final JavaType<Object[]> javaType;

	public EmbeddableSnapshotResult(List<DomainResult<?>> attributeResults) {
		this.attributeResults = attributeResults;
		this.javaType = new ObjectArrayJavaType(
				attributeResults.stream().map( DomainResult::getResultJavaType ).toArray( JavaType[]::new )
		);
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
		final DomainResultAssembler<?>[] assemblers = new DomainResultAssembler<?>[attributeResults.size()];
		for ( int i = 0; i < assemblers.length; i++ ) {
			assemblers[i] = attributeResults.get( i ).createResultAssembler( parent, creationState );
		}
		return new Assembler( assemblers, javaType );
	}

	@Override
	public void collectValueIndexesToCache(BitSet valueIndexes) {
		for ( var attributeResult : attributeResults ) {
			attributeResult.collectValueIndexesToCache( valueIndexes );
		}
	}

	private record Assembler(DomainResultAssembler<?>[] assemblers, JavaType<Object[]> javaType)
			implements DomainResultAssembler<Object[]> {
		@Override
		public Object[] assemble(RowProcessingState rowProcessingState) {
			final Object[] values = new Object[assemblers.length];
			boolean allNull = true;
			for ( int i = 0; i < assemblers.length; i++ ) {
				values[i] = assemblers[i].assemble( rowProcessingState );
				if ( values[i] != null ) {
					allNull = false;
				}
			}
			return allNull ? null : values;
		}

		@Override
		public void resolveState(RowProcessingState rowProcessingState) {
			for ( var assembler : assemblers ) {
				assembler.resolveState( rowProcessingState );
			}
		}

		@Override
		public <X> void forEachResultAssembler(BiConsumer<Initializer<?>, X> consumer, X arg) {
			for ( var assembler : assemblers ) {
				assembler.forEachResultAssembler( consumer, arg );
			}
		}

		@Override
		public JavaType<Object[]> getAssembledJavaType() {
			return javaType;
		}
	}
}
