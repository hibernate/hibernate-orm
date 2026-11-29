package org.hibernate.sql.results.graph.collection.internal;

import jakarta.annotation.Nullable;
import org.hibernate.LockMode;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.internal.DelegatingRowProcessingState;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import static org.hibernate.sql.results.graph.collection.internal.NestedCollectionAssemblerCreationState.elementInitializerIndex;

/**
 * A {@link RowProcessingState} serving the values of one row of a
 * {@linkplain NestedCollectionFetch nested collection} to the initializers of the
 * collection element, and delegating everything else to the row of the owner.
 * <p>
 * The element initializers are not known to the row reader of the result set,
 * so their data is kept here.
 *
 * @see NestedCollectionAssemblerCreationState
 */
public class NestedCollectionRowProcessingState extends DelegatingRowProcessingState {
	private final InitializerData[] initializerData;
	private @Nullable Object[] currentRow;

	public NestedCollectionRowProcessingState(RowProcessingState processingState, int initializerCount) {
		super( processingState );
		this.initializerData = new InitializerData[initializerCount];
	}

	public void setCurrentRow(@Nullable Object[] currentRow) {
		this.currentRow = currentRow;
	}

	@Override
	public @Nullable Object getJdbcValue(int position) {
		return currentRow == null ? null : currentRow[position];
	}

	@Override
	public <T extends InitializerData> T getInitializerData(int initializerId) {
		final int index = elementInitializerIndex( initializerId );
		//noinspection unchecked
		return index < 0
				? processingState.getInitializerData( initializerId )
				: (T) initializerData[index];
	}

	@Override
	public void setInitializerData(int initializerId, InitializerData state) {
		final int index = elementInitializerIndex( initializerId );
		if ( index < 0 ) {
			processingState.setInitializerData( initializerId, state );
		}
		else {
			initializerData[index] = state;
		}
	}

	@Override
	public LockMode determineEffectiveLockMode(String alias) {
		// the rows of the nested collection are not locked, even if the row of the owner is
		return LockMode.NONE;
	}
}
