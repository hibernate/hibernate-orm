package org.hibernate.boot.mapping.internal.materialize;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UnionSubclass;

import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.context.NaturalIdPropertyHandoff;
import org.hibernate.boot.mapping.internal.view.NaturalIdContributionView;
import org.hibernate.mapping.Property;

/// Materializes the legacy mapping flags for a `@NaturalId` attribute.
///
/// Natural-id handling is represented as internal binding state before the
/// corresponding legacy `Property` is updated.
///
/// @since 9.0
/// @author Steve Ebersole
public class NaturalIdMappingMaterializer {
	public void materializeNaturalId(NaturalIdContributionView contribution, Property property, BindingState state) {
		property.setNaturalIdentifier( true );
		property.resetUpdateable( contribution.mutable() );
		state.addNaturalIdPropertyHandoff( new NaturalIdPropertyHandoff( contribution, property ) );
	}
	/// Collects table-scoped natural-id constraints after association and custom binding.
	public static void materializeConstraints(BindingState state) {
		final Map<Table, LinkedHashSet<Column>> columnsByTable = new LinkedHashMap<>();
		for ( var entity : state.getEntityBindings() ) {
			for ( var property : entity.getPropertyClosure() ) {
				collectColumns( entity, property, state, columnsByTable );
			}
		}
		for ( var entry : columnsByTable.entrySet() ) {
			if ( !entry.getValue().isEmpty() ) {
				UniqueKeyMappingMaterializer.materializeUniqueKey(
						ResolvedUniqueKey.internal(
								entry.getKey(),
								new ArrayList<>( entry.getValue() ),
								state.getMetadataBuildingContext(),
								false,
								"natural id of table '" + entry.getKey().getName() + "'"
						)
				);
			}
		}
	}

	private static void collectColumns(
			PersistentClass entity,
			Property property,
			BindingState state,
			Map<Table, LinkedHashSet<Column>> columnsByTable) {
		if ( property.isNaturalIdentifier() || state.getNaturalIdPropertyHandoff( property ) != null ) {
			for ( var selectable : property.getSelectables() ) {
				if ( selectable instanceof Column column
						&& column.getValue().getColumnContainer() instanceof Table table ) {
					if ( entity instanceof UnionSubclass && isPrimaryTable( table, entity ) ) {
						table = entity.getTable();
					}
					final var mapped = table.getColumn( column );
					if ( mapped != null ) {
						columnsByTable.computeIfAbsent( table, ignored -> new LinkedHashSet<>() )
								.add( mapped.getIndexColumn() == null ? mapped : mapped.getIndexColumn() );
					}
				}
			}
		}
		else if ( property.getValue() instanceof Component component ) {
			for ( var nested : component.getProperties() ) {
				collectColumns( entity, nested, state, columnsByTable );
			}
		}
	}

	private static boolean isPrimaryTable(Table table, PersistentClass entity) {
		for ( var type = entity; type != null; type = type.getSuperclass() ) {
			if ( type.getTable() == table ) {
				return true;
			}
		}
		return false;
	}

}
