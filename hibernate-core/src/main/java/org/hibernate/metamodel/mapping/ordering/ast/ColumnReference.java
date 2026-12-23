package org.hibernate.metamodel.mapping.ordering.ast;

import jakarta.annotation.Nonnull;

import jakarta.annotation.Nullable;

import jakarta.persistence.criteria.Nulls;
import org.hibernate.metamodel.UnsupportedMappingException;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.ordering.TranslationContext;
import org.hibernate.persister.collection.AbstractCollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.SortDirection;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.creation.SqlExpressionResolver;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.type.NullType;

import static org.hibernate.internal.util.collections.ArrayHelper.contains;
import static org.hibernate.sql.ast.spi.creation.SqlExpressionResolver.createColumnReferenceKey;

/**
 * Represents a column-reference used in an order-by fragment
 *
 * @apiNote This is Hibernate-specific feature.  For {@link jakarta.persistence.OrderBy} (JPA)
 * all path references are expected to be domain paths (attributes).
 *
 * @author Steve Ebersole
 */
public class ColumnReference implements OrderingExpression, SequencePart {
	private final String columnExpression;
	private final boolean isColumnExpressionFormula;

	public ColumnReference(String columnExpression, boolean isColumnExpressionFormula) {
		this.columnExpression = columnExpression;
		this.isColumnExpressionFormula = isColumnExpressionFormula;
	}

	public String getColumnExpression() {
		return columnExpression;
	}

	public boolean isColumnExpressionFormula() {
		return isColumnExpressionFormula;
	}

	@Override
	public Expression resolve(
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String modelPartName,
			SqlAstCreationState creationState) {
		final TableReference tableReference = getTableReference( tableGroup );
		final SqlExpressionResolver sqlExpressionResolver = creationState.getSqlExpressionResolver();
		return sqlExpressionResolver.resolveSqlExpression(
				createColumnReferenceKey( tableReference, columnExpression, NullType.INSTANCE ),
				sqlAstProcessingState -> new org.hibernate.sql.ast.spi.query.expression.ColumnReference(
						tableReference,
						columnExpression,
						isColumnExpressionFormula,
						// because these ordering fragments are only ever part of the order-by clause, there
						//		is no need for the JdbcMapping
						null,
						null
				)
		);
	}

	@Nonnull
	@Override
	public SequencePart resolvePathPart(
			String name,
			String identifier,
			boolean isTerminal,
			TranslationContext translationContext) {
		throw new UnsupportedMappingException( "ColumnReference cannot be de-referenced" );
	}

	@Override
	public void apply(
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String collation,
			String modelPartName,
			SortDirection sortOrder,
			Nulls nullPrecedence,
			SqlAstCreationState creationState) {
		final Expression expression = resolve( ast, tableGroup, modelPartName, creationState );
		// It makes no sense to order by an expression multiple times
		// SQL Server even reports a query error in this case
		if ( ast.hasSortSpecifications() ) {
			for ( SortSpecification sortSpecification : ast.getSortSpecifications() ) {
				if ( sortSpecification.getSortExpression() == expression ) {
					return;
				}
			}
		}

		final Expression sortExpression =
				OrderingExpression.applyCollation( expression, collation, creationState );
		ast.addSortSpecification( new SortSpecification( sortExpression, sortOrder, nullPrecedence ).asCollectionOrder() );
	}

	@Nullable
	TableReference getTableReference(TableGroup tableGroup) {
		if ( tableGroup.getModelPart() instanceof PluralAttributeMapping pluralAttribute ) {
			if ( pluralAttribute.getElementDescriptor().getPartMappingType() instanceof EntityPersister entityPersister
					&& pluralAttribute.getCollectionDescriptor() instanceof AbstractCollectionPersister persister ) {
				if ( persister.isOneToMany() ) {
					final var target = OrderingExpression.tableGroupForOrdering( tableGroup, columnExpression );
					if ( target == tableGroup ) {
						return tableGroup.getPrimaryTableReference();
					}
					tableGroup = target;
				}
				else if ( containsColumn( persister.getIndexColumnNames(), columnExpression )
						|| containsColumn( persister.getKeyColumnNames(), columnExpression )
						|| containsColumn( persister.getElementColumnNames(), columnExpression ) ) {
					// Join-table columns
					return tableGroup.getPrimaryTableReference();
				}
				return tableGroup.getTableReference(
						tableGroup.getNavigablePath(),
						entityPersister.getTableNameForColumn( columnExpression )
				);
			}
			else {
				return tableGroup.getPrimaryTableReference();
			}
		}
		return null;
	}

	public boolean containsColumn(@Nullable String[] columns, String columnExpression) {
		if ( columns != null ) {
			return contains( columns, columnExpression );
		}
		return false;
	}

	@Override
	public String toDescriptiveText() {
		return "column reference (" + columnExpression + ")";
	}
}
