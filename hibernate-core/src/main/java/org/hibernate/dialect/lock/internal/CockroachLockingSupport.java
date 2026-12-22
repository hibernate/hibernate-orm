package org.hibernate.dialect.lock.internal;

import org.hibernate.LockMode;
import org.hibernate.dialect.lock.spi.Operation;

import org.hibernate.dialect.lock.spi.TransactionConcurrency;

import org.hibernate.dialect.lock.spi.TransactionConcurrencyResolver;

import jakarta.persistence.Timeout;
import org.hibernate.HibernateException;
import org.hibernate.dialect.lock.spi.RowLockStrategy;
import org.hibernate.dialect.lock.spi.ConnectionLockTimeoutStrategy;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.LockingClauseRenderer;
import org.hibernate.dialect.lock.spi.LockingClauseRequest;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.lock.spi.PessimisticLockKind;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.engine.spi.SessionFactoryImplementor;

import java.sql.Connection;

import static org.hibernate.Timeouts.NO_WAIT_MILLI;
import static org.hibernate.Timeouts.SKIP_LOCKED_MILLI;
import static org.hibernate.Timeouts.WAIT_FOREVER;
import static org.hibernate.Timeouts.WAIT_FOREVER_MILLI;
import static org.hibernate.dialect.lock.spi.LockTimeoutType.CONNECTION;
import static org.hibernate.dialect.lock.spi.LockTimeoutType.QUERY;

/**
 * @author Steve Ebersole
 */
public class CockroachLockingSupport
		implements LockingSupport, LockingSupport.Metadata, ConnectionLockTimeoutStrategy, LockingClauseRenderer {
	public static final CockroachLockingSupport COCKROACH_LOCKING_SUPPORT = new CockroachLockingSupport( false );
	public static final CockroachLockingSupport LEGACY_COCKROACH_LOCKING_SUPPORT = new CockroachLockingSupport( true );

	private final boolean supportsNoWait;
	private final boolean supportsLockingClause;
	private final RowLockStrategy rowLockStrategy;

	public CockroachLockingSupport(boolean isLegacy) {
		supportsLockingClause = !isLegacy;
		rowLockStrategy = isLegacy ? RowLockStrategy.NONE : RowLockStrategy.TABLE;
		supportsNoWait = !isLegacy;
	}

	@Override
	public boolean canUsePlainReadForRefresh(LockMode currentLockMode, LockMode requestedLockMode) {
		// Retain the historical optimization for locking profiles. The legacy
		// no-clause profile only establishes protection through an actual write.
		return supportsLockingClause || currentLockMode == LockMode.PESSIMISTIC_FORCE_INCREMENT;
	}

	@Override
	public TransactionConcurrencyResolver getTransactionConcurrencyResolver() {
		return new CockroachTransactionConcurrencyResolver( supportsLockingClause );
	}

	@Override
	public String renderCurrentReadClause(TransactionConcurrency concurrency) {
		return !supportsLockingClause ? ""
				: concurrency.supports( Operation.SHARED_LOCK_READ )
				? " for share" : " for update";
	}

	@Override
	public Metadata getMetadata() {
		return this;
	}

	@Override
	public boolean readsWaitForUncommittedWrites() {
		// CockroachDB uses multiversion concurrency control: a plain read returns the last committed state of a row
		// without waiting for the outcome of a concurrent uncommitted write
		return false;
	}

	@Override
	public LockingClauseRenderer getLockingClauseRenderer() {
		return this;
	}

	@Override
	public LockingClauseRenderer getMutationLockingClauseRenderer(MutationKind kind) {
		return supportsLockingClause ? this : LockingClauseRenderer.NO_OP;
	}

	@Override
	public String render(LockingClauseRequest request) {
		if ( !supportsLockingClause ) {
			return "";
		}

		final StringBuilder fragment = new StringBuilder(
				request.lockKind() == PessimisticLockKind.SHARE ? " for share" : " for update"
		);
		if ( !request.targets().isEmpty() ) {
			fragment.append( " of " );
			LockingClauseRendererSupport.appendTargets( fragment, request.targets() );
		}
		if ( request.timeout().milliseconds() == NO_WAIT_MILLI && supportsNoWait ) {
			fragment.append( " nowait" );
		}
		return fragment.toString();
	}

	@Override
	public RowLockStrategy getWriteRowLockStrategy() {
		return rowLockStrategy;
	}

	@Override
	public LockTimeoutType getLockTimeoutType(Timeout timeout) {
		// [1] See https://www.cockroachlabs.com/docs/stable/select-for-update.html#wait-policies
		// todo (db-locking) : to me, reading that doc, Cockroach *does* support skip-locked.
		//		figure out why we report false here.  version?
		return switch (timeout.milliseconds()) {
			case WAIT_FOREVER_MILLI -> QUERY;
			case NO_WAIT_MILLI -> supportsNoWait ? QUERY : LockTimeoutType.NONE;
			// Due to https://github.com/cockroachdb/cockroach/issues/88995, locking doesn't work properly
			// without certain configuration options and hence skipping locked rows also doesn't work correctly.
			case SKIP_LOCKED_MILLI -> LockTimeoutType.NONE;
			// it does not, however, support WAIT as part of for-update, but does support a connection-level lock_timeout setting
			default -> CONNECTION;
		};
	}

	@Override
	public OuterJoinLockingType getOuterJoinLockingType() {
		return OuterJoinLockingType.UNSUPPORTED;
	}

	@Override
	public ConnectionLockTimeoutStrategy getConnectionLockTimeoutStrategy() {
		return this;
	}

	@Override
	public Level getSupportedLevel() {
		return ConnectionLockTimeoutStrategy.Level.SUPPORTED;
	}

	@Override
	public Timeout getLockTimeout(Connection connection, SessionFactoryImplementor factory) {
		return Helper.getLockTimeout(
				"show lock_timeout",
				(resultSet) -> {
					final int millis = resultSet.getInt( 1 );
					return switch ( millis ) {
						case 0 -> WAIT_FOREVER;
						default -> Timeout.milliseconds( millis );
					};
				},
				connection,
				factory
		);
	}

	@Override
	public void setLockTimeout(
			Timeout timeout,
			Connection connection,
			SessionFactoryImplementor factory) {
		Helper.setLockTimeout(
				timeout,
				(t) -> {
					final int milliseconds = timeout.milliseconds();
					if ( milliseconds == SKIP_LOCKED_MILLI ) {
						throw new HibernateException( "Connection lock-timeout does not accept skip-locked" );
					}
					if ( milliseconds == NO_WAIT_MILLI ) {
						throw new HibernateException( "Connection lock-timeout does not accept no-wait" );
					}
					return milliseconds == WAIT_FOREVER_MILLI ? 0 : milliseconds;
				},
				"set lock_timeout = %s",
				connection,
				factory
		);
	}

}
