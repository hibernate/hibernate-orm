package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.Column;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.TableDetails;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.StatementMutationSupport;
import org.hibernate.persister.state.spi.MatchingIdTable;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.ValuesTableGroup;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;

import static org.hibernate.boot.model.internal.TemporalHelper.ROW_END;
import static org.hibernate.boot.model.internal.TemporalHelper.ROW_START;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.keyIn;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.addInsertSelection;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.copyStagedColumn;
import static org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer.getSqlTuple;

/// Keeps the revisions of the entities of a temporal hierarchy in the
/// [single table strategy][org.hibernate.temporal.TemporalTableStrategy#SINGLE_TABLE]
/// which mutation queries modify.
///
/// An insert starts the initial revision in the current changeset.
/// An update opens a new revision for each older current row and ends its
/// period of validity. A revision started in this changeset is updated in
/// place. A delete ends the period of validity of older rows and removes
/// only rows created in the current changeset.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkTemporalSupport implements StatementMutationSupport {
	private final EntityPersister rootPersister;
	private final TemporalMappingImpl temporalMapping;
	private final SessionFactoryImplementor factory;
	private final Map<String, List<String>> copiedColumns;
	private final Map<TableColumn, String> stagedColumnNames;
	private final String originalRevision;
	private final boolean joinedHierarchy;
	private volatile @Nullable ColumnTypes columnTypes;

	private record TableColumn(String table, String column) {
	}

	public EntityBulkTemporalSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		this.rootPersister = rootPersister;
		this.factory = creationContext.getSessionFactoryAccess().getSessionFactory();
		temporalMapping = (TemporalMappingImpl) castNonNull( rootPersister.getTemporalMapping() );
		joinedHierarchy = !temporalMapping.getJoinedTableEndings().isEmpty();
		final var dialect = creationContext.getDialect();
		final var rootClass =
				creationContext.getBootModel().getEntityBinding( rootPersister.getEntityName() )
						.getRootClass();
		final var bootStartingColumn = rootClass.getAuxiliaryColumn( ROW_START );
		final var bootEndingColumn = rootClass.getAuxiliaryColumn( ROW_END );
		final Map<String, List<String>> columns = new HashMap<>();
		final var staged = new HashMap<TableColumn, String>();
		for ( var table : rootClass.getSubclassTableClosure() ) {
			if ( !table.isAbstractUnionTable() ) {
				final var name = ( (AbstractEntityPersister) rootPersister ).determineTableName( table );
				final var copied = table.getColumns().stream()
						.filter( column -> !column.equals( bootStartingColumn ) && !column.equals( bootEndingColumn )
								&& column.getGeneratedAs() == null )
						.map( column -> column.getQuotedName( dialect ) )
						.toList();
				columns.put( name, copied );
				if ( joinedHierarchy ) {
					// Joined tables may use the same column name for different values and SQL types.
					for ( var column : copied ) {
						staged.computeIfAbsent(
								new TableColumn( name, column ),
								key -> availableName(
										rootClass,
										"hib_col_" + staged.size(),
										creationContext.getJdbcServices().getJdbcEnvironment().getIdentifierHelper().getPhysicalNameFactory()
								)
						);
					}
				}
			}
		}
		copiedColumns = Map.copyOf( columns );
		stagedColumnNames = Map.copyOf( staged );
		originalRevision = availableName(
				rootClass,
				"hib_revision",
				creationContext.getJdbcServices().getJdbcEnvironment().getIdentifierHelper().getPhysicalNameFactory()
		);
	}

	private static String availableName(
			PersistentClass rootClass,
			String name,
			PhysicalName.Factory names
	) {
		while ( containsColumn( rootClass, new Column( names.create( name, false ) ) ) ) {
			name += "_";
		}
		return name;
	}

	private static boolean containsColumn(PersistentClass rootClass, Column column) {
		for ( var table : rootClass.getSubclassTableClosure() ) {
			if ( table.getColumn( column ) != null ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public void applyInsertValues(@Nonnull InsertSelectStatement insert) {
		if ( !copiedColumns.containsKey( insert.getTargetTable().getTableExpression() ) ) {
			return;
		}
		insert.addTargetColumnReference( column( insert.getTargetTable(), temporalMapping.getStartingColumnMapping() ) );
		final var changeset = temporalMapping.createCurrentChangesetExpression();
		final var source = insert.getSourceSelectStatement();
		if ( source == null ) {
			for ( var values : insert.getValuesList() ) {
				values.getExpressions().add( changeset );
			}
		}
		else {
			source.visitQuerySpecs( query -> query.getSelectClause().addSqlSelection( new SqlSelectionImpl( changeset ) ) );
		}
	}

	@Override
	public void afterInsert(@Nullable MatchingIdTable ids, @Nonnull SharedSessionContractImplementor session) {
		session.getHistoryWorkQueue().revisionsCreatedByQuery( rootPersister.getEntityName() );
	}

	@Override
	public boolean requiresVersionIncrement(@Nonnull EntityPersister entityDescriptor, @Nonnull int[] assignedAttributes) {
		return !entityDescriptor.excludedFromTemporalVersioning( assignedAttributes, false );
	}

	@Override
	public @Nonnull Map<String, Column> getUpdateColumns(@Nonnull PersistentClass rootClass) {
		final Map<String, Column> columns = new LinkedHashMap<>();
		columns.put( originalRevision, rootClass.isVersioned() && !joinedHierarchy
				? rootClass.getVersion().getColumns().get( 0 )
				: rootClass.getAuxiliaryColumn( ROW_START ) );
		for ( var property : rootClass.getSubclassPropertyClosure() ) {
			if ( !property.isSynthetic() ) {
				for ( var selectable : property.getSelectables() ) {
					if ( selectable instanceof Column column && column.getGeneratedAs() == null ) {
						final var name = stagingColumnName( rootClass, property.getValue().getColumnContainer().requireTable(), column );
						if ( name != null ) {
							columns.putIfAbsent( name, column );
						}
					}
				}
			}
		}
		return columns;
	}

	private @Nullable String stagingColumnName(PersistentClass rootClass, Table table, Column column) {
		if ( ( !joinedHierarchy || table == rootClass.getTable() )
				&& rootClass.getKey().getColumns().contains( column ) ) {
			return null;
		}
		final var name = column.getQuotedName( factory.getJdbcServices().getDialect() );
		if ( joinedHierarchy ) {
			final var tableName = ( (AbstractEntityPersister) rootPersister ).determineTableName( table );
			return stagedColumnNames.get( new TableColumn( tableName, name ) );
		}
		return name;
	}

	@Override
	public @Nullable TableUpdate interpretTableUpdate(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull int[] assignedAttributes,
			@Nonnull UpdateStatement update,
			@Nullable Assignment implicitVersion,
			@Nonnull InsertSelectStatement saveIds,
			@Nonnull QuerySpec savedIds) {
		final var table = update.getTargetTable();
		final var columns = copiedColumns.get( table.getTableExpression() );
		if ( columns == null || entityDescriptor.excludedFromTemporalVersioning( assignedAttributes, false ) ) {
			return null;
		}

		final var statement = newStatement();
		final var start = column( table, temporalMapping.getStartingColumnMapping() );
		final var end = column( table, temporalMapping.getEndingColumnMapping() );
		final var changeset = castChangeset( statement );
		final var version = entityDescriptor.getVersionMapping();
		// The period start identifies the same revision in every joined table.
		final var revision = version == null || joinedHierarchy ? start : column( table, version );
		final var saved = (NamedTableReference) savedIds.getFromClause().getRoots().get( 0 ).getPrimaryTableReference();
		final var match = matchRevision( table, saved, revision, savedIds );
		final boolean joined = statement.supportsUpdateFrom();

		// The selection of matching ids is shared by all concrete tables of a
		// table-per-class hierarchy. Project the assignments exactly once.
		final boolean capture = saveIds.getTargetColumns().stream()
				.noneMatch( column -> originalRevision.equals( column.getColumnExpression() ) );
		if ( capture ) {
			// A subclass table might have no row for a matching identifier. Read
			// the original period start from the driving table of the query.
			final var source = saveIds.getSourceSelectStatement().getFirstQuerySpec();
			final var drivingTable = source.getFromClause().getRoots().get( 0 ).getPrimaryTableReference();
			addInsertSelection(
					saveIds,
					column( saveIds.getTargetTable(), originalRevision, revision.getJdbcMapping() ),
					joinedHierarchy ? new ColumnReference( drivingTable, temporalMapping.getStartingColumnMapping() ) : revision
			);
		}
		final var current = equal( start, changeset );
		final var older = notEqual( start, changeset );
		final var insert = insertRevisions( statement, table, savedIds, and( isNull( end ), older, match ) );
		final List<Assignment> updated = new ArrayList<>();
		for ( var assignment : update.getAssignments() ) {
			final var targets = assignment.getAssignable().getColumnReferences();
			final var value = assignment.getAssignedValue();
			if ( assignment == implicitVersion ) {
				// Only opening a new revision requires an implicit increment.
				addInsertSelection( insert, targets.get( 0 ), value );
				continue;
			}
			final var tuple = getSqlTuple( value );
			for ( int i = 0; i < targets.size(); i++ ) {
				final var target = targets.get( i );
				final var name = joinedHierarchy
						? stagedColumnNames.get( new TableColumn( table.getTableExpression(), target.getColumnExpression() ) )
						: target.getColumnExpression();
				if ( capture || joinedHierarchy ) {
					final var staged = new ColumnReference(
							saveIds.getTargetTable(),
							name,
							false,
							target.getValueTransformer(),
							target.getJdbcMapping()
					);
					addInsertSelection( saveIds, staged, tuple == null ? value : tuple.getExpressions().get( i ) );
				}
				final var stored = column( saved, name, target.getJdbcMapping() );
				final var raw = copyStagedColumn( insert, target, stored );
				final var assigned = joined ? stored : statement.selectValue( saved, stored, match );
				updated.add( new Assignment( raw, choose( current, assigned, raw ) ) );
			}
		}

		copyUnassignedColumns( insert, table, columns );
		// The ending column is left null, marking the row as current.
		addInsertSelection(
				insert,
				column( insert.getTargetTable(), temporalMapping.getStartingColumnMapping() ),
				changeset
		);

		// Match the original physical key, so this never touches the rows just inserted.
		final var until = temporalMapping.createCurrentChangesetExpression();
		updated.add( new Assignment( end, choose( older, until, end ) ) );
		final UpdateStatement mixed;
		if ( joined ) {
			final var from = statement.updateFrom( table, savedIds.getFromClause().getRoots().get( 0 ) );
			mixed = new UpdateStatement( table, from, updated, and( isNull( end ), match ) );
		}
		else {
			final var exists = statement.exists( statement.from( saved ), match );
			mixed = new UpdateStatement( table, updated, and( isNull( end ), exists ) );
		}
		// Usually all rows were replaced. In particular do not assign the
		// version of a closed row on databases with immutable primary keys.
		final var close = new UpdateStatement(
				table,
				List.of( new Assignment( end, until ) ),
				and( update.getRestriction(), older )
		);
		return new TableUpdate( insert, mixed, close );
	}

	private List<? extends TableDetails.KeyColumn> keyColumns(NamedTableReference table) {
		if ( joinedHierarchy ) {
			for ( var subtype : rootPersister.getSubMappingTypes() ) {
				final var details = subtype.getMappedTableDetails();
				if ( details.getTableName().equals( table.getTableExpression() ) ) {
					return details.getKeyDetails().getKeyColumns();
				}
			}
		}
		return rootPersister.getIdentifierTableMapping().getKeyMapping().getKeyColumns();
	}

	private Predicate matchRevision(
			NamedTableReference table,
			NamedTableReference saved,
			ColumnReference revision,
			QuerySpec savedIds) {
		final var key = keyColumns( table );
		final var match = new Junction( Junction.Nature.CONJUNCTION );
		for ( int i = 0; i < key.size(); i++ ) {
			final var id = savedIds.getSelectClause().getSqlSelections().get( i ).getExpression();
			match.add( equal( column( table, key.get( i ) ), id ) );
		}
		match.add( equal( revision, column( saved, originalRevision, revision.getJdbcMapping() ) ) );
		if ( savedIds.getWhereClauseRestrictions() != null ) {
			match.add( savedIds.getWhereClauseRestrictions() );
		}
		return match;
	}

	private static CaseSearchedExpression choose(Predicate condition, Expression value, ColumnReference otherwise) {
		final var expression = new CaseSearchedExpression( (BasicValuedMapping) otherwise.getJdbcMapping() );
		expression.when( condition, value );
		expression.otherwise( otherwise );
		return expression;
	}

	@Override
	public void afterUpdate(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull int[] assignedAttributes,
			@Nonnull SharedSessionContractImplementor session) {
		if ( !entityDescriptor.excludedFromTemporalVersioning( assignedAttributes, false ) ) {
			session.getHistoryWorkQueue().revisionsCreatedByQuery( rootPersister.getEntityName() );
		}
	}

	@Override
	public boolean beforeDelete(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			int matchedCount,
			@Nonnull SharedSessionContractImplementor session) {
		int remaining = matchedCount;
		for ( var table : ( (AbstractEntityPersister) entityDescriptor ).getConstraintOrderedTableNameClosure() ) {
			if ( copiedColumns.containsKey( table ) ) {
				final int closed = endCurrentRows( table, ids, session );
				if ( !joinedHierarchy || table.equals( rootPersister.getIdentifierTableName() ) ) {
					remaining = closed < 0 ? -1 : remaining - closed;
				}
			}
		}
		// Only revisions opened in this changeset still need physical deletion.
		return matchedCount <= 0 || remaining != 0;
	}

	/// Ends the period of validity of the current rows of revisions created
	/// before the current changeset.
	private int endCurrentRows(String tableName, MatchingIdTable ids, SharedSessionContractImplementor session) {
		final var statement = newStatement();
		final var table = table( tableName, "t" );
		final var endingMapping = temporalMapping.getEndingColumnMapping();
		return statement.executeUpdate(
				new UpdateStatement(
						table,
						List.of( new Assignment(
								column( table, endingMapping ),
								temporalMapping.createCurrentChangesetExpression()
						) ),
						and( olderCurrentRow( statement, table ), savedIn( statement, table, ids, session ) )
				),
				session
		);
	}

	private static InsertSelectStatement insertRevisions(
			BulkStatement statement,
			NamedTableReference source,
			QuerySpec savedIds,
			Predicate older
	) {
		final var target = table( source.getTableExpression(), InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( target, List.of() );
		final var select = statement.from( source );
		select.getFromClause().addRoot( savedIds.getFromClause().getRoots().get( 0 ) );
		select.applyPredicate( older );
		insert.setSourceSelectStatement( select );
		return insert;
	}

	private void copyUnassignedColumns(
			InsertSelectStatement insert,
			NamedTableReference source,
			List<String> columns
	) {
		final var assigned = new HashSet<String>();
		for ( var column : insert.getTargetColumns() ) {
			assigned.add( column.getColumnExpression() );
		}
		final var types = columnTypes();
		for ( var name : columns ) {
			if ( !assigned.contains( name ) ) {
				final var type = types.get( source.getTableExpression(), name );
				addInsertSelection(
						insert,
						column( insert.getTargetTable(), name, type ),
						column( source, name, type )
				);
			}
		}
	}

	/// Restricts rows to current rows of revisions created before the current changeset.
	private Predicate olderCurrentRow(BulkStatement statement, NamedTableReference table) {
		final var startingMapping = temporalMapping.getStartingColumnMapping();
		return and(
				isNull( column( table, temporalMapping.getEndingColumnMapping() ) ),
				notEqual( column( table, startingMapping ), castChangeset( statement ) )
		);
	}

	/// Check the open revisions of a batch of managed entities together. Cache
	/// hits for the transaction, and let the batch fetch queue remember misses
	/// for this flush only. A later mutation query can turn a miss into a hit.
	boolean isRevisionCreatedByQuery(EntityKey key, SharedSessionContractImplementor session) {
		final int queryCount = session.getHistoryWorkQueue().revisionQueryCount( rootPersister.getEntityName() );
		if ( queryCount == 0 ) {
			return false;
		}
		final var persister = key.getPersister();
		final var context = session.getPersistenceContextInternal();
		final var batch = context.getBatchFetchQueue().getTemporalRevisionBatch( key, batchSize( persister ), queryCount );
		if ( batch.isEmpty() ) {
			return false;
		}
		final var statement = newStatement();
		final var table = table( persister.getIdentifierTableName(), "t" );
		final var query = statement.from( table, true );
		final var start = column( table, temporalMapping.getStartingColumnMapping() );
		query.applyPredicate( isNull( column( table, temporalMapping.getEndingColumnMapping() ) ) );
		query.applyPredicate( equal( start, castChangeset( statement ) ) );
		final var integer = factory.getTypeConfiguration().getBasicTypeForJavaType( Integer.class );
		final var position = restrictToBatch( statement, query, table, batch, integer, session );
		final boolean cache = session.getTransactionCoordinator().isTransactionActive();
		boolean found = false;
		for ( var index : statement.select( query, position, integer, session ) ) {
			final var member = batch.get( index );
			if ( cache ) {
				context.registerUpdatedTemporalRevision( member );
			}
			found |= key.equals( member );
		}
		return found;
	}

	private int batchSize(EntityPersister persister) {
		final var dialect = factory.getJdbcServices().getDialect();
		final int columns = persister.getIdentifierMapping().getJdbcTypeCount();
		// Leave room for the changeset parameter.
		final int size = dialect.getBatchLoadSizingStrategy().determineOptimalBatchLoadSize( columns, 256, false );
		final int limit = dialect.getParameterLimits().parameterCountLimit();
		return limit > 0 && size * columns == limit ? Math.max( 1, size - 1 ) : size;
	}

	/// Let the database match identifiers, including any column transformations.
	/// Returning the position avoids reconstructing composite identifiers and
	/// does not assume Java and SQL agree on equality (for example, CHAR padding).
	private Expression restrictToBatch(
			BulkStatement statement,
			QuerySpec query,
			NamedTableReference table,
			List<EntityKey> batch,
			BasicType<Integer> integer,
			SharedSessionContractImplementor session
	) {
		final var persister = batch.get( 0 ).getPersister();
		final var columns = persister.getIdentifierTableMapping().getKeyMapping().getKeyColumns();
		final List<Values> rows = new ArrayList<>( batch.size() );
		for ( int i = 0; i < batch.size(); i++ ) {
			final List<Expression> values = new ArrayList<>( columns.size() + 1 );
			values.add( new QueryLiteral<>( i, integer ) );
			persister.getIdentifierMapping().breakDownJdbcValues(
					batch.get( i ).getIdentifier(),
					(index, value, mapping) -> {
						final var column = columns.get( index );
						final var parameter = new JdbcParameterImpl( column.getJdbcMapping() );
						statement.bind( parameter, value );
						values.add( batch.size() == 1 ? parameter : statement.cast( parameter, column ) );
					},
					session
			);
			rows.add( new Values( values ) );
		}
		if ( batch.size() == 1 ) {
			final var values = rows.get( 0 ).getExpressions();
			for ( int i = 0; i < columns.size(); i++ ) {
				query.applyPredicate( equal( new ColumnReference( table, columns.get( i ) ), values.get( i + 1 ) ) );
			}
			return values.get( 0 );
		}
		final List<String> names = new ArrayList<>( columns.size() + 1 );
		names.add( "hib_pos" );
		for ( int i = 0; i < columns.size(); i++ ) {
			names.add( "k" + i );
		}
		final var ids = new ValuesTableGroup( new NavigablePath( "ids" ), null, rows, "ids", names, true, factory );
		query.getFromClause().addRoot( ids );
		final var reference = ids.getPrimaryTableReference();
		for ( int i = 0; i < columns.size(); i++ ) {
			final var column = columns.get( i );
			final var id = new ColumnReference( reference, names.get( i + 1 ), column.getJdbcMapping() );
			query.applyPredicate( equal( new ColumnReference( table, column ), id ) );
		}
		return new ColumnReference( reference, names.get( 0 ), integer );
	}

	/// Compare the changeset at the precision at which the database stores it.
	private Expression castChangeset(BulkStatement statement) {
		final var changeset = temporalMapping.createCurrentChangesetExpression();
		return temporalMapping.getCurrentTimestampFunction() == null
				? statement.cast( changeset, temporalMapping.getStartingColumnMapping() )
				: changeset;
	}

	/// Restricts the rows of the given table to those whose identifiers the
	/// current mutation query saved in the id table.
	private Predicate savedIn(
			BulkStatement statement,
			NamedTableReference table,
			MatchingIdTable ids,
			SharedSessionContractImplementor session) {
		final var idTable = table( ids.getTableName(), "i" );
		final var select = statement.from( idTable );
		final @Nullable String idTableUidColumn = ids.getSessionUidColumnName();
		if ( idTableUidColumn != null ) {
			final var uidMapping = castNonNull( ids.getSessionUidJdbcMapping() );
			final var parameter = new JdbcParameterImpl( uidMapping );
			statement.bind( parameter, ids.getSessionUid( session ) );
			select.applyPredicate( equal( column( idTable, idTableUidColumn, uidMapping ), parameter ) );
		}
		final var idColumns = ids.getIdColumnNames();
		final var keyColumns = keyColumns( table );
		final List<Expression> key = new ArrayList<>( keyColumns.size() );
		for ( int i = 0; i < keyColumns.size(); i++ ) {
			final var keyColumn = keyColumns.get( i );
			final var id = column( idTable, idColumns.get( i ), keyColumn.getJdbcMapping() );
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl( id ) );
			key.add( column( table, keyColumn ) );
		}
		return keyIn( key, select );
	}

	private ColumnTypes columnTypes() {
		var types = columnTypes;
		if ( types == null ) {
			columnTypes = types = new ColumnTypes( rootPersister, factory );
		}
		return types;
	}

	private BulkStatement newStatement() {
		return new BulkStatement( factory, rootPersister );
	}
}
