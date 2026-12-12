package org.hibernate.query.sqm.sql.internal;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.QueryException;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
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
			if ( sqmRoot != null && sqmRoot.getNavigablePath().equals( root.getNavigablePath() ) ) {
				final var identifierColumns = identifierColumns( root );
				if ( identifierColumns != null ) {
					addResultRowIdentifierSelection(
							querySpec,
							new QueryLiteral<>( position, positionType ),
							positionType
					);
					for ( var identifierColumn : identifierColumns ) {
						identifyResultRowBySelection( querySpec, identifierColumn );
					}
					return;
				}
			}
		}
		throw new QueryException(
				"Query fetches a collection, but the rows of the set operation cannot be identified,"
						+ " since an operand has no entity root"
		);
	}

	/// The columns of the given root which hold the identifier of its entity.
	/// The root of an operand with a limit of its own is a derived table over
	/// its entity, to which the fetched collections are joined, and which
	/// exposes the identifier of the entity.
	private static @Nullable List<ColumnReference> identifierColumns(@Nonnull TableGroup root) {
		if ( root.getModelPart() instanceof EntityMappingType entity ) {
			return identifierColumns( root, entity );
		}
		else if ( root instanceof QueryPartTableGroup derivedTable
				&& derivedTable.getPrimaryTableReference().getQueryPart() instanceof QuerySpec inner ) {
			for ( var innerRoot : inner.getFromClause().getRoots() ) {
				if ( innerRoot.getNavigablePath().equals( root.getNavigablePath() )
						&& innerRoot.getModelPart() instanceof EntityMappingType entity ) {
					return exposedColumns( derivedTable, inner, identifierColumns( innerRoot, entity ) );
				}
			}
		}
		return null;
	}

	private static @Nonnull List<ColumnReference> identifierColumns(
			@Nonnull TableGroup root,
			@Nonnull EntityMappingType entity) {
		final List<ColumnReference> columns = new ArrayList<>();
		entity.getIdentifierMapping().forEachSelectable( (index, selectable) ->
				columns.add( new ColumnReference(
						root.resolveTableReference(
								root.getNavigablePath(),
								selectable.getContainingTableExpression()
						),
						selectable
				) ) );
		return columns;
	}

	/// The columns of the given derived table which expose the given columns
	/// of its query, or `null` if it does not select them all.
	private static @Nullable List<ColumnReference> exposedColumns(
			@Nonnull QueryPartTableGroup derivedTable,
			@Nonnull QuerySpec inner,
			@Nonnull List<ColumnReference> columns) {
		final var tableReference = derivedTable.getPrimaryTableReference();
		final var selections = inner.getSelectClause().getSqlSelections();
		final var columnNames = tableReference.getColumnNames();
		final List<ColumnReference> exposed = new ArrayList<>( columns.size() );
		for ( var column : columns ) {
			int index = 0;
			while ( index < selections.size() && !column.equals( selections.get( index ).getExpression() ) ) {
				index++;
			}
			if ( index == selections.size() || index >= columnNames.size() ) {
				return null;
			}
			exposed.add( new ColumnReference(
					tableReference.getIdentificationVariable(),
					columnNames.get( index ),
					false,
					null,
					column.getJdbcMapping()
			) );
		}
		return exposed;
	}
}
