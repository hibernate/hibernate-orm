package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.mapping.internal.materialize.ResolvedForeignKey;

import org.hibernate.MappingException;

import java.util.List;

import org.hibernate.boot.mapping.internal.sources.ForeignKeySource;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.ToOne;

/// Creates physical foreign-key constraints for pending association and table keys.
///
/// Earlier phases create value/key columns and record source metadata, but do not
/// immediately create constraints.  Deferring constraint creation keeps the
/// order-sensitive parts explicit: property-ref associations need their target
/// property resolved, table keys need identifier-derived columns, and source
/// `@ForeignKey` customization should be applied in one place.
///
/// @since 9.0
/// @author Steve Ebersole
class ForeignKeyBinder {
	private final EntityTypeBinder entityBinder;

	ForeignKeyBinder(EntityTypeBinder entityBinder) {
		this.entityBinder = entityBinder;
	}

	void bindForeignKeys() {
		entityBinder.getBindingState().forEachForeignKeyBinding( (foreignKeyBinding) -> {
			if ( foreignKeyBinding.ownerBinding() == entityBinder.getTypeBinding() ) {
				bindForeignKey( foreignKeyBinding );
			}
		} );
		entityBinder.getBindingState().forEachTableForeignKeyBinding( (tableForeignKeyBinding) -> {
			if ( tableForeignKeyBinding.ownerBinding() == entityBinder.getTypeBinding() ) {
				bindTableForeignKey( tableForeignKeyBinding );
			}
		} );
	}

	private void bindForeignKey(ForeignKeyBinding foreignKeyBinding) {
		if ( isNoConstraint( foreignKeyBinding.foreignKeySource() ) ) {
			foreignKeyBinding.value().disableForeignKey();
			return;
		}
		final ToOne value = foreignKeyBinding.value();
		if ( value instanceof ManyToOne manyToOne && manyToOne.getNotFoundAction() != null ) {
			value.disableForeignKey();
			return;
		}
		final ForeignKey resolvedForeignKey = createResolvedForeignKey(
				foreignKeyBinding.foreignKeyResolution(),
				value.getReferencedEntityName(),
				foreignKeyBinding.referencedColumnNames()
		);
		if ( resolvedForeignKey != null ) {
			applyForeignKeySource( resolvedForeignKey, foreignKeyBinding.foreignKeySource() );
			rememberReferenceNames( resolvedForeignKey, foreignKeyBinding );
			return;
		}
		final ForeignKey foreignKey;
		if ( value.isReferenceToPrimaryKey() ) {
			final PersistentClass referencedEntity = entityBinder.getBindingState()
					.getEntityBinding( value.getReferencedEntityName() );
			foreignKey = referencedEntity == null
					? null
					: ForeignKeyTargetResolver.materializeForeignKey(
							value,
							referencedEntity,
							foreignKeyBinding.ownerBinding().getEntityName() + "." + value.getColumnContainer().requireTable().getName()
					);
		}
		else if ( value instanceof ManyToOne manyToOne ) {
			final PersistentClass referencedEntity = entityBinder.getBindingState()
					.getEntityBinding( manyToOne.getReferencedEntityName() );
			foreignKey = referencedEntity == null
					? null
					: materializePropertyRefForeignKey( foreignKeyBinding, manyToOne, referencedEntity );
		}
		else {
			foreignKey = null;
		}
		applyForeignKeySource( foreignKey, foreignKeyBinding.foreignKeySource() );
		rememberReferenceNames( foreignKey, foreignKeyBinding );
	}

	private void rememberReferenceNames(ForeignKey key, ForeignKeyBinding binding) {
		if ( key == null || binding.referencedColumnNames().isEmpty() ) {
			return;
		}
		final var state = entityBinder.getBindingState();
		final var referenced = state.getEntityBinding( key.getReferencedEntityName() );
		final var table = key.getReferencedTable() == null ? referenced.getTable() : key.getReferencedTable();
		final var names = state.getRelationalModelCorrespondences();
		for ( var text : binding.referencedColumnNames() ) {
			if ( text != null && !text.isEmpty() ) {
				final var selected = state.getDatabase().toLogicalName( text );
				final var column = names.columnNames().findPhysicalColumn( table, selected );
				if ( column != null ) {
					names.registerReferenceName( key, column, names.columnNames().selectReferenceName( table, column, selected ) );
				}
			}
		}
	}

	private ForeignKey materializePropertyRefForeignKey(
			ForeignKeyBinding foreignKeyBinding,
			ManyToOne manyToOne,
			PersistentClass referencedEntity) {
		if ( manyToOne.hasFormula() ) {
			return null;
		}
		final String sourceRole = foreignKeyBinding.ownerBinding().getEntityName() + "." + manyToOne.getColumnContainer().requireTable().getName();
		if ( foreignKeyBinding.referencedColumnNames().isEmpty() ) {
			return ForeignKeyTargetResolver.materializeForeignKey( manyToOne, referencedEntity, sourceRole );
		}
		final org.hibernate.mapping.Property referencedProperty =
				referencedEntity.getReferencedProperty( manyToOne.getReferencedPropertyName() );
		if ( referencedProperty == null ) {
			return ForeignKeyTargetResolver.materializeForeignKey( manyToOne, referencedEntity, sourceRole );
		}
		return ForeignKeyTargetResolver.materializeForeignKey(
				ForeignKeyResolution.columns(
						manyToOne,
						manyToOne.getReferencedEntityName(),
						SelectableOrderResolver.resolveByReferencedNames(
								manyToOne.getColumns(),
								referencedProperty.getColumns(),
								foreignKeyBinding.referencedColumnNames(),
								entityBinder.getBindingState().getDatabase(),
								sourceRole,
							entityBinder.getBindingState().getRelationalModelCorrespondences().columnNames()
						),
						ForeignKeyTargetResolver.targetTable( referencedEntity, referencedProperty.getColumns() )
				),
				referencedEntity
		);
	}

	private void bindTableForeignKey(TableForeignKeyBinding tableForeignKeyBinding) {
		if ( isNoConstraint( tableForeignKeyBinding.foreignKeySource() ) ) {
			if ( tableForeignKeyBinding.key() instanceof SimpleValue simpleValue ) {
				simpleValue.disableForeignKey();
			}
			return;
		}
		final ForeignKey resolvedForeignKey = createResolvedForeignKey(
				tableForeignKeyBinding.foreignKeyResolution(),
				tableForeignKeyBinding.referencedEntityName(),
				List.of()
		);
		if ( resolvedForeignKey != null ) {
			applyForeignKeySource( resolvedForeignKey, tableForeignKeyBinding.foreignKeySource() );
			return;
		}
		final PersistentClass referencedEntity = entityBinder.getBindingState()
				.getEntityBinding( tableForeignKeyBinding.referencedEntityName() );
		final ForeignKey foreignKey = referencedEntity == null
				? null
				: ForeignKeyTargetResolver.materializeForeignKey(
						tableForeignKeyBinding.key(),
						referencedEntity,
						tableForeignKeyBinding.ownerBinding().getEntityName()
								+ "." + tableForeignKeyBinding.key().getColumnContainer().requireTable().getName()
				);
		applyForeignKeySource( foreignKey, tableForeignKeyBinding.foreignKeySource() );
	}

	private ForeignKey createResolvedForeignKey(
			ForeignKeyResolution resolvedForeignKey,
			String referencedEntityName,
			List<String> referencedNames) {
		if ( resolvedForeignKey == null ) {
			return null;
		}
		final PersistentClass referencedEntity = entityBinder.getBindingState()
				.getEntityBinding( referencedEntityName );
		if ( referencedEntity == null ) {
			return null;
		}
		if ( referencedEntity.getRootClass().isAuxiliaryColumnInPrimaryKey() || resolvedForeignKey.selectableOrder().isEmpty() ) {
			return null;
		}
		final ResolvedForeignKey completed;
		if ( resolvedForeignKey.referencedTable() == null && !referencedNames.isEmpty()
				&& referencedNames.stream().allMatch( name -> name != null && !name.isEmpty() ) ) {
			final var role = resolvedForeignKey.selectableOrder().correspondences().get( 0 ).sourceRole();
			final var state = entityBinder.getBindingState();
			final var selected = ForeignKeyTargetResolver.findNamedTarget(
					referencedEntity,
					referencedNames.stream().map( state.getDatabase()::toLogicalName ).toList(),
					state.getRelationalModelCorrespondences().columnNames(),
					role
			);
			if ( selected == null || !ForeignKeyTargetResolver.isIdentifierTarget( referencedEntity, selected ) ) {
				throw new MappingException( "Could not resolve identifier target " + referencedNames + " - " + role );
			}
			completed = resolvedForeignKey.resolve( referencedEntity, selected.table() );
		}
		else {
			completed = resolvedForeignKey.resolve( referencedEntity );
		}
		if ( resolvedForeignKey.value() instanceof ToOne toOne ) {
			toOne.setForeignKeyColumnMappings( completed.selectableOrder().foreignKeyColumnMappings() );
		}
		return ForeignKeyTargetResolver.materializeForeignKey( completed, referencedEntity );
	}

	private void applyForeignKeySource(ForeignKey foreignKey, ForeignKeySource foreignKeySource) {
		if ( foreignKey == null ) {
			return;
		}
		final var state = entityBinder.getBindingState();
		final var referenced = state.getEntityBinding( foreignKey.getReferencedEntityName() );
		final var targetTable = foreignKey.getReferencedTable() == null ? referenced.getTable() : foreignKey.getReferencedTable();
		state.getRelationalModelCorrespondences().registerForeignKeyTables( foreignKey,
				JoinColumnNaming.table( foreignKey.getTable(), entityBinder.getTypeBinding(), state ).logicalName(),
				JoinColumnNaming.table( targetTable, referenced, state ).logicalName() );
		if ( foreignKeySource == null ) {
			return;
		}
		if ( isNoConstraint( foreignKeySource ) ) {
			foreignKey.disableCreation();
		}
		if ( StringHelper.isNotEmpty( foreignKeySource.name() ) ) {
			foreignKey.setName( foreignKeySource.name() );
		}
		if ( StringHelper.isNotEmpty( foreignKeySource.definition() ) ) {
			foreignKey.setKeyDefinition( foreignKeySource.definition() );
		}
		if ( StringHelper.isNotEmpty( foreignKeySource.options() ) ) {
			foreignKey.setOptions( foreignKeySource.options() );
		}
	}

	private boolean isNoConstraint(ForeignKeySource foreignKeySource) {
		return foreignKeySource == null
				? entityBinder.getBindingState().getMetadataBuildingContext()
						.getBuildingPlan()
						.isNoConstraintByDefault()
				: foreignKeySource.isNoConstraint(
						entityBinder.getBindingState().getMetadataBuildingContext()
								.getBuildingPlan()
								.isNoConstraintByDefault()
				);
	}
}
