package org.hibernate.query.sqm.internal;

import jakarta.annotation.Nonnull;
import jakarta.persistence.FetchType;
import org.hibernate.FetchMethod;
import org.hibernate.graph.spi.GraphImplementor;
import org.hibernate.metamodel.model.domain.PersistentAttribute;
import org.hibernate.query.spi.QueryOptions;

/**
 * @author Réda Housni Alaoui
 */
public class AppliedGraphs {

	private AppliedGraphs() {
	}

	public static boolean containsCollectionFetches(QueryOptions queryOptions) {
		final var appliedGraph = queryOptions.getAppliedGraph();
		return appliedGraph != null
			&& appliedGraph.getGraph() != null
			&& containsCollectionFetches( appliedGraph.getGraph() );
	}

	/**
	 * Whether the applied graph fetches the given collection, wherever in the
	 * graph it occurs.
	 */
	public static boolean fetchesCollection(
			@Nonnull QueryOptions queryOptions,
			@Nonnull PersistentAttribute<?, ?> collection) {
		final var appliedGraph = queryOptions.getAppliedGraph();
		return appliedGraph != null
			&& appliedGraph.getGraph() != null
			&& fetchesCollection( appliedGraph.getGraph(), collection );
	}

	private static boolean fetchesCollection(
			@Nonnull GraphImplementor<?> graph,
			@Nonnull PersistentAttribute<?, ?> collection) {
		for ( var node : graph.getNodes().values() ) {
			if ( node.getFetchType() == FetchType.EAGER && !node.getOptions().contains( FetchMethod.NESTED ) ) {
				final var attribute = node.getAttributeDescriptor();
				if ( attribute == collection
						|| attribute.getName().equals( collection.getName() )
								&& attribute.getDeclaringType() == collection.getDeclaringType() ) {
					return true;
				}
				for ( var subgraph : node.getSubGraphs().values() ) {
					if ( fetchesCollection( subgraph, collection ) ) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean containsCollectionFetches(GraphImplementor<?> graph) {
		for ( var node : graph.getNodes().values() ) {
			// a nested collection never adds rows to the result set, nor do the associations of its elements
			if ( node.getFetchType() == FetchType.EAGER && !node.getOptions().contains( FetchMethod.NESTED ) ) {
				if ( node.getAttributeDescriptor().isCollection() ) {
					return true;
				}
				for ( var subgraph : node.getSubGraphs().values() ) {
					if ( containsCollectionFetches( subgraph ) ) {
						return true;
					}
				}
			}
		}
		return false;
	}
}
