package org.hibernate.query.sqm.mutation.internal.temptable;

import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.update.Assignment;

import java.util.List;

import jakarta.annotation.Nullable;

/**
 * Checks whether a bulk mutation can refer to just the root table.
 */
class ColumnReferenceCheckingSqlAstWalker extends AbstractSqlAstWalker {

	private final String identificationVariable;
	private boolean safe = true;

	private ColumnReferenceCheckingSqlAstWalker(String identificationVariable) {
		this.identificationVariable = identificationVariable;
	}

	static boolean canUseDirectRestriction(TableReference rootTable, @Nullable Predicate predicate) {
		return canUseDirectRestriction( rootTable, predicate, List.of() );
	}

	static boolean canUseDirectRestriction(
			TableReference rootTable,
			@Nullable Predicate predicate,
			List<Assignment> assignments
	) {
		final var walker = new ColumnReferenceCheckingSqlAstWalker( rootTable.getIdentificationVariable() );
		if ( predicate != null ) {
			predicate.accept( walker );
		}
		for ( var assignment : assignments ) {
			assignment.getAssignedValue().accept( walker );
		}
		return walker.safe;
	}

	@Override
	public void visitSelectStatement(SelectStatement statement) {
		// Even a table outside the hierarchy might be affected by a cascading delete.
		safe = false;
	}

	@Override
	public void visitColumnReference(ColumnReference columnReference) {
		if ( !identificationVariable.equals( columnReference.getQualifier() ) ) {
			safe = false;
		}
	}

	@Override
	public void visitFilterPredicate(FilterPredicate filterPredicate) {
		safe = false;
	}

	@Override
	public void visitFilterFragmentPredicate(FilterPredicate.FilterFragmentPredicate fragmentPredicate) {
		safe = false;
	}

	@Override
	public void visitSqlFragmentPredicate(SqlFragmentPredicate predicate) {
		safe = false;
	}
}
