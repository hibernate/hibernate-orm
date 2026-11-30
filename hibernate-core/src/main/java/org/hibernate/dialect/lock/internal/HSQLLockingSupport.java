package org.hibernate.dialect.lock.internal;

import jakarta.persistence.Timeout;
import org.hibernate.LockMode;
import org.hibernate.dialect.lock.spi.ConnectionLockTimeoutStrategy;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.LockingClauseRenderer;
import org.hibernate.dialect.lock.spi.LockingClauseRequest;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;

/**
 * LockingSupport for HSQLDialect
 *
 * @author Steve Ebersole
 */
public class HSQLLockingSupport implements LockingSupport, LockingSupport.Metadata, LockingClauseRenderer {
	public static final HSQLLockingSupport LOCKING_SUPPORT = new HSQLLockingSupport( true );
	public static final HSQLLockingSupport NO_CLAUSE_LOCKING_SUPPORT = new HSQLLockingSupport( false );

	private final boolean supportsLockingClause;

	private HSQLLockingSupport(boolean supportsLockingClause) {
		this.supportsLockingClause = supportsLockingClause;
	}

	@Override
	public boolean canUsePlainReadForRefresh(LockMode currentLockMode, LockMode requestedLockMode) {
		// The old no-clause profile establishes protection only through an actual write.
		return supportsLockingClause || currentLockMode == LockMode.PESSIMISTIC_FORCE_INCREMENT;
	}

	@Override
	public org.hibernate.dialect.lock.spi.TransactionConcurrencyResolver getTransactionConcurrencyResolver() {
		return HSQLTransactionConcurrencyResolver.INSTANCE;
	}

	@Override
	public Metadata getMetadata() {
		return this;
	}

	@Override
	public LockingClauseRenderer getLockingClauseRenderer() {
		return this;
	}

	@Override
	public String render(LockingClauseRequest request) {
		return supportsLockingClause ? " for update" : "";
	}

	@Override
	public LockTimeoutType getLockTimeoutType(Timeout timeout) {
		return LockTimeoutType.NONE;
	}

	@Override
	public OuterJoinLockingType getOuterJoinLockingType() {
		return OuterJoinLockingType.IGNORED;
	}

	@Override
	public boolean supportsInnerJoins() {
		// HSQLDB ignores FOR UPDATE on a join result.
		return false;
	}

	@Override
	public ConnectionLockTimeoutStrategy getConnectionLockTimeoutStrategy() {
		return ConnectionLockTimeoutStrategy.NONE;
	}
}
