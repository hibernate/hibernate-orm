package org.hibernate.sql.results.internal;

import org.hibernate.LockMode;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.resource.jdbc.spi.LogicalConnectionImplementor;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.spi.Callback;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.entity.EntityFetch;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.sql.results.spi.RowReader;

/**
 * A {@link RowProcessingState} which serves the JDBC values of a row nested in a
 * value of the current row of the result set, and delegates everything else to the
 * state of the current row.
 *
 * @since 8.1
 */
public abstract class DelegatingRowProcessingState extends BaseExecutionContext implements RowProcessingState {
	protected final RowProcessingState processingState;

	protected DelegatingRowProcessingState(RowProcessingState processingState) {
		super( processingState.getSession() );
		this.processingState = processingState;
	}

	@Override
	public Object getResultRowIdentifier() {
		return processingState.getResultRowIdentifier();
	}

	@Override
	public boolean next() {
		return processingState.next();
	}

	@Override
	public boolean previous() {
		return processingState.previous();
	}

	@Override
	public boolean scroll(int numberOfRows) {
		return processingState.scroll( numberOfRows );
	}

	@Override
	public boolean position(int position) {
		return processingState.position( position );
	}

	@Override
	public int getPosition() {
		return processingState.getPosition();
	}

	@Override
	public void beforeFirst() {
		processingState.beforeFirst();
	}

	@Override
	public boolean first() {
		return processingState.first();
	}

	@Override
	public boolean last() {
		return processingState.last();
	}

	@Override
	public void afterLast() {
		processingState.afterLast();
	}

	@Override
	public boolean isFirst() {
		return processingState.isFirst();
	}

	@Override
	public boolean isLast() {
		return processingState.isLast();
	}

	@Override
	public <T extends InitializerData> T getInitializerData(int initializerId) {
		return processingState.getInitializerData( initializerId );
	}

	@Override
	public void setInitializerData(int initializerId, InitializerData state) {
		processingState.setInitializerData( initializerId, state );
	}

	@Override
	public JdbcValuesSourceProcessingState getJdbcValuesSourceProcessingState() {
		return processingState.getJdbcValuesSourceProcessingState();
	}

	@Override
	public LockMode determineEffectiveLockMode(String alias) {
		return processingState.determineEffectiveLockMode( alias );
	}

	@Override
	public boolean needsResolveState() {
		return processingState.needsResolveState();
	}

	@Override
	public RowReader<?> getRowReader() {
		return processingState.getRowReader();
	}

	@Override
	public void registerNonExists(EntityFetch fetch) {
		processingState.registerNonExists( fetch );
	}

	@Override
	public boolean isQueryCacheHit() {
		return processingState.isQueryCacheHit();
	}

	@Override
	public void finishRowProcessing(boolean wasAdded) {
		processingState.finishRowProcessing( wasAdded );
	}

	@Override
	public QueryOptions getQueryOptions() {
		return processingState.getQueryOptions();
	}

	@Override
	public QueryParameterBindings getQueryParameterBindings() {
		return processingState.getQueryParameterBindings();
	}

	@Override
	public boolean isScrollResult(){
		return processingState.isScrollResult();
	}

	@Override
	public Callback getCallback() {
		return processingState.getCallback();
	}

	@Override
	public boolean hasCallbackActions() {
		return processingState.hasCallbackActions();
	}

	@Override
	public CollectionKey getCollectionKey() {
		return processingState.getCollectionKey();
	}

	@Override
	public Object getEntityInstance() {
		return processingState.getEntityInstance();
	}

	@Override
	public Object getEntityId() {
		return processingState.getEntityId();
	}

	@Override
	public boolean isEntityBatchLoad() {
		return processingState.isEntityBatchLoad();
	}

	@Override
	public String getEntityUniqueKeyAttributePath() {
		return processingState.getEntityUniqueKeyAttributePath();
	}

	@Override
	public Object getEntityUniqueKey() {
		return processingState.getEntityUniqueKey();
	}

	@Override
	public EntityMappingType getRootEntityDescriptor() {
		return processingState.getRootEntityDescriptor();
	}

	@Override
	public void registerLoadingEntityHolder(EntityHolder holder) {
		processingState.registerLoadingEntityHolder( holder );
	}

	@Override
	public void afterStatement(LogicalConnectionImplementor logicalConnection) {
		processingState.afterStatement( logicalConnection );
	}

	@Override
	public boolean hasQueryExecutionToBeAddedToStatistics() {
		return processingState.hasQueryExecutionToBeAddedToStatistics();
	}
}
