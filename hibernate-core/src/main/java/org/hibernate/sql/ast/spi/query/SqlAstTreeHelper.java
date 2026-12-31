package org.hibernate.sql.ast.spi.query;

import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.analysis.AggregateFunctionChecker;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.UnparsedNumericLiteral;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;

/**
 * @author Steve Ebersole
 */
public final class SqlAstTreeHelper {

	private SqlAstTreeHelper() {
	}

	public static Predicate combinePredicates(Predicate baseRestriction, Predicate incomingRestriction) {
		if ( baseRestriction == null ) {
			return incomingRestriction;
		}
		if ( incomingRestriction == null ) {
			return baseRestriction;
		}

		final Junction combinedPredicate;

		if ( baseRestriction instanceof Junction junction ) {
			if ( junction.isEmpty() ) {
				return incomingRestriction;
			}

			if ( junction.getNature() == Junction.Nature.CONJUNCTION ) {
				combinedPredicate = junction;
			}
			else {
				combinedPredicate = new Junction( Junction.Nature.CONJUNCTION );
				combinedPredicate.add( baseRestriction );
			}
		}
		else {
			combinedPredicate = new Junction( Junction.Nature.CONJUNCTION );
			combinedPredicate.add( baseRestriction );
		}

		final Junction secondJunction;
		if ( incomingRestriction instanceof Junction junction
				&& ( secondJunction = junction).getNature() == Junction.Nature.CONJUNCTION ) {
			for ( Predicate predicate : secondJunction.getPredicates() ) {
				combinedPredicate.add( predicate );
			}
		}
		else {
			combinedPredicate.add( incomingRestriction );
		}

		return combinedPredicate;
	}

	public static boolean hasAggregateFunctions(QuerySpec querySpec) {
		return AggregateFunctionChecker.hasAggregateFunctions( querySpec );
	}

	public static boolean containsSubquery(SqlAstNode node) {
		class Walker extends AbstractSqlAstWalker {
			boolean found = false;

			@Override
			public void visitSelectStatement(SelectStatement statement) {
				found = true;
			}
		}
		final var walker = new Walker();
		node.accept( walker );
		return walker.found;
	}

	/**
	 * Whether a collection fetch is reachable through ordinary or nested joins,
	 * including joins which are not fetched and joins through embeddables.
	 */
	public static boolean hasFetchedPluralReachable(TableGroup group) {
		for ( var join : group.getTableGroupJoins() ) {
			final var joined = join.getJoinedGroup();
			if ( joined.isFetched() && joined instanceof PluralTableGroup
					|| hasFetchedPluralReachable( joined ) ) {
				return true;
			}
		}
		// An implicit join in an ON clause is a nested join of its parent.
		for ( var join : group.getNestedTableGroupJoins() ) {
			if ( hasFetchedPluralReachable( join.getJoinedGroup() ) ) {
				return true;
			}
		}
		return false;
	}

	public static boolean isNullLiteral(SqlAstNode expression) {
		return !(expression instanceof UnparsedNumericLiteral<?>) && expression instanceof Literal literal
			&& literal.getLiteralValue() == null;
	}
}
