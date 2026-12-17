package org.hibernate.metamodel.mapping.internal;

import java.util.function.BiConsumer;

import jakarta.annotation.Nullable;

import org.hibernate.engine.FetchTiming;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.results.graph.AbstractFetchParent;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchList;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.FetchableContainer;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * Fetches natural-id attributes using their mapped fetch options. A single attribute
 * produces a scalar result; multiple attributes produce an {@code Object[]}.
 */
class NaturalIdResult<T> extends AbstractFetchParent implements DomainResult<T> {
	private final AbstractNaturalIdMapping naturalIdMapping;
	private final JavaType<T> javaType;
	private final @Nullable String resultVariable;

	NaturalIdResult(
			NavigablePath navigablePath,
			AbstractNaturalIdMapping naturalIdMapping,
			JavaType<T> javaType,
			@Nullable String resultVariable,
			DomainResultCreationState creationState) {
		super( navigablePath );
		this.naturalIdMapping = naturalIdMapping;
		this.javaType = javaType;
		this.resultVariable = resultVariable;
		afterInitialize( this, creationState );
	}

	@Override
	public @Nullable String getResultVariable() {
		return resultVariable;
	}

	@Override
	public JavaType<T> getResultJavaType() {
		return javaType;
	}

	@Override
	public DomainResultAssembler<T> createResultAssembler(
			InitializerParent<?> parent,
			AssemblerCreationState creationState) {
		return new Assembler<>( getFetches(), javaType, creationState );
	}

	@Override
	public FetchableContainer getFetchContainer() {
		return naturalIdMapping;
	}

	@Override
	public FetchableContainer getReferencedMappingType() {
		return naturalIdMapping;
	}

	@Override
	public Fetch generateFetchableFetch(
			Fetchable fetchable,
			NavigablePath fetchablePath,
			FetchTiming fetchTiming,
			boolean selected,
			String resultVariable,
			DomainResultCreationState creationState) {
		// A basic natural-id value must be read even when the entity attribute is lazy.
		return super.generateFetchableFetch(
				fetchable,
				fetchablePath,
				fetchable.asBasicValuedModelPart() != null ? FetchTiming.IMMEDIATE : fetchTiming,
				selected,
				resultVariable,
				creationState );
	}

	@Override
	public Initializer<?> createInitializer(InitializerParent<?> parent, AssemblerCreationState creationState) {
		throw new UnsupportedOperationException( "Natural id mappings should not use an initializer" );
	}

	private static class Assembler<T> implements DomainResultAssembler<T> {
		private final JavaType<T> javaType;
		private final DomainResultAssembler<?>[] assemblers;

		private Assembler(FetchList fetches, JavaType<T> javaType, AssemblerCreationState creationState) {
			this.javaType = javaType;
			assemblers = new DomainResultAssembler<?>[fetches.size()];
			int i = 0;
			for ( var fetch : fetches ) {
				assemblers[i++] = fetch.createAssembler( null, creationState );
			}
		}

		@Override
		public @Nullable T assemble(RowProcessingState rowProcessingState) {
			if ( assemblers.length == 1 ) {
				return (T) assemblers[0].assemble( rowProcessingState );
			}
			final var result = new Object[assemblers.length];
			for ( int i = 0; i < assemblers.length; i++ ) {
				result[i] = assemblers[i].assemble( rowProcessingState );
			}
			return (T) result;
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
				final var initializer = assembler.getInitializer();
				// Every natural-id attribute initializer is a result initializer here,
				// regardless of what Initializer#isResultInitializer reports.
				if ( initializer != null ) {
					consumer.accept( initializer, arg );
				}
			}
		}

		@Override
		public JavaType<T> getAssembledJavaType() {
			return javaType;
		}
	}
}
