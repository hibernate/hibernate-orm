package org.hibernate.mapping;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.aggregate.internal.AggregateColumnDescriptorAdapter;
import org.hibernate.dialect.aggregate.spi.AggregateComponentAssignmentRequest;
import org.hibernate.dialect.aggregate.spi.AggregateComponentReadRequest;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.sql.Template;

import static org.hibernate.type.SqlTypes.ARRAY;
import static org.hibernate.type.SqlTypes.JSON_ARRAY;
import static org.hibernate.type.SqlTypes.STRUCT_ARRAY;
import static org.hibernate.type.SqlTypes.STRUCT_TABLE;
import static org.hibernate.type.SqlTypes.TABLE;
import static org.hibernate.type.SqlTypes.XML_ARRAY;

/**
 * An aggregate column is a column of type {@link org.hibernate.type.SqlTypes#STRUCT},
 * {@link org.hibernate.type.SqlTypes#JSON} or {@link org.hibernate.type.SqlTypes#SQLXML}
 * that aggregates a component into a single column.
 */
public final class AggregateColumn extends Column {

	private final Component component;

	public AggregateColumn(Column column, Component component) {
		copy( column );
		setValue( column.getValue() );
		setTypeIndex( column.getTypeIndex() );
		setName( column.getQuotedName() );
		setUnique( column.isUnique() );
		setUniqueKeyName( column.getUniqueKeyName() );
		uniqueInteger = column.uniqueInteger; //usually useless
		this.component = component;
	}

	public Component getComponent() {
		return component;
	}

	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	public SelectablePath getSelectablePath() {
		return getSelectablePath( component );
	}

	public boolean isAggregateArray() {
		return switch ( getTypeCode() ) {
			case ARRAY, TABLE, JSON_ARRAY, XML_ARRAY, STRUCT_ARRAY, STRUCT_TABLE -> true;
			default -> false;
		};
	}

	private static SelectablePath getSelectablePath(Component component) {
		final var aggregateColumn = component.getAggregateColumn();
		final var parent = component.getParentAggregateColumn();
		final String simpleAggregateName = aggregateColumn.getQuotedName();
		return parent == null
				? new SelectablePath( simpleAggregateName )
				: getSelectablePath( parent.getComponent() ).append( simpleAggregateName );
	}

	public String getAggregateReadExpressionTemplate(Dialect dialect) {
		return getAggregateReadExpressionTemplate( dialect, component );
	}

	private static String getAggregateReadExpressionTemplate(Dialect dialect, Component component) {
		final var aggregateColumn = component.getAggregateColumn();
		final var parent = component.getParentAggregateColumn();
		final String simpleAggregateName = aggregateColumn.getQuotedName( dialect );
		// If the aggregate column is an array, drop the parent read expression, because this is a NestedColumnReference
		// and will require special rendering
		return parent == null || aggregateColumn.isAggregateArray()
				? getRootAggregateSelectableExpression( aggregateColumn, simpleAggregateName )
				: dialect.getAggregateSupport()
						.aggregateComponentCustomReadExpression(
								new AggregateComponentReadRequest(
										"",
										"",
										getAggregateReadExpressionTemplate( dialect, parent.getComponent() ),
										simpleAggregateName,
										AggregateColumnDescriptorAdapter.effectiveSqlTypeCode( parent ),
										AggregateColumnDescriptorAdapter.mapping( aggregateColumn ),
										aggregateColumn.getComponent().getMetadata().getTypeConfiguration()
								)
						);
	}

	private static String getRootAggregateSelectableExpression(AggregateColumn aggregateColumn, String simpleAggregateName) {
		return aggregateColumn.isAggregateArray() ? Template.TEMPLATE : Template.TEMPLATE + "." + simpleAggregateName;
	}

	public String getAggregateAssignmentExpressionTemplate(Dialect dialect) {
		return getAggregateAssignmentExpressionTemplate( dialect, component );
	}

	private static String getAggregateAssignmentExpressionTemplate(Dialect dialect, Component component) {
		final var aggregateColumn = component.getAggregateColumn();
		final var parent = component.getParentAggregateColumn();
		final String simpleAggregateName = aggregateColumn.getQuotedName( dialect );
		return parent == null
				? Template.TEMPLATE + "." + simpleAggregateName
				: dialect.getAggregateSupport()
						.aggregateComponentAssignmentExpression(
								new AggregateComponentAssignmentRequest(
										getAggregateAssignmentExpressionTemplate( dialect, parent.getComponent() ),
										simpleAggregateName,
										AggregateColumnDescriptorAdapter.effectiveSqlTypeCode( parent ),
										AggregateColumnDescriptorAdapter.mapping( aggregateColumn ),
										aggregateColumn.getComponent().getMetadata().getTypeConfiguration()
								)
						);
	}

	/**
	 * Shallow copy, the value is not copied
	 */
	@Override
	public AggregateColumn clone() {
		return new AggregateColumn( this, component );
	}
}
