package org.hibernate.persister.collection.mutation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.batch.spi.BatchKey;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.OperationResultChecker;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.jdbc.mutation.internal.NoBatchKeyAccess;
import org.hibernate.engine.jdbc.mutation.spi.BatchKeyAccess;
import org.hibernate.engine.jdbc.mutation.spi.MutationExecutorService;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.internal.ManyToManyCollectionPart;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.ColumnWriteFragment;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TableInsertSelect;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.MutationType;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.sql.model.internal.MutationOperationGroupFactory.noOperations;
import static org.hibernate.sql.model.internal.MutationOperationGroupFactory.singleOperation;

/// Maintains the history table of a collection table, in the
/// [history table][org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE]
/// temporal table mapping strategy.
///
/// A flush writes only the collection table. The rows it removes or rewrites
/// are recorded in the [work queue][org.hibernate.temporal.spi.HistoryWorkQueue],
/// and before the transaction completes, the history table is reconciled with
/// the collection table: each recorded row is [ended][#endRow], and then every
/// row of the collection table which the history table does not hold as an
/// open row is [copied][#copyRows] to it. So a row which was inserted and then
/// removed in one changeset never reaches the history table.
///
/// A row is recognized by its [identity][#hasRowIdentity]: the key of the
/// collection, together with the index, the identifier, or the element. The
/// rows of a bag have no identity, since a bag may hold an element twice, so
/// the rows added to a bag cannot be found by comparing the tables. They are
/// recorded too, and [inserted][#insertRow] one by one, unless the bag was
/// removed or recreated, in which case all its rows are ended and copied again.
///
/// @author Gavin King
/// @since 8.0
@Internal
public final class CollectionHistoryWriter {
	private static final OperationResultChecker ANY_ROW_COUNT = (statementDetails, affectedRowCount, batchPosition) -> true;

	private final CollectionMutationTarget mutationTarget;
	private final PluralAttributeMapping attribute;
	private final TemporalMapping temporalMapping;
	private final CollectionTableMapping historyTable;
	private final HistoryCollectionRowMutationHelper rowBindings;
	private final List<String> rowIdentityColumns;
	private final boolean rowIdentity;
	private final @Nullable String currentRowRestriction;
	private final MutationExecutorService mutationExecutorService;

	private final BasicBatchKey endRowBatchKey;
	private final BasicBatchKey endRowsBatchKey;
	private final BasicBatchKey copyBatchKey;
	private final BasicBatchKey insertBatchKey;

	private @Nullable MutationOperationGroup endRowGroup;
	private @Nullable MutationOperationGroup endRowsGroup;
	private @Nullable MutationOperationGroup copyGroup;
	private @Nullable MutationOperationGroup insertGroup;

	/// @param currentRowRestriction a restriction on the rows of the collection table
	///                              which belong to the collection, its columns qualified
	///                              by [TableInsertSelect#SOURCE_ALIAS], or `null`
	public CollectionHistoryWriter(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nullable String currentRowRestriction) {
		this.mutationTarget = mutationTarget;
		this.currentRowRestriction = currentRowRestriction;
		attribute = mutationTarget.getTargetPart();
		temporalMapping = castNonNull( attribute.getTemporalMapping() );
		final var persister = attribute.getCollectionDescriptor();
		historyTable = CollectionTableMapping.auxiliary(
				mutationTarget.getCollectionTableMapping(), temporalMapping.getTableName() );
		rowBindings = new HistoryCollectionRowMutationHelper(
				mutationTarget,
				historyTable.getTableName(),
				persister.getIndexColumnIsSettable(),
				persister.getElementColumnIsSettable(),
				persister.getIndexIncrementer()
		);
		rowIdentityColumns = rowIdentityColumns();
		// a set whose elements have only nullable columns is recreated like a bag
		rowIdentity = !rowIdentityColumns.isEmpty()
				&& ( attribute.getIdentifierDescriptor() != null
						|| mutationTarget.hasPhysicalIndexColumn()
						|| switch ( persister.getCollectionSemantics().getCollectionClassification() ) {
							case SET, SORTED_SET, ORDERED_SET -> true;
							default -> false;
						} );
		mutationExecutorService =
				persister.getFactory().getServiceRegistry().requireService( MutationExecutorService.class );
		final String role = mutationTarget.getRolePath();
		endRowBatchKey = new BasicBatchKey( role + "#HISTORY_END_ROW" );
		endRowsBatchKey = new BasicBatchKey( role + "#HISTORY_END" );
		copyBatchKey = new BasicBatchKey( role + "#HISTORY_COPY" );
		insertBatchKey = new BasicBatchKey( role + "#HISTORY_INSERT" );
	}

	@Nonnull
	public CollectionPersister getCollectionPersister() {
		return attribute.getCollectionDescriptor();
	}

	/// Whether a row of the collection table is identified by the key of the
	/// collection together with its index, its identifier, or its element.
	/// If not, the collection is a bag, which may hold an element twice, or
	/// its rows cannot be deleted one by one.
	public boolean hasRowIdentity() {
		return rowIdentity;
	}

	/// The identity of the row which holds the given entry of the collection:
	/// its identifier, its index, or the element it held when it was read.
	@Nonnull
	public Object getRowIdentity(@Nonnull PersistentCollection<?> collection, @Nonnull Object entry, int position) {
		if ( attribute.getIdentifierDescriptor() != null ) {
			return collection.getIdentifier( entry, position );
		}
		else if ( mutationTarget.hasPhysicalIndexColumn() ) {
			return collection.getIndex( entry, position, getCollectionPersister() );
		}
		else {
			return collection.getSnapshotElement( entry, position );
		}
	}

	/// Ends the open row with the given identity, if there is one.
	public void endRow(
			@Nonnull Object key,
			@Nonnull Object rowIdentity,
			@Nonnull SharedSessionContractImplementor session) {
		if ( endRowGroup == null ) {
			endRowGroup = operationGroup( MutationType.DELETE,
					getCollectionPersister().getRowMutationOperations().getDeleteRowOperation( historyTable ) );
		}
		execute( endRowGroup, endRowBatchKey, session,
				bindings -> rowBindings.bindDeleteRowRestrictions( key, rowIdentity, session, bindings ) );
	}

	/// Ends every open row of the collection with the given key.
	public void endRows(@Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		if ( endRowsGroup == null ) {
			final var producer = getCollectionPersister().getRowMutationOperations().getDeleteAllRowsOperationProducer();
			endRowsGroup = operationGroup( MutationType.DELETE,
					producer == null ? null : producer.createOperation( new MutatingTableReference( historyTable ) ) );
		}
		execute( endRowsGroup, endRowsBatchKey, session,
				bindings -> rowBindings.bindDeleteAllRestrictions( key, session, bindings ) );
	}

	/// Opens a row for each row of the collection with the given key which
	/// has no open row, as a copy of the row of the collection table.
	public void copyRows(@Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		if ( copyGroup == null ) {
			copyGroup = operationGroup( MutationType.INSERT,
					createCopy().createMutationOperation( null, getCollectionPersister().getFactory() ) );
		}
		execute( copyGroup, copyBatchKey, session, bindings -> {
			rowBindings.bindStartingValue( session, bindings );
			rowBindings.bindKeyRestrictions( key, session, bindings );
		} );
	}

	/// Opens a row for the given entry of a collection whose rows have no
	/// [identity][#hasRowIdentity].
	public void insertRow(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull Object entry,
			int position,
			@Nonnull SharedSessionContractImplementor session) {
		if ( insertGroup == null ) {
			insertGroup = operationGroup( MutationType.INSERT,
					getCollectionPersister().getRowMutationOperations().getInsertRowOperation( historyTable ) );
		}
		execute( insertGroup, insertBatchKey, session,
				bindings -> rowBindings.bindInsertValues( collection, key, entry, position, session, bindings ) );
	}

	private TableInsertSelect createCopy() {
		final var target = new MutatingTableReference( historyTable );
		final List<ColumnValueBinding> keyRestrictions = new ArrayList<>();
		attribute.getKeyDescriptor().getKeyPart().forEachSelectable( (position, key) -> {
			final var column = new ColumnReference( target, key );
			keyRestrictions.add( new ColumnValueBinding( column,
					new ColumnWriteFragment( "?", new ColumnValueParameter( column, ParameterUsage.RESTRICT ), key ) ) );
		} );
		final var keyColumns = keyColumns();
		final String currentTableName = mutationTarget.getCollectionTableMapping().getTableName();
		final List<String> copiedColumns = new ArrayList<>();
		for ( String column : temporalMapping.getCopiedColumns( currentTableName ) ) {
			if ( !keyColumns.contains( column ) ) {
				copiedColumns.add( column );
			}
		}
		// the ending column is left null, marking the row as open
		return new TableInsertSelect(
				target,
				mutationTarget,
				currentTableName,
				copiedColumns,
				List.of( temporalMapping.createStartingValueBinding(
						new ColumnReference( target, temporalMapping.getStartingColumnMapping() ) ) ),
				keyRestrictions,
				rowIdentityColumns,
				temporalMapping.getEndingColumnMapping().getSelectionExpression(),
				currentRowRestriction
		);
	}

	private Set<String> keyColumns() {
		final Set<String> keyColumns = new HashSet<>();
		attribute.getKeyDescriptor().getKeyPart().forEachSelectable(
				(position, key) -> keyColumns.add( key.getSelectionExpression() ) );
		return keyColumns;
	}

	/// The columns which identify a row among the rows with a given key.
	/// These are the columns which restrict the deletion of a single row.
	private List<String> rowIdentityColumns() {
		final List<String> columns = new ArrayList<>();
		final var identifierDescriptor = attribute.getIdentifierDescriptor();
		if ( identifierDescriptor != null ) {
			identifierDescriptor.forEachSelectable(
					(position, column) -> columns.add( column.getSelectionExpression() ) );
		}
		else if ( mutationTarget.hasPhysicalIndexColumn() ) {
			castNonNull( attribute.getIndexDescriptor() ).forEachSelectable( (position, column) -> {
				if ( !column.isFormula() ) {
					columns.add( column.getSelectionExpression() );
				}
			} );
		}
		else {
			attribute.getElementDescriptor().forEachSelectable( (position, column) -> {
				if ( !column.isFormula()
						&& ( attribute.getElementDescriptor() instanceof ManyToManyCollectionPart || !column.isNullable() ) ) {
					columns.add( column.getSelectionExpression() );
				}
			} );
		}
		columns.removeAll( keyColumns() );
		return columns;
	}

	private MutationOperationGroup operationGroup(MutationType type, @Nullable MutationOperation operation) {
		return operation == null
				? noOperations( type, mutationTarget )
				: singleOperation( type, mutationTarget, operation );
	}

	/// Executes an operation which accepts any row count, since the row it
	/// ends or copies may legitimately be absent.
	private void execute(
			MutationOperationGroup group,
			BatchKey batchKey,
			SharedSessionContractImplementor session,
			Consumer<JdbcValueBindings> binder) {
		if ( group.getNumberOfOperations() > 0 ) {
			final BatchKeyAccess batchKeyAccess = session.getTransactionCoordinator().isTransactionActive()
					? () -> batchKey
					: NoBatchKeyAccess.INSTANCE;
			final var executor = mutationExecutorService.createExecutor( batchKeyAccess, group, session );
			try {
				binder.accept( executor.getJdbcValueBindings() );
				executor.execute( null, null, null, ANY_ROW_COUNT, session );
			}
			finally {
				executor.release();
			}
		}
	}
}
