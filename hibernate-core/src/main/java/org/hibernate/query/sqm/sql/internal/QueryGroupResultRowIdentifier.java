package org.hibernate.query.sqm.sql.internal;

import jakarta.annotation.Nonnull;
import org.hibernate.QueryException;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.type.BasicType;

import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.addResultRowIdentifierSelection;
import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.identifyResultRowBySelection;

/// Identifies the results of a `union all` whose every operand returns each
/// instance of its root in one result. Every operand selects its position, and
/// that position, along with the identifier of its root, which the operand
/// selects anyway, is the identifier of the row. A fetch join never changes the
/// number of results of a query, and so the rows which a fetch join adds to a
/// result of an operand, which repeat this identifier, are merged into one
/// result. The rows of two operands are never merged, even when they hold the
/// same instance of the root, since a `union all` returns every result of every
/// operand.
///
/// An operand which is itself a `union all` contributes each of its own
/// operands. Every query of an operand which is any other set operation selects
/// the position of that operand, so that the set operation still compares the
/// rows of its queries just as it did.
///
/// The set operation needs no derived table, and its rows are not numbered, and
/// so this works on every database. It is used when the query has no limit, or
/// is paginated in memory. When the query is paginated by the database, its rows
/// are numbered in a derived table instead.
///
/// @see SqmQueryGroup#mergesRepeatedEntitiesOfEachOperand()
/// @see CollectionFetchPaginationQueryTransformer
public final class QueryGroupResultRowIdentifier {

	private final BasicType<Integer> positionType;
	private int operandCount;

	private QueryGroupResultRowIdentifier(@Nonnull BasicType<Integer> positionType) {
		this.positionType = positionType;
	}

	/// Select the identifier of a row in every query of the given `union all`,
	/// which must be one whose results are
	/// [identified by its operands][SqmQueryGroup#mergesRepeatedEntitiesOfEachOperand()].
	public static void identifyRows(
			@Nonnull SqmQueryGroup<?> sqmQueryGroup,
			@Nonnull QueryGroup queryGroup,
			@Nonnull BasicType<Integer> positionType) {
		new QueryGroupResultRowIdentifier( positionType ).identifyOperands( sqmQueryGroup, queryGroup );
	}

	private void identifyOperands(@Nonnull SqmQueryGroup<?> sqmQueryGroup, @Nonnull QueryGroup queryGroup) {
		final var sqmQueryParts = sqmQueryGroup.getQueryParts();
		final var queryParts = queryGroup.getQueryParts();
		for ( int i = 0; i < sqmQueryParts.size(); i++ ) {
			final var sqmQueryPart = sqmQueryParts.get( i );
			if ( sqmQueryPart instanceof SqmQueryGroup<?> unionAll
					&& unionAll.getSetOperator() == SetOperator.UNION_ALL ) {
				identifyOperands( unionAll, (QueryGroup) queryParts.get( i ) );
			}
			else {
				identifyQueries( sqmQueryPart, queryParts.get( i ), operandCount++ );
			}
		}
	}

	private void identifyQueries(@Nonnull SqmQueryPart<?> sqmQueryPart, @Nonnull QueryPart queryPart, int position) {
		if ( sqmQueryPart instanceof SqmQueryGroup<?> sqmQueryGroup ) {
			final var sqmQueryParts = sqmQueryGroup.getQueryParts();
			final var queryParts = ( (QueryGroup) queryPart ).getQueryParts();
			for ( int i = 0; i < sqmQueryParts.size(); i++ ) {
				identifyQueries( sqmQueryParts.get( i ), queryParts.get( i ), position );
			}
		}
		else {
			identifyRows( (SqmQuerySpec<?>) sqmQueryPart, (QuerySpec) queryPart, position );
		}
	}

	private void identifyRows(@Nonnull SqmQuerySpec<?> sqmQuerySpec, @Nonnull QuerySpec querySpec, int position) {
		final var sqmRoot = sqmQuerySpec.getResultRoot();
		for ( var root : querySpec.getFromClause().getRoots() ) {
			if ( sqmRoot != null
					&& sqmRoot.getNavigablePath().equals( root.getNavigablePath() )
					&& root.getModelPart() instanceof EntityMappingType entity ) {
				addResultRowIdentifierSelection(
						querySpec,
						new QueryLiteral<>( position, positionType ),
						positionType
				);
				entity.getIdentifierMapping().forEachSelectable( (index, selectable) ->
						identifyResultRowBySelection(
								querySpec,
								new ColumnReference(
										root.resolveTableReference(
												root.getNavigablePath(),
												selectable.getContainingTableExpression()
										),
										selectable
								)
						)
				);
				return;
			}
		}
		throw new QueryException(
				"Query fetches a collection, but the rows of the set operation cannot be identified,"
						+ " since an operand has no entity root"
		);
	}
}
