package org.hibernate.boot.mapping.internal.binders;

import java.util.HashSet;

import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.mapping.Any;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.ColumnContainer;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.Value;

import static org.hibernate.boot.mapping.internal.BootMappingBindingLogging.BOOT_MAPPING_BINDING_LOGGER;

/// Reports the bound mapping of attributes and collections once binding has completed,
/// when all physical names are known.
///
/// Formula expressions are never reported.
///
/// @since 9.0
///
/// @author Steve Ebersole
final class BoundMappingTracer {
	private static final String NO_TABLE = "<none>";

	static void trace(BindingState bindingState) {
		if ( !BOOT_MAPPING_BINDING_LOGGER.isTraceEnabled() ) {
			return;
		}
		final var metadataCollector = bindingState.getMetadataBuildingContext().getMetadataCollector();
		for ( var entityBinding : metadataCollector.getEntityBindings() ) {
			final String entityName = entityBinding.getEntityName();
			if ( entityBinding instanceof RootClass rootClass && rootClass.getIdentifierProperty() != null ) {
				final var identifierProperty = rootClass.getIdentifierProperty();
				traceValue( entityName + "." + identifierProperty.getName(), identifierProperty.getValue() );
			}
			for ( var property : entityBinding.getProperties() ) {
				traceValue( entityName + "." + property.getName(), property.getValue() );
			}
		}
		// Join-table one-to-many and many-to-many mappings both use a ManyToOne element.
		final var oneToManyRoles = new HashSet<String>();
		bindingState.forEachCollectionTableBinding( binding -> {
			if ( binding.oneToManyAssociationTable() ) {
				oneToManyRoles.add( binding.collection().getRole() );
			}
		} );
		for ( var collectionBinding : metadataCollector.getCollectionBindings() ) {
			traceCollection( collectionBinding, oneToManyRoles.contains( collectionBinding.getRole() ) );
		}
	}

	private static void traceValue(String path, Value value) {
		if ( value instanceof Component component ) {
			for ( var property : component.getProperties() ) {
				traceValue( path + "." + property.getName(), property.getValue() );
			}
		}
		else if ( value != null && !( value instanceof Collection ) ) {
			final String tableName = tableName( value.getColumnContainer() );
			for ( var selectable : value.getSelectables() ) {
				if ( selectable instanceof Column column ) {
					BOOT_MAPPING_BINDING_LOGGER.columnBound( path, tableName, column.getName() );
				}
				else if ( selectable instanceof Formula ) {
					BOOT_MAPPING_BINDING_LOGGER.formulaBound( path, tableName );
				}
			}
		}
	}

	private static void traceCollection(Collection collection, boolean oneToManyAssociationTable) {
		final String kind;
		final String storage;
		if ( collection.isOneToMany() ) {
			kind = "one-to-many";
			storage = "foreign key";
		}
		else if ( collection.getElement() instanceof ManyToOne ) {
			kind = oneToManyAssociationTable ? "one-to-many" : "many-to-many";
			storage = "join table";
		}
		else if ( collection.getElement() instanceof Any ) {
			kind = "many-to-any";
			storage = "join table";
		}
		else {
			kind = "element collection";
			storage = "collection table";
		}
		BOOT_MAPPING_BINDING_LOGGER.collectionBound(
				collection.getRole(),
				kind,
				collection.isInverse() ? "inverse" : "owner",
				storage,
				tableName( collection.getCollectionTable() )
		);
	}

	private static String tableName(ColumnContainer container) {
		return container instanceof Table table ? table.getName() : NO_TABLE;
	}

	private BoundMappingTracer() {
	}
}
