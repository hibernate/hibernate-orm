package org.hibernate.dialect.lock.spi;

import org.hibernate.dialect.lock.internal.StandardTransactionConcurrencyResolver;


import jakarta.annotation.Nullable;
import jakarta.persistence.Timeout;
import org.hibernate.Incubating;
import org.hibernate.LockMode;
import org.hibernate.SPI;
import org.hibernate.Timeouts;
import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.internal.TableLockHintRendererSupport;
import org.hibernate.dialect.sql.ast.spi.MutationKind;

import java.util.List;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Cohesive Dialect profile for pessimistic-locking capabilities and operations.
///
/// A provider supplies one profile from
/// [org.hibernate.dialect.Dialect#getLockingSupport] or a supported
/// family-specific supply point such as
/// [org.hibernate.dialect.AbstractSybaseDialect#getLockingSupport]. Its
/// metadata and strategies must describe the same behavior: for example, a
/// `TABLE_HINT` style must provide a table-hint renderer, and an
/// already-rendered SQL rewriter must return `UNSUPPORTED` when the available
/// structure cannot place those hints safely.
///
/// Hibernate may retain and reuse the profile and its returned components for
/// the lifetime of the Dialect. Implementations should therefore be immutable
/// or thread-safe and must not retain request-specific state. Per-translation
/// target collection belongs to [LockingClauseStrategy], not this profile.
///
/// @since 8.0
/// @author Steve Ebersole
/// @see org.hibernate.dialect.Dialect#getLockingSupport()
/// @see org.hibernate.dialect.AbstractSybaseDialect#getLockingSupport()
@Incubating(since = "7.1", group = "dialect-locking")
@SPI({ USE, IMPLEMENT, SUPPLY })
public interface LockingSupport {
	/// Whether an equal or weaker refresh request may reload using the non-locking
	/// [LockMode#READ] after the entity has already acquired `currentLockMode`.
	/// Retaining the row lock alone does not establish that an ordinary reload
	/// uses the same read view as the preceding locking read.
	///
	/// Hibernate invokes this predicate only for a pessimistic current mode, an
	/// equal or weaker requested mode, and normal lock scope. The request's mode
	/// is passed unchanged: `refresh(entity)` uses [LockMode#READ], whereas an
	/// explicit no-lock request uses [LockMode#NONE]. Both arguments are non-null.
	/// A `true` result must preserve read visibility and conflict semantics under
	/// the configurations supported by this profile. Hibernate separately handles
	/// the entry's final mode, version actions, wider scope and other lock options.
	///
	/// The default retains a non-incrementing pessimistic reload.
	///
	/// @since 8.0
	@SPI({ USE, IMPLEMENT })
	default boolean canUsePlainReadForRefresh(LockMode currentLockMode, LockMode requestedLockMode) {
		return false;
	}

	/// Resolves environment-specific concurrency facts without retaining or
	/// modifying a connection. The resolved descriptor belongs to JdbcEnvironment,
	/// not to this potentially shared dialect profile.
	default TransactionConcurrencyResolver getTransactionConcurrencyResolver() {
		return StandardTransactionConcurrencyResolver.INSTANCE;
	}

	/// Renders the table hint, if any, which makes a simple single-table
	/// `select` a *current read*: a read which returns the latest committed
	/// state of the selected rows, waiting for the outcome of any concurrent
	/// uncommitted write to them, instead of returning state from a snapshot.
	/// A conflicting write may instead cause the read to fail. A successful
	/// current read does not itself guarantee that the state remains unchanged
	/// until transaction completion.
	/// Hibernate performs a current read for the version check it executes
	/// just before commit for an entity locked in [LockMode#OPTIMISTIC] mode.
	///
	/// The caller uses the resolved [TransactionConcurrency] to decide whether
	/// an ordinary [Operation#READ] already provides [ReadGuarantees#isCurrentRead()].
	/// If so, the caller omits explicit current-read rendering. Otherwise, the
	/// caller must establish that [Operation#CURRENT_READ] is supported and
	/// provides that guarantee before invoking this method. This method renders
	/// the explicit strategy; it does not repeat that decision.
	///
	/// By default, a [PessimisticLockStyle#TABLE_HINT] profile renders its
	/// share-lock hint, and other profiles render nothing. A profile may
	/// override this to render a cheaper form which waits for the outcome of
	/// concurrent writes but retains no lock.
	///
	/// @param tableExpression The table reference the hint will follow
	/// @param concurrency The resolved transaction concurrency descriptor
	/// @return The table hint, or an empty string if this profile uses no table hint
	///
	/// @see #renderCurrentReadClause(TransactionConcurrency)
	/// @see TransactionConcurrency#getReadGuarantees(Operation)
	@SPI({ USE, IMPLEMENT })
	default String renderCurrentReadTableHint(String tableExpression, TransactionConcurrency concurrency) {
		if ( getMetadata().getPessimisticLockStyle() == PessimisticLockStyle.TABLE_HINT ) {
			return TableLockHintRendererSupport.renderHint(
					this,
					LockMode.PESSIMISTIC_READ,
					Timeouts.WAIT_FOREVER,
					tableExpression
			);
		}
		return "";
	}

	/// Renders the clause, if any, which, appended to a simple single-table
	/// `select`, makes it a current read, as described for
	/// [#renderCurrentReadTableHint(String, TransactionConcurrency)].
	///
	/// The caller consults the resolved [TransactionConcurrency] and omits
	/// explicit current-read rendering when an ordinary [Operation#READ] is
	/// already current. Otherwise, the caller must establish that
	/// [Operation#CURRENT_READ] is supported and provides
	/// [ReadGuarantees#isCurrentRead()] before invoking this method.
	///
	/// By default, a [PessimisticLockStyle#CLAUSE] profile renders its share-lock
	/// clause, and other profiles render nothing. A profile may override this
	/// to render a cheaper form which waits for the outcome of concurrent writes
	/// but retains no lock.
	///
	/// @param concurrency The resolved transaction concurrency descriptor
	/// @return The clause, or an empty string if this profile uses no locking clause
	///
	/// @see #renderCurrentReadTableHint(String, TransactionConcurrency)
	/// @see TransactionConcurrency#getReadGuarantees(Operation)
	@SPI({ USE, IMPLEMENT })
	default String renderCurrentReadClause(TransactionConcurrency concurrency) {
		if ( getMetadata().getPessimisticLockStyle() == PessimisticLockStyle.CLAUSE ) {
			return getLockingClauseRenderer().render( new LockingClauseRequest(
					PessimisticLockKind.SHARE,
					Timeouts.WAIT_FOREVER,
					List.of()
			) );
		}
		return "";
	}

	/// The renderer for a complete statement-level locking clause. Return
	/// [LockingClauseRenderer#NO_OP] when this profile does not use one.
	///
	/// @since 8.0
	/// @see LockingClauseRenderer
	@SPI(SUPPLY)
	LockingClauseRenderer getLockingClauseRenderer();

	/// Lock the rows selected for a bulk update or delete, inside the
	/// identifier CTE or the source of an insert into a staging table.
	/// The selection must wait for concurrent writers and recheck the
	/// predicate. There is no separate result set for follow-on locking.
	/// Return [LockingClauseRenderer#NO_OP] if this is not supported.
	@SPI(SUPPLY)
	default LockingClauseRenderer getMutationLockingClauseRenderer(MutationKind kind) {
		return LockingClauseRenderer.NO_OP;
	}

	/// A leading hint on the entire statement that selects matching rows,
	/// including a staging INSERT. Include any trailing whitespace. A hint
	/// may cause a transaction conflict at commit instead of blocking a writer.
	@SPI(SUPPLY)
	default String getMutationLockingHint(MutationKind kind) {
		return "";
	}

	/// Additional command required before staging the keys for an update or
	/// delete, independent of where those keys are stored. Return `null` if the
	/// selection itself supplies the required protection.
	@SPI(SUPPLY)
	default @Nullable MutationTableLocking getMutationTableLocking(TransactionConcurrency concurrency) {
		return null;
	}

	@FunctionalInterface
	interface MutationTableLocking {
		/// Lock the physical mutation targets until transaction completion. If a
		/// staging table needs declaring, include its declaration in the command.
		String render(List<String> tableNames, @Nullable String declaration);
	}

	/// Where to acquire locks for a mutation that first selects matching rows.
	enum MutationLocking {
		NONE,
		/// Lock the physical tables of the identifier query.
		TABLE_HINT,
		/// Request conflict detection on all ranges scanned by the statement.
		STATEMENT_HINT,
		/// Lock the query block selecting matching rows.
		CLAUSE,
		/// Apply isolation to the entire statement, including any CTEs.
		STATEMENT,
		/// Open a locking cursor and stage its results in the same call.
		CURSOR;

		/// Whether locking must be applied to the outermost statement.
		public boolean isStatementLevel() {
			return this == STATEMENT || this == STATEMENT_HINT;
		}
	}

	@SPI(SUPPLY)
	default MutationLocking getMutationLocking(MutationKind kind) {
		if ( !getMutationLockingHint( kind ).isEmpty() ) {
			return MutationLocking.STATEMENT_HINT;
		}
		if ( getTableLockHintRenderer() != TableLockHintRenderer.NONE ) {
			return MutationLocking.TABLE_HINT;
		}
		return getMutationLockingClauseRenderer( kind ) == LockingClauseRenderer.NO_OP
				? MutationLocking.NONE
				: MutationLocking.CLAUSE;
	}

	/// The renderer for table-level locking hints. The default reports that this
	/// profile does not use table hints.
	///
	/// @since 8.0
	/// @see TableLockHintRenderer
	@SPI(SUPPLY)
	default TableLockHintRenderer getTableLockHintRenderer() {
		return TableLockHintRenderer.NONE;
	}

	/// The strategy for applying locking to already-rendered native or legacy SQL.
	/// The default derives safe placement from this profile's locking style.
	///
	/// @since 8.0
	/// @see LockingSqlRewriter
	@SPI(SUPPLY)
	default LockingSqlRewriter getLockingSqlRewriter() {
		return StandardLockingSqlRewriters.forSupport( this );
	}

	/// The policy for deciding whether completed SQL requires follow-on locking.
	/// The default never requests it.
	///
	/// @since 8.0
	/// @see FollowOnLockingPolicy
	@SPI(SUPPLY)
	default FollowOnLockingPolicy getFollowOnLockingPolicy() {
		return FollowOnLockingPolicy.NEVER;
	}


	/// Immutable capability metadata consistent with this profile's renderers and
	/// strategies.
	///
	/// @see Metadata
	@SPI(SUPPLY)
	Metadata getMetadata();

	/// The strategy for applying lock timeouts through the JDBC connection,
	/// generally by executing a database command. Return
	/// [ConnectionLockTimeoutStrategy#NONE] when unsupported.
	///
	/// @see ConnectionLockTimeoutStrategy
	@SPI(SUPPLY)
	ConnectionLockTimeoutStrategy getConnectionLockTimeoutStrategy();

	/// Immutable description of the locking syntax and timeout capabilities of a
	/// Dialect.
	///
	/// @since 8.0
	/// @see #getMetadata()
	@SPI({ USE, IMPLEMENT, SUPPLY })
	interface Metadata {
		/// The [PessimisticLockStyle] supported by this Dialect.
		///
		/// @see #getLockTimeoutType(Timeout)
		default PessimisticLockStyle getPessimisticLockStyle() {
			return PessimisticLockStyle.CLAUSE;
		}

		/// Reports how this Dialect supports the given timeout value.
		///
		/// @see #getPessimisticLockStyle()
		default LockTimeoutType getLockTimeoutType(Timeout timeout) {
			// matches legacy definition from Dialect
			return switch ( timeout.milliseconds() ) {
				case Timeouts.NO_WAIT_MILLI, Timeouts.SKIP_LOCKED_MILLI -> LockTimeoutType.NONE;
				case Timeouts.WAIT_FOREVER_MILLI -> LockTimeoutType.QUERY;
				default -> LockTimeoutType.NONE;
			};
		}

		/// The [RowLockStrategy] for indicating which rows to lock as part of a
		/// `for share of` style clause. By default, this uses
		/// [#getWriteRowLockStrategy()].
		default RowLockStrategy getReadRowLockStrategy() {
			return getWriteRowLockStrategy();
		}

		/// The [RowLockStrategy] for indicating which rows to lock as part of a
		/// `for update of` style clause.
		default RowLockStrategy getWriteRowLockStrategy() {
			// by default, we report no support
			return RowLockStrategy.NONE;
		}

		/// Legacy dialect-wide assumption, unused by concurrency resolution and
		/// current-read rendering.
		///
		/// @deprecated Inspect [ReadGuarantees#isCurrentRead()] on the factory's
		/// [TransactionConcurrency] instead.
		@Deprecated(since = "8.0", forRemoval = true)
		default boolean readsWaitForUncommittedWrites() {
			return true;
		}

		/// The type of support for outer joins with pessimistic locking.
		OuterJoinLockingType getOuterJoinLockingType();

		/// Whether inner joins are supported with pessimistic locking.
		default boolean supportsInnerJoins() {
			// Most databases do support it
			return true;
		}

		/// Whether a locking clause of a query locks the rows which a derived table
		/// in its `from` clause reads, when the derived table limits its rows, as when
		/// a query which fetches a collection is paginated in a derived table over its
		/// root entity. If not, the root entities read from such a derived table are
		/// locked by follow-on locking. Some databases reject such a locking clause,
		/// and others accept it, but don't lock the rows. The root entities read from
		/// a derived table which numbers its rows are always locked by follow-on
		/// locking, since a window function prevents a locking clause.
		///
		/// @since 8.1
		@Incubating(since = "8.1")
		default boolean canLockRowsOfLimitedDerivedTable() {
			return false;
		}

		/// Whether the Dialect supports supplying a specific lock-timeout wait
		/// period through query options, for example `for update (of)`.
		///
		/// @see #getPessimisticLockStyle
		/// @see PessimisticLockStyle#CLAUSE
		/// @see PessimisticLockStyle#TABLE_HINT
		///
		/// @deprecated Use [#getPessimisticLockStyle] with a
		/// [Timeouts#isRealTimeout real timeout value] instead.
		///
		/// @apiNote This exists temporarily while the legacy locking-clause
		/// rendering overloads are migrated.
		@Deprecated
		default boolean supportsWait() {
			// assume (definitely not always valid, but...) that if the Dialect
			// supports no-wait, it also supports wait.
			return supportsNoWait();
		}

		/// Whether the Dialect supports specifying no-wait through query options.
		///
		/// @see #getPessimisticLockStyle
		/// @see PessimisticLockStyle#CLAUSE
		/// @see PessimisticLockStyle#TABLE_HINT
		///
		/// @deprecated Use [#getPessimisticLockStyle] with [Timeouts#NO_WAIT]
		/// instead.
		///
		/// @apiNote This exists temporarily while the legacy locking-clause
		/// rendering overloads are migrated.
		@Deprecated
		default boolean supportsNoWait() {
			return getLockTimeoutType( Timeouts.NO_WAIT ) == LockTimeoutType.QUERY;
		}

		/// Whether the Dialect supports specifying skip-locked through query
		/// options.
		///
		/// @apiNote This exists temporarily while the legacy locking-clause
		/// rendering overloads are migrated.
		/// @see #getPessimisticLockStyle
		/// @see PessimisticLockStyle#CLAUSE
		/// @see PessimisticLockStyle#TABLE_HINT
		/// @deprecated Use [#getPessimisticLockStyle] with
		/// [Timeouts#SKIP_LOCKED] instead.
		@Deprecated
		default boolean supportsSkipLocked() {
			return getLockTimeoutType( Timeouts.SKIP_LOCKED ) == LockTimeoutType.QUERY;
		}
	}
}
