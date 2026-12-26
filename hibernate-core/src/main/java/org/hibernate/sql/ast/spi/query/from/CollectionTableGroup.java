package org.hibernate.sql.ast.spi.query.from;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Predicate;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;

/**
 * A table group for collection tables of plural attributes.
 *
 * @author Christian Beikov
 */
public class CollectionTableGroup extends StandardTableGroup implements PluralTableGroup {

	private TableGroup indexTableGroup;
	private TableGroup elementTableGroup;
	private final Map<String, TableReference> columnReferenceOverrides;

	public CollectionTableGroup(
			boolean canUseInnerJoins,
			NavigablePath navigablePath,
			PluralAttributeMapping tableGroupProducer,
			boolean fetched,
			String sourceAlias,
			TableReference primaryTableReference,
			boolean realTableGroup,
			SqlAliasBase sqlAliasBase,
			Predicate<String> tableReferenceJoinNameChecker,
			BiFunction<String, TableGroup, TableReferenceJoin> tableReferenceJoinCreator,
			SessionFactoryImplementor sessionFactory) {
		super(
				canUseInnerJoins,
				navigablePath,
				tableGroupProducer,
				fetched,
				sourceAlias,
				primaryTableReference,
				realTableGroup,
				sqlAliasBase,
				tableReferenceJoinNameChecker,
				tableReferenceJoinCreator,
				sessionFactory
		);
		final var columns = new HashMap<String, TableReference>();
		final var auxiliary = tableGroupProducer.getAuxiliaryMapping();
		if ( auxiliary != null && tableGroupProducer.getCollectionDescriptor().isOneToMany() ) {
			for ( var column : auxiliary.getMembershipColumns() ) {
				columns.put( column, primaryTableReference );
			}
		}
		columnReferenceOverrides = Map.copyOf( columns );
	}

	@Override
	public TableGroup getExpressionTableGroup() {
		return getModelPart().getCollectionDescriptor().isOneToMany() && elementTableGroup != null
				? elementTableGroup : this;
	}

	@Override
	public TableGroup getTableGroupForColumn(String columnExpression) {
		return hasColumnReferenceOverride( columnExpression ) ? this : getExpressionTableGroup();
	}

	@Override
	public Map<String, TableReference> getColumnReferenceOverrides() {
		return columnReferenceOverrides;
	}

	private boolean hasColumnReferenceOverride(String columnExpression) {
		for ( var column : columnReferenceOverrides.keySet() ) {
			if ( Identifier.isQuoted( column )
					? column.equals( columnExpression )
					: column.equalsIgnoreCase( columnExpression ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public PluralAttributeMapping getModelPart() {
		return (PluralAttributeMapping) super.getModelPart();
	}

	@Override
	public TableGroup getElementTableGroup() {
		return elementTableGroup;
	}

	@Override
	public TableGroup getIndexTableGroup() {
		return indexTableGroup;
	}

	public void registerIndexTableGroup(TableGroupJoin indexTableGroupJoin) {
		registerIndexTableGroup( indexTableGroupJoin, true );
	}

	public void registerIndexTableGroup(TableGroupJoin indexTableGroupJoin, boolean nested) {
		assert this.indexTableGroup == null;
		this.indexTableGroup = indexTableGroupJoin.getJoinedGroup();
		if ( nested ) {
			addNestedTableGroupJoin( indexTableGroupJoin );
		}
		else {
			addTableGroupJoin( indexTableGroupJoin );
		}
	}

	public void registerElementTableGroup(TableGroupJoin elementTableGroupJoin) {
		registerElementTableGroup( elementTableGroupJoin, true );
	}

	public void registerElementTableGroup(TableGroupJoin elementTableGroupJoin, boolean nested) {
		assert this.elementTableGroup == null;
		this.elementTableGroup = elementTableGroupJoin.getJoinedGroup();
		if ( nested ) {
			addNestedTableGroupJoin( elementTableGroupJoin );
		}
		else {
			addTableGroupJoin( elementTableGroupJoin );
		}
	}

	@Override
	public TableReference getTableReference(
			NavigablePath navigablePath,
			ValuedModelPart modelPart,
			String tableExpression,
			boolean resolve
	) {
		// The mapping may source an element attribute from the membership table.
		if ( modelPart instanceof SelectableMapping selectable
				&& !selectable.isFormula()
				&& getModelPart().getCollectionDescriptor().getTableName().equals( tableExpression )
				&& hasColumnReferenceOverride( selectable.getSelectionExpression() ) ) {
			return getPrimaryTableReference();
		}
		return getTableReference( navigablePath, tableExpression, resolve );
	}

	@Override
	public TableReference getTableReference(
			NavigablePath navigablePath,
			String tableExpression,
			boolean resolve) {
		// Membership and element references may match the same logical table name.
		// Resolve element attributes on the child, but keep the foreign key on the membership table.
		if ( navigablePath != null && elementTableGroup != null
				&& getModelPart().getCollectionDescriptor().isOneToMany()
				&& elementTableGroup.getNavigablePath().isParent( navigablePath ) ) {
			final var elementReference = elementTableGroup.getTableReference( navigablePath, tableExpression, resolve );
			if ( elementReference != null ) {
				return elementReference;
			}
		}
		final TableReference tableReference = super.getTableReference(
				navigablePath,
				tableExpression,
				resolve
		);
		if ( tableReference != null ) {
			return tableReference;
		}
		if ( indexTableGroup != null && ( navigablePath == null || indexTableGroup.getNavigablePath().isParent( navigablePath ) ) ) {
			final TableReference indexTableReference = indexTableGroup.getTableReference(
					navigablePath,
					tableExpression,
					resolve
			);
			if ( indexTableReference != null ) {
				return indexTableReference;
			}
		}
		if ( elementTableGroup != null && ( navigablePath == null || elementTableGroup.getNavigablePath().isParent( navigablePath ) ) ) {
			final TableReference elementTableReference = elementTableGroup.getTableReference(
					navigablePath,
					tableExpression,
					resolve
			);
			return elementTableReference;
		}
		return null;
	}

}
