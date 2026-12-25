package org.hibernate.metamodel.mapping.internal;

import org.hibernate.metamodel.mapping.ordering.ast.PathResolutionException;

import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.criteria.Nulls;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ordering.ast.DomainPath;
import org.hibernate.query.SortDirection;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.metamodel.mapping.ordering.ast.OrderingExpression.applyCollation;
import static org.hibernate.metamodel.mapping.ordering.ast.OrderingExpression.tableGroupForOrdering;
import static org.hibernate.sql.ast.spi.creation.SqlExpressionResolver.createColumnReferenceKey;

/**
 * @author Andrea Boriero
 */
public abstract class AbstractDomainPath implements DomainPath {
	public static final String ELEMENT_TOKEN = "$element$";

	@Override
	public SqlAstNode resolve(
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String modelPartName,
			SqlAstCreationState creationState) {
		return resolve(
				getReferenceModelPart(),
				ast,
				tableGroup,
				modelPartName,
				creationState
		);
	}

	public Expression resolve(
			@Nullable ModelPart referenceModelPart,
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String modelPartName,
			SqlAstCreationState creationState) {
		if ( referenceModelPart == null ) {
			throw new PathResolutionException( "Unknown ordering model part: " + modelPartName );
		}
		final var selection = referenceModelPart.asBasicValuedModelPart();
		if ( selection != null ) {
			final var target = tableGroupForOrdering( tableGroup, selection.getSelectionExpression() );
			final var tableReference = target.resolveTableReference(
					null,
					selection,
					selection.getContainingTableExpression()
			);
			return creationState.getSqlExpressionResolver().resolveSqlExpression(
					createColumnReferenceKey(
							tableReference,
							selection.getSelectionExpression(),
							selection.getJdbcMapping()
					),
					processingState -> new ColumnReference(
							tableReference,
							selection
					)
			);
		}
		else if ( referenceModelPart instanceof EntityValuedModelPart entityValuedModelPart ) {
			final var subPart =
					ELEMENT_TOKEN.equals( modelPartName )
							? entityValuedModelPart.getEntityMappingType().getIdentifierMapping()
							: modelPartName == null ? null : entityValuedModelPart.findSubPart( modelPartName );
			return resolve( subPart, ast, tableGroup, modelPartName, creationState );
		}
		else if ( referenceModelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			if ( embeddableValuedModelPart.getFetchableName()
					.equals( modelPartName ) || ELEMENT_TOKEN.equals( modelPartName ) ) {
				final int size = embeddableValuedModelPart.getNumberOfFetchables();
				final List<Expression> expressions = new ArrayList<>( size );
				for ( int i = 0; i < size; i++ ) {
					final var fetchable = embeddableValuedModelPart.getFetchable( i );
					expressions.add( resolve( fetchable, ast, tableGroup, modelPartName, creationState ) );
				}
				return new SqlTuple( expressions, embeddableValuedModelPart );
			}
			else {
				final var subPart = modelPartName == null ? null : embeddableValuedModelPart.findSubPart( modelPartName, null );
				return resolve( subPart, ast, tableGroup, modelPartName, creationState );
			}
		}
		else {
			// sure it can happen
			throw new UnsupportedOperationException( "Ordering for " + referenceModelPart + " not supported" );
		}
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
		apply(
				getReferenceModelPart(),
				ast,
				tableGroup,
				collation,
				modelPartName,
				sortOrder,
				nullPrecedence,
				creationState
		);
	}

	private void apply(
			@Nullable ModelPart referenceModelPart,
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String collation,
			String modelPartName,
			SortDirection sortOrder,
			Nulls nullPrecedence,
			SqlAstCreationState creationState) {
		if ( referenceModelPart == null ) {
			throw new PathResolutionException( "Unknown ordering model part: " + modelPartName );
		}
		final var basicPart = referenceModelPart.asBasicValuedModelPart();
		if ( basicPart != null ) {
			addSortSpecification(
					basicPart,
					ast,
					tableGroup,
					collation,
					sortOrder,
					nullPrecedence,
					creationState
			);
		}
		else if ( referenceModelPart instanceof EntityValuedModelPart entityValuedModelPart ) {
			final var subPart =
					ELEMENT_TOKEN.equals( modelPartName )
							? entityValuedModelPart.getEntityMappingType().getIdentifierMapping()
							// Default to using the foreign key of an entity valued model part
							: entityValuedModelPart.findSubPart( ForeignKeyDescriptor.PART_NAME );
			apply(
					subPart,
					ast,
					tableGroup,
					collation,
					modelPartName,
					sortOrder,
					nullPrecedence,
					creationState
			);
		}
		else if ( referenceModelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			addSortSpecification(
					embeddableValuedModelPart,
					ast,
					tableGroup,
					collation,
					modelPartName,
					sortOrder,
					nullPrecedence,
					creationState
			);
		}
		else {
			// sure it can happen
			throw new UnsupportedOperationException( "Ordering for " + getReferenceModelPart() + " not supported" );
		}
	}

	private void addSortSpecification(
			EmbeddableValuedModelPart embeddableValuedModelPart,
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String collation,
			String modelPartName,
			SortDirection sortOrder,
			Nulls nullPrecedence,
			SqlAstCreationState creationState) {
		if ( embeddableValuedModelPart.getFetchableName().equals( modelPartName )
				|| ELEMENT_TOKEN.equals( modelPartName ) ) {
			embeddableValuedModelPart.forEachSelectable(
					(columnIndex, selection) -> {
						addSortSpecification(
								selection,
								ast,
								tableGroup,
								collation,
								sortOrder,
								nullPrecedence,
								creationState
						);
					}
			);
		}
		else {
			final var subPart =
					castNonNull( embeddableValuedModelPart.findSubPart( modelPartName, null ) )
							.asBasicValuedModelPart();
			addSortSpecification(
					castNonNull( subPart ),
					ast,
					tableGroup,
					collation,
					sortOrder,
					nullPrecedence,
					creationState
			);
		}
	}

	private void addSortSpecification(
			SelectableMapping selection,
			QuerySpec ast,
			TableGroup tableGroup,
			@Nullable String collation,
			SortDirection sortOrder,
			Nulls nullPrecedence,
			SqlAstCreationState creationState) {
		final var target = tableGroupForOrdering( tableGroup, selection.getSelectionExpression() );
		final var tableReference = target.resolveTableReference( null, selection.getContainingTableExpression() );
		final var expression =
				creationState.getSqlExpressionResolver()
						.resolveSqlExpression(
								createColumnReferenceKey(
										tableReference,
										selection.getSelectionExpression(),
										selection.getJdbcMapping()
								),
								processingState -> new ColumnReference( tableReference, selection )
						);
		// It makes no sense to order by an expression multiple times
		// SQL Server even reports a query error in this case
		if ( ast.hasSortSpecifications() ) {
			for ( var sortSpecification : ast.getSortSpecifications() ) {
				if ( sortSpecification.getSortExpression() == expression ) {
					return;
				}
			}
		}

		final var selectClause = ast.getSelectClause();
		if ( selectClause.isDistinct()
				&& selectClauseDoesNotContainOrderExpression( expression, selectClause ) ) {
			final int valuesArrayPosition = selectClause.getSqlSelections().size();
			selectClause.addSqlSelection( new SqlSelectionImpl( valuesArrayPosition, expression ) );
		}

		final var sortExpression = applyCollation( expression, collation, creationState );
		ast.addSortSpecification( new SortSpecification( sortExpression, sortOrder, nullPrecedence ).asCollectionOrder() );
	}

	private static boolean selectClauseDoesNotContainOrderExpression(Expression expression, SelectClause selectClause) {
		for ( var sqlSelection : selectClause.getSqlSelections() ) {
			if ( sqlSelection.getExpression().equals( expression ) ) {
				return false;
			}
		}
		return true;
	}
}
