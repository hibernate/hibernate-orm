package org.hibernate.boot.mapping.internal.materialize;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;

import org.hibernate.MappingException;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.ForeignKeyColumnMapping;
import org.hibernate.mapping.ForeignKeyColumnMappings;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;

/// Materializes completed, table-local foreign-key correspondences.
///
/// @author Steve Ebersole
public final class ForeignKeyMappingMaterializer {
	private ForeignKeyMappingMaterializer() {
	}

	public static ForeignKey materializeForeignKey(ResolvedForeignKey foreignKey, PersistentClass referencedEntity) {
		if ( foreignKey.selectableOrder().isEmpty()
				|| referencedEntity.getRootClass().isAuxiliaryColumnInPrimaryKey() ) {
			return null;
		}

		final var referencedTable = foreignKey.referencedTable();
		final var resolvedMappings = resolvedColumnMappings( foreignKey );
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

	private static ForeignKeyColumnMappings resolvedColumnMappings(ResolvedForeignKey foreignKey) {
		final var localColumns = Collections.newSetFromMap( new IdentityHashMap<Column, Boolean>() );
		final var targetColumns = Collections.newSetFromMap( new IdentityHashMap<Column, Boolean>() );
		final var mappings = new ArrayList<ForeignKeyColumnMapping>();
		for ( var correspondence : foreignKey.selectableOrder().correspondences() ) {
			final var local = canonicalColumn( foreignKey.table(), correspondence.localColumn(), correspondence.sourceRole() );
			final var target = canonicalColumn( foreignKey.referencedTable(), correspondence.referencedColumn(), correspondence.sourceRole() );
			if ( !localColumns.add( local ) || !targetColumns.add( target ) ) {
				throw new MappingException( "Duplicate foreign key correspondence from '"
						+ foreignKey.table().getName() + "' to '" + foreignKey.referencedTable().getName()
						+ "' - " + correspondence.sourceRole() );
			}
			mappings.add( new ForeignKeyColumnMapping( local, target ) );
		}
		return new ForeignKeyColumnMappings( mappings );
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

	private static Column canonicalColumn(Table table, Column column, String role) {
		final var canonical = table.getColumn( column );
		if ( canonical != column ) {
			throw new MappingException( "Foreign key column '" + column.getName()
					+ "' is not registered in table '" + table.getName() + "' - " + role );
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
				&& referencedColumns.stream().allMatch( column -> primaryKey.getColumns().stream().anyMatch( key -> key == column ) )
				&& primaryKey.getColumns().stream().allMatch( key -> referencedColumns.stream().anyMatch( column -> column == key ) );
	}

}
