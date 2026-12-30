package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.OneToManyCollectionPart;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;

/// The tables and row identities used when copying entity and collection rows to the audit log.
final class BulkAuditMapping {
	private final EntityPersister root;
	private final ColumnTypes types;
	private final List<AuditedTable> tables;
	private volatile @Nullable List<AuditedCollection> collections;

	BulkAuditMapping(EntityPersister root) {
		this.root = root;
		types = new ColumnTypes( root, root.getFactory() );
		final List<AuditedTable> tables = new ArrayList<>();
		final Set<String> tableNames = new HashSet<>();
		addTables( root, tables, tableNames );
		for ( var subtype : root.getSubMappingTypes() ) {
			addTables( subtype.getEntityPersister(), tables, tableNames );
		}
		this.tables = List.copyOf( tables );
	}

	List<AuditedTable> tables() {
		return tables;
	}

	/// In a table-per-class hierarchy each concrete table holds its own identifier and modification type.
	AuditedTable rootTable(AuditedTable table) {
		return root instanceof UnionSubclassEntityPersister ? table : tables.get( 0 );
	}

	/// A column to copy, possibly a nullable part of a collection element.
	record Column(@Nonnull String name, @Nonnull JdbcMapping type, boolean nullable) {
		Column(@Nonnull String name, @Nonnull JdbcMapping type) {
			this( name, type, false );
		}

		Column(@Nonnull SelectableMapping selectable) {
			this( selectable.getSelectionExpression(), selectable.getJdbcMapping(), selectable.isNullable() );
		}

		ColumnReference reference(NamedTableReference table) {
			return column( table, name, type );
		}
	}

	static List<ColumnReference> references(NamedTableReference table, List<Column> columns) {
		final List<ColumnReference> references = new ArrayList<>( columns.size() );
		for ( var column : columns ) {
			references.add( column.reference( table ) );
		}
		return references;
	}

	/// An audit log table, with the table of the entity whose rows it records.
	///
	/// @param keyColumns the key columns of the table of the entity, which the audit table copies
	/// @param copiedColumns the other columns the audit table copies
	/// @param anchor the identifier table of the entity, if the table is optional, and so may
	///               have no row for an entity, in which case the audit row has null columns
	/// @param discriminated the subclass which owns an optional table in a table shared
	///                      by the hierarchy, whose entities the rows of the anchor table
	///                      are restricted to
	record AuditedTable(
			String tableName,
			List<Column> keyColumns,
			String auditTableName,
			List<Column> copiedColumns,
			SelectableMapping changesetIdMapping,
			@Nullable SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetIdMapping,
			@Nullable Anchor anchor,
			@Nullable EntityPersister discriminated
	) {
	}

	record Anchor(String tableName, List<Column> keyColumns) {
	}

	private void addTables(EntityPersister persister, List<AuditedTable> tables, Set<String> tableNames) {
		if ( persister instanceof UnionSubclassEntityPersister && persister.isAbstract() ) {
			return;
		}
		final var auditMapping = castNonNull( persister.getAuditMapping() );
		for ( var table : persister.getTableMappings() ) {
			if ( !table.isInverse() && tableNames.add( table.getTableName() ) ) {
				tables.add( auditedTable( persister, table, auditMapping ) );
			}
		}
	}

	private AuditedTable auditedTable(EntityPersister persister, EntityTableMapping table, AuditMapping audit) {
		final String tableName = table.getTableName();
		final var key = keyColumns( table );
		final List<Column> copied = new ArrayList<>();
		for ( String name : audit.getCopiedColumns( tableName ) ) {
			final var column = new Column( name, types.get( tableName, name ) );
			if ( !key.contains( column ) ) {
				copied.add( column );
			}
		}
		Anchor anchor = null;
		EntityPersister discriminated = null;
		if ( table.isOptional() && !table.isIdentifierTable() ) {
			// An optional table may have no row for an entity of the class which owns it.
			final var ownTable = ownTable( persister );
			anchor = new Anchor( ownTable.getTableName(), keyColumns( ownTable ) );
			if ( persister != root && ownTable.isIdentifierTable() ) {
				discriminated = persister;
			}
		}
		return new AuditedTable(
				tableName,
				key,
				audit.resolveTableName( tableName ),
				List.copyOf( copied ),
				audit.getChangesetIdMapping( tableName ),
				audit.getModificationTypeMapping( tableName ),
				audit.getInvalidatingChangesetIdMapping( tableName ),
				anchor,
				discriminated
		);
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

	private List<Column> keyColumns(EntityTableMapping table) {
		final List<Column> columns = new ArrayList<>();
		table.getKeyMapping().forEachKeyColumn( (position, key) -> {
			final String name = key.getColumnName();
			columns.add( new Column( name, types.get( table.getTableName(), name ) ) );
		} );
		return List.copyOf( columns );
	}

	/// The audit log table of a collection of an entity of the hierarchy.
	///
	/// @param columns the columns the audit table copies from the collection table
	/// @param keyColumns the columns of the foreign key to the owner
	/// @param identityColumns the columns which identify an element of the collection
	/// @param indexedElementCollection whether replacing a value in a slot is a modification
	record CollectionTable(
			String auditTableName,
			List<Column> columns,
			List<Column> keyColumns,
			List<Column> identityColumns,
			boolean indexedElementCollection,
			SelectableMapping changesetIdMapping,
			SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetIdMapping
	) {
	}

	/// The collection table and the owner columns used to identify removed owners in the change log.
	/// @param targetTable the table of the owner which holds the target of the foreign key
	/// @param targetColumns the target columns of the foreign key
	record AuditedCollection(
			CollectionTable table,
			AuditedTable targetTable,
			List<Column> targetColumns
	) {
		boolean referencesPrimaryKey() {
			return targetColumns.equals( targetTable.keyColumns );
		}

		boolean needsClosedOwner() {
			return !referencesPrimaryKey() && targetTable.invalidatingChangesetIdMapping != null;
		}
	}

	List<AuditedCollection> collections() {
		var result = collections;
		if ( result == null ) {
			result = buildCollections();
			collections = result;
		}
		return result;
	}

	private List<AuditedCollection> buildCollections() {
		final List<AuditedCollection> result = new ArrayList<>();
		root.getFactory().getMappingMetamodel().forEachCollectionDescriptor( collection -> {
			final var attribute = collection.getAttributeMapping();
			final var audit = attribute.getAuditMapping();
			if ( audit != null
					// the rows of the join table of a to-one association are audited along with the element
					&& audit.getModificationTypeMapping( collectionTableName( collection ) ) != null
					&& collection.getOwnerEntityPersister().getRootEntityName().equals( root.getEntityName() ) ) {
				result.add( auditedCollection( attribute, audit ) );
			}
		} );
		return List.copyOf( result );
	}

	static String collectionTableName(CollectionPersister collection) {
		return ( (CollectionMutationTarget) collection ).getCollectionTableMapping().getTableName();
	}

	@Nonnull
	private AuditedCollection auditedCollection(@Nonnull PluralAttributeMapping attribute, @Nonnull AuditMapping audit) {
		final var key = attribute.getKeyDescriptor();
		final var target = targetTable( key.getTargetTable() );
		final List<Column> targetColumns = new ArrayList<>();
		key.getTargetPart().forEachSelectable( (index, selectable) -> {
			final String name = selectable.getSelectionExpression();
			targetColumns.add( new Column( name, types.get( target.tableName, name ) ) );
		} );
		return new AuditedCollection( collectionTable( attribute, audit ), target, List.copyOf( targetColumns ) );
	}

	@Nonnull
	static CollectionTable collectionTable(@Nonnull PluralAttributeMapping attribute, @Nonnull AuditMapping audit) {
		final String tableName = collectionTableName( attribute.getCollectionDescriptor() );
		final var key = attribute.getKeyDescriptor();
		final List<Column> columns = new ArrayList<>();
		key.getKeyPart().forEachSelectable( (index, selectable) -> columns.add( new Column( selectable ) ) );
		final var keyColumns = List.copyOf( columns );
		forEachIdentifierOrIndex( attribute, (index, selectable) -> columns.add( new Column( selectable ) ) );
		// A collection id or the index of an element collection identifies the row independently of its value.
		final int identitySize = columns.size();
		addElement( attribute, columns );
		final boolean indexedElementCollection = isIndexedElementCollection( attribute );
		final var identity = attribute.getIdentifierDescriptor() != null || indexedElementCollection
				? columns.subList( 0, identitySize )
				: columns;

		return new CollectionTable(
				audit.resolveTableName( tableName ),
				List.copyOf( columns ),
				keyColumns,
				List.copyOf( identity ),
				indexedElementCollection,
				audit.getChangesetIdMapping( tableName ),
				castNonNull( audit.getModificationTypeMapping( tableName ) ),
				audit.getInvalidatingChangesetIdMapping( tableName )
		);
	}

	private AuditedTable targetTable(String name) {
		for ( var table : tables ) {
			if ( table.tableName.equals( name ) ) {
				return table;
			}
		}
		return tables.get( 0 );
	}

	private static void addElement(PluralAttributeMapping attribute, List<Column> columns) {
		final var element = attribute.getElementDescriptor();
		if ( element instanceof OneToManyCollectionPart oneToMany ) {
			oneToMany.getAssociatedEntityMappingType().getIdentifierMapping()
					.forEachSelectable( (index, selectable) -> columns.add( new Column( selectable ) ) );
		}
		else {
			element.forEachSelectable( (index, selectable) -> {
				if ( selectable.isInsertable() && !selectable.isFormula() ) {
					columns.add( new Column( selectable ) );
				}
			} );
		}
	}

	/**
	 * An indexed element collection identifies a slot by owner and index/key,
	 * independently of the value stored in that slot.
	 */
	private static boolean isIndexedElementCollection(@Nonnull PluralAttributeMapping attributeMapping) {
		final var indexDescriptor = attributeMapping.getIndexDescriptor();
		if ( indexDescriptor == null
				|| attributeMapping.getIndexMetadata().getIndexPropertyName() != null
				|| attributeMapping.getCollectionDescriptor().getElementType().isAssociationType() ) {
			return false;
		}
		for ( int i = 0; i < indexDescriptor.getJdbcTypeCount(); i++ ) {
			if ( indexDescriptor.getSelectable( i ).isFormula() ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Visit the identifier or index columns written to the audit table.
	 * A derived {@code @MapKey} belongs to the element and has no column here.
	 */
	private static void forEachIdentifierOrIndex(
			@Nonnull PluralAttributeMapping attribute,
			@Nonnull SelectableConsumer consumer
	) {
		final var identifier = attribute.getIdentifierDescriptor();
		if ( identifier != null ) {
			identifier.forEachSelectable( consumer );
		}
		else if ( attribute.getIndexDescriptor() != null ) {
			attribute.getIndexDescriptor().forEachInsertable( consumer );
		}
	}
}
