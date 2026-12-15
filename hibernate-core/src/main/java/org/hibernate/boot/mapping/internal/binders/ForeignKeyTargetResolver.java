package org.hibernate.boot.mapping.internal.binders;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.materialize.ForeignKeyMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.ResolvedForeignKey;
import org.hibernate.boot.mapping.internal.relational.ColumnNameCorrespondence;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DenormalizedTable;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ToOne;
import org.hibernate.relational.naming.spi.LogicalName;

/// Resolves semantic FK requests before strict physical materialization.
///
/// @author Steve Ebersole
public final class ForeignKeyTargetResolver {
	private ForeignKeyTargetResolver() {
	}

	static NamedTarget findNamedTarget(
			PersistentClass entity,
			List<LogicalName> names,
			ColumnNameCorrespondence correspondence,
			String sourceRole
	) {
		if ( names.isEmpty() || names.stream().anyMatch( name -> name == null || name.getText().isEmpty() ) ) {
			return null;
		}
		for ( var scope = entity; scope != null; scope = scope.getSuperclass() ) {
			final var primary = match( scope.getTable(), names, correspondence, sourceRole );
			if ( primary != null ) {
				return primary;
			}
			NamedTarget secondary = null;
			for ( var join : scope.getJoins() ) {
				final var candidate = match( join.getTable(), names, correspondence, sourceRole );
				if ( candidate != null ) {
					if ( secondary != null && secondary.table() != candidate.table() ) {
						throw new MappingException( "Ambiguous foreign key target " + names + " for " + sourceRole );
					}
					secondary = candidate;
				}
			}
			if ( secondary != null ) {
				return secondary;
			}
		}
		return null;
	}

	private static NamedTarget match(
			Table table,
			List<LogicalName> names,
			ColumnNameCorrespondence correspondence,
			String sourceRole
	) {
		final var columns = new ArrayList<Column>( names.size() );
		for ( var name : names ) {
			Column selected = null;
			for ( var column : table.getColumns() ) {
				if ( correspondence.matches( column, name ) ) {
					if ( selected != null && selected != column ) {
						throw new MappingException( "Ambiguous column '" + name + "' in foreign key target " + table.getName() + " - " + sourceRole );
					}
					selected = column;
				}
			}
			if ( selected == null ) {
				return null;
			}
			final var selectedColumn = selected;
			if ( columns.stream().anyMatch( column -> column == selectedColumn ) ) {
				throw new MappingException( "Duplicate foreign key target column '" + name + "' in " + table.getName() + " - " + sourceRole );
			}
			columns.add( selected );
		}
		return new NamedTarget( table, List.copyOf( columns ) );
	}

	static boolean isIdentifierTarget(PersistentClass entity, NamedTarget target) {
		if ( sameColumns( target.columns(), entity.getIdentifier().getColumns() )
				|| entity.getKey() != null && sameColumns( target.columns(), entity.getKey().getColumns() ) ) {
			return true;
		}
		for ( var join : entity.getJoins() ) {
			if ( join.getKey() != null && sameColumns( target.columns(), join.getKey().getColumns() ) ) {
				return true;
			}
		}
		return false;
	}

	static boolean sameColumns(List<Column> first, List<Column> second) {
		return first.size() == second.size()
				&& first.stream().allMatch( column -> second.stream().anyMatch( other -> column == other ) );
	}

	static List<Property> referenceableProperties(PersistentClass entity) {
		final var properties = new ArrayList<>( entity.getReferenceableProperties() );
		if ( entity.getIdentifierProperty() != null ) {
			properties.add( entity.getIdentifierProperty() );
		}
		final var tables = new ArrayList<Table>();
		for ( var scope = entity; scope != null; scope = scope.getSuperclass() ) {
			tables.add( scope.getTable() );
			scope.getJoins().forEach( join -> tables.add( join.getTable() ) );
		}
		properties.sort( Comparator.comparingInt( property -> tables.indexOf( property.getValue().getColumnContainer().requireTable() ) ) );
		return properties;
	}

	record NamedTarget(Table table, List<Column> columns) {
	}

	public static ForeignKey materializeForeignKey(
			ForeignKeyResolution request,
			PersistentClass referencedEntity
	) {
		if ( referencedEntity.getRootClass().isAuxiliaryColumnInPrimaryKey() || request.selectableOrder().isEmpty() ) {
			return null;
		}
		final var completed = request.resolve( referencedEntity );
		if ( request.value() instanceof ToOne toOne ) {
			toOne.setForeignKeyColumnMappings( completed.selectableOrder().foreignKeyColumnMappings() );
		}
		return ForeignKeyMappingMaterializer.materializeForeignKey( completed, referencedEntity );
	}

	public static ForeignKey materializeForeignKey(
			ResolvedForeignKey resolved,
			PersistentClass referencedEntity
	) {
		return ForeignKeyMappingMaterializer.materializeForeignKey( resolved, referencedEntity );
	}

	static Table targetTable(PersistentClass entity, List<Column> columns) {
		if ( columns.stream().allMatch( column -> entity.getTable().getColumn( column ) == column
				|| entity.getTable() instanceof DenormalizedTable && entity.getTable().getColumn( column ) != null ) ) {
			return entity.getTable();
		}
		final var table = columns.get( 0 ).getValue().getColumnContainer().requireTable();
		if ( columns.stream().anyMatch( column -> table.getColumn( column ) == null ) ) {
			throw new MappingException( "Foreign key target columns span tables for " + entity.getEntityName() );
		}
		return table;
	}

	public static ForeignKey materializeForeignKey(
			ManyToOne value,
			PersistentClass referencedClass,
			String sourceRole
	) {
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
					ForeignKeyResolution.columns(
							value,
							referencedClass.getEntityName(),
							columnMappings( value, new ArrayList<>( property.getColumns() ), sourceRole ),
							targetTable( referencedClass, property.getColumns() )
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
			String sourceRole
	) {
		if ( key instanceof SimpleValue simpleValue ) {
			if ( !simpleValue.isConstrained() ) {
				return null;
			}
			return materializeForeignKey(
					ForeignKeyResolution.identifier(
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
			List<Column> referencedColumns
	) {
		if ( key instanceof SimpleValue simpleValue ) {
			if ( !simpleValue.isConstrained() ) {
				return null;
			}
			return materializeForeignKey(
					ForeignKeyResolution.columns(
							simpleValue,
							referencedEntity.getEntityName(),
							columnMappings( simpleValue, referencedColumns, sourceRole ),
						targetTable( referencedEntity, referencedColumns )
					),
					referencedEntity
			);
		}
		return null;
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
				ForeignKeyResolution.identifier(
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
			String sourceRole
	) {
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
