package org.hibernate.boot.mapping.internal.binders;

import java.util.IdentityHashMap;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.materialize.ResolvedForeignKey;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.DependantValue;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.Table;

/// A semantic binding request completed after referenced table keys exist.
/// This is deliberately distinct from the strict materialization product.
///
/// @author Steve Ebersole
public record ForeignKeyResolution(
		SimpleValue value,
		String referencedEntityName,
		SelectableOrderResolution selectableOrder,
		Table referencedTable
) {
	public static ForeignKeyResolution identifier(
			SimpleValue value,
			String referencedEntityName,
			SelectableOrderResolution selectableOrder
	) {
		return new ForeignKeyResolution( value, referencedEntityName, selectableOrder, null );
	}

	public static ForeignKeyResolution columns(
			SimpleValue value,
			String referencedEntityName,
			SelectableOrderResolution selectableOrder,
			Table referencedTable
	) {
		return new ForeignKeyResolution( value, referencedEntityName, selectableOrder, referencedTable );
	}

	public ResolvedForeignKey resolve(PersistentClass entity) {
		return resolve( entity, referencedTable == null ? entity.getTable() : referencedTable );
	}

	public ResolvedForeignKey resolve(PersistentClass entity, Table target) {
		final var projection = new IdentityHashMap<Column, Column>();
		if ( referencedTable == null && identifierKey( entity, target ) instanceof DependantValue key ) {
			// Dependent value columns retain the wrapped key's semantic order,
			// independently of physical PrimaryKey presentation ordering.
			final var source = key.getWrappedValue().getColumns();
			final var application = key.getColumns();
			if ( source.size() != application.size() ) {
				throw new MappingException( "Incomplete table-key correspondence for " + referencedEntityName );
			}
			for ( int i = 0; i < source.size(); i++ ) {
				projection.put( source.get( i ), application.get( i ) );
			}
		}
		final var pairs = new SelectableOrderResolution( selectableOrder.correspondences().stream()
				.map( pair -> new SelectableCorrespondence(
						canonical( value.getColumnContainer().requireTable(), pair.localColumn(), pair.sourceRole() ),
						canonical( target, projection.getOrDefault( pair.referencedColumn(), pair.referencedColumn() ), pair.sourceRole() ),
						pair.localSourcePosition(),
						pair.targetPosition(),
						pair.sourceRole()
				) ).toList() );
		return ResolvedForeignKey.from( value, referencedEntityName, pairs, target );
	}

	private static KeyValue identifierKey(PersistentClass entity, Table target) {
		for ( var scope = entity; scope != null; scope = scope.getSuperclass() ) {
			if ( scope.getTable() == target ) {
				return scope.getKey();
			}
			for ( var join : scope.getJoins() ) {
				if ( join.getTable() == target ) {
					return join.getKey();
				}
			}
		}
		throw new MappingException( "Identifier target table '" + target.getName() + "' is not mapped by " + entity.getEntityName() );
	}

	private static Column canonical(Table table, Column column, String role) {
		final var canonical = table.getColumn( column );
		if ( canonical == null ) {
			throw new MappingException( "Foreign key column '" + column.getName()
					+ "' is not registered in table '" + table.getName() + "' - " + role );
		}
		return canonical;
	}
}
