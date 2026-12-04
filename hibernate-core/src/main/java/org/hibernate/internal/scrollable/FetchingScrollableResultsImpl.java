package org.hibernate.internal.scrollable;

import org.hibernate.HibernateException;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.sql.results.jdbc.spi.JdbcValues;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingOptions;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.sql.results.spi.RowReader;

/**
 * Implementation of {@link org.hibernate.ScrollableResults} which can handle collection fetches.
 *
 * @author Steve Ebersole
 */
public class FetchingScrollableResultsImpl<R> extends AbstractScrollableResults<R> {
	private R currentRow;
	private final int rowIdentifierPosition;

	private int currentPosition;
	private Integer maxPosition;
	private boolean beforeFirst;
	private boolean afterLast;

	public FetchingScrollableResultsImpl(
			JdbcValues jdbcValues,
			JdbcValuesSourceProcessingOptions processingOptions,
			JdbcValuesSourceProcessingState jdbcValuesSourceProcessingState,
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			SharedSessionContractImplementor persistenceContext) {
		super(
				jdbcValues,
				processingOptions,
				jdbcValuesSourceProcessingState,
				rowProcessingState,
				rowReader,
				persistenceContext
		);

		rowIdentifierPosition = jdbcValues.getValuesMapping().getResultRowIdentifierPosition();
		final var queryOptions = jdbcValuesSourceProcessingState.getQueryOptions();
		maxPosition =
				queryOptions.isLimitInMemoryEnabled() == Boolean.TRUE
						? null
						: queryOptions.getEffectiveLimit().getMaxRows();
		beforeFirst = true;
		afterLast = false;
		currentPosition = 0;
	}

	@Override
	protected R getCurrentRow() {
		return currentRow;
	}

	@Override
	public boolean next() {
		if ( afterLast || isResultSetEmpty() ) {
			return false;
		}
		else if ( maxPosition != null && maxPosition <= currentPosition ) {
			currentPosition = maxPosition + 1;
			currentRow = null;
			afterLast = true;
			beforeFirst = false;
			return false;
		}
		else if ( beforeFirst ) {
			if ( !getRowProcessingState().next() ) {
				// no rows to read
				currentPosition = 0;
				beforeFirst = false;
				afterLast = true;
				return false;
			}
		}

		final boolean last = prepareCurrentRow();

		beforeFirst = false;
		currentPosition++;

		if ( last && maxPosition == null ) {
			maxPosition = currentPosition;
		}

		afterScrollOperation();

		return true;
	}


	@Override
	public boolean previous() {
		if ( beforeFirst || isResultSetEmpty() ) {
			return false;
		}
		else if ( currentPosition == 1 ) {
			beforeFirst();
			return false;
		}
		else {
			Object keyToRead = null;
			// This check is needed since processing leaves the cursor
			// after the last physical row for the current logical row;
			// thus if we are after the last physical row, this might be
			// caused by either:
			//      1) scrolling to the last logical row
			//      2) scrolling past the last logical row
			// In the latter scenario, the previous logical row
			// really is the last logical row.
			//
			if ( afterLast ) {
				// position cursor to the last row
				getRowProcessingState().last();
				keyToRead = getRowKey();
			}
			else {
				// Since the result set cursor is always left at the first
				// physical row after the "last processed", we need to jump
				// back one position to get the key value we are interested
				// in skipping

				getRowProcessingState().previous();

				// sequentially read the result set in reverse until we recognize
				// a change in the key value.  At that point, we are pointed at
				// the last physical sequential row for the logical row in which
				// we are interested in processing
				boolean firstPass = true;
				final var lastKey = getRowKey();
				while ( getRowProcessingState().previous() ) {
					final Object checkKey = getRowKey();
					if ( firstPass ) {
						firstPass = false;
						keyToRead = checkKey;
					}
					if ( !lastKey.equals( checkKey ) ) {
						break;
					}
				}
			}

			// Read backwards until we read past the first physical sequential
			// row with the key we are interested in loading
			while ( getRowProcessingState().previous() ) {
				final var checkKey = getRowKey();
				if ( !keyToRead.equals( checkKey ) ) {
					break;
				}
			}

			// Finally, read ahead one row to position result set cursor
			// at the first physical row we are interested in loading
			getRowProcessingState().next();
			prepareCurrentRow();
		}

		afterLast = false;
		currentPosition--;

		afterScrollOperation();

		return true;
	}

	@Override
	public boolean scroll(int positions) {
		boolean more = false;
		if ( positions > 0 ) {
			// scroll ahead
			for ( int i = 0; i < positions; i++ ) {
				more = next();
				if ( !more ) {
					break;
				}
			}
		}
		else if ( positions < 0 ) {
			// scroll backward
			for ( int i = 0; i < -positions; i++ ) {
				more = previous();
				if ( !more ) {
					break;
				}
			}
		}
		else {
			throw new HibernateException( "scroll(0) not valid" );
		}

		afterScrollOperation();

		return more;
	}

	@Override
	public boolean position(int position) {
		if ( position == 1 ) {
			return first();
		}
		else if ( position == -1 || maxPosition != null && position == maxPosition ) {
			return last();
		}
		else if ( position < 0 && maxPosition == null ) {
			/*
			 * We need to discover the end before resolving a negative
			 * position such as -2.
			 */
			while ( next() ) {
				// continue until after the last logical row
			}
			return scroll( position );
		}
		else {
			final int targetPosition =
					position < 0
							? maxPosition + position + 1
							: position;
			if ( targetPosition <= 0 ) {
				afterLast();
				return false;
			}
			if ( maxPosition != null && targetPosition > maxPosition ) {
				afterLast();
				return false;
			}

			return scroll( targetPosition - currentPosition );
		}
	}

	@Override
	public boolean last() {
		boolean more = false;
		if ( maxPosition != null ) {
			if ( currentPosition > maxPosition ) {
				more = previous();
			}
			for ( int i = currentPosition; i < maxPosition; i++ ) {
				more = next();
			}
		}
		else {
			if ( isResultSetEmpty() || afterLast ) {
				// should not be able to reach last without maxPosition being set
				// unless there are no results
				return false;
			}

			while ( !afterLast ) {
				more = next();
			}
		}

		afterScrollOperation();

		return more;
	}

	@Override
	public boolean first() {
		beforeFirst();
		final boolean more = next();
//		afterScrollOperation();
		return more;
	}

	@Override
	public void beforeFirst() {
		getRowProcessingState().beforeFirst();
		beforeFirst = true;
		afterLast = false;
		currentRow = null;
		currentPosition = 0;
	}

	@Override
	public void afterLast() {
		// TODO : not sure the best way to handle this.
		// The non-performant way :
		last();
		next();
		afterScrollOperation();
	}

	@Override
	public boolean isFirst() {
		return currentPosition == 1;
	}

	@Override
	public boolean isLast() {
		return maxPosition != null && currentPosition == maxPosition;
	}

	@Override
	public int getRowNumber() {
		return currentPosition == 0 || afterLast
				? -1
				: currentPosition - 1;
	}

	@Override
	public int getPosition() {
		return currentPosition;
	}

	@Override
	public boolean setRowNumber(int rowNumber) {
		return position( rowNumber >= 0 ? rowNumber + 1 : rowNumber );
	}

	private boolean prepareCurrentRow() {
		checkLockingCompletionActive();
		final var rowProcessingState = getRowProcessingState();
		final var rowReader = getRowReader();

		boolean last = false;
		boolean resultProcessed = false;

		final var entityKey = getRowKey();
		final var persistenceContext = rowProcessingState.getSession().getPersistenceContext();
		final var loadContexts = persistenceContext.getLoadContexts();

		loadContexts.register( getJdbcValuesSourceProcessingState() );
		persistenceContext.beforeLoad();
		try {
			currentRow = rowReader.readRow( rowProcessingState );

			rowProcessingState.finishRowProcessing( true );

			while ( !resultProcessed ) {
				if ( rowProcessingState.next() ) {
					final Object entityKey2 = getRowKey();
					if ( !entityKey.equals( entityKey2 ) ) {
						resultProcessed = true;
						last = false;
					}
					else {
						rowReader.readCollectionFetchRow( rowProcessingState );
						rowProcessingState.finishRowProcessing( false );
					}
				}
				else {
					last = true;
					resultProcessed = true;
				}

			}
			getJdbcValuesSourceProcessingState().finishUp();
		}
		catch (RuntimeException | Error failure) {
			currentRow = null;
			failLockingCompletion();
			throw failure;
		}
		finally {
			persistenceContext.afterLoad();
			loadContexts.deregister( getJdbcValuesSourceProcessingState() );
		}
		persistenceContext.initializeNonLazyCollections();
		afterScrollOperation();
		return last;
	}


	private boolean isResultSetEmpty() {
		return currentPosition == 0 && !beforeFirst && !afterLast;
	}

	private Object getRowKey() {
		return rowIdentifierPosition < 0
				? getRowReader().resolveSingleResultEntityKey( getRowProcessingState() )
				: getRowProcessingState().getResultRowIdentifier();
	}
}
