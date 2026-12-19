package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.Internal;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.persister.state.spi.MatchingIdTable;
import org.hibernate.query.sqm.mutation.internal.temptable.PersistentTableStrategy;

import static org.hibernate.dialect.temptable.internal.TemporaryTable.CHANGE_TABLE_PREFIX;
import static org.hibernate.dialect.temptable.internal.TemporaryTable.CHANGE_TYPE_COLUMN;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// Keeps the net changes which mutation queries, and then the session, made
/// to the entities of a hierarchy during a transaction, so that the rows a
/// state-management strategy keeps for them are written when it completes.
///
/// A mutation query saves the identifiers of the entities whose rows it
/// modifies in an id table. They are then merged into the _change table_ of
/// the hierarchy, which holds the identifier of each entity a mutation query
/// modified during the transaction, with the kind of its net change. Changes
/// made by a session to an entity of the hierarchy after the first mutation
/// query are merged into the change table too, so that the changes to an
/// entity are merged in the order they happened.
///
/// @author Gavin King
/// @since 8.1
@Internal
public abstract class EntityBulkChangeSupport implements EntityMutationQuerySupport {
	/// An entity created by the transaction.
	public static final int CREATED = 0;
	/// An entity updated by the transaction.
	public static final int UPDATED = 1;
	/// An entity deleted by the transaction.
	public static final int DELETED = 2;
	/// An entity created and then deleted by the transaction.
	public static final int CANCELED = 3;
	/// An entity updated by the transaction only in attributes whose
	/// changes the strategy does not record as changes.
	public static final int REFRESHED = 4;

	private final EntityPersister rootPersister;
	private final TemporaryTable changeTable;
	private final PersistentTableStrategy changeTableStrategy;
	private final SessionFactoryImplementor factory;
	private final List<String> keyColumns;

	protected EntityBulkChangeSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		this.rootPersister = rootPersister;
		this.factory = creationContext.getSessionFactory();
		final var dialect = creationContext.getDialect();
		final var persistentStrategy = dialect.getPersistentTemporaryTableStrategy();
		changeTable = TemporaryTable.createChangeTable(
				creationContext.getBootModel().getEntityBinding( rootPersister.getEntityName() ),
				basename -> persistentStrategy.adjustTemporaryTableName( CHANGE_TABLE_PREFIX + basename ),
				dialect,
				creationContext
		);
		changeTableStrategy = new PersistentTableStrategy( changeTable, factory ) {};
		final List<String> keyColumns = new ArrayList<>();
		for ( var column : changeTable.getColumns() ) {
			if ( column.isPrimaryKey() && column != changeTable.getSessionUidColumn() ) {
				keyColumns.add( column.getColumnName() );
			}
		}
		this.keyColumns = keyColumns;
	}

	@Override
	public void prepare(
			@Nonnull MappingModelCreationProcess creationProcess,
			@Nonnull JdbcConnectionAccess connectionAccess) {
		changeTableStrategy.prepare( creationProcess, connectionAccess );
	}

	@Override
	public void release(
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nonnull JdbcConnectionAccess connectionAccess) {
		changeTableStrategy.release( sessionFactory, connectionAccess );
	}

	@Nonnull
	public EntityPersister getRootPersister() {
		return rootPersister;
	}

	@Nonnull
	protected SessionFactoryImplementor getFactory() {
		return factory;
	}

	/// The net change to an entity changed in turn by the given changes.
	public static int merge(int existing, int incoming) {
		return switch ( existing ) {
			case CANCELED -> incoming;
			case CREATED -> incoming == DELETED ? CANCELED : CREATED;
			case UPDATED -> incoming == DELETED ? DELETED : UPDATED;
			case REFRESHED -> incoming == DELETED || incoming == REFRESHED ? incoming : UPDATED;
			// an entity deleted and created again is replaced
			case DELETED -> incoming == CREATED ? UPDATED : DELETED;
			default -> throw new AssertionFailure( "Unknown change " + existing );
		};
	}

	/// Merges the identifiers which the current mutation query saved in the given
	/// id table into the change table.
	///
	/// @param change [#UPDATED], [#REFRESHED], or [#DELETED]
	public void recordStatement(
			int change,
			@Nonnull MatchingIdTable ids,
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		switch ( change ) {
			case UPDATED -> {
				changeSaved( REFRESHED, UPDATED, ids, transactionUid, session );
				insertMissing( UPDATED, ids, transactionUid, session );
			}
			case REFRESHED -> insertMissing( REFRESHED, ids, transactionUid, session );
			case DELETED -> {
				changeSaved( UPDATED, DELETED, ids, transactionUid, session );
				changeSaved( REFRESHED, DELETED, ids, transactionUid, session );
				insertMissing( DELETED, ids, transactionUid, session );
				changeSaved( CREATED, CANCELED, ids, transactionUid, session );
			}
			default -> throw new AssertionFailure( "Mutation queries do not make change " + change );
		}
	}

	/// Changes the kind of change of the entities saved in the id table.
	private void changeSaved(
			int existing, int merged,
			MatchingIdTable ids, UUID transactionUid,
			SharedSessionContractImplementor session) {
		final var update = newSql()
				.append( "update " ).append( changeTableName() )
				.append( " set " ).append( CHANGE_TYPE_COLUMN ).append( '=' ).append( merged )
				.append( " where " );
		transactionRestriction( update, null, transactionUid )
				.append( " and " ).append( CHANGE_TYPE_COLUMN ).append( '=' ).append( existing )
				.append( " and " );
		savedIn( update, changeTableName(), ids, session ).executeUpdate( session );
	}

	/// Inserts the identifiers saved in the id table which the change table does not have.
	private void insertMissing(
			int change,
			MatchingIdTable ids, UUID transactionUid,
			SharedSessionContractImplementor session) {
		final var uidColumn = castNonNull( changeTable.getSessionUidColumn() );
		final var sql = newSql().append( "insert into " ).append( changeTableName() ).append( " (" );
		for ( String column : keyColumns ) {
			sql.append( column ).append( ',' );
		}
		sql.append( CHANGE_TYPE_COLUMN ).append( ',' ).append( uidColumn.getColumnName() ).append( ") select " );
		final var idColumns = ids.getIdColumnNames();
		for ( String column : idColumns ) {
			sql.append( "i." ).append( column ).append( ',' );
		}
		sql.append( change ).append( ',' )
				.castParameter( transactionUid, uidColumn.getJdbcMapping(), uidColumn.getSize() )
				.append( " from " ).append( ids.getTableName() ).append( " i where " );
		final String idTableUidColumn = ids.getSessionUidColumnName();
		if ( idTableUidColumn != null ) {
			sql.append( "i." ).append( idTableUidColumn ).append( '=' )
					.parameter( ids.getSessionUid( session ), castNonNull( ids.getSessionUidJdbcMapping() ) )
					.append( " and " );
		}
		sql.append( "not exists (select 1 from " ).append( changeTableName() ).append( " a where " );
		transactionRestriction( sql, "a", transactionUid );
		for ( int i = 0; i < keyColumns.size(); i++ ) {
			sql.append( " and a." ).append( keyColumns.get( i ) ).append( "=i." ).append( idColumns.get( i ) );
		}
		sql.append( ')' ).executeUpdate( session );
	}

	/// Restricts the rows of the target table to those whose identifiers the
	/// current mutation query saved in the id table.
	private MutationQuerySql savedIn(MutationQuerySql sql, String qualifier, MatchingIdTable ids, SharedSessionContractImplementor session) {
		sql.append( "exists (select 1 from " ).append( ids.getTableName() ).append( " i where " );
		final String idTableUidColumn = ids.getSessionUidColumnName();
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

	private MutationQuerySql transactionRestriction(MutationQuerySql sql, @Nullable String qualifier, UUID transactionUid) {
		if ( qualifier != null ) {
			sql.append( qualifier ).append( '.' );
		}
		sql.append( castNonNull( changeTable.getSessionUidColumn() ).getColumnName() ).append( '=' );
		return sql.parameter( transactionUid, uidMapping() );
	}

	/// Merges a change which a session made to an entity of the hierarchy into
	/// the change table.
	///
	/// @param change [#CREATED], [#UPDATED], [#REFRESHED], or [#DELETED]
	public void recordEntityChange(
			@Nonnull Object id,
			int change,
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		final Integer existing = recordedChange( id, transactionUid, session );
		if ( existing == null ) {
			final var insert = newSql().append( "insert into " ).append( changeTableName() ).append( " (" );
			for ( String column : keyColumns ) {
				insert.append( column ).append( ',' );
			}
			insert.append( CHANGE_TYPE_COLUMN ).append( ',' )
					.append( castNonNull( changeTable.getSessionUidColumn() ).getColumnName() )
					.append( ") values (" );
			rootPersister.getIdentifierMapping().breakDownJdbcValues(
					id,
					(valueIndex, value, jdbcValueMapping) ->
							insert.parameter( value, jdbcValueMapping.getJdbcMapping() ).append( ',' ),
					session
			);
			insert.append( change ).append( ',' ).parameter( transactionUid, uidMapping() ).append( ')' );
			insert.executeUpdate( session );
		}
		else {
			final int merged = merge( existing, change );
			if ( merged != existing ) {
				final var update = newSql().append( "update " ).append( changeTableName() )
						.append( " set " ).append( CHANGE_TYPE_COLUMN ).append( '=' ).append( merged )
						.append( " where " );
				transactionRestriction( update, null, transactionUid );
				keyRestriction( update, id, session ).executeUpdate( session );
			}
		}
	}

	/// The change recorded for the entity with the given identifier, if any.
	private @Nullable Integer recordedChange(
			Object id, UUID transactionUid, SharedSessionContractImplementor session) {
		final var select = newSql().append( "select " ).append( CHANGE_TYPE_COLUMN )
				.append( " from " ).append( changeTableName() ).append( " where " );
		transactionRestriction( select, null, transactionUid );
		keyRestriction( select, id, session );
		return select.executeQuery( session );
	}

	private MutationQuerySql keyRestriction(MutationQuerySql sql, Object id, SharedSessionContractImplementor session) {
		rootPersister.getIdentifierMapping().breakDownJdbcValues(
				id,
				(valueIndex, value, jdbcValueMapping) ->
						sql.append( " and " ).append( keyColumns.get( valueIndex ) ).append( '=' )
								.parameter( value, jdbcValueMapping.getJdbcMapping() ),
				session
		);
		return sql;
	}

	/// Whether the change table records the deletion of the entity with the given
	/// identifier by the transaction.
	public boolean isRemoved(
			@Nonnull Object id,
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		final Integer existing = recordedChange( id, transactionUid, session );
		return existing != null && ( existing == DELETED || existing == CANCELED );
	}

	/// Removes the rows of the transaction from the change table.
	public void clear(@Nonnull UUID transactionUid, @Nonnull SharedSessionContractImplementor session) {
		final var delete = newSql().append( "delete from " ).append( changeTableName() ).append( " where " );
		transactionRestriction( delete, null, transactionUid ).executeUpdate( session );
	}

	/// Restricts rows to those whose key the change table records with one of the
	/// given kinds of change.
	MutationQuerySql recorded(
			MutationQuerySql sql,
			String qualifier,
			List<String> rowKeyColumns,
			UUID transactionUid,
			int... changes) {
		sql.append( "exists (select 1 from " ).append( changeTableName() ).append( " t where " );
		transactionRestriction( sql, "t", transactionUid );
		for ( int i = 0; i < keyColumns.size(); i++ ) {
			sql.append( " and t." ).append( keyColumns.get( i ) )
					.append( '=' ).append( qualifier ).append( '.' ).append( rowKeyColumns.get( i ) );
		}
		sql.append( " and t." ).append( CHANGE_TYPE_COLUMN );
		if ( changes.length == 1 ) {
			sql.append( '=' ).append( changes[0] );
		}
		else {
			sql.append( " in (" );
			for ( int i = 0; i < changes.length; i++ ) {
				if ( i > 0 ) {
					sql.append( ',' );
				}
				sql.append( changes[i] );
			}
			sql.append( ')' );
		}
		return sql.append( ')' );
	}

	/// The changeset identifier, as a parameter or as a call to a timestamp function.
	static MutationQuerySql changesetId(
			MutationQuerySql sql,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			SelectableMapping mapping) {
		return timestampFunction == null
				? sql.parameter( changesetId, mapping.getJdbcMapping() )
				: sql.append( timestampFunction );
	}

	/// The changeset identifier as an item of a select list, where a parameter
	/// has the type of the column it is inserted into.
	static MutationQuerySql selectedChangesetId(
			MutationQuerySql sql,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			SelectableMapping mapping) {
		return timestampFunction == null
				? sql.castParameter( changesetId, mapping.getJdbcMapping(), mapping.toSize() )
				: sql.append( timestampFunction );
	}

	private String changeTableName() {
		return changeTable.getQualifiedTableName();
	}

	private JdbcMapping uidMapping() {
		return castNonNull( changeTable.getSessionUidColumn() ).getJdbcMapping();
	}

	MutationQuerySql newSql() {
		return new MutationQuerySql( factory );
	}
}
