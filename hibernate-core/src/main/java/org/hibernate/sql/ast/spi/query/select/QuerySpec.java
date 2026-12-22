package org.hibernate.sql.ast.spi.query.select;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.SqlAstTreeHelper;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateContainer;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.internal.LockingResultCoverage;

/**
 * @author Steve Ebersole
 */
public class QuerySpec extends QueryPart implements SqlAstNode, PredicateContainer {

	private final FromClause fromClause;
	private final SelectClause selectClause;

	private Predicate whereClauseRestrictions;

	private List<Expression> groupByClauseExpressions = Collections.emptyList();
	private Predicate havingClauseRestrictions;

	private Set<NavigablePath> rootPathsForLocking;
	private LockingResultCoverage lockingResultCoverage;
	private @Nullable MutationLock mutationLock;

	public QuerySpec(boolean isRoot) {
		super( isRoot );
		this.fromClause = new FromClause();
		this.selectClause = new SelectClause();
	}

	public QuerySpec(boolean isRoot, int expectedNumberOfRoots) {
		super( isRoot );
		this.fromClause = new FromClause( expectedNumberOfRoots );
		this.selectClause = new SelectClause();
	}

	private QuerySpec(QuerySpec original, boolean root) {
		super( root, original );
		this.fromClause = original.fromClause;
		this.selectClause = original.selectClause;
		this.whereClauseRestrictions = original.whereClauseRestrictions;
		this.groupByClauseExpressions = original.groupByClauseExpressions;
		this.havingClauseRestrictions = original.havingClauseRestrictions;
		this.rootPathsForLocking = original.rootPathsForLocking;
		this.lockingResultCoverage = original.lockingResultCoverage;
		this.mutationLock = original.mutationLock;
	}

	/// The entity rows to lock while selecting identifiers for a bulk mutation.
	/// This applies to this query block even when nested inside DML or a CTE.
	public record MutationLock(TableGroup target, MutationKind kind, List<ColumnReference> columns) {
		public boolean includes(TableReference table) {
			if ( table == target.getPrimaryTableReference() ) {
				return true;
			}
			for ( var join : target.getTableReferenceJoins() ) {
				if ( table == join.getJoinedTableReference() ) {
					return true;
				}
			}
			return false;
		}
	}

	public @Nullable MutationLock getMutationLock() {
		return mutationLock;
	}

	public void applyMutationLock(TableGroup target, MutationKind kind) {
		applyMutationLock( target, kind, List.of() );
	}

	public void applyMutationLock(TableGroup target, MutationKind kind, List<ColumnReference> columns) {
		mutationLock = new MutationLock( target, kind, List.copyOf( columns ) );
	}

	public QuerySpec asSubQuery() {
		return isRoot() ? new QuerySpec( this, false ) : this;
	}

	public QuerySpec asRootQuery() {
		return isRoot() ? this : new QuerySpec( this, true );
	}

	@Override
	public QuerySpec getFirstQuerySpec() {
		return this;
	}

	@Override
	public QuerySpec getLastQuerySpec() {
		return this;
	}

	@Override
	public void visitQuerySpecs(Consumer<QuerySpec> querySpecConsumer) {
		querySpecConsumer.accept( this );
	}

	@Override
	public <T> T queryQuerySpecs(Function<QuerySpec, T> querySpecConsumer) {
		return querySpecConsumer.apply( this );
	}

	public FromClause getFromClause() {
		return fromClause;
	}

	public SelectClause getSelectClause() {
		return selectClause;
	}

	/// Set of [NavigablePath] references to be considered roots
	/// for locking purposes.
	public Set<NavigablePath> getRootPathsForLocking() {
		return rootPathsForLocking;
	}

	/// Structural coverage of this branch's primary result, or {@code null} if SQM
	/// supplied no summary. Loader-created ASTs instead use their executable result graph.
	public LockingResultCoverage getLockingResultCoverage() {
		return lockingResultCoverage;
	}

	/// Replaces the immutable coverage snapshot without retaining another branch's complete result graph.
	public void applyDomainResultForLocking(DomainResult<?> result) {
		lockingResultCoverage = lockingResultCoverage == null
				? LockingResultCoverage.from( result )
				: lockingResultCoverage.withDomainResult( result );
	}

	/// Applies the roots and result coverage for locking of the given query,
	/// whose results this query returns.
	///
	/// @since 8.1
	public void applyLockingOf(@Nonnull QuerySpec querySpec) {
		if ( querySpec.rootPathsForLocking != null ) {
			querySpec.rootPathsForLocking.forEach( this::applyRootPathForLocking );
		}
		if ( lockingResultCoverage == null ) {
			lockingResultCoverage = querySpec.lockingResultCoverage;
		}
	}

	/// Applies a [NavigablePath] to be considered a root for the
	/// purpose of potential locking.
	public void applyRootPathForLocking(NavigablePath path) {
		if ( rootPathsForLocking == null ) {
			rootPathsForLocking = new HashSet<>();
		}
		rootPathsForLocking.add( path );
	}

	public Predicate getWhereClauseRestrictions() {
		return whereClauseRestrictions;
	}

	@Override
	public void applyPredicate(Predicate predicate) {
		this.whereClauseRestrictions = SqlAstTreeHelper.combinePredicates( this.whereClauseRestrictions, predicate );
	}

	public List<Expression> getGroupByClauseExpressions() {
		return groupByClauseExpressions;
	}

	public void setGroupByClauseExpressions(List<Expression> groupByClauseExpressions) {
		this.groupByClauseExpressions = groupByClauseExpressions == null ? Collections.emptyList() : groupByClauseExpressions;
	}

	public Predicate getHavingClauseRestrictions() {
		return havingClauseRestrictions;
	}

	public void setHavingClauseRestrictions(Predicate havingClauseRestrictions) {
		this.havingClauseRestrictions = havingClauseRestrictions;
	}

	@Override
	public void accept(SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitQuerySpec( this );
	}

}
