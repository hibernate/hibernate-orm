package org.hibernate.boot.mapping.internal.materialize;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.binders.SelectableCorrespondence;
import org.hibernate.boot.mapping.internal.binders.SelectableOrderResolution;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.ForeignKeyColumnMapping;
import org.hibernate.mapping.ForeignKeyColumnMappings;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.DenormalizedTable;

/// Explicit materializer for physical foreign-key constraints.
///
/// New binder code should route foreign-key creation here instead of calling
/// hidden `Value` or `KeyValue` creation helpers directly.
///
/// @since 9.0
/// @author Steve Ebersole
public final class ForeignKeyMappingMaterializer {
	private ForeignKeyMappingMaterializer() {
	}

	public static ForeignKey materializeForeignKey(
			ManyToOne value,
			PersistentClass referencedClass,
			String sourceRole) {
		if ( value.getReferencedPropertyName() == null ) {
			return null;
		}

		value.sortProperties( entityName -> referencedClass.getEntityName().equals( entityName ) ? referencedClass : null );

		final String referencedPropertyName = value.getReferencedPropertyName();
		final Property property = referencedClass.getReferencedProperty( referencedPropertyName );
		if ( property == null ) {
			throw new MappingException( "Referenced entity '" + referencedClass.getEntityName()
					+ "' has no property named '" + referencedPropertyName + "'" );
		}

		if ( property.getValue() instanceof Component component ) {
			component.completeShape();
		}

		if ( value.isConstrained() && !hasAuxiliaryColumnInPrimaryKey( referencedClass ) ) {
			final ForeignKey foreignKey = materializeForeignKey(
					new ResolvedForeignKey(
							value.getColumnContainer().requireTable(),
							value.getForeignKeyName(),
							value.getType().getAssociatedEntityName(),
							value.getForeignKeyDefinition(),
							value.getForeignKeyOptions(),
							value.getOnDeleteAction(),
							columnMappings( value, new ArrayList<>( property.getColumns() ), sourceRole ),
							property.getValue().getColumnContainer().requireTable()
					),
					referencedClass
			);
			return foreignKey;
		}

		return null;
	}

	public static ForeignKey materializeForeignKey(
			KeyValue key,
			PersistentClass referencedEntity,
			String sourceRole) {
		if ( key instanceof SimpleValue simpleValue ) {
			if ( !simpleValue.isConstrained() ) {
				return null;
			}
			return materializeForeignKey(
					ResolvedForeignKey.from(
							simpleValue,
							referencedEntity.getEntityName(),
							columnMappings( simpleValue, referencedEntity.getIdentifier().getColumns(), sourceRole )
					),
					referencedEntity
			);
		}
		return null;
	}

	public static ForeignKey materializeForeignKey(
			KeyValue key,
			PersistentClass referencedEntity,
			String sourceRole,
			List<Column> referencedColumns) {
		if ( key instanceof SimpleValue simpleValue ) {
			if ( !simpleValue.isConstrained() ) {
				return null;
			}
			return materializeForeignKey(
					ResolvedForeignKey.from(
							simpleValue,
							referencedEntity.getEntityName(),
							columnMappings( simpleValue, referencedColumns, sourceRole )
					),
					referencedEntity
			);
		}
		return null;
	}

	public static ForeignKey materializeForeignKey(ResolvedForeignKey foreignKey, PersistentClass referencedEntity) {
		if ( foreignKey.selectableOrder().isEmpty()
				|| referencedEntity.getRootClass().isAuxiliaryColumnInPrimaryKey() ) {
			return null;
		}

		final var referencedTable = referencedTable( foreignKey, referencedEntity );
		final var resolvedMappings = resolvedColumnMappings( foreignKey, referencedEntity, referencedTable );
		final ForeignKey mappingForeignKey = foreignKey.table().createForeignKey(
				foreignKey.foreignKeyName(),
				foreignKeyColumnMappings( resolvedMappings, referencedTable ),
				foreignKey.referencedEntityName(),
				foreignKey.foreignKeyDefinition(),
				foreignKey.foreignKeyOptions()
		);
		mappingForeignKey.setOnDeleteAction( foreignKey.onDeleteAction() );
		if ( mappingForeignKey.getReferencedTable() != null
				&& mappingForeignKey.getReferencedTable() != referencedTable ) {
			throw new MappingException( "Conflicting referenced tables for foreign key on '"
					+ foreignKey.table().getName() + "'" );
		}
		mappingForeignKey.setReferencedTable( referencedTable );
		mappingForeignKey.setResolvedColumnMappings( resolvedMappings );
		mappingForeignKey.alignColumns();
		return mappingForeignKey;
	}

	private static Table referencedTable(ResolvedForeignKey foreignKey, PersistentClass referencedEntity) {
		final var columns = foreignKey.selectableOrder().referencedColumns();
		final var entityTable = referencedEntity.getTable();
		if ( entityTable instanceof DenormalizedTable && ownsColumns( entityTable, columns ) ) {
			return entityTable;
		}
		final var explicitTable = foreignKey.referencedTable();
		if ( explicitTable != null && ownsColumns( explicitTable, columns ) ) {
			return explicitTable;
		}
		final var identifier = referencedEntity.getIdentifier().getColumns();
		if ( ownsColumns( entityTable, columns )
				|| referencedEntity.getKey() != referencedEntity.getIdentifier()
						&& referencedEntity.getKey().getColumns().size() == identifier.size()
						&& columns.size() == identifier.size()
						&& columns.containsAll( identifier ) && identifier.containsAll( columns ) ) {
			return entityTable;
		}
		for ( var owner = referencedEntity; owner != null; owner = owner.getSuperclass() ) {
			if ( ownsColumns( owner.getTable(), columns ) ) {
				return owner.getTable();
			}
			for ( var join : owner.getJoins() ) {
				if ( ownsColumns( join.getTable(), columns ) ) {
					return join.getTable();
				}
			}
		}
		return explicitTable == null ? entityTable : explicitTable;
	}

	private static boolean ownsColumns(Table table, List<Column> columns) {
		return columns.stream().allMatch( column -> table.getColumn( column ) == column
				|| column.getValue() == null && table.getColumn( column ) != null );
	}

	private static ForeignKeyColumnMappings resolvedColumnMappings(
			ResolvedForeignKey foreignKey,
			PersistentClass referencedEntity,
			Table referencedTable
	) {
		final var identifierColumns = referencedEntity.getIdentifier().getColumns();
		final var tableKeyColumns = referencedEntity.getKey().getColumns();
		final var referencedColumns = foreignKey.selectableOrder().referencedColumns();
		final boolean projectJoinedIdentifier = referencedTable == referencedEntity.getTable()
				&& referencedEntity.getKey() != referencedEntity.getIdentifier()
				&& tableKeyColumns.size() == identifierColumns.size()
				&& referencedColumns.size() == identifierColumns.size()
				&& referencedColumns.containsAll( identifierColumns )
				&& identifierColumns.containsAll( referencedColumns );
		return new ForeignKeyColumnMappings( foreignKey.selectableOrder().correspondences().stream()
				.map( correspondence -> new ForeignKeyColumnMapping(
						canonicalColumn( foreignKey.table(), correspondence.localColumn() ),
						canonicalColumn(
								referencedTable,
								projectJoinedIdentifier
										? tableKeyColumns.get( identifierColumns.indexOf( correspondence.referencedColumn() ) )
										: correspondence.referencedColumn()
						)
				) ).toList() );
	}

	private static ForeignKeyColumnMappings foreignKeyColumnMappings(
			ForeignKeyColumnMappings resolvedMappings,
			Table referencedTable
	) {
		final var primaryKeyReference = referencesPrimaryKey( resolvedMappings, referencedTable );
		return new ForeignKeyColumnMappings( resolvedMappings.mappings().stream()
				.map( mapping -> new ForeignKeyColumnMapping(
						mapping.column(),
						primaryKeyReference ? null : mapping.referencedColumn()
				) ).toList() );
	}

	private static Column canonicalColumn(Table table, Column column) {
		final var canonical = table.getColumn( column );
		if ( canonical == null ) {
			throw new MappingException( "Foreign key column '" + column.getName()
					+ "' is not registered in table '" + table.getName() + "'" );
		}
		return canonical;
	}

	private static boolean referencesPrimaryKey(
			ForeignKeyColumnMappings resolvedMappings,
			Table referencedTable
	) {
		final var primaryKey = referencedTable.getPrimaryKey();
		final var referencedColumns = resolvedMappings.mappings().stream().map( ForeignKeyColumnMapping::referencedColumn ).toList();
		return primaryKey != null
				&& primaryKey.getColumnSpan() == referencedColumns.size()
				&& primaryKey.getColumns().containsAll( referencedColumns )
				&& referencedColumns.containsAll( primaryKey.getColumns() );
	}

	public static ForeignKey materializeForeignKey(ToOne value, PersistentClass referencedEntity, String sourceRole) {
		value.sortProperties( entityName -> referencedEntity.getEntityName().equals( entityName ) ? referencedEntity : null );
		if ( !value.isForeignKeyEnabled()
				|| !value.isReferenceToPrimaryKey()
				|| value.getReferencedPropertyName() != null
				|| value.hasFormula() ) {
			return null;
		}
		return materializeForeignKey(
				ResolvedForeignKey.from(
						value,
						value.getReferencedEntityName(),
						columnMappings( value, referencedEntity.getIdentifier().getColumns(), sourceRole )
				),
				referencedEntity
		);
	}

	private static SelectableOrderResolution columnMappings(
			SimpleValue value,
			List<Column> referencedColumns,
			String sourceRole) {
		final var localColumns = value.getConstraintColumns();
		if ( localColumns.size() != referencedColumns.size() ) {
			throw new MappingException(
					"Foreign key column count did not match referenced column count for " + sourceRole
			);
		}
		final var correspondences = new ArrayList<SelectableCorrespondence>( localColumns.size() );
		for ( int i = 0; i < localColumns.size(); i++ ) {
			correspondences.add( new SelectableCorrespondence(
					localColumns.get( i ),
					referencedColumns.get( i ),
					i,
					i,
					sourceRole
			) );
		}
		return new SelectableOrderResolution( correspondences );
	}

	private static boolean hasAuxiliaryColumnInPrimaryKey(PersistentClass referencedEntity) {
		return referencedEntity.getRootClass().isAuxiliaryColumnInPrimaryKey();
	}
}
