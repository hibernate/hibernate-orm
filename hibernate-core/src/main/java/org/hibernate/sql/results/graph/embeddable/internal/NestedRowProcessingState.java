package org.hibernate.sql.results.graph.embeddable.internal;

import org.hibernate.sql.results.internal.DelegatingRowProcessingState;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

public class NestedRowProcessingState extends DelegatingRowProcessingState {
	private final AggregateEmbeddableInitializerImpl aggregateEmbeddableInitializer;

	public NestedRowProcessingState(
			AggregateEmbeddableInitializerImpl aggregateEmbeddableInitializer,
			RowProcessingState processingState) {
		super( processingState );
		this.aggregateEmbeddableInitializer = aggregateEmbeddableInitializer;
	}

	public static NestedRowProcessingState wrap(
			AggregateEmbeddableInitializerImpl aggregateEmbeddableInitializer,
			RowProcessingState processingState) {
		return processingState instanceof NestedRowProcessingState nestedState
				? new NestedRowProcessingState( aggregateEmbeddableInitializer, nestedState.unwrap() )
				: new NestedRowProcessingState( aggregateEmbeddableInitializer, processingState );
	}

	@Override
	public RowProcessingState unwrap() {
		return processingState;
	}

	@Override
	public Object getJdbcValue(int position) {
		final var jdbcValue = aggregateEmbeddableInitializer.getJdbcValues( processingState );
		return jdbcValue == null ? null : jdbcValue[position];
	}
}
