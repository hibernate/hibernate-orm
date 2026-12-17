package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;

import java.util.Locale;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Selectable;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.sql.Template.TEMPLATE;
import static org.hibernate.sql.Template.renderTransformerReadFragment;

/**
 * @author Christian Beikov
 */
public class SelectableMappingImpl extends SqlTypedMappingImpl implements SelectableMapping {

	private final String containingTableExpression;
	private final String selectionExpression;
	private final SelectablePath selectablePath;
	private final String writeExpression;
	private final @Nullable ColumnValueTransformer valueTransformer;
	private final boolean isLob;
	private final boolean nullable;
	private final boolean insertable;
	private final boolean updateable;
	private final boolean partitioned;
	private final boolean isFormula;

	public SelectableMappingImpl(
			String containingTableExpression,
			String selectionExpression,
			@Nullable SelectablePath selectablePath,
			@Nullable ColumnValueTransformer valueTransformer,
			@Nullable String writeExpression,
			@Nullable Long length,
			@Nullable Integer precision,
			@Nullable Integer scale,
			@Nullable Integer temporalPrecision,
			boolean isLob,
			boolean nullable,
			boolean insertable,
			boolean updateable,
			boolean partitioned,
			boolean isFormula,
			JdbcMapping jdbcMapping) {
		this(
				containingTableExpression,
				selectionExpression,
				selectablePath,
				valueTransformer,
				writeExpression,
				length,
				null,
				precision,
				scale,
				temporalPrecision,
				isLob,
				nullable,
				insertable,
				updateable,
				partitioned,
				isFormula,
				jdbcMapping
		);
	}

	public SelectableMappingImpl(
			String containingTableExpression,
			String selectionExpression,
			@Nullable SelectablePath selectablePath,
			@Nullable ColumnValueTransformer valueTransformer,
			@Nullable String writeExpression,
			@Nullable Long length,
			@Nullable Integer arrayLength,
			@Nullable Integer precision,
			@Nullable Integer scale,
			@Nullable Integer temporalPrecision,
			boolean isLob,
			boolean nullable,
			boolean insertable,
			boolean updateable,
			boolean partitioned,
			boolean isFormula,
			JdbcMapping jdbcMapping) {
		super( length, arrayLength, precision, scale, temporalPrecision, jdbcMapping );
		assert selectionExpression != null;
		// Save memory by using interned strings. Probability is high that we have multiple duplicate strings
		this.containingTableExpression = containingTableExpression.intern();
		this.selectionExpression = selectionExpression.intern();
		this.selectablePath = selectablePath == null ? new SelectablePath( selectionExpression ) : selectablePath;
		this.writeExpression = writeExpression == null || isFormula ? "?" : writeExpression.intern();
		this.valueTransformer = isFormula ? null : valueTransformer;
		this.isLob = isLob;
		this.nullable = nullable;
		this.insertable = insertable;
		this.updateable = updateable;
		this.partitioned = partitioned;
		this.isFormula = isFormula;
	}

	public static SelectableMapping from(
			final String containingTableExpression,
			final Selectable selectable,
			// The path to the property for this selectable mapping, which is used as selectable name
			// if the selectable is a formula. If it's a formula, the value should be non-null
			@Nullable final String propertyPath,
			@Nullable final SelectablePath parentPath,
			final JdbcMapping jdbcMapping,
			boolean insertable,
			boolean updateable,
			boolean partitioned,
			boolean forceNotNullable,
			RuntimeModelCreationContext creationContext) {
		final var dialect = creationContext.getDialect();
		final String columnExpression;
		final Long length;
		final Integer arrayLength;
		final Integer precision;
		final Integer scale;
		final Integer temporalPrecision;
		final SelectablePath selectablePath;
		final boolean isLob;
		final boolean isNullable;
		final ColumnValueTransformer valueTransformer;
		if ( selectable.isFormula() ) {
			columnExpression =
					selectable.getTemplate( dialect,
							creationContext.getTypeConfiguration() );
			length = null;
			arrayLength = null;
			precision = null;
			scale = null;
			temporalPrecision = null;
			isNullable = true;
			isLob = false;
			valueTransformer = null;
			assert propertyPath != null : "Property path must be non-null for formulas";
			selectablePath = new SelectablePath( castNonNull( propertyPath ) );
		}
		else {
			var column = (Column) selectable;
			final var size = column.getColumnSize( creationContext.getDialect(), creationContext.getMetadata() );
			columnExpression = selectable.getText( dialect );
			length = size.getLength();
			arrayLength = size.getArrayLength();
			precision = size.getPrecision();
			scale = size.getScale();
			temporalPrecision = column.getTemporalPrecision();

			isNullable = !forceNotNullable && column.isNullable();
			isLob = column.isSqlTypeLob( creationContext.getMetadata() );
			valueTransformer = valueTransformer( selectable, columnExpression, creationContext.getSessionFactory() );
			selectablePath = parentPath == null
					? null
					: parentPath.append( column.getQuotedName( dialect ) );
		}
		return new SelectableMappingImpl(
				containingTableExpression,
				columnExpression,
				selectablePath,
				valueTransformer,
				selectable.getWriteExpr( jdbcMapping, dialect, creationContext.getBootModel() ),
				length,
				arrayLength,
				precision,
				scale,
				temporalPrecision,
				isLob,
				isNullable,
				insertable,
				updateable,
				partitioned,
				selectable.isFormula(),
				jdbcMapping
		);
	}

	static @Nullable ColumnValueTransformer valueTransformer(
			Selectable selectable,
			String columnExpression,
			SessionFactoryImplementor factory
	) {
		if ( !(selectable instanceof Column column) ) {
			return null;
		}
		final var transformer = column.getValueTransformer( factory );
		if ( transformer == null && column.hasCustomRead() ) {
			// AggregateSupport supplies the read template for an aggregate component.
			final var dialect = factory.getJdbcServices().getDialect();
			return SqlColumnTransformer.forRead( customReadExpression( column, dialect ) );
		}
		if ( transformer instanceof SqlColumnTransformer sql && sql.readTemplate() != null ) {
			// A joined subclass may rename a key column of the root table.
			final var columnName = column.getQuotedName( factory.getJdbcServices().getDialect() );
			if ( !columnName.equals( columnExpression ) ) {
				return new SqlColumnTransformer(
						sql.readTemplate().replace( TEMPLATE + '.' + columnName, TEMPLATE + '.' + columnExpression ),
						sql.writeTemplate()
				);
			}
		}
		return transformer;
	}

	static @Nullable String customReadExpression(Column column, Dialect dialect) {
		final var expression = column.getCustomReadExpression();
		return expression == null || expression.contains( TEMPLATE )
				? expression
				: renderTransformerReadFragment( expression, dialect, column.getQuotedName( dialect ) );
	}

	@Override
	public String toString() {
		return String.format(
				Locale.ROOT,
				"SelectableMapping(`%s`.`%s`)",
				containingTableExpression,
				selectionExpression
		);
	}

	@Nonnull
	@Override
	public String getContainingTableExpression() {
		return containingTableExpression;
	}

	@Nonnull
	@Override
	public String getSelectionExpression() {
		return selectionExpression;
	}

	@Nonnull
	@Override
	public String getSelectableName() {
		return selectablePath.getSelectableName();
	}

	@Nonnull
	@Override
	public SelectablePath getSelectablePath() {
		return selectablePath;
	}

	@Override
	public String getWriteExpression() {
		return writeExpression;
	}

	@Override
	public @Nullable ColumnValueTransformer getValueTransformer() {
		return valueTransformer;
	}

	@Override
	public boolean isLob() {
		return isLob;
	}

	@Override
	public boolean isFormula() {
		return isFormula;
	}

	@Override
	public boolean isNullable() {
		return nullable;
	}

	@Override
	public boolean isInsertable() {
		return insertable;
	}

	@Override
	public boolean isUpdateable() {
		return updateable;
	}

	@Override
	public boolean isPartitioned() {
		return partitioned;
	}
}
