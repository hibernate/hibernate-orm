package org.hibernate.sql.ast.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.AggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.OrderedSetAggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.WindowFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableReference;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

/**
 * Projects the values read from columns with a
 * {@linkplain ColumnReference#getValueTransformer() value transformer}
 * before grouping or duplicate elimination. The outer clauses then reference
 * the same projected columns instead of repeating read expressions which may
 * contain distinct JDBC parameters, and which the database therefore cannot
 * recognize as equal.
 */
public final class TransformedColumnsQuery extends AbstractSqlAstWalker {
	private final QuerySpec querySpec;
	private final QuerySpec source = new QuerySpec( false );
	private final String alias;
	private final @Nullable TransformedColumnsQuery parent;
	private final Set<String> qualifiers = new HashSet<>();
	private final Map<ColumnReference, ColumnReference> columns = new HashMap<>();
	private final List<String> columnNames = new ArrayList<>();
	private boolean transformed;

	private TransformedColumnsQuery(QuerySpec querySpec, String alias, @Nullable TransformedColumnsQuery parent) {
		this.querySpec = querySpec;
		this.alias = alias;
		this.parent = parent;
		querySpec.getFromClause().queryTableReferences( reference -> {
			qualifiers.add( reference.getIdentificationVariable() );
			return null;
		} );
		source.getFromClause().getRoots().addAll( querySpec.getFromClause().getRoots() );
		source.applyPredicate( querySpec.getWhereClauseRestrictions() );
	}

	public static @Nullable TransformedColumnsQuery create(
			QuerySpec querySpec, String alias, @Nullable TransformedColumnsQuery parent,
			SessionFactoryImplementor factory) {
		if ( querySpec.getGroupByClauseExpressions().isEmpty()
				&& !(querySpec.getSelectClause().isDistinct() && querySpec.hasSortSpecifications())
				|| !factory.getMappingMetamodel().hasColumnValueTransformers() ) {
			return null;
		}
		if ( !querySpec.getSelectClause().isDistinct()
				&& factory.getJdbcServices().getDialect().getFunctionalDependencyAnalysisSupport().supportsAnalysis()
				&& groupsByPrimaryKey( querySpec ) ) {
			// The database already accepts every column of this table. Keep the
			// table visible so that other selected attributes retain this dependency.
			return null;
		}
		final var query = new TransformedColumnsQuery( querySpec, alias, parent );
		for ( var expression : querySpec.getGroupByClauseExpressions() ) {
			expression.accept( query );
		}
		// Do not hide primary-key functional dependencies for queries which
		// group only by an ordinary identifier and select transformed columns.
		if ( !query.transformed && !querySpec.getSelectClause().isDistinct() ) {
			return null;
		}
		querySpec.getSelectClause().accept( query );
		if ( querySpec.getHavingClauseRestrictions() != null ) {
			querySpec.getHavingClauseRestrictions().accept( query );
		}
		if ( querySpec.hasSortSpecifications() ) {
			for ( var sort : querySpec.getSortSpecifications() ) {
				sort.accept( query );
			}
		}
		return query.transformed ? query : null;
	}

	private static boolean groupsByPrimaryKey(QuerySpec querySpec) {
		if ( querySpec.getFromClause().getRoots().size() != 1 ) {
			return false;
		}
		final var root = querySpec.getFromClause().getRoots().get( 0 );
		if ( !(root.getModelPart() instanceof EntityValuedModelPart entity)
				|| !root.getTableReferenceJoins().isEmpty()
				|| !root.getTableGroupJoins().isEmpty()
				|| !root.getNestedTableGroupJoins().isEmpty() ) {
			return false;
		}
		final Set<ColumnReference> groupedColumns = new HashSet<>();
		querySpec.getGroupByClauseExpressions().forEach( expression -> collectGroupedColumns( expression, groupedColumns ) );
		final List<ColumnReference> identifiers = new ArrayList<>();
		entity.getEntityMappingType().getIdentifierMapping().forEachSelectable(
				(index, selectable) -> identifiers.add( new ColumnReference( root.getPrimaryTableReference(), selectable ) ) );
		return groupedColumns.containsAll( identifiers );
	}

	private static void collectGroupedColumns(Expression expression, Set<ColumnReference> columns) {
		if ( expression.getColumnReference() != null ) {
			columns.add( expression.getColumnReference() );
		}
		else if ( expression instanceof SqlTuple tuple ) {
			tuple.getExpressions().forEach( item -> collectGroupedColumns( item, columns ) );
		}
		else if ( expression instanceof SqlSelectionExpression selection ) {
			collectGroupedColumns( selection.getSelection().getExpression(), columns );
		}
	}

	@Override
	public void visitColumnReference(ColumnReference column) {
		if ( qualifiers.contains( column.getQualifier() ) ) {
			transformed |= column.getValueTransformer() instanceof SqlColumnValueTransformer transformer
					&& transformer.hasParameterizedRead();
			columns.computeIfAbsent( column, original -> {
				final String name = "col" + columnNames.size();
				columnNames.add( name );
				source.getSelectClause().addSqlSelection( new SqlSelectionImpl( original ) );
				return new ColumnReference( alias, name, false, null, original.getJdbcMapping() );
			} );
		}
	}

	@Override
	public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
		if ( expression instanceof FunctionExpression function ) {
			// Walk only the arguments which are expressions: the clauses of
			// JSON and XML functions, for example, do not support walking
			for ( SqlAstNode argument : function.getArguments() ) {
				if ( argument instanceof Expression ) {
					argument.accept( this );
				}
			}
			if ( expression instanceof AggregateFunctionExpression aggregate ) {
				if ( aggregate.getFilter() != null ) {
					aggregate.getFilter().accept( this );
				}
				if ( expression instanceof OrderedSetAggregateFunctionExpression orderedSetAggregate ) {
					for ( var specification : orderedSetAggregate.getWithinGroup() ) {
						specification.accept( this );
					}
				}
			}
			else if ( expression instanceof WindowFunctionExpression window && window.getFilter() != null ) {
				window.getFilter().accept( this );
			}
		}
		else {
			super.visitSelfRenderingExpression( expression );
		}
	}

	public QuerySpec getQuerySpec() {
		return querySpec;
	}

	public @Nullable TransformedColumnsQuery getParent() {
		return parent;
	}

	public @Nullable ColumnReference resolveColumn(ColumnReference column) {
		final var reference = columns.get( column );
		return reference != null || parent == null ? reference : parent.resolveColumn( column );
	}

	/// The query of the derived table
	public QuerySpec getSource() {
		return source;
	}

	public QueryPartTableReference getTableReference(SessionFactoryImplementor factory) {
		return new QueryPartTableReference( new SelectStatement( source ), alias, columnNames, false, factory );
	}
}
