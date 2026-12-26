package org.hibernate.sql.results.jdbc.internal;

import java.io.Serializable;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMapping;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.internal.CustomCacheType;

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
	private final SharedSessionContractImplementor session;
	private final MutabilityPlan<Object>[] mutableValuePlans;
	private final CustomCacheType<?>[] customCacheTypes;
	private final Object[] currentRowJdbcValues;
	private final BitSet initializedIndexes;
	private int copiedRowPosition = -1;
	private final boolean cacheCompatible;
	private final int offset;
	private final int resultCount;
	private int position = -1;

	@SuppressWarnings("unchecked")
	public JdbcValuesCacheHit(
			@Nonnull List<?> cachedResults,
			@Nonnull JdbcValuesMapping resolvedMapping,
			@Nonnull SharedSessionContractImplementor session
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
			this.cacheCompatible = !CachedJdbcValuesMetadata.hasCustomCacheTypes( resolvedMapping, session.getFactory() );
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
		this.session = session;

		final int rowSize = resolvedMapping.getRowSize();
		this.customCacheTypes = metadata != null && metadata.hasCustomCacheTypes()
				? new CustomCacheType<?>[rowSize]
				: null;
		MutabilityPlan<Object>[] plans = null;
		for ( var selection : resolvedMapping.getSqlSelections() ) {
			final var custom = customCacheTypes == null ? null : CachedJdbcValuesMetadata.customCacheType( selection );
			if ( custom != null ) {
				customCacheTypes[selection.getValuesArrayPosition()] = custom;
				continue;
			}
			final var plan = selection.getJdbcJavaType().getMutabilityPlan();
			if ( plan.isMutable() ) {
				if ( plans == null ) {
					plans = new MutabilityPlan[rowSize];
				}
				plans[selection.getValuesArrayPosition()] = (MutabilityPlan<Object>) plan;
			}
		}
		this.mutableValuePlans = plans;
		final boolean needsCopy = mutableValuePlans != null || customCacheTypes != null;
		this.currentRowJdbcValues = needsCopy ? new Object[rowSize] : null;
		this.initializedIndexes = needsCopy ? new BitSet( rowSize ) : null;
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
		if ( value == null || currentRowJdbcValues == null ) {
			return value;
		}
		final var plan = mutableValuePlans == null ? null : mutableValuePlans[valueIndex];
		final var custom = customCacheTypes == null ? null : customCacheTypes[valueIndex];
		if ( plan == null && custom == null ) {
			return value;
		}
		if ( copiedRowPosition != position ) {
			clearRow();
			copiedRowPosition = position;
		}
		if ( !initializedIndexes.get( valueIndex ) ) {
			// Isolate the cached value before an assembler or converter can expose it.
			currentRowJdbcValues[valueIndex] = custom == null
					? plan.deepCopy( value )
					: custom.assemble( (Serializable) value, session, null );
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
