package org.hibernate.sql.ast.spi.transform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;
import org.hibernate.Internal;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.results.internal.ResolvedSqlSelection;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.java.JavaType;

/// The correspondence between expressions selected by a derived table and the
/// columns by which an outer query refers to them. Registering a projection does
/// not change a query. The caller decides which expressions must be evaluated
/// inside, and when to apply the selections to the inner query.
///
/// Column references which render the same SQL and have the same value
/// transformer share a selection. Other expressions are shared only by object
/// identity, so separate occurrences of a function are not combined.
@Internal
public final class DerivedTableProjection {
	private final String alias;
	private final List<Projection> projections = new ArrayList<>();
	private final Set<String> columnNames = new HashSet<>();
	private final Map<ColumnReference, Projection> columns = new LinkedHashMap<>();
	private final Map<ColumnKey, Projection> columnsBySql = new HashMap<>();
	private final Map<Expression, Projection> expressions = new IdentityHashMap<>();

	public DerivedTableProjection(String alias) {
		this.alias = alias;
	}

	/// A selection of the inner query and its reference in the outer query.
	public record Projection(SqlSelection selection, ColumnReference reference) {
	}

	private record ColumnKey(String sql, @Nullable ColumnValueTransformer valueTransformer) {
	}

	public Projection projectColumn(ColumnReference column) {
		return columns.computeIfAbsent( column, ignored -> columnsBySql.computeIfAbsent(
				new ColumnKey( column.getExpressionText(), column.getValueTransformer() ),
				key -> append( column, "hibernate_col_" + columnsBySql.size() )
		) );
	}

	/// Evaluate the whole expression inside, replacing outer references to this
	/// occurrence by a column reference instead of rewriting its arguments.
	public Projection projectExpression(Expression expression, String preferredName) {
		return expressions.computeIfAbsent( expression, key -> append( key, preferredName ) );
	}

	/// Append a selection without changing how existing outer expressions are
	/// rewritten. Used for additional ordering expressions and row identifiers.
	public Projection append(Expression expression, String preferredName) {
		String name = preferredName;
		while ( !columnNames.add( name ) ) {
			name += "_";
		}
		final var mapping = expression.getExpressionType().getSingleJdbcMapping();
		final var projection = new Projection(
				new ResolvedSqlSelection( projections.size(), expression, (BasicType<?>) mapping ),
				new ColumnReference( alias, name, false, null, mapping )
		);
		projections.add( projection );
		return projection;
	}

	public int size() {
		return projections.size();
	}

	public Projection get(int index) {
		return projections.get( index );
	}

	public @Nullable Projection find(Expression expression) {
		for ( var projection : projections ) {
			final var selected = projection.selection().getExpression();
			if ( selected == expression || selected instanceof ColumnReference && expression.equals( selected ) ) {
				return projection;
			}
		}
		return null;
	}

	/// A snapshot, since another query layer may append selections of its own.
	public List<String> getColumnNames() {
		final List<String> names = new ArrayList<>( projections.size() );
		for ( var projection : projections ) {
			names.add( projection.reference().getColumnExpression() );
		}
		return names;
	}

	public Set<ColumnReference> getSourceColumns() {
		return Set.copyOf( columns.keySet() );
	}

	public void applySelections(SelectClause selectClause) {
		selectClause.getSqlSelections().clear();
		for ( var projection : projections ) {
			selectClause.addSqlSelection( projection.selection() );
		}
	}

	/// Select the exposed columns in a further query layer, retaining their order.
	public void selectColumns(SelectClause selectClause) {
		for ( var projection : projections ) {
			final var reference = projection.reference();
			selectClause.addSqlSelection( new ResolvedSqlSelection(
					projection.selection().getValuesArrayPosition(),
					reference,
					(BasicType<?>) reference.getJdbcMapping()
			) );
		}
	}

	/// Rewrites an outer query using this projection. Subclasses may handle opaque
	/// expressions or enforce constraints specific to a query transformation.
	public static class Rewriter extends ExpressionReplacementWalker {
		private final DerivedTableProjection projection;
		private final Map<SqlSelection, SqlSelection> outerSelections = new IdentityHashMap<>();

		public Rewriter(DerivedTableProjection projection) {
			this.projection = projection;
		}

		public Expression rewrite(Expression expression) {
			return replaceExpressions( expression );
		}

		public SqlSelection rewriteSelection(SqlSelection selection) {
			return outerSelections.computeIfAbsent( selection, original -> {
				final var expression = original.getExpression();
				final var rewritten = rewrite( expression );
				return rewritten == expression ? original : new RewrittenSqlSelection( original, rewritten );
			} );
		}

		@Override
		@SuppressWarnings("unchecked")
		protected <X extends SqlAstNode> X replaceExpression(X expression) {
			final var projected = projection.expressions.get( expression );
			if ( projected != null ) {
				return (X) projected.reference();
			}
			if ( expression instanceof ColumnReference column ) {
				final var projectedColumn = projection.columns.get( column );
				if ( projectedColumn != null ) {
					final var reference = projectedColumn.reference();
					// A column mapped more than once is exposed once, but each
					// reference retains the mapping used to read its value.
					return (X) ( reference.getJdbcMapping() == column.getJdbcMapping()
							? reference
							: new ColumnReference(
									reference.getQualifier(),
									reference.getColumnExpression(),
									false,
									null,
									column.getJdbcMapping()
							) );
				}
			}
			else if ( expression instanceof SqlSelectionExpression selectionExpression ) {
				final var outerSelection = outerSelections.get( selectionExpression.getSelection() );
				if ( outerSelection != null ) {
					return (X) new SqlSelectionExpression( outerSelection );
				}
			}
			return expression;
		}
	}

	/// Changing an expression must preserve its result positions and the way its
	/// value is read, including mappings not determined by the expression alone.
	private static class RewrittenSqlSelection extends SqlSelectionImpl {
		private final SqlSelection original;

		private RewrittenSqlSelection(SqlSelection original, Expression rewritten) {
			super(
					original.getJdbcResultSetIndex(),
					original.getValuesArrayPosition(),
					rewritten,
					original.isVirtual()
			);
			this.original = original;
		}

		@Override
		@SuppressWarnings("rawtypes")
		public ValueExtractor getJdbcValueExtractor() {
			return original.getJdbcValueExtractor();
		}

		@Override
		public JavaType<?> getJdbcJavaType() {
			return original.getJdbcJavaType();
		}

		@Override
		public boolean isResultRowIdentifier() {
			return original.isResultRowIdentifier();
		}
	}
}
