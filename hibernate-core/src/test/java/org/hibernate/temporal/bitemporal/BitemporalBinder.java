package org.hibernate.temporal.bitemporal;

import org.hibernate.AnnotationException;
import org.hibernate.annotations.Temporal;
import org.hibernate.binder.TypeBinder;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.SecondPass;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.SimpleValue;

import static org.hibernate.boot.model.internal.TemporalHelper.bindTemporalColumns;
import static org.hibernate.temporal.TemporalTableStrategy.SINGLE_TABLE;

/// Binds a [bitemporal][Bitemporal] entity.
///
/// - The hidden system effectivity columns are bound just as for a
///   [temporal][Temporal] entity.
/// - The [BitemporalStateManagement] replaces the temporal state management.
/// - The business version becomes part of the primary key of the table, since
///   the rows of different business periods of an entity instance may have
///   the same version and system start.
/// - The business start and version are not updatable. The business end
///   remains updatable so that the current business period may be closed.
/// - A collection of the entity which is stored in its own table is rejected,
///   since its rows would be shared by every business period of the owner,
///   and would not be versioned in system time. A collection which is the
///   inverse end of an association, or a one-to-many association mapped by a
///   foreign key of the element table, is allowed.
public class BitemporalBinder implements TypeBinder<Bitemporal> {
	@Override
	public void bind(Bitemporal bitemporal, MetadataBuildingContext context, PersistentClass persistentClass) {
		final var rootClass = persistentClass.getRootClass();
		if ( rootClass != persistentClass ) {
			throw new AnnotationException( "'@Bitemporal' may only annotate a root entity class" );
		}
		if ( context.getTemporalTableStrategy() != SINGLE_TABLE ) {
			throw new AnnotationException( "'@Bitemporal' requires the single table temporal strategy" );
		}

		// NOTE: internal dependency, there is no SPI for binding the system effectivity columns
		bindTemporalColumns(
				Bitemporal.class.getAnnotation( Temporal.class ),
				rootClass,
				rootClass.getRootTable(),
				null,
				null,
				context
		);
		rootClass.setStateManagementType( BitemporalStateManagement.class );

		final var businessFields = BusinessFields.of( rootClass.getMappedClass() );
		businessValue( rootClass, businessFields.effective() );
		businessValue( rootClass, businessFields.superseded() );
		final var businessVersion = businessValue( rootClass, businessFields.version() );
		rootClass.getProperty( businessFields.effective() ).resetUpdateable( false );
		rootClass.getProperty( businessFields.version() ).resetUpdateable( false );
		final var metadataCollector = context.getMetadataCollector();
		metadataCollector.addSecondPass( (SecondPass) persistentClasses -> {
			for ( var collection : metadataCollector.getCollectionBindings() ) {
				if ( collection.getOwner().getRootClass() == rootClass
						&& !collection.isInverse()
						&& !collection.isOneToMany() ) {
					throw new AnnotationException( "Collection '" + collection.getRole()
							+ "' of bitemporal entity '" + rootClass.getEntityName()
							+ "' is stored in its own table (map it as the inverse end of an association)" );
				}
			}
			final var primaryKey = rootClass.getRootTable().getPrimaryKey();
			if ( primaryKey != null ) {
				for ( var column : businessVersion.getColumns() ) {
					if ( !primaryKey.containsColumn( column ) ) {
						primaryKey.addColumn( column );
					}
				}
			}
		} );
	}

	@Override
	public void bind(Bitemporal bitemporal, MetadataBuildingContext context, Component embeddableClass) {
		throw new AnnotationException( "'@Bitemporal' may not annotate an embeddable class" );
	}

	private static SimpleValue businessValue(RootClass rootClass, String fieldName) {
		final var property = rootClass.getProperty( fieldName );
		if ( property.getColumnSpan() != 1 ) {
			throw new AnnotationException( "Business field '" + fieldName
					+ "' of bitemporal entity '" + rootClass.getEntityName()
					+ "' must map to exactly one column" );
		}
		return (SimpleValue) property.getValue();
	}
}
