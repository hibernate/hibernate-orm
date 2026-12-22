package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;

/// Writes the revisions of the entities of a temporal hierarchy in the
/// [history table strategy][org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE]
/// which mutation queries modified.
///
/// At transaction completion, close superseded revisions, refresh the
/// revisions which remain open, and finally copy the new revisions from
/// the current rows. Each step takes at most one statement per history table.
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
	private volatile @Nullable ColumnTypes columnTypes;

	public EntityBulkHistorySupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		super( rootPersister, creationContext );
	}

	@Override
	protected Changes changes(@Nonnull SharedSessionContractImplementor session) {
		return session.getHistoryWorkQueue().bulkChanges( this );
	}

	@Override
	public boolean requiresVersionIncrement(@Nonnull EntityPersister entityDescriptor, @Nonnull int[] assignedAttributes) {
		// The version is part of the primary key of the history table.
		return !entityDescriptor.excludedFromTemporalVersioning( assignedAttributes, false );
	}

	@Override
	public Change updateKind(EntityPersister target, int[] assignedAttributes) {
		return target.excludedFromTemporalVersioning( assignedAttributes, false ) ? Change.REFRESH : Change.UPDATE;
	}

	/// Writes the revisions of the entities in the change log.
	public void writeRevisions(@Nonnull Changes changes, @Nonnull SharedSessionContractImplementor session) {
		final var tables = historyTables();
		final boolean onlyRefreshes = hasOnlyRefreshes( changes );
		// End every superseded revision before opening any new one.
		if ( !onlyRefreshes && !hasOnlyCreations( changes ) ) {
			for ( var table : tables ) {
				endRevisions( table, changes, session );
			}
		}
		// Refresh before copying new revisions. Only entities with no recorded
		// change still have an open revision at this point.
		if ( hasRefreshes( changes ) ) {
			for ( var table : tables ) {
				if ( !table.refreshedColumns.isEmpty() ) {
					refreshOpenRevisions( table, changes, session );
				}
			}
		}
		if ( !onlyRefreshes && !hasOnlyRemovals( changes ) ) {
			for ( var table : tables ) {
				copyCurrentRows( table, changes, session );
			}
		}
	}

	private void endRevisions(HistoryTable table, Changes changes, SharedSessionContractImplementor session) {
		final var statement = newStatement();
		final var history = table( table.historyTableName, "h" );
		final var endingMapping = table.temporalMapping.getEndingColumnMapping();
		statement.executeUpdate(
				new UpdateStatement(
						history,
						List.of( new Assignment(
								column( history, endingMapping ),
								changesetId( statement, timestampFunction( table ), changesetId( table, session ), endingMapping )
						) ),
						and(
								isNull( column( history, endingMapping ) ),
								logged( statement, keyColumns( table, history ), changes, Logged.RECORDED )
						)
				),
				session
		);
	}

	private void copyCurrentRows(HistoryTable table, Changes changes, SharedSessionContractImplementor session) {
		final var statement = newStatement();
		final var history = table( table.historyTableName, InsertSelectStatement.DEFAULT_ALIAS );
		final var current = table( table.tableName, "s" );
		final var insert = new InsertSelectStatement( history, List.of() );
		final var select = statement.from( current );
		final var types = columnTypes();
		for ( String column : table.copiedColumns ) {
			final var type = types.get( table.tableName, column );
			insert.addTargetColumnReference( column( history, column, type ) );
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl( column( current, column, type ) ) );
		}
		// the ending column is left null, marking the revision as open
		final var startingMapping = table.temporalMapping.getStartingColumnMapping();
		insert.addTargetColumnReference( column( history, startingMapping ) );
		select.getSelectClause().addSqlSelection( new SqlSelectionImpl(
				changesetId( statement, timestampFunction( table ), changesetId( table, session ), startingMapping )
		) );
		select.applyPredicate( logged( statement, keyColumns( table, current ), changes, Logged.RECORDED ) );
		insert.setSourceSelectStatement( select );
		statement.executeUpdate( insert, session );
	}

	/// Copies the columns of the current row to the open revision of an entity
	/// whose changes do not warrant a new revision.
	private void refreshOpenRevisions(
			HistoryTable table,
			Changes changes,
			SharedSessionContractImplementor session) {
		final var statement = newStatement();
		final var history = table( table.historyTableName, "h" );
		final var types = columnTypes();
		final var current = table( table.tableName, "s" );
		final var match = sameKey( table, current, history );
		final boolean joined = statement.supportsUpdateFrom();
		final List<Assignment> assignments = new ArrayList<>();
		for ( var name : table.refreshedColumns ) {
			final var type = types.get( table.tableName, name );
			final var value = column( current, name, type );
			assignments.add( new Assignment(
					column( history, name, type ),
					joined ? value : statement.selectValue( current, value, match )
			) );
		}
		final var open = and(
				isNull( column( history, table.temporalMapping.getEndingColumnMapping() ) ),
				logged( statement, keyColumns( table, history ), changes, Logged.ANY )
		);
		if ( joined ) {
			final var from = statement.updateFrom( history, statement.tableGroup( current ) );
			statement.executeUpdate( new UpdateStatement( history, from, assignments, and( match, open ) ), session );
		}
		else {
			statement.executeUpdate( new UpdateStatement( history, assignments, open ), session );
		}
	}

	/// The key columns of the given reference to the current table or history table.
	private List<ColumnReference> keyColumns(HistoryTable table, NamedTableReference reference) {
		final var types = columnTypes();
		final List<ColumnReference> columns = new ArrayList<>();
		for ( String column : table.keyColumns ) {
			columns.add( column( reference, column, types.get( table.tableName, column ) ) );
		}
		return columns;
	}

	/// Restricts rows of the current table to those with the key of the given row of
	/// the history table.
	private Predicate sameKey(HistoryTable table, NamedTableReference current, NamedTableReference history) {
		final var currentKey = keyColumns( table, current );
		final var historyKey = keyColumns( table, history );
		final var restrictions = new Predicate[currentKey.size()];
		for ( int i = 0; i < restrictions.length; i++ ) {
			restrictions[i] = equal( currentKey.get( i ), historyKey.get( i ) );
		}
		return and( restrictions );
	}

	private ColumnTypes columnTypes() {
		var types = columnTypes;
		if ( types == null ) {
			columnTypes = types = new ColumnTypes( getRootPersister(), getFactory() );
		}
		return types;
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
		if ( persister instanceof UnionSubclassEntityPersister && persister.isAbstract() ) {
			return;
		}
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
