package org.hibernate.sql.ast.spi.query.select;

import org.hibernate.query.SortDirection;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import jakarta.persistence.criteria.Nulls;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;

import static org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer.getSqlTuple;

/**
 * @author Steve Ebersole
 */
public class SortSpecification implements SqlAstNode {
	private final Expression sortExpression;
	private final SortDirection sortOrder;
	private final Nulls nullPrecedence;
	private final boolean ignoreCase;
	private final boolean collectionOrder;
	private final int[] sortSelectionIndexes;

	public SortSpecification(Expression sortExpression, SortDirection sortOrder) {
		this( sortExpression, sortOrder, Nulls.NONE, false );
	}

	public SortSpecification(Expression sortExpression, SortDirection sortOrder, Nulls nullPrecedence) {
		this( sortExpression, sortOrder, nullPrecedence, false );
	}

	public SortSpecification(Expression sortExpression, SortDirection sortOrder, Nulls nullPrecedence, boolean ignoreCase) {
		this( sortExpression, sortOrder, nullPrecedence, ignoreCase, false );
	}

	private SortSpecification(Expression sortExpression, SortDirection sortOrder, Nulls nullPrecedence,
			boolean ignoreCase, boolean collectionOrder) {
		assert sortExpression != null;
		assert sortOrder != null;
		assert nullPrecedence != null;
		this.sortExpression = sortExpression;
		this.sortOrder = sortOrder;
		this.nullPrecedence = nullPrecedence;
		this.ignoreCase = ignoreCase;
		this.collectionOrder = collectionOrder;
		this.sortSelectionIndexes = sortSelectionIndexes( sortExpression );
	}

	/** Mapping-defined collection ordering may be preceded by owner identifier tie-breakers. */
	public SortSpecification asCollectionOrder() {
		return new SortSpecification( sortExpression, sortOrder, nullPrecedence, ignoreCase, true );
	}

	public boolean isCollectionOrder() {
		return collectionOrder;
	}

	/** Preserve the origin of the ordering when rewriting its expression. */
	public SortSpecification withSortExpression(Expression expression) {
		return expression == sortExpression ? this
				: new SortSpecification( expression, sortOrder, nullPrecedence, ignoreCase, collectionOrder );
	}

	private int[] sortSelectionIndexes(Expression expression) {
		final var sqlTuple = getSqlTuple( expression );
		if ( sqlTuple == null ) {
			return new int[] { sortSelectionIndex( expression ) };
		}
		else {
			final var expressions = sqlTuple.getExpressions();
			final int size = expressions.size();
			final int[] indexes = new int[size];
			for ( int i = 0; i < size; i++ ) {
				indexes[i] = sortSelectionIndex( expressions.get( i ) );
			}
			return indexes;
		}
	}

	private int sortSelectionIndex(Expression expression) {
		return expression instanceof SqlSelectionExpression selectionExpression
				? selectionExpression.getSelection().getValuesArrayPosition()
				: -1;
	}

	public Expression getSortExpression() {
		return sortExpression;
	}

	public SortDirection getSortOrder() {
		return sortOrder;
	}

	public Nulls getNullPrecedence() {
		return nullPrecedence;
	}

	public boolean isIgnoreCase() {
		return ignoreCase;
	}

	public int[] getSortSelectionIndexes() {
		return sortSelectionIndexes;
	}

	@Override
	public void accept(SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitSortSpecification( this );
	}
}
