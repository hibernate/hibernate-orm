package org.hibernate.sql.results.jdbc.internal;

import java.io.Serializable;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.UnaryOperator;

import org.hibernate.encryption.internal.EncryptedBasicType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMapping;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.MutabilityPlan;

/**
 * An {@link AbstractJdbcValues} implementation for cases where we had a cache hit.
 *
 * @author Steve Ebersole
 */
public class JdbcValuesCacheHit extends AbstractJdbcValues {
	private List<?> cachedResults;
	private final int numberOfRows;
	private final JdbcValuesMapping resolvedMapping;
	private final int[] valueIndexesToCacheIndexes;
	private final boolean singleValue;
	private final UnaryOperator<Object>[] assemblers;
	private final Object[] currentRowJdbcValues;
	private final BitSet initializedIndexes;
	private int copiedRowPosition = -1;
	private final boolean cacheCompatible;
	private final int offset;
	private final int resultCount;
	private int position = -1;

	public JdbcValuesCacheHit(
			List<?> cachedResults,
			JdbcValuesMapping resolvedMapping,
			SharedSessionContractImplementor session
	) {
		// See QueryCachePutManagerEnabledImpl for what is being put into the cached results
		this.cachedResults = cachedResults;
		final CachedJdbcValuesMetadata metadata = !cachedResults.isEmpty()
				&& cachedResults.get( 0 ) instanceof CachedJdbcValuesMetadata cachedMetadata
						? cachedMetadata
						: null;
		this.offset = metadata != null ? 1 : 0;
		this.numberOfRows = cachedResults.size() - offset - 1;
		this.resultCount = cachedResults.isEmpty() ? 0 : (int) cachedResults.get( cachedResults.size() - 1 );
		this.resolvedMapping = resolvedMapping;
		if ( metadata != null ) {
			this.cacheCompatible = metadata.isCompatibleWith( resolvedMapping, session.getFactory() );
			this.valueIndexesToCacheIndexes = metadata.getValueIndexesToCacheIndexes();
		}
		else {
			this.cacheCompatible = !CachedJdbcValuesMetadata.hasEncryptedValues( resolvedMapping, session.getFactory() );
			this.valueIndexesToCacheIndexes = resolvedMapping.getValueIndexesToCacheIndexes();
		}
		int cachedRowSize = 0;
		if ( valueIndexesToCacheIndexes != null ) {
			for ( int cacheIndex : valueIndexesToCacheIndexes ) {
				cachedRowSize = Math.max( cachedRowSize, cacheIndex + 1 );
			}
		}
		// A single cached value may itself be an Object[], such as a String[].
		this.singleValue = cachedRowSize == 1;
		this.assemblers = resolveAssemblers(
				resolvedMapping,
				session,
				metadata != null && metadata.hasEncryptedValues()
		);
		this.currentRowJdbcValues = assemblers == null ? null : new Object[assemblers.length];
		this.initializedIndexes = assemblers == null ? null : new BitSet( assemblers.length );
	}

	@SuppressWarnings("unchecked")
	private static UnaryOperator<Object>[] resolveAssemblers(
			JdbcValuesMapping mapping,
			SharedSessionContractImplementor session,
			boolean hasEncryptedValues
	) {
		UnaryOperator<Object>[] assemblers = null;
		for ( var selection : mapping.getSqlSelections() ) {
			final var encrypted = hasEncryptedValues ? EncryptedBasicType.forSelection( selection ) : null;
			final var plan = (MutabilityPlan<Object>) selection.getJdbcJavaType().getMutabilityPlan();
			if ( encrypted != null || plan.isMutable() ) {
				if ( assemblers == null ) {
					assemblers = new UnaryOperator[mapping.getRowSize()];
				}
				assemblers[selection.getValuesArrayPosition()] = encrypted == null
						? plan::deepCopy
						: value -> encrypted.assemble( (Serializable) value, session, null );
			}
		}
		return assemblers;
	}

	/**
	 * Returns whether the cached data is compatible with the resolved mapping.
	 * When {@code false}, the cache entry was populated by a query with a different
	 * result type that either cached different columns or used incompatible Java types,
	 * and needs to be re-populated.
	 */
	public boolean isCacheCompatible() {
		return cacheCompatible;
	}

	@Override
	protected boolean processNext(RowProcessingState rowProcessingState) {
		// NOTE: explicitly skipping limit handling because the cached state ought
		// 		 already be the limited size since the cache key includes limits
		position++;
		if ( position >= numberOfRows ) {
			position = numberOfRows;
			return false;
		}
		else {
			return true;
		}
	}

	@Override
	protected boolean processPrevious(RowProcessingState rowProcessingState) {
		// NOTE: explicitly skipping limit handling because the cached state ought
		// 		 already be the limited size since the cache key includes limits
		position--;
		if ( position >= numberOfRows ) {
			position = numberOfRows;
			return false;
		}
		else {
			return true;
		}
	}

	@Override
	protected boolean processScroll(int numberOfRows, RowProcessingState rowProcessingState) {
		// NOTE: explicitly skipping limit handling because the cached state should
		// 		 already be the limited size since the cache key includes limits
		position += numberOfRows;
		if ( position >= this.numberOfRows ) {
			position = this.numberOfRows;
			return false;
		}
		else {
			return true;
		}
	}

	@Override
	public int getPosition() {
		return position + 1;
	}

	@Override
	protected boolean processPosition(int position, RowProcessingState rowProcessingState) {
		// NOTE: explicitly skipping limit handling because the cached state should
		// 		 already be the limited size since the cache key includes limits

		if ( position < 0 ) {
			// we need to subtract it from `numberOfRows`
			position = numberOfRows + position;
		}
		else {
			// internally, positions are indexed from zero
			position--;
		}

		if ( position >= numberOfRows ) {
			this.position = numberOfRows;
			return false;
		}
		else {
			this.position = position;
			return true;
		}
	}

	@Override
	public boolean isBeforeFirst(RowProcessingState rowProcessingState) {
		return position < 0;
	}

	@Override
	public void beforeFirst(RowProcessingState rowProcessingState) {
		position = -1;
	}

	@Override
	public boolean isFirst(RowProcessingState rowProcessingState) {
		return position == 0;
	}

	@Override
	public boolean first(RowProcessingState rowProcessingState) {
		position = 0;
		return numberOfRows > 0;
	}

	@Override
	public boolean isAfterLast(RowProcessingState rowProcessingState) {
		return position >= numberOfRows;
	}

	@Override
	public void afterLast(RowProcessingState rowProcessingState) {
		position = numberOfRows;
	}

	@Override
	public boolean isLast(RowProcessingState rowProcessingState) {
		return numberOfRows == 0
				? position == 0
				: position == numberOfRows - 1;
	}

	@Override
	public boolean last(RowProcessingState rowProcessingState) {
		if ( numberOfRows == 0 ) {
			position = 0;
			return false;
		}
		else {
			position = numberOfRows - 1;
			return true;
		}
	}

	@Override
	public JdbcValuesMapping getValuesMapping() {
		return resolvedMapping;
	}

	@Override
	public boolean usesFollowOnLocking() {
		return true;
	}

	@Override
	public Object getCurrentRowValue(int valueIndex) {
		if ( position >= numberOfRows ) {
			return null;
		}
		final Object row = cachedResults.get( position + offset );
		final int cacheIndex = valueIndexesToCacheIndexes == null
				? valueIndex
				: valueIndexesToCacheIndexes[valueIndex];
		final Object value = singleValue ? row : ( (Object[]) row )[cacheIndex];
		if ( value == null || assemblers == null || assemblers[valueIndex] == null ) {
			return value;
		}
		if ( copiedRowPosition != position ) {
			clearRow();
			copiedRowPosition = position;
		}
		if ( !initializedIndexes.get( valueIndex ) ) {
			// Isolate the cached value before an assembler or converter can expose it.
			currentRowJdbcValues[valueIndex] = assemblers[valueIndex].apply( value );
			initializedIndexes.set( valueIndex );
		}
		return currentRowJdbcValues[valueIndex];
	}

	@Override
	public void finishUp(SharedSessionContractImplementor session) {
		cachedResults = null;
		clearRow();
	}

	@Override
	public void finishRowProcessing(RowProcessingState rowProcessingState, boolean wasAdded) {
		clearRow();
	}

	private void clearRow() {
		if ( copiedRowPosition != -1 ) {
			initializedIndexes.clear();
			Arrays.fill( currentRowJdbcValues, null );
			copiedRowPosition = -1;
		}
	}

	@Override
	public void setFetchSize(int fetchSize) {}

	@Override
	public int getResultCountEstimate() {
		return resultCount;
	}
}
