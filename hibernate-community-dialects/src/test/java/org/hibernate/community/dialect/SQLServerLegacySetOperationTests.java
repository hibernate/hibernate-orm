package org.hibernate.community.dialect;

import java.util.List;

import org.hibernate.LockMode;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.spi.JdbcSelect;

import org.hibernate.testing.orm.junit.FailureExpected;
import org.hibernate.testing.orm.junit.Jira;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Set operations rendered by [SQLServerLegacySqlAstTranslator], compared with
/// what `SQLServerSqlAstTranslator` renders for the same statements.
///
/// Each test states the behavior of the current SQL Server translator. Nothing
/// here touches a database, so these assert rendered SQL only.
///
/// The legacy translator does not render either statement that way, so both
/// tests are marked as expected failures until it does.
class SQLServerLegacySetOperationTests {
	private static final NavigablePath WORK_ITEM = new NavigablePath( "WorkItem" );
	private static final NavigablePath ARCHIVED_ITEM = new NavigablePath( "ArchivedItem" );

	/// SQL Server requires the ORDER BY of a set operation to reference its
	/// select list, so the ordering which native OFFSET/FETCH needs cannot be
	/// `(select 0)`. The current translator renders `order by 1`.
	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21348" )
	@FailureExpected(reason = "The legacy translator renders `order by (select 0)` for a set operation as well")
	void unorderedSetOperationWithOffsetFetchOrdersBySelectItem() {
		final var fixture = fixture();
		final var root = new QueryGroup( true, SetOperator.UNION_ALL, List.of(
				fixture.querySpec( false, "work_item", "w", null, WORK_ITEM ),
				fixture.querySpec( false, "archived_item", "a", null, ARCHIVED_ITEM ) ) );
		root.setOffsetClauseExpression( new QueryLiteral<>( 1, fixture.integerType ) );
		root.setFetchClauseExpression( new QueryLiteral<>( 2, fixture.integerType ), FetchClauseType.ROWS_ONLY );

		final JdbcSelect operation = new SQLServerLegacySqlAstTranslator<JdbcSelect>(
				fixture.request( new SelectStatement( root ) ) ).translate( null, new QueryOptionsImpl() );

		assertThat( operation.getSqlString() )
				.endsWith( "order by 1 offset 1 rows fetch first 2 rows only" )
				.doesNotContain( "(select 0)" );
	}

	/// Locking is rendered as a table hint, so every branch of a locked set
	/// operation which has a lock root needs the hint. The current translator
	/// renders it on each of them.
	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21348" )
	@FailureExpected(reason = "The legacy translator renders the lock hint on the first branch only")
	void lockedSetOperationHintsEveryBranch() {
		final var fixture = fixture();
		final var root = new QueryGroup( true, SetOperator.UNION_ALL, List.of(
				fixture.querySpec( false, "work_item", "w", WORK_ITEM, WORK_ITEM ),
				fixture.querySpec( false, "archived_item", "a", ARCHIVED_ITEM, ARCHIVED_ITEM ) ) );
		final var options = new QueryOptionsImpl();
		options.getLockOptions().setLockMode( LockMode.PESSIMISTIC_WRITE );

		final JdbcSelect operation = new SQLServerLegacySqlAstTranslator<JdbcSelect>(
				fixture.request( new SelectStatement( root ) ) ).translate( null, options );

		assertThat( operation.getSqlString() ).isEqualTo(
				"select 1 from work_item w with (updlock,holdlock,rowlock)"
						+ " union all select 1 from archived_item a with (updlock,holdlock,rowlock)" );
	}

	private static CommunityLockingDecisionBaselineTest.Fixture fixture() {
		// 11 is SQL Server 2012, the first version with native OFFSET/FETCH
		return new CommunityLockingDecisionBaselineTest.Fixture(
				new SQLServerLegacyDialect( DatabaseVersion.make( 11 ) ) );
	}
}
