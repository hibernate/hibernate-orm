package org.hibernate.sql.results.internal;

import org.hibernate.LockMode;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.resource.jdbc.spi.LogicalConnectionImplementor;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.spi.Callback;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.entity.EntityFetch;
import org.hibernate.sql.results.jdbc.internal.JdbcValuesCacheHit;
import org.hibernate.sql.results.jdbc.internal.NonNullTargetJdbcValuesMappingProducer;
import org.hibernate.sql.results.jdbc.spi.JdbcValues;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.sql.results.spi.RowReader;

import static java.util.Arrays.deepEquals;
import static java.util.Arrays.deepHashCode;

/**
 * Standard RowProcessingState implementation
 */
public class RowProcessingStateStandardImpl extends BaseExecutionContext implements RowProcessingState {

	private final JdbcValuesSourceProcessingState resultSetProcessingState;

	private final RowReader<?> rowReader;
	private final JdbcValues jdbcValues;
	private final int[] resultRowIdentifierPositions;
	private final ExecutionContext executionContext;
	private final boolean needsResolveState;

	private final InitializerData[] initializerData;

	public RowProcessingStateStandardImpl(
			JdbcValuesSourceProcessingState resultSetProcessingState,
			ExecutionContext executionContext,
			RowReader<?> rowReader,
			JdbcValues jdbcValues) {
		super( resultSetProcessingState.getSession() );
		this.resultSetProcessingState = resultSetProcessingState;
		this.executionContext = executionContext;
		this.rowReader = rowReader;
		this.jdbcValues = jdbcValues;
		this.resultRowIdentifierPositions = jdbcValues.getValuesMapping().getResultRowIdentifierPositions();
		this.needsResolveState = !isQueryCacheHit()
				&& getQueryOptions().isResultCachingEnabled() == Boolean.TRUE;
		this.initializerData = new InitializerData[rowReader.getInitializerCount()];
	}

	@Override
	public JdbcValuesSourceProcessingState getJdbcValuesSourceProcessingState() {
		return resultSetProcessingState;
	}

	@Override
	public Object getResultRowIdentifier() {
		return switch ( resultRowIdentifierPositions.length ) {
			case 0 -> null;
			case 1 -> {
				// usually the number of the row
				final Object value = getJdbcValue( resultRowIdentifierPositions[0] );
				yield value != null && value.getClass().isArray()
						? new ResultRowIdentifier( new Object[] { value } )
						: value;
			}
			default -> {
				final var values = new Object[resultRowIdentifierPositions.length];
				for ( int i = 0; i < values.length; i++ ) {
					values[i] = getJdbcValue( resultRowIdentifierPositions[i] );
				}
				yield new ResultRowIdentifier( values );
			}
		};
	}

	/// The identifiers of the elements of the from clause which make up a row of
	/// the query, some of which may be null. An identifier may be an array, as a
	/// binary identifier is, and so two arrays with the same elements are equal.
	private record ResultRowIdentifier(Object[] values) {
		@Override
		public boolean equals(Object other) {
			return other instanceof ResultRowIdentifier that && deepEquals( values, that.values );
		}

		@Override
		public int hashCode() {
			return deepHashCode( values );
		}
	}

	@Override
	public LockMode determineEffectiveLockMode(String alias) {
		if ( jdbcValues.usesFollowOnLocking() ) {
			// If follow-on locking is used, we must omit the lock options here,
			// because these lock options are only for Initializers.
			// If we wouldn't omit this, the follow-on lock requests would be no-ops,
			// because the EntityEntrys would already have the desired lock mode
			return LockMode.NONE;
		}
		final LockMode effectiveLockMode = resultSetProcessingState.getQueryOptions().getLockOptions().getLockMode();
		if ( jdbcValues.getValuesMapping() instanceof NonNullTargetJdbcValuesMappingProducer.TargetedMapping mapping ) {
			return mapping.determineTargetLockMode( alias, effectiveLockMode );
		}
		return effectiveLockMode == LockMode.NONE
				? jdbcValues.getValuesMapping().determineDefaultLockMode( alias, effectiveLockMode )
				: effectiveLockMode;
	}

	@Override
	public boolean needsResolveState() {
		return needsResolveState;
	}

	@Override
	public <T extends InitializerData> T getInitializerData(int initializerId) {
		return (T) initializerData[initializerId];
	}

	@Override
	public void setInitializerData(int initializerId, InitializerData state) {
		initializerData[initializerId] = state;
	}

	@Override
	public RowReader<?> getRowReader() {
		return rowReader;
	}

	public boolean next() {
		return jdbcValues.next( this );
	}

	public boolean previous() {
		return jdbcValues.previous( this );
	}

	public boolean scroll(int i) {
		return jdbcValues.scroll( i, this );
	}

	public boolean position(int i) {
		return jdbcValues.position( i, this );
	}

	public int getPosition() {
		return jdbcValues.getPosition();
	}

	public boolean isBeforeFirst() {
		return jdbcValues.isBeforeFirst( this );
	}

	public void beforeFirst() {
		jdbcValues.beforeFirst( this );
	}

	public boolean isFirst() {
		return jdbcValues.isFirst( this );
	}

	public boolean first() {
		return jdbcValues.first( this );
	}

	public boolean last() {
		return jdbcValues.last( this );
	}

	public boolean isLast() {
		return jdbcValues.isLast( this );
	}

	public void afterLast() {
		jdbcValues.afterLast( this );
	}

	public boolean isAfterLast() {
		return jdbcValues.isAfterLast( this );
	}

	@Override
	public Object getJdbcValue(int position) {
		return jdbcValues.getCurrentRowValue( position );
	}

	@Override
	public void registerNonExists(EntityFetch fetch) {
	}

	@Override
	public boolean isQueryCacheHit() {
		return jdbcValues instanceof JdbcValuesCacheHit;
	}

	@Override
	public void finishRowProcessing(boolean wasAdded) {
		jdbcValues.finishRowProcessing( this, wasAdded );
	}

	@Override
	public QueryOptions getQueryOptions() {
		return executionContext.getQueryOptions();
	}

	@Override
	public QueryParameterBindings getQueryParameterBindings() {
		return getJdbcValuesSourceProcessingState().getExecutionContext().getQueryParameterBindings();
	}

	@Override
	public boolean isScrollResult(){
		return executionContext.isScrollResult();
	}

	@Override
	public Callback getCallback() {
		return executionContext.getCallback();
	}

	@Override
	public boolean hasCallbackActions() {
		return executionContext.hasCallbackActions();
	}

	@Override
	public CollectionKey getCollectionKey() {
		return executionContext.getCollectionKey();
	}

	@Override
	public Object getEntityInstance() {
		return executionContext.getEntityInstance();
	}

	@Override
	public Object getEntityId() {
		return executionContext.getEntityId();
	}

	@Override
	public boolean isEntityBatchLoad() {
		return executionContext.isEntityBatchLoad();
	}

	@Override
	public String getEntityUniqueKeyAttributePath() {
		return executionContext.getEntityUniqueKeyAttributePath();
	}

	@Override
	public Object getEntityUniqueKey() {
		return executionContext.getEntityUniqueKey();
	}

	@Override
	public EntityMappingType getRootEntityDescriptor() {
		return executionContext.getRootEntityDescriptor();
	}

	@Override
	public void registerLoadingEntityHolder(EntityHolder holder) {
		executionContext.registerLoadingEntityHolder( holder );
	}

	@Override
	public void afterStatement(LogicalConnectionImplementor logicalConnection) {
		executionContext.afterStatement( logicalConnection );
	}

	@Override
	public boolean hasQueryExecutionToBeAddedToStatistics() {
		return executionContext.hasQueryExecutionToBeAddedToStatistics();
	}

	@Override
	public boolean upgradeLocks() {
		return executionContext.upgradeLocks();
	}
}
