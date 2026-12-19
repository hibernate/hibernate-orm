package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.persister.state.spi.MatchingIdTable;

import static org.hibernate.boot.model.internal.TemporalHelper.ROW_END;
import static org.hibernate.boot.model.internal.TemporalHelper.ROW_START;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// Keeps the revisions of the entities of a temporal hierarchy in the
/// [single table strategy][org.hibernate.temporal.TemporalTableStrategy#SINGLE_TABLE]
/// which mutation queries modify.
///
/// Before a mutation query updates the current rows of the entities, a copy
/// of each current row is inserted as a new revision starting in the current
/// changeset, and the period of validity of the copied row is ended. The
/// mutation query then updates the current rows. Before a mutation query
/// deletes the current rows, their period of validity is ended, so that the
/// mutation query deletes only the rows of revisions created in the current
/// changeset, which have no period of validity. A revision created in the
/// current changeset is neither copied nor ended.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkTemporalSupport implements EntityMutationQuerySupport {
	private final EntityPersister rootPersister;
	private final TemporalMappingImpl temporalMapping;
	private final SessionFactoryImplementor factory;
	private final String tableName;
	private final List<String> keyColumns;
	private final List<String> copiedColumns;
	private final String startingColumn;
	private final String endingColumn;

	public EntityBulkTemporalSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		this.rootPersister = rootPersister;
		this.factory = creationContext.getSessionFactory();
		temporalMapping = (TemporalMappingImpl) castNonNull( rootPersister.getTemporalMapping() );
		tableName = temporalMapping.getTableName();
		startingColumn = temporalMapping.getStartingColumnMapping().getSelectionExpression();
		endingColumn = temporalMapping.getEndingColumnMapping().getSelectionExpression();
		final var dialect = creationContext.getDialect();
		final var rootClass =
				creationContext.getBootModel().getEntityBinding( rootPersister.getEntityName() )
						.getRootClass();
		final var bootStartingColumn = rootClass.getAuxiliaryColumn( ROW_START );
		final var bootEndingColumn = rootClass.getAuxiliaryColumn( ROW_END );
		final List<String> keyColumns = new ArrayList<>();
		for ( var column : rootClass.getKey().getColumns() ) {
			keyColumns.add( column.getQuotedName( dialect ) );
		}
		this.keyColumns = keyColumns;
		final List<String> copiedColumns = new ArrayList<>();
		for ( var column : rootClass.getRootTable().getColumns() ) {
			// a column computed by the database is computed again for the copy
			if ( column != bootStartingColumn && column != bootEndingColumn && column.getGeneratedAs() == null ) {
				copiedColumns.add( column.getQuotedName( dialect ) );
			}
		}
		this.copiedColumns = copiedColumns;
	}

	@Override
	public void beforeUpdate(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull int[] assignedAttributes,
			@Nonnull SharedSessionContractImplementor session) {
		// an update of attributes excluded from versioning updates the current revision
		if ( !entityDescriptor.excludedFromTemporalVersioning( assignedAttributes, false ) ) {
			copyCurrentRows( ids, session );
			endCurrentRows( ids, session );
			session.getPersistenceContextInternal()
					.registerTemporalRevisionsCreatedByQuery( rootPersister.getEntityName() );
		}
	}

	@Override
	public void beforeDelete(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull SharedSessionContractImplementor session) {
		endCurrentRows( ids, session );
	}

	/// Ends the period of validity of the current rows of revisions created
	/// before the current changeset.
	private void endCurrentRows(MatchingIdTable ids, SharedSessionContractImplementor session) {
		final var update = newSql().append( "update " ).append( tableName )
				.append( " set " ).append( endingColumn ).append( '=' );
		changeset( update, session ).append( " where " );
		olderCurrentRow( update, tableName, session ).append( " and " );
		savedIn( update, tableName, ids, session ).executeUpdate( session );
	}

	/// Inserts a new revision starting in the current changeset, copied from each
	/// current row of a revision created before the current changeset.
	private void copyCurrentRows(MatchingIdTable ids, SharedSessionContractImplementor session) {
		final var insert = newSql().append( "insert into " ).append( tableName ).append( " (" );
		for ( String column : copiedColumns ) {
			insert.append( column ).append( ',' );
		}
		insert.append( startingColumn ).append( ',' ).append( endingColumn ).append( ") select " );
		for ( String column : copiedColumns ) {
			insert.append( "s." ).append( column ).append( ',' );
		}
		final var startingMapping = temporalMapping.getStartingColumnMapping();
		castChangeset( insert, startingMapping, session ).append( ",null from " ).append( tableName )
				.append( " s where " );
		olderCurrentRow( insert, "s", session ).append( " and " );
		savedIn( insert, "s", ids, session ).executeUpdate( session );
	}

	/// Restricts rows to current rows of revisions created before the current changeset.
	private MutationQuerySql olderCurrentRow(
			MutationQuerySql sql,
			String qualifier,
			SharedSessionContractImplementor session) {
		sql.append( qualifier ).append( '.' ).append( endingColumn ).append( " is null and " )
				.append( qualifier ).append( '.' ).append( startingColumn ).append( "<>" );
		return castChangeset( sql, temporalMapping.getStartingColumnMapping(), session );
	}

	/// Whether the open row of the entity with the given identifier holds a
	/// revision which a mutation query created in the current changeset.
	public boolean isRevisionCreatedByQuery(@Nonnull Object id, @Nonnull SharedSessionContractImplementor session) {
		if ( !session.getPersistenceContextInternal()
				.wereTemporalRevisionsCreatedByQuery( rootPersister.getEntityName() ) ) {
			return false;
		}
		final var startingMapping = temporalMapping.getStartingColumnMapping();
		final var select = newSql().append( "select 1 from " ).append( tableName )
				.append( " where " ).append( endingColumn ).append( " is null and " )
				.append( startingColumn ).append( '=' );
		castChangeset( select, startingMapping, session );
		rootPersister.getIdentifierMapping().breakDownJdbcValues(
				id,
				(valueIndex, value, jdbcValueMapping) ->
						select.append( " and " ).append( keyColumns.get( valueIndex ) ).append( '=' )
								.parameter( value, jdbcValueMapping.getJdbcMapping() ),
				session
		);
		return select.executeQuery( session ) != null;
	}

	private MutationQuerySql changeset(MutationQuerySql sql, SharedSessionContractImplementor session) {
		final String timestampFunction = temporalMapping.getCurrentTimestampFunction();
		return timestampFunction == null
				? sql.parameter( session.getCurrentChangesetIdentifier(), temporalMapping.getJdbcMapping() )
				: sql.append( timestampFunction );
	}

	/// The current changeset, converted to the type of the column it is compared
	/// with as it is when it is assigned to the column.
	private MutationQuerySql castChangeset(
			MutationQuerySql sql,
			SelectableMapping mapping,
			SharedSessionContractImplementor session) {
		final String timestampFunction = temporalMapping.getCurrentTimestampFunction();
		return timestampFunction == null
				? sql.castParameter( session.getCurrentChangesetIdentifier(), mapping.getJdbcMapping(), mapping.toSize() )
				: sql.append( timestampFunction );
	}

	/// Restricts the rows of the target table to those whose identifiers the
	/// current mutation query saved in the id table.
	private MutationQuerySql savedIn(
			MutationQuerySql sql,
			String qualifier,
			MatchingIdTable ids,
			SharedSessionContractImplementor session) {
		sql.append( "exists (select 1 from " ).append( ids.getTableName() ).append( " i where " );
		final @Nullable String idTableUidColumn = ids.getSessionUidColumnName();
		String separator = "";
		if ( idTableUidColumn != null ) {
			sql.append( "i." ).append( idTableUidColumn ).append( '=' )
					.parameter( ids.getSessionUid( session ), castNonNull( ids.getSessionUidJdbcMapping() ) );
			separator = " and ";
		}
		final var idColumns = ids.getIdColumnNames();
		for ( int i = 0; i < keyColumns.size(); i++ ) {
			sql.append( separator ).append( "i." ).append( idColumns.get( i ) ).append( '=' )
					.append( qualifier ).append( '.' ).append( keyColumns.get( i ) );
			separator = " and ";
		}
		return sql.append( ')' );
	}

	private MutationQuerySql newSql() {
		return new MutationQuerySql( factory );
	}
}
