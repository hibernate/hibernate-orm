package org.hibernate.sql.results.graph.collection.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationContext;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.InitializerProducer;
import org.hibernate.sql.results.internal.InitializersList;

/**
 * The {@link AssemblerCreationState} for the initializers of the element of a
 * {@linkplain NestedCollectionFetch nested collection}. These initializers are not
 * registered with the {@link org.hibernate.sql.results.spi.RowReader} of the result
 * set, since they are driven by the row reader of the {@link NestedCollectionInitializer}
 * once for every row of the nested collection, and not once for every row of the result set.
 * <p>
 * Their ids are negative, so that their data is never stored in the state
 * of the result set row.
 *
 * @see NestedCollectionRowProcessingState
 */
class NestedCollectionAssemblerCreationState implements AssemblerCreationState {
	private final AssemblerCreationState delegate;
	private final Map<NavigablePath, Initializer<?>> initializersByPath = new HashMap<>();
	private final InitializersList.Builder initializers = new InitializersList.Builder();
	private int initializerCount;

	NestedCollectionAssemblerCreationState(AssemblerCreationState delegate) {
		this.delegate = delegate;
	}

	/**
	 * The index of the data of the element initializer with the given id, or -1
	 * if it is not an element initializer.
	 */
	static int elementInitializerIndex(int initializerId) {
		return initializerId < 0 ? -initializerId - 1 : -1;
	}

	InitializersList buildInitializersList() {
		return initializers.build();
	}

	int getInitializerCount() {
		return initializerCount;
	}

	@Override
	public boolean isDynamicInstantiation() {
		return delegate.isDynamicInstantiation();
	}

	@Override
	public boolean containsMultipleCollectionFetches() {
		return delegate.containsMultipleCollectionFetches();
	}

	@Override
	public int acquireInitializerId() {
		return -++initializerCount;
	}

	@Override
	public Initializer<?> resolveInitializer(
			NavigablePath navigablePath,
			ModelPart fetchedModelPart,
			Supplier<Initializer<?>> producer) {
		final var existing = initializersByPath.get( navigablePath );
		return existing != null ? existing : register( navigablePath, producer.get() );
	}

	@Override
	public <P extends FetchParent> Initializer<?> resolveInitializer(
			P resultGraphNode,
			InitializerParent<?> parent,
			InitializerProducer<P> producer) {
		final var existing = initializersByPath.get( resultGraphNode.getNavigablePath() );
		return existing != null
				? existing
				: register( resultGraphNode.getNavigablePath(),
						producer.createInitializer( resultGraphNode, parent, this ) );
	}

	private Initializer<?> register(NavigablePath navigablePath, Initializer<?> initializer) {
		initializersByPath.put( navigablePath, initializer );
		initializers.addInitializer( initializer );
		return initializer;
	}

	@Override
	public SqlAstCreationContext getSqlAstCreationContext() {
		return delegate.getSqlAstCreationContext();
	}
}
