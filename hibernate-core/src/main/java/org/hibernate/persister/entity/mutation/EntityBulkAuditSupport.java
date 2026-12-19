package org.hibernate.persister.entity.mutation;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.audit.ModificationType;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SqlExpressible;
import org.hibernate.metamodel.mapping.internal.OneToManyCollectionPart;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.descriptor.ValueBinder;

import static org.hibernate.audit.spi.AuditChangeSet.mergeModificationType;
import static org.hibernate.dialect.temptable.internal.TemporaryTable.AUDIT_MODIFICATION_TYPE_COLUMN;
import static org.hibernate.persister.collection.mutation.AuditCollectionHelper.isIndexedElementCollection;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// Writes the audit rows of the entities of an audited hierarchy which bulk
/// mutation statements modified.
///
/// A bulk statement saves the identifiers of the rows it modifies in an id
/// table. They are then merged into the _audit id table_ of the hierarchy,
/// which holds the identifier of each entity modified by a bulk statement
/// during the transaction, with the net kind of its modification, merged
/// by the same rules as the audit work queue merges the changes of an entity.
/// Changes made by a session to an entity of the hierarchy after the first
/// bulk statement are merged into the audit id table too, so that the changes
/// to an entity are merged in the order they happened.
///
/// When the transaction completes, the audit rows of every entity in the audit
/// id table are written by one statement for each audit log table and kind of
/// modification, and the rows of the transaction are removed from the table.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkAuditSupport {
	private static final int ADD = ModificationType.ADD.ordinal();
	private static final int MOD = ModificationType.MOD.ordinal();
	private static final int DEL = ModificationType.DEL.ordinal();
	/// An entity added and then removed by the transaction, which has no audit row,
	/// but whose collections must not be recorded.
	private static final int CANCELED = 3;

	/// An audit log table, with the table of the entity whose rows it records.
	///
	/// @param keyColumns the key columns of the table of the entity, which the audit table copies
	/// @param copiedColumns the other columns the audit table copies
	/// @param anchor the identifier table of the entity, if the table is optional, and so may
	///               have no row for an entity, in which case the audit row has null columns
	/// @param discriminatorRestriction restricts the rows of the anchor table to entities
	///                                 of the subclass which owns an optional table
	private record AuditedTable(
			String tableName,
			List<String> keyColumns,
			String auditTableName,
			List<String> copiedColumns,
			SelectableMapping changesetIdMapping,
			@Nullable SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetIdMapping,
			@Nullable Anchor anchor,
			@Nullable String discriminatorRestriction) {
	}

	private record Anchor(String tableName, List<String> keyColumns) {
	}

	private final EntityPersister rootPersister;
	private final TemporaryTable idTable;
	private final Function<SharedSessionContractImplementor, String> idTableSessionUidAccess;
	private final TemporaryTable auditIdTable;
	private final SessionFactoryImplementor factory;
	private final List<String> keyColumns;
	private volatile @Nullable List<AuditedTable> auditedTables;

	public EntityBulkAuditSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull TemporaryTable idTable,
			@Nonnull Function<SharedSessionContractImplementor, String> idTableSessionUidAccess,
			@Nonnull TemporaryTable auditIdTable,
			@Nonnull SessionFactoryImplementor factory) {
		this.rootPersister = rootPersister;
		this.idTable = idTable;
		this.idTableSessionUidAccess = idTableSessionUidAccess;
		this.auditIdTable = auditIdTable;
		this.factory = factory;
		final List<String> keyColumns = new ArrayList<>();
		for ( var column : auditIdTable.getColumns() ) {
			if ( column.isPrimaryKey() && column != auditIdTable.getSessionUidColumn() ) {
				keyColumns.add( column.getColumnName() );
			}
		}
		this.keyColumns = keyColumns;
	}

	@Nonnull
	public EntityPersister getRootPersister() {
		return rootPersister;
	}

	/// Merges the identifiers which the current bulk statement saved in the id table
	/// into the audit id table.
	public void recordStatement(
			@Nonnull ModificationType modificationType,
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		switch ( modificationType ) {
			case MOD -> insertMissing( MOD, transactionUid, session );
			case DEL -> {
				// MOD + DEL -> DEL
				final var update = new Sql()
						.append( "update " ).append( auditIdTableName() )
						.append( " set " ).append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( '=' ).append( DEL )
						.append( " where " );
				transactionRestriction( update, null, transactionUid )
						.append( " and " ).append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( '=' ).append( MOD )
						.append( " and " );
				savedIn( update, auditIdTableName(), session ).executeUpdate( session );
				insertMissing( DEL, transactionUid, session );
				// ADD + DEL cancel out
				final var cancel = new Sql()
						.append( "update " ).append( auditIdTableName() )
						.append( " set " ).append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( '=' ).append( CANCELED )
						.append( " where " );
				transactionRestriction( cancel, null, transactionUid )
						.append( " and " ).append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( '=' ).append( ADD )
						.append( " and " );
				savedIn( cancel, auditIdTableName(), session ).executeUpdate( session );
			}
			case ADD -> throw new UnsupportedOperationException( "Bulk insertion is not recorded here" );
		}
	}

	/// Inserts the identifiers saved in the id table which the audit id table does not have.
	private void insertMissing(int modificationType, UUID transactionUid, SharedSessionContractImplementor session) {
		final var sql = new Sql().append( "insert into " ).append( auditIdTableName() ).append( " (" );
		for ( String column : keyColumns ) {
			sql.append( column ).append( ',' );
		}
		sql.append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( ',' )
				.append( castNonNull( auditIdTable.getSessionUidColumn() ).getColumnName() )
				.append( ") select " );
		for ( String column : keyColumns ) {
			sql.append( "i." ).append( column ).append( ',' );
		}
		final var uidColumn = castNonNull( auditIdTable.getSessionUidColumn() );
		sql.append( modificationType ).append( ',' )
				.castParameter( transactionUid, uidColumn.getJdbcMapping(), uidColumn.getSize() )
				.append( " from " ).append( idTable.getQualifiedTableName() ).append( " i" );
		final var idTableUidColumn = idTable.getSessionUidColumn();
		sql.append( " where " );
		if ( idTableUidColumn != null ) {
			sql.append( "i." ).append( idTableUidColumn.getColumnName() ).append( '=' )
					.parameter( UUID.fromString( idTableSessionUidAccess.apply( session ) ),
							idTableUidColumn.getJdbcMapping() )
					.append( " and " );
		}
		sql.append( "not exists (select 1 from " ).append( auditIdTableName() ).append( " a where " );
		transactionRestriction( sql, "a", transactionUid );
		for ( String column : keyColumns ) {
			sql.append( " and a." ).append( column ).append( "=i." ).append( column );
		}
		sql.append( ')' ).executeUpdate( session );
	}

	/// Restricts the rows of the target table to those whose identifiers the
	/// current bulk statement saved in the id table.
	private Sql savedIn(Sql sql, String qualifier, SharedSessionContractImplementor session) {
		sql.append( "exists (select 1 from " ).append( idTable.getQualifiedTableName() ).append( " i where " );
		final var idTableUidColumn = idTable.getSessionUidColumn();
		String separator = "";
		if ( idTableUidColumn != null ) {
			sql.append( "i." ).append( idTableUidColumn.getColumnName() ).append( '=' );
			sql.parameter( UUID.fromString( idTableSessionUidAccess.apply( session ) ),
					idTableUidColumn.getJdbcMapping() );
			separator = " and ";
		}
		for ( String column : keyColumns ) {
			sql.append( separator ).append( "i." ).append( column ).append( '=' )
					.append( qualifier ).append( '.' ).append( column );
			separator = " and ";
		}
		return sql.append( ')' );
	}

	private Sql transactionRestriction(Sql sql, @Nullable String qualifier, UUID transactionUid) {
		if ( qualifier != null ) {
			sql.append( qualifier ).append( '.' );
		}
		sql.append( castNonNull( auditIdTable.getSessionUidColumn() ).getColumnName() ).append( '=' );
		return sql.uid( transactionUid );
	}

	/// Merges a change which a session made to an entity of the hierarchy into
	/// the audit id table.
	public void recordEntityChange(
			@Nonnull Object id,
			@Nonnull ModificationType modificationType,
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		final var select = new Sql().append( "select " ).append( AUDIT_MODIFICATION_TYPE_COLUMN )
				.append( " from " ).append( auditIdTableName() ).append( " where " );
		transactionRestriction( select, null, transactionUid );
		keyRestriction( select, id, session );
		final Integer existing = select.executeQuery( session );
		final ModificationType merged =
				existing == null || existing == CANCELED
						? modificationType
						: mergeModificationType( ModificationType.values()[existing], modificationType );
		if ( existing == null ) {
			if ( merged != null ) {
				final var insert = new Sql().append( "insert into " ).append( auditIdTableName() ).append( " (" );
				for ( String column : keyColumns ) {
					insert.append( column ).append( ',' );
				}
				insert.append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( ',' )
						.append( castNonNull( auditIdTable.getSessionUidColumn() ).getColumnName() )
						.append( ") values (" );
				rootPersister.getIdentifierMapping().breakDownJdbcValues(
						id,
						(valueIndex, value, jdbcValueMapping) ->
								insert.parameter( value, jdbcValueMapping.getJdbcMapping() ).append( ',' ),
						session
				);
				insert.append( merged.ordinal() ).append( ',' ).uid( transactionUid ).append( ')' );
				insert.executeUpdate( session );
			}
		}
		else {
			final int mergedType = merged == null ? CANCELED : merged.ordinal();
			if ( mergedType != existing ) {
				final var update = new Sql().append( "update " ).append( auditIdTableName() )
						.append( " set " ).append( AUDIT_MODIFICATION_TYPE_COLUMN ).append( '=' ).append( mergedType )
						.append( " where " );
				transactionRestriction( update, null, transactionUid );
				keyRestriction( update, id, session ).executeUpdate( session );
			}
		}
	}

	private Sql keyRestriction(Sql sql, Object id, SharedSessionContractImplementor session) {
		rootPersister.getIdentifierMapping().breakDownJdbcValues(
				id,
				(valueIndex, value, jdbcValueMapping) ->
						sql.append( " and " ).append( keyColumns.get( valueIndex ) ).append( '=' )
								.parameter( value, jdbcValueMapping.getJdbcMapping() ),
				session
		);
		return sql;
	}

	/// Whether the audit id table records the removal of the entity with the given
	/// identifier by the transaction, in which case the audit rows of its collections
	/// are written from their last audit rows.
	public boolean isRemoved(
			@Nonnull Object id,
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		final var select = new Sql().append( "select " ).append( AUDIT_MODIFICATION_TYPE_COLUMN )
				.append( " from " ).append( auditIdTableName() ).append( " where " );
		transactionRestriction( select, null, transactionUid );
		keyRestriction( select, id, session );
		final Integer existing = select.executeQuery( session );
		return existing != null && ( existing == DEL || existing == CANCELED );
	}

	/// Writes the audit rows of the entities in the audit id table, and removes
	/// the rows of the transaction from the audit id table.
	public void writeAuditRows(
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		final var auditSupport = castNonNull( rootPersister.getEntityAuditSupport() );
		final String timestampFunction = auditSupport.getCurrentTimestampFunctionName();
		final Object changesetId = timestampFunction == null ? session.getCurrentChangesetIdentifier() : null;
		final var tables = auditedTables();
		// With the validity audit strategy, end the previous audit rows
		for ( var table : tables ) {
			final var invalidatingMapping = table.invalidatingChangesetIdMapping;
			if ( invalidatingMapping != null ) {
				final var update = new Sql().append( "update " ).append( table.auditTableName )
						.append( " set " ).append( invalidatingMapping.getSelectionExpression() ).append( '=' );
				changesetId( update, timestampFunction, changesetId, invalidatingMapping )
						.append( " where " ).append( invalidatingMapping.getSelectionExpression() ).append( " is null and " );
				recorded( update, table.auditTableName, table.keyColumns, transactionUid, MOD, DEL );
				update.executeUpdate( session );
			}
		}
		for ( var table : tables ) {
			// A removed entity is recorded by a copy of its last audit row
			copyLastRows( table, timestampFunction, changesetId, transactionUid, session );
			// An added or modified entity is recorded by a copy of its current row
			if ( table.modificationTypeMapping == null ) {
				copyCurrentRows( table, timestampFunction, changesetId, null, transactionUid, session );
			}
			else {
				copyCurrentRows( table, timestampFunction, changesetId, ModificationType.ADD, transactionUid, session );
				copyCurrentRows( table, timestampFunction, changesetId, ModificationType.MOD, transactionUid, session );
			}
		}
		// The elements of the collections of a removed entity are recorded by copies
		// of their last audit rows, found from the audit rows of the removed entity.
		for ( var collection : auditedCollections() ) {
			final var invalidatingMapping = collection.invalidatingChangesetIdMapping;
			if ( invalidatingMapping != null ) {
				final var update = new Sql().append( "update " ).append( collection.auditTableName )
						.append( " set " ).append( invalidatingMapping.getSelectionExpression() ).append( '=' );
				changesetId( update, timestampFunction, changesetId, invalidatingMapping )
						.append( " where " ).append( invalidatingMapping.getSelectionExpression() ).append( " is null and " );
				removedOwner( update, collection, collection.auditTableName, timestampFunction, changesetId );
				update.executeUpdate( session );
			}
			copyLastCollectionRows( collection, timestampFunction, changesetId, session );
		}
		clear( transactionUid, session );
	}

	private void copyLastCollectionRows(
			AuditedCollection collection,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			SharedSessionContractImplementor session) {
		final String changesetColumn = collection.changesetIdMapping.getSelectionExpression();
		final String modificationTypeColumn = collection.modificationTypeMapping.getSelectionExpression();
		final var sql = new Sql().append( "insert into " ).append( collection.auditTableName ).append( " (" );
		for ( String column : collection.columns ) {
			sql.append( column ).append( ',' );
		}
		sql.append( changesetColumn ).append( ',' ).append( modificationTypeColumn ).append( ") select " );
		for ( String column : collection.columns ) {
			sql.append( "s." ).append( column ).append( ',' );
		}
		selectedChangesetId( sql, timestampFunction, changesetId, collection.changesetIdMapping ).append( ',' )
				.castParameter(
						ModificationType.DEL,
						collection.modificationTypeMapping.getJdbcMapping(),
						collection.modificationTypeMapping.toSize()
				);
		// the last audit row of an element has no later audit row
		sql.append( " from " ).append( collection.auditTableName ).append( " s left join " )
				.append( collection.auditTableName ).append( " n on " );
		for ( String column : collection.identityColumns ) {
			sql.append( "n." ).append( column ).append( "=s." ).append( column ).append( " and " );
		}
		sql.append( "n." ).append( changesetColumn ).append( ">s." ).append( changesetColumn )
				.append( " where n." ).append( changesetColumn ).append( " is null and s." )
				.append( modificationTypeColumn ).append( "<>" ).append( DEL ).append( " and " );
		removedOwner( sql, collection, "s", timestampFunction, changesetId );
		sql.executeUpdate( session );
	}

	/// Restricts the rows of a collection audit table to the elements of entities
	/// removed by the transaction, whose deletion audit rows have just been written.
	private void removedOwner(
			Sql sql,
			AuditedCollection collection,
			String qualifier,
			@Nullable String timestampFunction,
			@Nullable Object changesetId) {
		final var rootTable = auditedTables().get( 0 );
		final var targetTable = collection.targetTable;
		final String changesetColumn = rootTable.changesetIdMapping.getSelectionExpression();
		sql.append( "exists (select 1 from " ).append( rootTable.auditTableName ).append( " o" );
		final String targetQualifier;
		if ( targetTable == rootTable ) {
			targetQualifier = "o";
		}
		else {
			targetQualifier = "t";
			sql.append( " join " ).append( targetTable.auditTableName ).append( " t on " );
			for ( int i = 0; i < rootTable.keyColumns.size(); i++ ) {
				sql.append( "t." ).append( targetTable.keyColumns.get( i ) )
						.append( "=o." ).append( rootTable.keyColumns.get( i ) ).append( " and " );
			}
			sql.append( "t." ).append( targetTable.changesetIdMapping.getSelectionExpression() )
					.append( "=o." ).append( changesetColumn );
		}
		sql.append( " where o." ).append( changesetColumn ).append( '=' );
		changesetId( sql, timestampFunction, changesetId, rootTable.changesetIdMapping )
				.append( " and o." )
				.append( castNonNull( rootTable.modificationTypeMapping ).getSelectionExpression() )
				.append( '=' ).append( DEL );
		for ( int i = 0; i < collection.keyColumns.size(); i++ ) {
			sql.append( " and " ).append( targetQualifier ).append( '.' ).append( collection.targetColumns.get( i ) )
					.append( '=' ).append( qualifier ).append( '.' ).append( collection.keyColumns.get( i ) );
		}
		sql.append( ')' );
	}

	/// Removes the rows of the transaction from the audit id table.
	public void clear(@Nonnull UUID transactionUid, @Nonnull SharedSessionContractImplementor session) {
		final var delete = new Sql().append( "delete from " ).append( auditIdTableName() ).append( " where " );
		transactionRestriction( delete, null, transactionUid ).executeUpdate( session );
	}

	private void copyCurrentRows(
			AuditedTable table,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			@Nullable ModificationType modificationType,
			UUID transactionUid,
			SharedSessionContractImplementor session) {
		final var anchor = table.anchor;
		final String keySource = anchor == null ? "s" : "a";
		final var keyColumnsSource = anchor == null ? table.keyColumns : anchor.keyColumns;
		final var sql = insertInto( table );
		for ( String column : keyColumnsSource ) {
			sql.append( keySource ).append( '.' ).append( column ).append( ',' );
		}
		for ( String column : table.copiedColumns ) {
			sql.append( "s." ).append( column ).append( ',' );
		}
		selectedChangesetId( sql, timestampFunction, changesetId, table.changesetIdMapping );
		final var modificationTypeMapping = table.modificationTypeMapping;
		if ( modificationTypeMapping != null ) {
			sql.append( ',' ).castParameter(
					castNonNull( modificationType ),
					modificationTypeMapping.getJdbcMapping(),
					modificationTypeMapping.toSize()
			);
		}
		sql.append( " from " );
		if ( anchor == null ) {
			sql.append( table.tableName ).append( " s" );
		}
		else {
			sql.append( anchor.tableName ).append( " a left join " ).append( table.tableName ).append( " s on " );
			for ( int i = 0; i < table.keyColumns.size(); i++ ) {
				if ( i > 0 ) {
					sql.append( " and " );
				}
				sql.append( "s." ).append( table.keyColumns.get( i ) )
						.append( "=a." ).append( anchor.keyColumns.get( i ) );
			}
		}
		sql.append( " where " );
		final String discriminatorRestriction = table.discriminatorRestriction;
		if ( discriminatorRestriction != null ) {
			sql.append( discriminatorRestriction ).append( " and " );
		}
		if ( modificationType == null ) {
			recorded( sql, keySource, keyColumnsSource, transactionUid, ADD, MOD );
		}
		else {
			recorded( sql, keySource, keyColumnsSource, transactionUid, modificationType.ordinal() );
		}
		sql.executeUpdate( session );
	}

	private void copyLastRows(
			AuditedTable table,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			UUID transactionUid,
			SharedSessionContractImplementor session) {
		final String changesetColumn = table.changesetIdMapping.getSelectionExpression();
		final var sql = insertInto( table );
		for ( String column : table.keyColumns ) {
			sql.append( "s." ).append( column ).append( ',' );
		}
		for ( String column : table.copiedColumns ) {
			sql.append( "s." ).append( column ).append( ',' );
		}
		selectedChangesetId( sql, timestampFunction, changesetId, table.changesetIdMapping );
		final var modificationTypeMapping = table.modificationTypeMapping;
		if ( modificationTypeMapping != null ) {
			sql.append( ',' ).castParameter(
					ModificationType.DEL,
					modificationTypeMapping.getJdbcMapping(),
					modificationTypeMapping.toSize()
			);
		}
		// the last audit row has no later audit row
		sql.append( " from " ).append( table.auditTableName ).append( " s left join " )
				.append( table.auditTableName ).append( " n on " );
		for ( String column : table.keyColumns ) {
			sql.append( "n." ).append( column ).append( "=s." ).append( column ).append( " and " );
		}
		sql.append( "n." ).append( changesetColumn ).append( ">s." ).append( changesetColumn )
				.append( " where n." ).append( changesetColumn ).append( " is null and " );
		recorded( sql, "s", table.keyColumns, transactionUid, DEL );
		sql.executeUpdate( session );
	}

	private Sql insertInto(AuditedTable table) {
		final var sql = new Sql().append( "insert into " ).append( table.auditTableName ).append( " (" );
		for ( String column : table.keyColumns ) {
			sql.append( column ).append( ',' );
		}
		for ( String column : table.copiedColumns ) {
			sql.append( column ).append( ',' );
		}
		sql.append( table.changesetIdMapping.getSelectionExpression() );
		final var modificationTypeMapping = table.modificationTypeMapping;
		if ( modificationTypeMapping != null ) {
			sql.append( ',' ).append( modificationTypeMapping.getSelectionExpression() );
		}
		return sql.append( ") select " );
	}

	private static Sql changesetId(
			Sql sql,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			SelectableMapping mapping) {
		return timestampFunction == null
				? sql.parameter( changesetId, mapping.getJdbcMapping() )
				: sql.append( timestampFunction );
	}

	/// The changeset identifier as an item of a select list, where a parameter
	/// has the type of the column it is inserted into.
	private static Sql selectedChangesetId(
			Sql sql,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			SelectableMapping mapping) {
		return timestampFunction == null
				? sql.castParameter( changesetId, mapping.getJdbcMapping(), mapping.toSize() )
				: sql.append( timestampFunction );
	}

	/// Restricts rows to those whose key the audit id table records with one of the
	/// given kinds of modification.
	private Sql recorded(
			Sql sql,
			String qualifier,
			List<String> rowKeyColumns,
			UUID transactionUid,
			int... modificationTypes) {
		sql.append( "exists (select 1 from " ).append( auditIdTableName() ).append( " t where " );
		transactionRestriction( sql, "t", transactionUid );
		for ( int i = 0; i < keyColumns.size(); i++ ) {
			sql.append( " and t." ).append( keyColumns.get( i ) )
					.append( '=' ).append( qualifier ).append( '.' ).append( rowKeyColumns.get( i ) );
		}
		sql.append( " and t." ).append( AUDIT_MODIFICATION_TYPE_COLUMN );
		if ( modificationTypes.length == 1 ) {
			sql.append( '=' ).append( modificationTypes[0] );
		}
		else {
			sql.append( " in (" );
			for ( int i = 0; i < modificationTypes.length; i++ ) {
				if ( i > 0 ) {
					sql.append( ',' );
				}
				sql.append( modificationTypes[i] );
			}
			sql.append( ')' );
		}
		return sql.append( ')' );
	}

	private String auditIdTableName() {
		return auditIdTable.getQualifiedTableName();
	}

	/// The audit log table of a collection of an entity of the hierarchy.
	///
	/// @param columns the columns the audit table copies from the collection table
	/// @param keyColumns the columns of the foreign key to the owner
	/// @param identityColumns the columns which identify an element of the collection
	/// @param targetTable the table of the owner which holds the target of the foreign key
	/// @param targetColumns the target columns of the foreign key
	private record AuditedCollection(
			String auditTableName,
			List<String> columns,
			List<String> keyColumns,
			List<String> identityColumns,
			SelectableMapping changesetIdMapping,
			SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetIdMapping,
			AuditedTable targetTable,
			List<String> targetColumns) {
	}

	private volatile @Nullable List<AuditedCollection> auditedCollections;

	private List<AuditedCollection> auditedCollections() {
		var collections = auditedCollections;
		if ( collections == null ) {
			collections = buildAuditedCollections();
			auditedCollections = collections;
		}
		return collections;
	}

	private List<AuditedCollection> buildAuditedCollections() {
		final List<AuditedCollection> collections = new ArrayList<>();
		final String rootEntityName = rootPersister.getEntityName();
		factory.getMappingMetamodel().forEachCollectionDescriptor( collectionPersister -> {
			final var attributeMapping = collectionPersister.getAttributeMapping();
			final var auditMapping = attributeMapping.getAuditMapping();
			if ( auditMapping != null
					&& collectionPersister.getOwnerEntityPersister().getRootEntityName().equals( rootEntityName ) ) {
				collections.add( auditedCollection( collectionPersister, attributeMapping, auditMapping ) );
			}
		} );
		return collections;
	}

	private AuditedCollection auditedCollection(
			CollectionPersister collectionPersister,
			PluralAttributeMapping attributeMapping,
			AuditMapping auditMapping) {
		final String collectionTableName =
				( (CollectionMutationTarget) collectionPersister ).getCollectionTableMapping().getTableName();
		final List<String> columns = new ArrayList<>();
		final List<String> identityColumns = new ArrayList<>();
		final var keyDescriptor = attributeMapping.getKeyDescriptor();
		final List<String> keyColumns = new ArrayList<>();
		keyDescriptor.getKeyPart().forEachSelectable( (index, selectable) -> keyColumns.add( selectable.getSelectionExpression() ) );
		columns.addAll( keyColumns );
		identityColumns.addAll( keyColumns );
		final var identifierDescriptor = attributeMapping.getIdentifierDescriptor();
		if ( identifierDescriptor != null ) {
			identifierDescriptor.forEachSelectable( (index, selectable) -> {
				columns.add( selectable.getSelectionExpression() );
				identityColumns.add( selectable.getSelectionExpression() );
			} );
		}
		else {
			final var indexDescriptor = attributeMapping.getIndexDescriptor();
			if ( indexDescriptor != null ) {
				indexDescriptor.forEachInsertable( (index, selectable) -> {
					columns.add( selectable.getSelectionExpression() );
					identityColumns.add( selectable.getSelectionExpression() );
				} );
			}
		}
		final boolean elementIdentifies = !isIndexedElementCollection( attributeMapping );
		final var elementDescriptor = attributeMapping.getElementDescriptor();
		final ModelPart element =
				elementDescriptor instanceof OneToManyCollectionPart oneToMany
						? oneToMany.getAssociatedEntityMappingType().getIdentifierMapping()
						: elementDescriptor;
		element.forEachSelectable( (index, selectable) -> {
			if ( element != elementDescriptor || selectable.isInsertable() && !selectable.isFormula() ) {
				columns.add( selectable.getSelectionExpression() );
				if ( elementIdentifies ) {
					identityColumns.add( selectable.getSelectionExpression() );
				}
			}
		} );
		final List<String> targetColumns = new ArrayList<>();
		keyDescriptor.getTargetPart().forEachSelectable( (index, selectable) -> targetColumns.add( selectable.getSelectionExpression() ) );
		final String targetTableName = keyDescriptor.getTargetTable();
		AuditedTable targetTable = auditedTables().get( 0 );
		for ( var table : auditedTables() ) {
			if ( table.tableName.equals( targetTableName ) ) {
				targetTable = table;
			}
		}
		return new AuditedCollection(
				auditMapping.resolveTableName( collectionTableName ),
				columns,
				keyColumns,
				identityColumns,
				auditMapping.getChangesetIdMapping( collectionTableName ),
				castNonNull( auditMapping.getModificationTypeMapping( collectionTableName ) ),
				auditMapping.getInvalidatingChangesetIdMapping( collectionTableName ),
				targetTable,
				targetColumns
		);
	}

	private List<AuditedTable> auditedTables() {
		var tables = auditedTables;
		if ( tables == null ) {
			tables = buildAuditedTables();
			auditedTables = tables;
		}
		return tables;
	}

	private List<AuditedTable> buildAuditedTables() {
		final List<AuditedTable> tables = new ArrayList<>();
		final Set<String> tableNames = new HashSet<>();
		addAuditedTables( rootPersister, tables, tableNames );
		for ( var subtype : rootPersister.getSubMappingTypes() ) {
			addAuditedTables( subtype.getEntityPersister(), tables, tableNames );
		}
		return tables;
	}

	private void addAuditedTables(EntityPersister persister, List<AuditedTable> tables, Set<String> tableNames) {
		final var auditMapping = castNonNull( persister.getAuditMapping() );
		for ( var currentTable : persister.getTableMappings() ) {
			final String tableName = currentTable.getTableName();
			if ( !currentTable.isInverse() && tableNames.add( tableName ) ) {
				final List<String> tableKeyColumns = keyColumns( currentTable );
				final List<String> copiedColumns = new ArrayList<>();
				for ( String column : auditMapping.getCopiedColumns( tableName ) ) {
					if ( !tableKeyColumns.contains( column ) ) {
						copiedColumns.add( column );
					}
				}
				Anchor anchor = null;
				String discriminatorRestriction = null;
				if ( currentTable.isOptional() && !currentTable.isIdentifierTable() ) {
					// An optional table may have no row for an entity of the class which owns it.
					final var ownTable = ownTable( persister );
					anchor = new Anchor( ownTable.getTableName(), keyColumns( ownTable ) );
					if ( persister != rootPersister && ownTable.isIdentifierTable() ) {
						discriminatorRestriction = discriminatorRestriction( persister );
					}
				}
				tables.add( new AuditedTable(
						tableName,
						tableKeyColumns,
						auditMapping.resolveTableName( tableName ),
						copiedColumns,
						auditMapping.getChangesetIdMapping( tableName ),
						auditMapping.getModificationTypeMapping( tableName ),
						auditMapping.getInvalidatingChangesetIdMapping( tableName ),
						anchor,
						discriminatorRestriction
				) );
			}
		}
	}

	/// The table to which the class itself is mapped.
	private static EntityTableMapping ownTable(EntityPersister persister) {
		final String ownTableName = persister.getTableName();
		for ( var table : persister.getTableMappings() ) {
			if ( table.getTableName().equals( ownTableName ) ) {
				return table;
			}
		}
		return persister.getIdentifierTableMapping();
	}

	/// Restricts the rows of a table shared by the hierarchy to entities of the
	/// given subclass.
	private static String discriminatorRestriction(EntityPersister persister) {
		final var discriminatorMapping = castNonNull( persister.getDiscriminatorMapping() );
		final var sql = new StringBuilder( "a." ).append( discriminatorMapping.getSelectionExpression() ).append( " in (" );
		sql.append( persister.getDiscriminatorSQLValue() );
		for ( var subtype : persister.getSubMappingTypes() ) {
			sql.append( ',' ).append( subtype.getDiscriminatorSQLValue() );
		}
		return sql.append( ')' ).toString();
	}

	private static List<String> keyColumns(EntityTableMapping table) {
		final List<String> columns = new ArrayList<>();
		table.getKeyMapping().forEachKeyColumn( (position, key) -> columns.add( key.getColumnName() ) );
		return columns;
	}

	/// A statement built from SQL text and parameter values.
	private final class Sql {
		private final StringBuilder text = new StringBuilder();
		private final List<Object> values = new ArrayList<>();
		private final List<JdbcMapping> types = new ArrayList<>();

		Sql append(String string) {
			text.append( string );
			return this;
		}

		Sql append(char character) {
			text.append( character );
			return this;
		}

		Sql append(int number) {
			text.append( number );
			return this;
		}

		Sql parameter(@Nullable Object value, JdbcMapping jdbcMapping) {
			values.add( value );
			types.add( jdbcMapping );
			text.append( factory.getParameterMarkerStrategy().createMarker( values.size(), jdbcMapping.getJdbcType() ) );
			return this;
		}

		/// A parameter of a select list, cast to the type of the column it is inserted into,
		/// since some databases do not infer the type of a parameter of a select list.
		Sql castParameter(@Nullable Object value, JdbcMapping jdbcMapping, Size size) {
			final var ddlTypeRegistry = factory.getTypeConfiguration().getDdlTypeRegistry();
			final String castTypeName =
					ddlTypeRegistry.getDescriptor( jdbcMapping.getJdbcType().getDdlTypeCode() )
							.getCastTypeName( size, (SqlExpressible) jdbcMapping, ddlTypeRegistry );
			return append( "cast(" ).parameter( value, jdbcMapping ).append( " as " ).append( castTypeName ).append( ')' );
		}

		Sql uid(UUID transactionUid) {
			return parameter( transactionUid, castNonNull( auditIdTable.getSessionUidColumn() ).getJdbcMapping() );
		}

		int executeUpdate(SharedSessionContractImplementor session) {
			final String sql = text.toString();
			final var jdbcCoordinator = session.getJdbcCoordinator();
			final var statement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
			try {
				bind( statement, session );
				return jdbcCoordinator.getResultSetReturn().executeUpdate( statement, sql );
			}
			catch (SQLException e) {
				throw session.getJdbcServices().getSqlExceptionHelper()
						.convert( e, "Could not write audit rows for a bulk mutation", sql );
			}
			finally {
				jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( statement );
				jdbcCoordinator.afterStatementExecution();
			}
		}

		/// @return the integer value of the single column of the first row, if any
		@Nullable Integer executeQuery(SharedSessionContractImplementor session) {
			final String sql = text.toString();
			final var jdbcCoordinator = session.getJdbcCoordinator();
			final var statement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
			try {
				bind( statement, session );
				final ResultSet resultSet = jdbcCoordinator.getResultSetReturn().extract( statement, sql );
				try {
					return resultSet.next() ? resultSet.getInt( 1 ) : null;
				}
				finally {
					jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( resultSet, statement );
				}
			}
			catch (SQLException e) {
				throw session.getJdbcServices().getSqlExceptionHelper()
						.convert( e, "Could not read the audit id table", sql );
			}
			finally {
				jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( statement );
				jdbcCoordinator.afterStatementExecution();
			}
		}

		@SuppressWarnings("unchecked")
		private void bind(PreparedStatement statement, SharedSessionContractImplementor session) throws SQLException {
			for ( int i = 0; i < values.size(); i++ ) {
				( (ValueBinder<Object>) types.get( i ).getJdbcValueBinder() )
						.bind( statement, values.get( i ), i + 1, session );
			}
		}
	}
}
