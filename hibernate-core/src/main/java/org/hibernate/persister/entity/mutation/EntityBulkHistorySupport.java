package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.MatchingIdTable;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// Writes the revisions of the entities of a temporal hierarchy in the
/// [history table strategy][org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE]
/// which mutation queries modified.
///
/// The entities which mutation queries modified, and then the changes a session
/// made to them, are merged into the change table of the hierarchy by the same
/// rules as the history work queue merges the changes of an entity. When the
/// transaction completes, the open revisions of the entities in the change table
/// are ended, copied, or refreshed by one statement for each history table, and
/// the rows of the transaction are removed from the change table.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkHistorySupport extends EntityBulkChangeSupport {
	/// A history table, with the table holding the current rows it copies.
	///
	/// @param keyColumns the key columns of the table, which the history table copies
	/// @param copiedColumns the columns the history table copies, including the key columns
	/// @param refreshedColumns the columns which may be refreshed in an open revision
	private record HistoryTable(
			String tableName,
			String historyTableName,
			List<String> keyColumns,
			List<String> copiedColumns,
			List<String> refreshedColumns,
			TemporalMappingImpl temporalMapping) {
	}

	private volatile @Nullable List<HistoryTable> historyTables;

	public EntityBulkHistorySupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		super( rootPersister, creationContext );
	}

	@Override
	public void afterUpdate(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull int[] assignedAttributes,
			@Nonnull SharedSessionContractImplementor session) {
		// an update of attributes excluded from versioning refreshes the open revision
		final int change = entityDescriptor.excludedFromTemporalVersioning( assignedAttributes, false )
				? REFRESHED
				: UPDATED;
		session.getHistoryWorkQueue().enqueueBulkChange( this, change, ids, session );
	}

	@Override
	public void beforeDelete(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull SharedSessionContractImplementor session) {
		session.getHistoryWorkQueue().enqueueBulkChange( this, DELETED, ids, session );
	}

	/// Writes the revisions of the entities in the change table, and removes the
	/// rows of the transaction from the change table.
	public void writeRevisions(@Nonnull UUID transactionUid, @Nonnull SharedSessionContractImplementor session) {
		final var tables = historyTables();
		// end every superseded revision before opening any new one
		for ( var table : tables ) {
			final var update = newSql().append( "update " ).append( table.historyTableName )
					.append( " set " ).append( endingColumn( table ) ).append( '=' );
			changesetId( update, timestampFunction( table ), changesetId( table, session ),
					table.temporalMapping.getEndingColumnMapping() );
			update.append( " where " ).append( endingColumn( table ) ).append( " is null and " );
			recorded( update, table.historyTableName, table.keyColumns, transactionUid, UPDATED, DELETED )
					.executeUpdate( session );
		}
		for ( var table : tables ) {
			copyCurrentRows( table, transactionUid, session );
		}
		for ( var table : tables ) {
			if ( !table.refreshedColumns.isEmpty() ) {
				refreshOpenRevisions( table, transactionUid, session );
			}
		}
		clear( transactionUid, session );
	}

	private void copyCurrentRows(HistoryTable table, UUID transactionUid, SharedSessionContractImplementor session) {
		final var startingMapping = table.temporalMapping.getStartingColumnMapping();
		final var insert = newSql().append( "insert into " ).append( table.historyTableName ).append( " (" );
		for ( String column : table.copiedColumns ) {
			insert.append( column ).append( ',' );
		}
		// the ending column is left null, marking the revision as open
		insert.append( startingMapping.getSelectionExpression() ).append( ") select " );
		for ( String column : table.copiedColumns ) {
			insert.append( "s." ).append( column ).append( ',' );
		}
		selectedChangesetId( insert, timestampFunction( table ), changesetId( table, session ), startingMapping );
		insert.append( " from " ).append( table.tableName ).append( " s where " );
		recorded( insert, "s", table.keyColumns, transactionUid, CREATED, UPDATED ).executeUpdate( session );
	}

	/// Copies the columns of the current row to the open revision of an entity
	/// whose changes do not warrant a new revision.
	private void refreshOpenRevisions(
			HistoryTable table,
			UUID transactionUid,
			SharedSessionContractImplementor session) {
		final var update = newSql().append( "update " ).append( table.historyTableName ).append( " set " );
		for ( int i = 0; i < table.refreshedColumns.size(); i++ ) {
			final String column = table.refreshedColumns.get( i );
			if ( i > 0 ) {
				update.append( ',' );
			}
			update.append( column ).append( "=(select s." ).append( column )
					.append( " from " ).append( table.tableName ).append( " s where " );
			for ( int j = 0; j < table.keyColumns.size(); j++ ) {
				final String keyColumn = table.keyColumns.get( j );
				if ( j > 0 ) {
					update.append( " and " );
				}
				update.append( "s." ).append( keyColumn ).append( '=' )
						.append( table.historyTableName ).append( '.' ).append( keyColumn );
			}
			update.append( ')' );
		}
		update.append( " where " ).append( endingColumn( table ) ).append( " is null and " );
		recorded( update, table.historyTableName, table.keyColumns, transactionUid, REFRESHED )
				.executeUpdate( session );
	}

	private static String endingColumn(HistoryTable table) {
		return table.temporalMapping.getEndingColumnMapping().getSelectionExpression();
	}

	private static @Nullable String timestampFunction(HistoryTable table) {
		return table.temporalMapping.getCurrentTimestampFunction();
	}

	private static @Nullable Object changesetId(HistoryTable table, SharedSessionContractImplementor session) {
		return timestampFunction( table ) == null ? session.getCurrentChangesetIdentifier() : null;
	}

	private List<HistoryTable> historyTables() {
		var tables = historyTables;
		if ( tables == null ) {
			tables = new ArrayList<>();
			final Set<String> tableNames = new HashSet<>();
			addHistoryTable( getRootPersister(), tables, tableNames );
			for ( var subtype : getRootPersister().getSubMappingTypes() ) {
				addHistoryTable( subtype.getEntityPersister(), tables, tableNames );
			}
			historyTables = tables = List.copyOf( tables );
		}
		return tables;
	}

	private static void addHistoryTable(EntityPersister persister, List<HistoryTable> tables, Set<String> tableNames) {
		final var temporalMapping = (TemporalMappingImpl) persister.getTemporalMapping();
		if ( temporalMapping != null ) {
			final var currentTable = persister.getIdentifierTableMapping();
			final String historyTableName = temporalMapping.getTableName();
			if ( tableNames.add( historyTableName ) ) {
				final List<String> keyColumns = new ArrayList<>();
				currentTable.getKeyMapping().forEachKeyColumn( (position, key) -> keyColumns.add( key.getColumnName() ) );
				final var copiedColumns = temporalMapping.getCopiedColumns( currentTable.getTableName() );
				final List<String> refreshedColumns = new ArrayList<>( copiedColumns );
				refreshedColumns.removeAll( keyColumns );
				final SelectableMapping versionMapping = persister.getVersionMapping();
				if ( versionMapping != null ) {
					// the version belongs to the primary key of the history table
					refreshedColumns.remove( versionMapping.getSelectionExpression() );
				}
				tables.add( new HistoryTable(
						currentTable.getTableName(),
						historyTableName,
						List.copyOf( keyColumns ),
						List.copyOf( copiedColumns ),
						List.copyOf( refreshedColumns ),
						castNonNull( temporalMapping )
				) );
			}
		}
	}
}
