package org.hibernate.orm.test.sql.ast;

import java.util.List;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.sql.ast.internal.SQLServerSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.SortDirection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseConstant;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Pagination of a query group nested in a query group whose own pagination is
/// emulated with row numbering.
///
/// The offset/fetch clause of a query part is left out when that query part is
/// the one being row-numbered, because the row-numbering wrapper applies it.
/// The condition must be about that query part: a nested query group which is
/// not row-numbered itself still renders its own clause.
///
/// @author Steve Ebersole
class SqlAstTranslatorNestedPaginationTests {

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	void sqlServerUnorderedNestedGroupUsesWindowOrdering(int offset) {
		final var nested = new QueryGroup( false, SetOperator.UNION_ALL, List.of(
				querySpec( false, "archived_item", "a" ), querySpec( false, "purged_item", "p" ) ) );
		nested.setOffsetClauseExpression( literal( offset ) );
		nested.setFetchClauseExpression( literal( 1 ), FetchClauseType.ROWS_ONLY );
		final var root = new QueryGroup( true, SetOperator.UNION_ALL, List.of(
				querySpec( false, "work_item", "w" ), nested ) );

		final String sql = translate( new SQLServerDialect(), new SelectStatement( root ) );

		assertThat( sql ).contains( "row_number() over(order by (select 0)) rn" )
				.contains( "where r_0_.rn<=" + offset + "+1 and r_0_.rn>" + offset )
				.doesNotContain( "over(order by 1)" );
	}

	@Test
	void sqlServerUnorderedRootGroupKeepsOrdinalOffsetFetchOrdering() {
		final var root = new QueryGroup( true, SetOperator.UNION_ALL, List.of(
				querySpec( false, "work_item", "w" ), querySpec( false, "archived_item", "a" ) ) );
		root.setOffsetClauseExpression( literal( 1 ) );
		root.setFetchClauseExpression( literal( 2 ), FetchClauseType.ROWS_ONLY );

		final String sql = translate( new SQLServerDialect(), new SelectStatement( root ) );

		assertThat( sql ).endsWith( "order by 1 offset 1 rows fetch first 2 rows only" )
				.doesNotContain( "row_number()" );
	}

	/// The outer group fetches with ties, which SQL Server emulates with row
	/// numbering; the nested group fetches rows only, which SQL Server also
	/// emulates with row numbering to apply the bound to the whole nested group.
	///
	/// The nested group used to be rendered while the outer group was still the
	/// row-numbered query part, which left out its ORDER BY, and before the
	/// pagination visitor was made final its fetch as well. Each wrapper must
	/// retain its own ordering and bound.
	@Test
	void sqlServerNestedQueryGroupKeepsItsFetchInsideARowNumberedGroup() {
		final var nested = new QueryGroup( false, SetOperator.UNION_ALL, List.of(
				querySpec( false, "archived_item", "a" ), querySpec( false, "purged_item", "p" ) ) );
		orderByFirstSelection( nested );
		nested.setFetchClauseExpression( literal( 2 ), FetchClauseType.ROWS_ONLY );

		final var root = new QueryGroup( true, SetOperator.UNION_ALL, List.of(
				querySpec( false, "work_item", "w" ), nested ) );
		orderByFirstSelection( root );
		root.setFetchClauseExpression( literal( 3 ), FetchClauseType.ROWS_WITH_TIES );

		final String sql = translate( new SQLServerDialect(), new SelectStatement( root ) );

		assertThat( sql ).isEqualTo(
				"select * from (select grp_0_.* ,rank() over(order by grp_0_.c0) rnk from ("
						+ "select 1 c0 from work_item w union all (select r_1_.c0 from ("
						+ "select grp_1_.* ,row_number() over(order by grp_1_.c0) rn from ("
						+ "select 1 c0 from archived_item a union all select 1 c0 from purged_item p"
						+ ") grp_1_) r_1_ where r_1_.rn<=2)) grp_0_) r_0_"
						+ " where r_0_.rnk<=3 order by r_0_.rnk" );
	}

	private static String translate(Dialect dialect, SelectStatement statement) {
		final JdbcSelect operation = new SQLServerSqlAstTranslator<JdbcSelect>(
				new SqlAstTranslationRequest.Select( factory( dialect ), statement ) )
				.translate( null, new QueryOptionsImpl() );
		return operation.getSqlString();
	}

	private static final TypeConfiguration TYPES = new TypeConfiguration();
	private static final BasicType<Integer> INTEGER = TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );

	private static QueryLiteral<Integer> literal(int value) {
		return new QueryLiteral<>( value, INTEGER );
	}

	private static void orderByFirstSelection(QueryPart queryPart) {
		queryPart.addSortSpecification( new SortSpecification(
				new SqlSelectionExpression( queryPart.getFirstQuerySpec().getSelectClause().getSqlSelections().get( 0 ) ),
				SortDirection.ASCENDING ) );
	}

	private static SessionFactoryImplementor factory(Dialect dialect) {
		final var factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );
		when( factory.getTypeConfiguration() ).thenReturn( TYPES );
		when( factory.getJdbcServices().getDialect() ).thenReturn( dialect );
		when( factory.getJdbcSelectWithActionsBuilder() ).thenAnswer( invocation -> new JdbcSelectWithActions.Builder() );
		return factory;
	}

	private static QuerySpec querySpec(boolean root, String table, String alias) {
		final var querySpec = new QuerySpec( root );
		querySpec.getFromClause().addRoot( new StandardTableGroup(
				true, new NavigablePath( table ), mock( TableGroupProducer.class ), alias,
				new NamedTableReference( table, alias ), new SqlAliasBaseConstant( alias ),
				factory( new SQLServerDialect() ) ) );
		querySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, literal( 1 ) ) );
		return querySpec;
	}
}
