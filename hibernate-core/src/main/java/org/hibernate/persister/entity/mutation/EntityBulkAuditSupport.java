package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.OneToManyCollectionPart;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.MatchingIdTable;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.collection.mutation.AuditCollectionHelper.isIndexedElementCollection;

/// Writes the audit rows of the entities of an audited hierarchy which mutation
/// queries modified.
///
/// The entities which mutation queries modified, and then the changes a session
/// made to them, are merged into the change table of the hierarchy by the same
/// rules as the audit work queue merges the changes of an entity. When the
/// transaction completes, the audit rows of every entity in the change table are
/// written by one statement for each audit log table and kind of modification,
/// and the rows of the transaction are removed from the change table.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkAuditSupport extends EntityBulkChangeSupport {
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

	private volatile @Nullable List<AuditedTable> auditedTables;

	public EntityBulkAuditSupport(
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
		// an update of attributes excluded from audit logging is not recorded
		if ( !isExcludedFromAuditing( entityDescriptor, assignedAttributes ) ) {
			session.getAuditWorkQueue().enqueueBulkChange( this, UPDATED, ids, session );
		}
	}

	private static boolean isExcludedFromAuditing(EntityPersister entityDescriptor, int[] assignedAttributes) {
		if ( assignedAttributes.length == 0 ) {
			return false;
		}
		for ( int position : assignedAttributes ) {
			if ( !entityDescriptor.isPropertyAuditedExcluded( position ) ) {
				return false;
			}
		}
		return true;
	}

	@Override
	public void beforeDelete(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull MatchingIdTable ids,
			@Nonnull SharedSessionContractImplementor session) {
		// the last audit rows of collections are needed before their rows are deleted
		session.getAuditWorkQueue().enqueueBulkChange( this, DELETED, ids, session );
	}

	/// Writes the audit rows of the entities in the change table, and removes
	/// the rows of the transaction from the change table.
	public void writeAuditRows(
			@Nonnull UUID transactionUid,
			@Nonnull SharedSessionContractImplementor session) {
		final var auditSupport = castNonNull( getRootPersister().getEntityAuditSupport() );
		final String timestampFunction = auditSupport.getCurrentTimestampFunctionName();
		final Object changesetId = timestampFunction == null ? session.getCurrentChangesetIdentifier() : null;
		final var tables = auditedTables();
		// With the validity audit strategy, end the previous audit rows
		for ( var table : tables ) {
			final var invalidatingMapping = table.invalidatingChangesetIdMapping;
			if ( invalidatingMapping != null ) {
				final var update = newSql().append( "update " ).append( table.auditTableName )
						.append( " set " ).append( invalidatingMapping.getSelectionExpression() ).append( '=' );
				changesetId( update, timestampFunction, changesetId, invalidatingMapping )
						.append( " where " ).append( invalidatingMapping.getSelectionExpression() ).append( " is null and " );
				recorded( update, table.auditTableName, table.keyColumns, transactionUid, UPDATED, DELETED );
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
				final var update = newSql().append( "update " ).append( collection.auditTableName )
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
		final var sql = newSql().append( "insert into " ).append( collection.auditTableName ).append( " (" );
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
				.append( modificationTypeColumn ).append( "<>" ).append( DELETED ).append( " and " );
		removedOwner( sql, collection, "s", timestampFunction, changesetId );
		sql.executeUpdate( session );
	}

	/// Restricts the rows of a collection audit table to the elements of entities
	/// removed by the transaction, whose deletion audit rows have just been written.
	private void removedOwner(
			MutationQuerySql sql,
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
				.append( '=' ).append( DELETED );
		for ( int i = 0; i < collection.keyColumns.size(); i++ ) {
			sql.append( " and " ).append( targetQualifier ).append( '.' ).append( collection.targetColumns.get( i ) )
					.append( '=' ).append( qualifier ).append( '.' ).append( collection.keyColumns.get( i ) );
		}
		sql.append( ')' );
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
			recorded( sql, keySource, keyColumnsSource, transactionUid, CREATED, UPDATED );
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
		recorded( sql, "s", table.keyColumns, transactionUid, DELETED );
		sql.executeUpdate( session );
	}

	private MutationQuerySql insertInto(AuditedTable table) {
		final var sql = newSql().append( "insert into " ).append( table.auditTableName ).append( " (" );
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
		final String rootEntityName = getRootPersister().getEntityName();
		getFactory().getMappingMetamodel().forEachCollectionDescriptor( collectionPersister -> {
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
		addAuditedTables( getRootPersister(), tables, tableNames );
		for ( var subtype : getRootPersister().getSubMappingTypes() ) {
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
					if ( persister != getRootPersister() && ownTable.isIdentifierTable() ) {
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
}
