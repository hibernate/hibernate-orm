package org.hibernate.community.dialect;

import java.util.Collection;

import org.hibernate.dialect.lock.spi.LockingClauseStrategy;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.spi.SqlAppender;

/// Preserves lock-target collection for forced follow-on locking while
/// suppressing lock hints in the primary query.
///
/// @author Steve Ebersole
final class SybaseFollowOnLockingClauseStrategy implements LockingClauseStrategy {
	private final LockingClauseStrategy delegate;

	SybaseFollowOnLockingClauseStrategy(LockingClauseStrategy delegate) {
		this.delegate = delegate;
	}

	@Override
	public boolean registerRoot(TableGroup root) {
		delegate.registerRoot( root );
		return false;
	}

	@Override
	public boolean registerJoin(TableGroupJoin join) {
		delegate.registerJoin( join );
		return false;
	}

	@Override
	public boolean containsOuterJoins() {
		return delegate.containsOuterJoins();
	}

	@Override
	public boolean containsJoins() {
		return delegate.containsJoins();
	}

	@Override
	public void render(SqlAppender sqlAppender) {
		// Locking is performed after the primary query.
	}

	@Override
	public Collection<NavigablePath> getPathsToLock() {
		return delegate.getPathsToLock();
	}
}
