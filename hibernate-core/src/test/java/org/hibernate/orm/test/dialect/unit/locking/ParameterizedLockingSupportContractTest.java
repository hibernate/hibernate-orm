package org.hibernate.orm.test.dialect.unit.locking;

import jakarta.persistence.Timeout;

import org.hibernate.Timeouts;
import org.hibernate.LockMode;
import org.hibernate.dialect.lock.internal.TableLockHintRendererSupport;
import org.hibernate.dialect.lock.internal.TransactSQLLockingSupport;
import org.hibernate.dialect.lock.spi.TableLockHintRequest;
import org.hibernate.dialect.lock.spi.PessimisticLockKind;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.spi.ConnectionLockTimeoutStrategy;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.lock.spi.RowLockStrategy;
import org.hibernate.dialect.lock.spi.StandardLockingSupports;
import org.hibernate.dialect.lock.spi.TransactionConcurrencyResolver;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Database-free provider factory contract regression for HHH-20980.
class ParameterizedLockingSupportContractTest {
	private static final TransactionConcurrencyResolver RESOLVER = (dialect, metadata, connection, declaration, access) -> {
		throw new AssertionError( "The factory must retain the resolver without invoking it" );
	};

	@Test
	void explicitFalseDisablesInnerJoinLocking() {
		assertFalse( explicit( false ).getMetadata().supportsInnerJoins() );
	}

	@Test
	void explicitTrueEnablesInnerJoinLocking() {
		assertTrue( explicit( true ).getMetadata().supportsInnerJoins() );
	}

	@Test
	void omittedFlagDefaultsToInnerJoinLocking() {
		assertTrue( omitted().getMetadata().supportsInnerJoins() );
	}

	@Test
	void explicitFalsePreservesResolverAndOtherMetadata() {
		assertPreserved( explicit( false ) );
	}

	@Test
	void explicitTruePreservesResolverAndOtherMetadata() {
		assertPreserved( explicit( true ) );
	}

	@Test
	void omittedFlagPreservesResolverAndOtherMetadata() {
		assertPreserved( omitted() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void existingRequestImplementationsRetainOrdinaryLocking() {
		final var request = new TableLockHintRequest() {
			@Override
			public PessimisticLockKind lockKind() {
				return PessimisticLockKind.UPDATE;
			}

			@Override
			public Timeout timeout() {
				return Timeouts.WAIT_FOREVER;
			}

			@Override
			public String tableExpression() {
				return "dbo.[item]";
			}
		};
		assertNull( request.mutationKind() );
		assertEquals(
				" with (updlock,holdlock,rowlock)",
				TransactSQLLockingSupport.SQL_SERVER.getTableLockHintRenderer().render( request )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void mutationRequestsUseBaseStorageOnlyForSqlServerUpdatesAndDeletes() {
		final Object[][] cases = {
				{ Timeouts.WAIT_FOREVER, " with (updlock,holdlock,rowlock)", " with (updlock,holdlock,rowlock,index(0))" },
				{ Timeouts.NO_WAIT, " with (updlock,holdlock,rowlock,nowait)", " with (updlock,holdlock,rowlock,nowait,index(0))" },
				{ Timeouts.SKIP_LOCKED, " with (updlock,rowlock,readpast)", " with (updlock,rowlock,readpast,index(0))" }
		};
		for ( var kind : MutationKind.values() ) {
			for ( var testCase : cases ) {
				final var timeout = (Timeout) testCase[0];
				assertEquals( testCase[1], TableLockHintRendererSupport.renderHint(
						TransactSQLLockingSupport.SQL_SERVER,
						LockMode.PESSIMISTIC_WRITE,
						timeout,
						"dbo.[item]"
				) );
				assertEquals( kind == MutationKind.INSERT ? testCase[1] : testCase[2], TableLockHintRendererSupport.renderHint(
						TransactSQLLockingSupport.SQL_SERVER,
						LockMode.PESSIMISTIC_WRITE,
						timeout,
						"dbo.[item]",
						kind
				) );
				assertEquals( testCase[1], TableLockHintRendererSupport.renderHint(
						TransactSQLLockingSupport.SQL_SERVER,
						LockMode.PESSIMISTIC_WRITE,
						timeout,
						"dbo.[item]",
						null
				) );
				assertEquals( "", TableLockHintRendererSupport.renderHint(
						TransactSQLLockingSupport.SQL_SERVER,
						LockMode.NONE,
						timeout,
						"dbo.[item]",
						kind
				) );
				final var ordinarySybase = TableLockHintRendererSupport.renderHint(
						TransactSQLLockingSupport.SYBASE,
						LockMode.PESSIMISTIC_WRITE,
						timeout,
						"item"
				);
				final var mutationSybase = TableLockHintRendererSupport.renderHint(
						TransactSQLLockingSupport.SYBASE,
						LockMode.PESSIMISTIC_WRITE,
						timeout,
						"item",
						kind
				);
				assertEquals( ordinarySybase, mutationSybase );
			}
		}
	}

	static LockingSupport explicit(boolean supportsInnerJoins) {
		return StandardLockingSupports.parameterized(
				PessimisticLockStyle.CLAUSE, RowLockStrategy.COLUMN,
				LockTimeoutType.CONNECTION, LockTimeoutType.QUERY, LockTimeoutType.NONE,
				OuterJoinLockingType.IDENTIFIED, supportsInnerJoins, RESOLVER
		);
	}

	static LockingSupport omitted() {
		return StandardLockingSupports.parameterized(
				PessimisticLockStyle.CLAUSE, RowLockStrategy.COLUMN,
				LockTimeoutType.CONNECTION, LockTimeoutType.QUERY, LockTimeoutType.NONE,
				OuterJoinLockingType.IDENTIFIED, RESOLVER
		);
	}

	private static void assertPreserved(LockingSupport support) {
		assertSame( RESOLVER, support.getTransactionConcurrencyResolver() );
		assertMetadata( support );
	}

	static void assertMetadata(LockingSupport support) {
		final var metadata = support.getMetadata();
		assertAll(
				() -> assertEquals( PessimisticLockStyle.CLAUSE, metadata.getPessimisticLockStyle() ),
				() -> assertEquals( RowLockStrategy.COLUMN, metadata.getReadRowLockStrategy() ),
				() -> assertEquals( RowLockStrategy.COLUMN, metadata.getWriteRowLockStrategy() ),
				() -> assertEquals( OuterJoinLockingType.IDENTIFIED, metadata.getOuterJoinLockingType() ),
				() -> assertEquals( LockTimeoutType.CONNECTION, metadata.getLockTimeoutType( Timeout.milliseconds( 1250 ) ) ),
				() -> assertEquals( LockTimeoutType.QUERY, metadata.getLockTimeoutType( Timeouts.NO_WAIT ) ),
				() -> assertEquals( LockTimeoutType.NONE, metadata.getLockTimeoutType( Timeouts.SKIP_LOCKED ) ),
				() -> assertEquals( LockTimeoutType.QUERY, metadata.getLockTimeoutType( Timeouts.WAIT_FOREVER ) ),
				() -> assertSame( ConnectionLockTimeoutStrategy.NONE, support.getConnectionLockTimeoutStrategy() )
		);
	}
}
