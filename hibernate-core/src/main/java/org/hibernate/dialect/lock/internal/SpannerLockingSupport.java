package org.hibernate.dialect.lock.internal;

import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.spi.ConnectionLockTimeoutStrategy;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.lock.spi.RowLockStrategy;
import org.hibernate.dialect.lock.spi.TransactionConcurrencyResolver;
import org.hibernate.dialect.sql.ast.spi.MutationKind;

/// Spanner supports statement hints on both SELECT and INSERT SELECT.
/// Under repeatable read, scanned ranges must be validated at commit.
/// Under serializable isolation an exclusive lock avoids shared lock upgrades.
public final class SpannerLockingSupport extends LockingSupportSimple {
	public static final SpannerLockingSupport GOOGLE_SQL = new SpannerLockingSupport( false );
	public static final SpannerLockingSupport POSTGRESQL = new SpannerLockingSupport( true );

	private final boolean postgres;

	private SpannerLockingSupport(boolean postgres) {
		super(
				PessimisticLockStyle.CLAUSE,
				RowLockStrategy.NONE,
				LockTimeoutType.NONE,
				OuterJoinLockingType.FULL,
				ConnectionLockTimeoutStrategy.NONE
		);
		this.postgres = postgres;
	}

	@Override
	public boolean canLockRowsOfLimitedDerivedTable() {
		return postgres;
	}

	@Override
	public TransactionConcurrencyResolver getTransactionConcurrencyResolver() {
		return new SpannerTransactionConcurrencyResolver( postgres, true );
	}

	@Override
	public String getMutationLockingHint(MutationKind kind) {
		return postgres ? "/*@ LOCK_SCANNED_RANGES=exclusive */ " : "@{LOCK_SCANNED_RANGES=exclusive} ";
	}
}
