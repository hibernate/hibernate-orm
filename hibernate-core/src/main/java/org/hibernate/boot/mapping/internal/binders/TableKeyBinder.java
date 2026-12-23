package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.model.naming.spi.CollectionKeyNamingInput;
import org.hibernate.boot.model.naming.spi.PrimaryKeyJoinColumnNamingInput;
import org.hibernate.boot.model.naming.internal.ImplicitNamingHelper;
import org.hibernate.boot.mapping.internal.context.BindingOptionsImpl;

import org.hibernate.boot.model.naming.internal.ColumnNameHelper;


import org.hibernate.mapping.PhysicalTable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.hibernate.AnnotationException;
import org.hibernate.MappingException;
import org.hibernate.annotations.OnDelete;
import org.hibernate.boot.models.annotations.internal.JoinColumnJpaAnnotation;
import org.hibernate.boot.model.source.spi.AttributePath;
import org.hibernate.boot.mapping.internal.materialize.CollectionKeyMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.DependentTableKeyMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.IndexMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.ResolvedIndex;
import org.hibernate.boot.mapping.internal.materialize.ResolvedUniqueKey;
import org.hibernate.boot.mapping.internal.materialize.UniqueKeyMappingMaterializer;
import org.hibernate.boot.mapping.internal.sources.ColumnSource;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.sources.ForeignKeySource;
import org.hibernate.boot.mapping.internal.sources.ToOneSource.JoinColumnOrFormulaSource;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Backref;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantValue;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.IndexBackref;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.JoinedSubclass;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PrimaryKey;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.SortableValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.models.ModelsException;

import jakarta.persistence.JoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;

/// Binds table keys that depend on an already-bound entity hierarchy identifier.
///
/// This phase completes mapping tables whose key columns are derived from an
/// entity identifier rather than declared independently:
///
/// - joined-subclass tables
/// - secondary tables
/// - association join tables represented as entity joins
/// - collection tables
///
/// The phase creates dependent key values and primary keys, then records
/// [TableForeignKeyBinding] work for the later foreign-key phase.  It also
/// applies collection-table indexes and unique constraints once the table's key
/// and value columns are available.
///
/// @since 9.0
/// @author Steve Ebersole
public class TableKeyBinder {
	private final EntityTypeBinder entityBinder;
	private final BindingState bindingState;

	public TableKeyBinder(EntityTypeBinder entityBinder) {
		this.entityBinder = entityBinder;
		this.bindingState = entityBinder.getBindingState();
	}

	public void bindTableKeys() {
		if ( entityBinder.getTypeBinding() instanceof JoinedSubclass joinedSubclass ) {
			bindJoinedSubclassKey( joinedSubclass );
		}
		bindPrimaryTablePartitionKey();

		entityBinder.getTypeBinding().getJoins().forEach( this::bindSecondaryTableKey );
		bindingState.forEachCollectionTableBinding( (collectionTableBinding) -> {
			if ( collectionTableBinding.collection().getOwner() == entityBinder.getTypeBinding() ) {
				bindCollectionTableKey( collectionTableBinding );
			}
		} );
	}

	private void bindPrimaryTablePartitionKey() {
		final var entityBinding = entityBinder.getTypeBinding();
		if ( !(entityBinding instanceof RootClass || entityBinding instanceof JoinedSubclass)
				|| !bindingState.getDatabase().getDialect().addPartitionKeyToPrimaryKey() ) {
			return;
		}
		final var primaryKey = entityBinding.getTable().getPrimaryKey();
		if ( primaryKey != null ) {
			for ( var property : entityBinding.getUnjoinedProperties() ) {
				if ( property.getValue().isPartitionKey() ) {
					primaryKey.addColumns( property.getValue() );
				}
			}
		}
	}

	private void bindJoinedSubclassKey(JoinedSubclass joinedSubclass) {
		final IdentifierBinding rootIdentifierBinding = resolveIdentifierBinding();
		final DependantValue key = createDependentKeyValue(
				joinedSubclass.getTable(),
				rootIdentifierBinding,
				primaryKeyJoinColumns()
		);
		applyJoinedSubclassOnDelete( key );
		joinedSubclass.setKey( key );
		DependentTableKeyMappingMaterializer.materializePrimaryKey(
				DependentTableKeyMappingMaterializer.resolvePrimaryKey(
						entityBinder.getTypeBinding(),
						joinedSubclass.getEntityName(),
						joinedSubclass.getTable(),
						key
				), bindingState.getMetadataBuildingContext()
		);
		bindingState.addTableForeignKeyBinding( new TableForeignKeyBinding(
				entityBinder.getTypeBinding(),
				key,
				entityBinder.getSuperEntityBinder().getTypeBinding().getEntityName(),
				primaryKeyJoinColumnForeignKeySource(),
				resolveTableForeignKey(
						key,
						entityBinder.getSuperEntityBinder().getTypeBinding().getEntityName(),
						rootIdentifierBinding,
						joinedSubclass.getEntityName()
				)
		) );
	}

	private void applyJoinedSubclassOnDelete(DependantValue key) {
		final OnDelete onDelete = entityBinder.getManagedType().getClassDetails().getDirectAnnotationUsage( OnDelete.class );
		if ( onDelete != null ) {
			key.setOnDeleteAction( onDelete.action() );
		}
	}

	private void bindSecondaryTableKey(Join join) {
		final IdentifierBinding rootIdentifierBinding = resolveIdentifierBinding();
		final AssociationTableBinding associationTableBinding = bindingState.getAssociationTableBinding( join );
		final org.hibernate.boot.mapping.internal.relational.SecondaryTable secondaryTable =
				bindingState.getSecondaryTable( join.getTable() );
		final DependantValue key = associationTableBinding == null
				? createDependentKeyValue(
						join.getTable(),
						rootIdentifierBinding,
						secondaryTable == null ? List.of() : secondaryTable.primaryKeyJoinColumns()
				)
				: createDependentKeyValue( join.getTable(), rootIdentifierBinding, associationTableBinding );
		join.setKey( key );
		DependentTableKeyMappingMaterializer.materializePrimaryKey(
				DependentTableKeyMappingMaterializer.resolvePrimaryKey(
						entityBinder.getTypeBinding(),
						entityBinder.getTypeBinding().getEntityName() + "." + join.getTable().getName(),
						join.getTable(),
						key
				), bindingState.getMetadataBuildingContext()
		);
		// Secondary-table ownership controls DML, not its foreign-key constraint.
		if ( !join.isInverse() || secondaryTable != null ) {
			bindingState.addTableForeignKeyBinding( new TableForeignKeyBinding(
					entityBinder.getTypeBinding(),
					key,
					entityBinder.getTypeBinding().getEntityName(),
					associationTableBinding == null
							? findSecondaryTableForeignKeySource( join )
							: associationTableBinding.foreignKeySource(),
					resolveTableForeignKey(
							key,
							entityBinder.getTypeBinding().getEntityName(),
							entityBinder.getTypeBinding().getEntityName() + "." + join.getTable().getName(),
							associationTableBinding != null ? associationTableBinding.joinColumns()
									: secondaryTable == null ? List.of() : secondaryTable.primaryKeyJoinColumns()
					)
			) );
		}
	}

	private void bindCollectionTableKey(CollectionTableBinding collectionTableBinding) {
		final IdentifierBinding rootIdentifierBinding = resolveIdentifierBinding();
		final DependantValue key = createDependentKeyValue(
				collectionTableBinding.collection().getCollectionTable(),
				rootIdentifierBinding,
				collectionTableBinding
		);
		key.setOnDeleteAction( collectionTableBinding.onDeleteAction() );
		collectionTableBinding.collection().setKey( key );
		if ( !key.hasFormula() ) {
			if ( collectionTableBinding.oneToManyAssociationTable() ) {
				final boolean elementPrimaryKey = materializeOneToManyAssociationTablePrimaryKey( collectionTableBinding );
				for ( Column column : collectionTableBinding.collection().getElement().getColumns() ) {
					column.setUnique( false );
				}
				if ( !elementPrimaryKey ) {
					UniqueKeyMappingMaterializer.materializeUniqueKey(
							ResolvedUniqueKey.from(
									(SimpleValue) collectionTableBinding.collection().getElement(),
									metadataBuildingContext(),
									collectionTableBinding.collection().getRole() + ".element"
							)
					);
				}
				applyInverseJoinColumnUniqueKeys( collectionTableBinding );
			}
			else {
				CollectionKeyMappingMaterializer.materializePrimaryKeyIfNeeded(
						CollectionKeyMappingMaterializer.resolveTableKey(
								collectionTableBinding.collection(),
								metadataBuildingContext()
						)
				);
			}
		}
		createOneToManyBackref( collectionTableBinding, key );
		createOneToManyIndexBackref( collectionTableBinding, key );
		if ( !key.hasFormula() ) {
			bindingState.addTableForeignKeyBinding( new TableForeignKeyBinding(
					entityBinder.getTypeBinding(),
					key,
					entityBinder.getTypeBinding().getEntityName(),
					collectionTableBinding.foreignKeySource(),
					resolveTableForeignKey(
						key,
						entityBinder.getTypeBinding().getEntityName(),
						collectionTableBinding.collection().getRole(),
						collectionTableBinding.joinColumns()
					)
			) );
		}
		applyUniqueConstraints( collectionTableBinding );
		applyIndexes( collectionTableBinding );
	}

	private boolean materializeOneToManyAssociationTablePrimaryKey(CollectionTableBinding collectionTableBinding) {
		if ( collectionTableBinding.collection() instanceof IndexedCollection indexedCollection
				&& !indexIsPartOfElement( indexedCollection ) ) {
			final PrimaryKey primaryKey = new PrimaryKey( indexedCollection.getCollectionTable() );
			primaryKey.addColumns( indexedCollection.getKey() );
			primaryKey.addColumns( indexedCollection.getIndex() );
			indexedCollection.getCollectionTable().setPrimaryKey( primaryKey );
			return false;
		}

		CollectionKeyMappingMaterializer.materializeValuePrimaryKey(
				collectionTableBinding.collection().getCollectionTable(),
				collectionTableBinding.collection().getElement(),
				collectionTableBinding.collection().getRole() + ".element"
		);
		return true;
	}

	private boolean indexIsPartOfElement(IndexedCollection collection) {
		for ( Selectable selectable : collection.getIndex().getSelectables() ) {
			if ( selectable.isFormula() || !collection.getCollectionTable().containsColumn( (Column) selectable ) ) {
				return true;
			}
		}
		return false;
	}

	private void createOneToManyBackref(CollectionTableBinding collectionTableBinding, DependantValue key) {
		if ( collectionTableBinding.collection().isInverse()
				|| key.hasFormula()
				|| key.isNullable()
				|| !( collectionTableBinding.collection().getElement() instanceof org.hibernate.mapping.OneToMany oneToMany ) ) {
			return;
		}
		final var referencedEntity = bindingState.getEntityBinding( oneToMany.getReferencedEntityName() );
		if ( referencedEntity == null ) {
			return;
		}
		if ( referencedEntity.getKey().getColumns().containsAll( key.getColumns() ) ) {
			return;
		}
		final Backref backref = new Backref();
		backref.setName(
				"_" + collectionTableBinding.collection().getRole()
						+ "_" + key.getColumns().get( 0 ).getName()
						+ "Backref"
		);
		backref.setOptional( true );
		backref.setUpdatable( false );
		backref.setSelectable( false );
		backref.setCollectionRole( collectionTableBinding.collection().getRole() );
		backref.setEntityName( collectionTableBinding.collection().getOwner().getEntityName() );
		backref.setValue( key );
		referencedEntity.addProperty( backref );
	}

	private void createOneToManyIndexBackref(CollectionTableBinding collectionTableBinding, DependantValue key) {
		if ( collectionTableBinding.collection().isInverse()
				|| key.hasFormula()
				|| key.isNullable()
				|| !( collectionTableBinding.collection() instanceof org.hibernate.mapping.List list )
				|| !( list.getElement() instanceof org.hibernate.mapping.OneToMany oneToMany ) ) {
			return;
		}
		final var referencedEntity = bindingState.getEntityBinding( oneToMany.getReferencedEntityName() );
		if ( referencedEntity == null ) {
			return;
		}
		final IndexBackref backref = new IndexBackref();
		backref.setName( "_" + collectionAttributeName( collectionTableBinding ) + "IndexBackref" );
		backref.setOptional( true );
		backref.setUpdatable( false );
		backref.setSelectable( false );
		backref.setCollectionRole( list.getRole() );
		backref.setEntityName( list.getOwner().getEntityName() );
		backref.setValue( list.getIndex() );
		referencedEntity.addProperty( backref );
	}

	private void applyUniqueConstraints(CollectionTableBinding collectionTableBinding) {
		for ( int i = 0; i < collectionTableBinding.uniqueConstraints().length; i++ ) {
			final var uniqueConstraint = collectionTableBinding.uniqueConstraints()[i];
			final Table table = collectionTableBinding.collection().getCollectionTable();
			validateUniqueConstraintColumns( uniqueConstraint.columnNames(), table.getName() );
			UniqueKeyMappingMaterializer.materializeUniqueKey(
					ResolvedUniqueKey.uniqueConstraint( table, Arrays.asList( uniqueConstraint.columnNames() ),
							bindingState.getMetadataBuildingContext(),
							StringHelper.nullIfEmpty( uniqueConstraint.name() ), uniqueConstraint.options(),
							collectionTableBinding.tableAnnotationLocation() + ".uniqueConstraints[" + i + "]", null,
							collectionTableBinding.collection().getRole() ) );
		}
	}

	private void applyInverseJoinColumnUniqueKeys(CollectionTableBinding collectionTableBinding) {
		final List<JoinColumn> inverseJoinColumns = collectionTableBinding.inverseJoinColumns();
		if ( inverseJoinColumns.isEmpty() ) {
			return;
		}

		final Table table = collectionTableBinding.collection().getCollectionTable();
		final List<Column> elementColumns = collectionTableBinding.collection().getElement().getColumns();
		for ( int i = 0; i < inverseJoinColumns.size(); i++ ) {
			final JoinColumn inverseJoinColumn = inverseJoinColumns.get( i );
			if ( !inverseJoinColumn.unique() ) {
				continue;
			}
			final Column column = StringHelper.isNotEmpty( inverseJoinColumn.name() )
					? resolveColumn( table, inverseJoinColumn.name() )
					: elementColumns.get( i );
			UniqueKeyMappingMaterializer.materializeUniqueKey(
					ResolvedUniqueKey.from( column, table, metadataBuildingContext() )
			);
		}
	}

	private void validateUniqueConstraintColumns(String[] columnNames, String tableName) {
		if ( columnNames.length == 0 ) {
			throw new AnnotationException( "Unique constraint on table '" + tableName + "' did not specify columns" );
		}
		for ( String columnName : columnNames ) {
			if ( StringHelper.isEmpty( columnName ) ) {
				throw new AnnotationException(
						"Unique constraint on table '" + tableName + "' specified an empty column name"
				);
			}
		}
	}

	private void applyIndexes(CollectionTableBinding binding) {
		if ( !(binding.collection().getCollectionTable() instanceof PhysicalTable table) ) { return; }
		for ( int i = 0; i < binding.indexes().length; i++ ) {
			final var index = binding.indexes()[i];
			IndexMappingMaterializer.materializeIndex( new ResolvedIndex(
					table, bindingState.getRelationalModelCorrespondences().tableName( table ),
					index.columnList(), bindingState.getMetadataBuildingContext(),
					StringHelper.nullIfEmpty( index.name() ), index.unique(), StringHelper.nullIfEmpty( index.type() ),
					StringHelper.nullIfEmpty( index.using() ), StringHelper.nullIfEmpty( index.options() ),
					binding.tableAnnotationLocation() + ".indexes[" + i + "]", null, binding.collection().getRole() ) );
		}
	}

	private ForeignKeySource findSecondaryTableForeignKeySource(Join join) {
		final org.hibernate.boot.mapping.internal.relational.SecondaryTable secondaryTable = bindingState.getSecondaryTable( join.getTable() );
		return secondaryTable == null ? null : secondaryTable.foreignKeySource();
	}

	private Column resolveColumn(Table table, String columnName) {
		final Column column = table.getColumn( ColumnNameHelper.physicalName( columnName, bindingState.getDatabase() ) );
		if ( column != null ) {
			return column;
		}
		final Column physicalColumn = bindingState.getRelationalModelCorrespondences()
				.columnNames()
				.findPhysicalColumn( table, bindingState.getDatabase().toLogicalName( columnName ) );
		if ( physicalColumn != null ) {
			return physicalColumn;
		}
		throw new ModelsException( "Could not resolve collection table column `" + columnName + "` on " + table.getName() );
	}

	private IdentifierBinding resolveIdentifierBinding() {
		final EntityTypeMetadataImpl rootType = entityBinder.getManagedType().getHierarchy().getRoot();
		final IdentifierBinding entityIdentifierBinding = bindingState.getIdentifierBinding( rootType );
		if ( entityIdentifierBinding == null ) {
			throw new ModelsException( "Identifier binding not available for " + rootType.getEntityName() );
		}
		return entityIdentifierBinding;
	}

	private ForeignKeyResolution resolveTableForeignKey(
			DependantValue key,
			String referencedEntityName,
			IdentifierBinding entityIdentifierBinding,
			String sourceRole) {
		return ForeignKeyResolution.identifier(
				key,
				referencedEntityName,
				SelectableOrderResolver.resolveByTargetOrder(
						key.getColumns(),
						targetIdentifierColumns( entityIdentifierBinding ),
						sourceRole
				)
		);
	}

	private ForeignKeyResolution resolveTableForeignKey(
			DependantValue key,
			String referencedEntityName,
			String sourceRole,
			List<JoinColumn> joinColumns) {
		if ( key.getWrappedValue() instanceof SortableValue sortableValue ) {
			sortableValue.sortProperties( bindingState::getEntityBinding );
		}
		final var order = SelectableOrderResolver.resolveByTargetOrder(
				key.getColumns(),
				key.getWrappedValue().getColumns(),
				sourceRole
		);
		final var referencedEntity = bindingState.getEntityBinding( referencedEntityName );
		if ( key.getWrappedValue() == referencedEntity.getIdentifier()
				&& ( referencedColumnNames( joinColumns ).isEmpty()
						|| referencesJoinedSubclassKey( referencedEntity, joinColumns ) ) ) {
			return ForeignKeyResolution.identifier( key, referencedEntityName, order );
		}
		return ForeignKeyResolution.columns(
				key,
				referencedEntityName,
				order,
				key.getWrappedValue().getColumnContainer().requireTable()
		);
	}

	private List<Column> targetIdentifierColumns(IdentifierBinding entityIdentifierBinding) {
		if ( entityIdentifierBinding.value() instanceof SortableValue sortableValue ) {
			sortableValue.sortProperties( bindingState::getEntityBinding );
		}
		return entityIdentifierBinding.value().getColumns();
	}

	private DependantValue createDependentKeyValue(Table table, IdentifierBinding entityIdentifierBinding) {
		return createDependentKeyValue( table, entityIdentifierBinding, List.of() );
	}

	private List<Column> dependentTableTargetColumns(IdentifierBinding entityIdentifierBinding) {
		if ( entityBinder.getTypeBinding() instanceof JoinedSubclass joinedSubclass && joinedSubclass.getKey() != null ) {
			return joinedSubclass.getKey().getColumns();
		}
		return targetIdentifierColumns( entityIdentifierBinding );
	}

	private DependantValue createDependentKeyValue(
			Table table,
			IdentifierBinding entityIdentifierBinding,
			List<JoinColumn> joinColumns) {
		final DependantValue key = new DependantValue(
				bindingState.getMetadataBuildingContext(),
				table,
				entityIdentifierBinding.value()
		);
		key.setNullable( false );
		key.setUpdateable( false );
		final List<Column> targetColumns = dependentTableTargetColumns( entityIdentifierBinding );
		final var orderedJoinColumns = orderIdentifierJoinColumns(
				joinColumns,
				targetColumns,
				entityIdentifierBinding,
				table.getName()
		);
		for ( int i = 0; i < targetColumns.size(); i++ ) {
			final Column identifierColumn = targetColumns.get( i );
			final Column keyColumn = bindKeyColumn( table, identifierColumn,
					orderedJoinColumns.isEmpty() ? null : orderedJoinColumns.get( i ),
					primaryKeyName( table, targetColumns, orderedJoinColumns, i ) );
			table.addColumn( keyColumn );
			key.addColumn( keyColumn, true, false );
		}
		key.setSorted( true );
		return key;
	}

	private List<JoinColumn> primaryKeyJoinColumns() {
		final var classDetails = entityBinder.getManagedType().getClassDetails();
		final var primaryKeyJoinColumns = classDetails.getDirectAnnotationUsage( PrimaryKeyJoinColumns.class );
		if ( primaryKeyJoinColumns != null ) {
			return primaryKeyJoinColumns( primaryKeyJoinColumns.value() );
		}

		final PrimaryKeyJoinColumn[] repeatableColumns = classDetails.getRepeatedAnnotationUsages(
				PrimaryKeyJoinColumn.class,
				entityBinder.getBindingContext().getModelsContext()
		);
		return primaryKeyJoinColumns( repeatableColumns );
	}

	private ForeignKeySource primaryKeyJoinColumnForeignKeySource() {
		final var classDetails = entityBinder.getManagedType().getClassDetails();
		final var primaryKeyJoinColumns = classDetails.getDirectAnnotationUsage( PrimaryKeyJoinColumns.class );
		if ( primaryKeyJoinColumns != null ) {
			return ForeignKeySource.firstSpecified(
					ForeignKeySource.fromFirstSpecifiedPrimaryKeyJoinColumn( primaryKeyJoinColumns.value() ),
					ForeignKeySource.from( primaryKeyJoinColumns )
			);
		}

		final PrimaryKeyJoinColumn[] repeatableColumns = classDetails.getRepeatedAnnotationUsages(
				PrimaryKeyJoinColumn.class,
				entityBinder.getBindingContext().getModelsContext()
		);
		return ForeignKeySource.fromFirstSpecifiedPrimaryKeyJoinColumn( repeatableColumns );
	}

	private List<JoinColumn> primaryKeyJoinColumns(PrimaryKeyJoinColumn[] primaryKeyJoinColumns) {
		if ( primaryKeyJoinColumns.length == 0 ) {
			return List.of();
		}
		final var result = new ArrayList<JoinColumn>( primaryKeyJoinColumns.length );
		Arrays.stream( primaryKeyJoinColumns ).forEach( (primaryKeyJoinColumn) -> result.add(
				JoinColumnJpaAnnotation.toJoinColumn(
						primaryKeyJoinColumn,
						entityBinder.getBindingContext().getModelsContext()
				)
		) );
		return result;
	}

	private DependantValue createDependentKeyValue(
			Table table,
			IdentifierBinding entityIdentifierBinding,
			AssociationTableBinding associationTableBinding) {
		final ReferencedOwnerKey referencedOwnerKey = resolveReferencedOwnerKey(
				entityBinder.getTypeBinding(),
				associationTableBinding.joinColumns(),
				associationTableBinding.join().getTable().getName()
		);
		if ( referencedOwnerKey != null ) {
			return createDependentKeyValue(
					table,
					referencedOwnerKey,
					associationTableBinding.joinColumns(),
					associationTableBinding.join().getTable().getName(),
					false,
					(joins, position) -> ownerKeyName( entityBinder.getTypeBinding(), associationTableBinding.attributePath(),
							java.util.Optional.empty(), CollectionKeyNamingInput.Kind.TO_ONE_TABLE,
							referencedOwnerKey.targetColumns(), joins.stream().map( JoinColumn::referencedColumnName ).toList(), position )
			);
		}

		final DependantValue key = new DependantValue(
				bindingState.getMetadataBuildingContext(),
				table,
				entityIdentifierBinding.value()
		);
		key.setNullable( false );
		key.setUpdateable( false );

		final List<Column> targetColumns = targetIdentifierColumns( entityIdentifierBinding );
		final var orderedJoinColumns = orderIdentifierJoinColumns(
				associationTableBinding.joinColumns(),
				targetColumns,
				entityIdentifierBinding,
				associationTableBinding.join().getTable().getName()
		);
		for ( int i = 0; i < targetColumns.size(); i++ ) {
			final Column identifierColumn = targetColumns.get( i );
			key.addColumn(
					bindKeyColumn( table, identifierColumn, orderedJoinColumns.isEmpty() ? null : orderedJoinColumns.get( i ),
							ownerKeyName( entityBinder.getTypeBinding(), associationTableBinding.attributePath(), java.util.Optional.empty(),
									CollectionKeyNamingInput.Kind.TO_ONE_TABLE,
									targetColumns, orderedJoinColumns.stream().map( JoinColumn::referencedColumnName ).toList(), i ) ),
					true,
					false
			);
		}
		key.setSorted( true );
		return key;
	}

	private DependantValue createDependentKeyValue(
			Table table,
			IdentifierBinding entityIdentifierBinding,
			CollectionTableBinding collectionTableBinding) {
		final ReferencedOwnerKey referencedOwnerKey = resolveReferencedOwnerKey(
				collectionTableBinding.collection().getOwner(),
				collectionTableBinding.joinColumns(),
				collectionTableBinding.collection().getRole()
		);
		if ( referencedOwnerKey != null ) {
			collectionTableBinding.collection().setReferencedPropertyName( referencedOwnerKey.property().getName() );
			bindingState.addPropertyReference(
					collectionTableBinding.collection().getOwner().getEntityName(),
					referencedOwnerKey.property().getName()
			);
			final DependantValue key = createDependentKeyValue(
					table,
					referencedOwnerKey,
					collectionTableBinding.joinColumns(),
					collectionTableBinding.collection().getRole(),
					true,
					(joins, position) -> implicitCollectionKeyColumnName( collectionTableBinding, referencedOwnerKey.targetColumns(),
							joins.stream().map( JoinColumn::referencedColumnName ).toList(), position )
			);
			applyCollectionKeyNullabilityAndMutability( collectionTableBinding, key );
			return key;
		}

		final DependantValue key = new DependantValue(
				bindingState.getMetadataBuildingContext(),
				table,
				entityIdentifierBinding.value()
		);
		key.setNullable( collectionKeyNullable( collectionTableBinding.joinColumns() ) );
		key.setUpdateable( collectionKeyUpdatable( collectionTableBinding.joinColumns() ) );

		final List<Column> targetColumns = collectionTableTargetColumns( collectionTableBinding, entityIdentifierBinding );
		final var sourceJoinColumns = collectionTableBinding.joinColumnOrFormulas();
		final var positionalJoinColumns = sourceJoinColumns.stream().noneMatch(
				join -> join.formula() != null || StringHelper.isNotEmpty( join.referencedColumnName() )
		)
				? IdentifierColumnOrder.orderPositionalJoins(
						sourceJoinColumns,
						targetColumns,
						entityIdentifierBinding,
						bindingState,
						collectionTableBinding.collection().getRole()
				)
				: sourceJoinColumns;
		final var orderedJoinColumns = ToOneAttributeBinder.orderJoinColumnSources(
				positionalJoinColumns,
				targetColumns,
				bindingState.getDatabase(),
				entityBinder.getManagedType().getClassDetails().getClassName(),
				collectionTableBinding.collection().getRole(),
				bindingState.getRelationalModelCorrespondences().columnNames()
		);
		for ( int i = 0; i < targetColumns.size(); i++ ) {
			final JoinColumnOrFormulaSource joinColumnOrFormula = orderedJoinColumns.isEmpty()
					? null
					: orderedJoinColumns.get( i );
			if ( joinColumnOrFormula != null && joinColumnOrFormula.formula() != null ) {
				key.addFormula( new Formula( joinColumnOrFormula.formula().value() ) );
				continue;
			}
			final JoinColumn joinColumn = joinColumnOrFormula == null ? null : joinColumnOrFormula.column();
			final Column identifierColumn = targetColumns.get( i );
			final Column keyColumn = orderedJoinColumns.isEmpty()
					? bindKeyColumn(
							table,
							identifierColumn,
							null,
							implicitCollectionKeyColumnName( collectionTableBinding, targetColumns,
									orderedJoinColumns.stream().map( JoinColumnOrFormulaSource::referencedColumnName ).toList(), i ),
							key.isNullable()
					)
					: bindKeyColumn(
							table,
							identifierColumn,
							joinColumn,
							implicitCollectionKeyColumnName( collectionTableBinding, targetColumns,
									orderedJoinColumns.stream().map( JoinColumnOrFormulaSource::referencedColumnName ).toList(), i ),
							key.isNullable()
					);
			table.addColumn( keyColumn );
			key.addColumn(
					keyColumn,
					joinColumn == null || joinColumn.insertable(),
					joinColumn == null || joinColumn.updatable()
			);
		}
		key.setSorted( true );
		applyCollectionKeyNullabilityAndMutability( collectionTableBinding, key );
		return key;
	}

	private List<JoinColumn> orderIdentifierJoinColumns(
			List<JoinColumn> joins,
			List<Column> targetColumns,
			IdentifierBinding identifier,
			String role
	) {
		final var positionalJoins = joins.stream().noneMatch( join -> StringHelper.isNotEmpty( join.referencedColumnName() ) )
				? IdentifierColumnOrder.orderPositionalJoins( joins, targetColumns, identifier, bindingState, role )
				: joins;
		return ToOneAttributeBinder.orderJoinColumns(
				positionalJoins,
				targetColumns,
				bindingState.getDatabase(),
				entityBinder.getManagedType().getClassDetails().getClassName(),
				role,
				bindingState.getRelationalModelCorrespondences().columnNames()
		);
	}

	private void applyCollectionKeyNullabilityAndMutability(CollectionTableBinding collectionTableBinding, DependantValue key) {
		key.setNullable( collectionKeyNullable( collectionTableBinding.joinColumns() ) );
		key.setUpdateable( collectionKeyUpdatable( collectionTableBinding.joinColumns() ) );
		if ( key.hasFormula() ) {
			if ( key.getSelectables().stream().allMatch( selectable -> selectable.isFormula() ) ) {
				key.setUpdateable( false );
			}
			return;
		}
		for ( Column column : key.getColumns() ) {
			column.setNullable( key.isNullable() );
		}
	}

	private List<Column> collectionTableTargetColumns(
			CollectionTableBinding collectionTableBinding,
			IdentifierBinding entityIdentifierBinding) {
		if ( referencesJoinedSubclassKey(
				collectionTableBinding.collection().getOwner(),
				collectionTableBinding.joinColumns()
		) ) {
			return ( (JoinedSubclass) collectionTableBinding.collection().getOwner() ).getKey().getColumns();
		}
		return targetIdentifierColumns( entityIdentifierBinding );
	}

	private java.util.function.Supplier<String> implicitCollectionKeyColumnName(
			CollectionTableBinding binding, List<Column> columns, List<String> referencedNames, int position) {
		final var path = collectionKeyAttributePath( binding );
		final var kind = binding.collection().getElement() instanceof org.hibernate.mapping.OneToMany
				? CollectionKeyNamingInput.Kind.ONE_TO_MANY
				: binding.collection().getElement() instanceof ManyToOne
						? CollectionKeyNamingInput.Kind.ASSOCIATION_TABLE
						: CollectionKeyNamingInput.Kind.ELEMENT_COLLECTION;
		return ownerKeyName( binding.collection().getOwner(), collectionRolePath( binding ),
				java.util.Optional.ofNullable( path ).map( AttributePath::getFullPath ), kind, columns, referencedNames, position );
	}

	private java.util.function.Supplier<String> ownerKeyName(
			org.hibernate.mapping.PersistentClass owner, String path, java.util.Optional<String> inversePath,
			CollectionKeyNamingInput.Kind kind,
			List<Column> columns, List<String> referencedNames, int position) {
		return ImplicitNamingHelper.once(
				() -> bindingState.getMetadataBuildingContext().getBuildingPlan().getImplicitNamingStrategy()
						.determineCollectionKeyColumnName(
								new CollectionKeyNamingInput(
										JoinColumnNaming.entity( owner ), path, inversePath, kind,
										JoinColumnNaming.reference( owner, owner.getTable(), columns, referencedNames, position, bindingState ) ),
								JoinColumnNaming.context( bindingState ) ), "collection owner key" );
	}

	private java.util.function.Supplier<String> primaryKeyName(Table table, List<Column> columns,
			List<JoinColumn> joins, int position) {
		return ImplicitNamingHelper.once(
				() -> bindingState.getMetadataBuildingContext().getBuildingPlan().getImplicitNamingStrategy()
						.determinePrimaryKeyJoinColumnName(
								new PrimaryKeyJoinColumnNamingInput(
										JoinColumnNaming.table( table, entityBinder.getTypeBinding(), bindingState ),
										JoinColumnNaming.reference( entityBinder.getTypeBinding(), entityBinder.getTypeBinding().getTable(), columns,
												joins.stream().map( JoinColumn::referencedColumnName ).toList(), position, bindingState ) ),
								JoinColumnNaming.context( bindingState ) ), "primary-key join column" );
	}


	private AttributePath collectionKeyAttributePath(CollectionTableBinding collectionTableBinding) {
		if ( collectionTableBinding.collection().getElement() instanceof org.hibernate.mapping.OneToMany ) {
			return AttributePath.parse( collectionRolePath( collectionTableBinding ) );
		}
		return inverseManyToManyAttributePath( collectionTableBinding );
	}

	private AttributePath inverseManyToManyAttributePath(CollectionTableBinding collectionTableBinding) {
		if ( !( collectionTableBinding.collection().getElement() instanceof ManyToOne ) ) {
			return null;
		}

		final String ownerClassName = collectionTableBinding.collection().getOwner().getClassName();
		final String collectionRolePath = collectionRolePath( collectionTableBinding );
		final AtomicReference<AttributePath> result = new AtomicReference<>();
		bindingState.forEachInversePluralAssociationBinding( (inverseBinding) -> {
			if ( result.get() == null
					&& inverseBinding.nature() == InversePluralAssociationBinding.Nature.MANY_TO_MANY
					&& ownerClassName.equals( inverseBinding.targetClassDetails().getClassName() )
					&& collectionRolePath.equals( inverseBinding.mappedBy() ) ) {
				result.set( AttributePath.parse( inverseBinding.attributeMetadata().getName() ) );
			}
		} );
		return result.get();
	}

	private String collectionRolePath(CollectionTableBinding collectionTableBinding) {
		final String role = collectionTableBinding.collection().getRole();
		final String ownerEntityPrefix = collectionTableBinding.collection().getOwner().getEntityName() + ".";
		if ( role.startsWith( ownerEntityPrefix ) ) {
			return role.substring( ownerEntityPrefix.length() );
		}
		return collectionAttributeName( collectionTableBinding );
	}

	private String collectionAttributeName(CollectionTableBinding collectionTableBinding) {
		final String role = collectionTableBinding.collection().getRole();
		final int separatorIndex = role.lastIndexOf( '.' );
		return separatorIndex < 0 ? role : role.substring( separatorIndex + 1 );
	}

	private boolean collectionKeyNullable(List<JoinColumn> joinColumns) {
		if ( joinColumns.isEmpty() ) {
			return false;
		}
		for ( JoinColumn joinColumn : joinColumns ) {
			if ( !joinColumn.nullable() ) {
				return false;
			}
		}
		return true;
	}

	private boolean collectionKeyUpdatable(List<JoinColumn> joinColumns) {
		for ( JoinColumn joinColumn : joinColumns ) {
			return joinColumn.updatable();
		}
		return true;
	}

	private DependantValue createDependentKeyValue(
			Table table,
			ReferencedOwnerKey referencedOwnerKey,
			List<JoinColumn> joinColumns,
			String sourceRole,
			boolean collectionKey,
			java.util.function.BiFunction<List<JoinColumn>, Integer, java.util.function.Supplier<String>> naming) {
		final DependantValue key = new DependantValue(
				bindingState.getMetadataBuildingContext(),
				table,
				referencedOwnerKey.value()
		);
		if ( referencedOwnerKey.value() instanceof SimpleValue simpleValue ) {
			key.copyTypeFrom( simpleValue );
		}
		key.setNullable( collectionKey ? collectionKeyNullable( joinColumns ) : false );
		key.setUpdateable( collectionKey && collectionKeyUpdatable( joinColumns ) );

		final var orderedJoinColumns = ToOneAttributeBinder.orderJoinColumns(
				joinColumns,
				referencedOwnerKey.targetColumns(),
				bindingState.getDatabase(),
				entityBinder.getManagedType().getClassDetails().getClassName(),
				sourceRole,
			bindingState.getRelationalModelCorrespondences().columnNames()
		);
		for ( int i = 0; i < referencedOwnerKey.targetColumns().size(); i++ ) {
			final JoinColumn joinColumn = orderedJoinColumns.isEmpty() ? null : orderedJoinColumns.get( i );
			final Column targetColumn = referencedOwnerKey.targetColumns().get( i );
			final Column keyColumn = bindKeyColumn( table, targetColumn, joinColumn,
					naming.apply( orderedJoinColumns, i ),
					key.isNullable() );
			table.addColumn( keyColumn );
			key.addColumn(
					keyColumn,
					joinColumn == null || joinColumn.insertable(),
					joinColumn == null || joinColumn.updatable()
			);
		}
		key.setSorted( true );
		return key;
	}

	private ReferencedOwnerKey resolveReferencedOwnerKey(
			PersistentClass ownerBinding,
			List<JoinColumn> joinColumns,
			String sourceRole) {
		final List<LogicalName> referencedColumnNames = referencedColumnNames( joinColumns );
		final var namedTarget = ForeignKeyTargetResolver.findNamedTarget(
				ownerBinding, referencedColumnNames, bindingState.getRelationalModelCorrespondences().columnNames(), sourceRole
		);
		if ( referencedColumnNames.isEmpty()
				|| namedTarget != null && ForeignKeyTargetResolver.isIdentifierTarget( ownerBinding, namedTarget )
				|| namedTarget == null && columnNamesReferenceSameColumns( ownerBinding.getIdentifier().getColumns(), referencedColumnNames ) ) {
			return null;
		}
		if ( referencesJoinedSubclassKey( ownerBinding, joinColumns ) ) {
			return null;
		}
		for ( Property property : referenceableProperties( ownerBinding ) ) {
			if ( property.getValue() instanceof Component component ) {
				component.completeShape();
			}
			if ( property.getValue() instanceof SimpleValue simpleValue
					&& !( simpleValue instanceof ToOne )
					&& columnNamesReferenceSameColumns( simpleValue.getColumns(), referencedColumnNames ) ) {
				if ( simpleValue instanceof BasicValue basicValue ) {
					requireResolution( basicValue );
				}
				materializeUniqueKey( simpleValue, sourceRole );
				return new ReferencedOwnerKey( property, simpleValue, simpleValue.getColumns() );
			}
		}

		final List<Property> properties = resolveReferencedProperties( ownerBinding, referencedColumnNames, sourceRole );
		if ( !properties.isEmpty() ) {
			final Property property = createSyntheticProperty(
					ownerBinding,
					properties,
					syntheticPropertyName( ownerBinding, sourceRole ),
					sourceRole
			);
			return new ReferencedOwnerKey( property, (KeyValue) property.getValue(), property.getValue().getColumns() );
		}
		throw new MappingException(
				"Could not resolve non-primary-key table key columns " + referencedColumnNames + " - " + sourceRole
		);
	}

	private boolean referencesJoinedSubclassKey(PersistentClass ownerBinding, List<JoinColumn> joinColumns) {
		final List<LogicalName> referencedColumnNames = referencedColumnNames( joinColumns );
		return !referencedColumnNames.isEmpty()
				&& ownerBinding instanceof JoinedSubclass joinedSubclass
				&& joinedSubclass.getKey() != null
				&& columnNamesReferenceSameColumns( joinedSubclass.getKey().getColumns(), referencedColumnNames );
	}

	private List<Property> referenceableProperties(PersistentClass ownerBinding) {
		return ForeignKeyTargetResolver.referenceableProperties( ownerBinding );
	}

	private List<Property> resolveReferencedProperties(
			PersistentClass ownerBinding,
			List<LogicalName> referencedColumnNames,
			String sourceRole) {
		final LinkedHashSet<Property> result = new LinkedHashSet<>();
		for ( LogicalName referencedColumnName : referencedColumnNames ) {
			final Property property = findPropertyContainingColumn( ownerBinding, referencedColumnName, referencedColumnNames );
			if ( property == null ) {
				return List.of();
			}
			result.add( property );
		}
		final List<Property> properties = new ArrayList<>( result );
		if ( !columnNamesMatch( collectColumns( properties ), referencedColumnNames ) ) {
			throw new MappingException(
					"Referenced table key columns span properties that do not match the requested order "
							+ referencedColumnNames + " - " + sourceRole
			);
		}
		return properties;
	}

	private Property findPropertyContainingColumn(
			PersistentClass ownerBinding,
			LogicalName referencedColumnName,
			List<LogicalName> referencedColumnNames) {
		for ( Property property : referenceableProperties( ownerBinding ) ) {
			final Property match = findPropertyContainingColumn( property, referencedColumnName, referencedColumnNames );
			if ( match != null ) {
				return match;
			}
		}
		return null;
	}

	private Property findPropertyContainingColumn(
			Property property,
			LogicalName referencedColumnName,
			List<LogicalName> referencedColumnNames) {
		if ( property.getValue() instanceof ToOne toOne
				&& columnNamesMatch( toOne.getColumns(), referencedColumnNames ) ) {
			return null;
		}
		if ( property.getValue() instanceof Component component ) {
			for ( Property subProperty : component.getProperties() ) {
				final Property match = findPropertyContainingColumn( subProperty, referencedColumnName, referencedColumnNames );
				if ( match != null ) {
					return match;
				}
			}
		}
		else if ( containsColumn( property.getValue(), referencedColumnName ) ) {
			return property;
		}
		return null;
	}

	private boolean containsColumn(Value value, LogicalName referencedColumnName) {
		for ( Column column : value.getColumns() ) {
			if ( bindingState.getRelationalModelCorrespondences().columnNames().matches( column, referencedColumnName ) ) {
				return true;
			}
		}
		return false;
	}

	private Property createSyntheticProperty(
			PersistentClass ownerBinding,
			List<Property> properties,
			String syntheticPropertyName,
			String sourceRole) {
		final var syntheticProperty = SyntheticPropertyMappingProjection.create(
				ownerBinding,
				properties,
				syntheticPropertyName,
				metadataBuildingContext()
		);
		materializeUniqueKey( (Component) syntheticProperty.getValue(), sourceRole );
		return syntheticProperty;
	}

	private String syntheticPropertyName(PersistentClass ownerBinding, String sourceRole) {
		return ( "_" + ownerBinding.getEntityName() + "_" + sourceRole )
				.replace( '.', '_' );
	}

	private List<Column> collectColumns(List<Property> properties) {
		final ArrayList<Column> columns = new ArrayList<>();
		for ( Property property : properties ) {
			columns.addAll( property.getValue().getColumns() );
		}
		return columns;
	}

	private void materializeUniqueKey(SimpleValue value, String sourceRole) {
		UniqueKeyMappingMaterializer.materializeUniqueKey(
				ResolvedUniqueKey.from( value, metadataBuildingContext(), sourceRole )
		);
	}

	private static BasicValue.Resolution<?> requireResolution(BasicValue basicValue) {
		final BasicValue.Resolution<?> resolution = basicValue.getResolution();
		if ( resolution == null ) {
			throw new IllegalStateException( "BasicValue resolution has not been applied: " + basicValue );
		}
		return resolution;
	}

	private MetadataBuildingContext metadataBuildingContext() {
		return bindingState.getMetadataBuildingContext();
	}

	private List<LogicalName> referencedColumnNames(List<JoinColumn> joinColumns) {
		final ArrayList<LogicalName> result = new ArrayList<>();
		final Database database = bindingState.getDatabase();
		for ( JoinColumn joinColumn : joinColumns ) {
			if ( StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) ) {
				result.add( database.toLogicalName( joinColumn.referencedColumnName() ) );
			}
		}
		return result;
	}

	private boolean columnNamesMatch(List<Column> columns, List<LogicalName> referencedColumnNames) {
		if ( columns.size() != referencedColumnNames.size() ) {
			return false;
		}
		for ( int i = 0; i < columns.size(); i++ ) {
			if ( !bindingState.getRelationalModelCorrespondences().columnNames().matches( columns.get( i ), referencedColumnNames.get( i ) ) ) {
				return false;
			}
		}
		return true;
	}

	private boolean columnNamesReferenceSameColumns(List<Column> columns, List<LogicalName> referencedColumnNames) {
		if ( columns.size() != referencedColumnNames.size() ) {
			return false;
		}
		final boolean[] matchedReferencedColumns = new boolean[referencedColumnNames.size()];
		for ( Column column : columns ) {
			boolean matched = false;
			for ( int i = 0; i < referencedColumnNames.size(); i++ ) {
				if ( !matchedReferencedColumns[i]
						&& bindingState.getRelationalModelCorrespondences().columnNames().matches( column, referencedColumnNames.get( i ) ) ) {
					matchedReferencedColumns[i] = true;
					matched = true;
					break;
				}
			}
			if ( !matched ) {
				return false;
			}
		}
		return true;
	}

	private record ReferencedOwnerKey(Property property, KeyValue value, List<Column> targetColumns) {
	}







	private Column bindKeyColumn(
			Table table,
			Column identifierColumn,
			jakarta.persistence.JoinColumn joinColumn,
			java.util.function.Supplier<String> implicitName) {
		return bindKeyColumn( table, identifierColumn, joinColumn, implicitName, false );
	}

	private Column bindKeyColumn(
			Table table,
			Column identifierColumn,
			jakarta.persistence.JoinColumn joinColumn,
			java.util.function.Supplier<String> implicitName,
			boolean nullableByDefault) {
		final Column result = ColumnBinder.bindColumnWithNameBinding(
				table, ColumnSource.from( joinColumn ), implicitName, false,
				nullableByDefault, 255, 0, 0,
				new BindingOptionsImpl( bindingState.getMetadataBuildingContext() ), bindingState );
		final boolean nullable = result.isNullable();
		final String options = result.getOptions();
		result.copy( identifierColumn );
		if ( identifierColumn.getValueTransformerFactory() != null ) {
			result.setValueTransformerFactory( new Column.IdentifierTransformerFactory( identifierColumn ) );
		}
		result.setNullable( nullable );
		result.setOptions( options );
		table.addColumn( result );
		final Column tableColumn = table.getColumn( result );
		if ( tableColumn != null && tableColumn != result ) {
			final boolean tableColumnNullable = tableColumn.isNullable();
			tableColumn.copy( identifierColumn );
			if ( tableColumn != identifierColumn && identifierColumn.getValueTransformerFactory() != null ) {
				tableColumn.setValueTransformerFactory( new Column.IdentifierTransformerFactory( identifierColumn ) );
			}
			tableColumn.setNullable( tableColumnNullable );
			tableColumn.setOptions( options );
			return tableColumn;
		}
		return result;
	}

}
