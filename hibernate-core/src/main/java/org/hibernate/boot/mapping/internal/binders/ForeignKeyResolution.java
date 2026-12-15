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
		final var key = referencedTable == null ? identifierKey( entity, target ) : null;
		final var sourceTable = key instanceof DependantValue dependentKey
				? dependentKey.getWrappedValue().getColumnContainer().requireTable()
				: null;
		if ( key instanceof DependantValue dependentKey ) {
			// Dependent value columns retain the wrapped key's semantic order,
			// independently of physical PrimaryKey presentation ordering.
			final var source = dependentKey.getWrappedValue().getColumns();
			final var application = dependentKey.getColumns();
			if ( source.size() != application.size() ) {
				throw new MappingException( "Incomplete table-key correspondence for " + referencedEntityName );
			}
			for ( int i = 0; i < source.size(); i++ ) {
				projection.put(
						canonical( sourceTable, source.get( i ), referencedEntityName ),
						canonical( target, application.get( i ), referencedEntityName )
				);
			}
		}
		final var pairs = new SelectableOrderResolution( selectableOrder.correspondences().stream()
				.map( pair -> new SelectableCorrespondence(
						canonical( value.getColumnContainer().requireTable(), pair.localColumn(), pair.sourceRole() ),
						canonical(
								target,
								sourceTable == null ? pair.referencedColumn() : projectIdentifierColumn(
										sourceTable,
										target,
										projection,
										pair.referencedColumn(),
										pair.sourceRole()
								),
								pair.sourceRole()
						),
						pair.localSourcePosition(),
						pair.targetPosition(),
						pair.sourceRole()
				) ).toList() );
		return ResolvedForeignKey.from( value, referencedEntityName, pairs, target );
	}

	private static Column projectIdentifierColumn(
			Table source,
			Table target,
			IdentityHashMap<Column, Column> projection,
			Column column,
			String role
	) {
		if ( projection.values().stream().anyMatch( applied -> applied == column ) ) {
			return column;
		}
		final var declared = source.getColumn( column );
		final var projected = declared == null ? null : projection.get( declared );
		if ( projected != null ) {
			return projected;
		}
		final var applied = target.getColumn( column );
		if ( applied != null && projection.values().stream().anyMatch( known -> known == applied ) ) {
			return applied;
		}
		throw new MappingException( "Column '" + column.getName() + "' has no identifier correspondence from '"
				+ source.getName() + "' to '" + target.getName() + "' - " + role );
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
