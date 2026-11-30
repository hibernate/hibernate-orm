package org.hibernate.orm.test.sql.ast;

import java.util.List;

import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.sql.ast.internal.SQLServerSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.SortDirection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@JiraKey("HHH-21320")
class SQLServerSetOperationPaginationTest {

	private final TypeConfiguration types = new TypeConfiguration();

	@ParameterizedTest
	@EnumSource(value = SetOperator.class, names = { "UNION", "UNION_ALL", "INTERSECT", "EXCEPT" })
	void unorderedSetOperation(SetOperator operator) {
		final var group = queryGroup( true, operator );
		assertThat( translate( group, null, 1 ) )
				.contains( "order by 1 offset 0 rows fetch first ? rows only" )
				.doesNotContain( "order by (select 0)" );
		assertThat( translate( group, 1, 1 ) )
				.contains( "order by 1 offset ? rows fetch first ? rows only" );
		assertThat( translate( group, 1, null ) )
				.contains( "order by 1 offset ? rows" )
				.doesNotContain( "fetch first" );
	}

	@Test
	void nestedUnorderedUnion() {
		final var nested = queryGroup( false, SetOperator.UNION_ALL );
		nested.setOffsetClauseExpression( literal( 1 ) );
		nested.setFetchClauseExpression( literal( 1 ), FetchClauseType.ROWS_ONLY );
		final var group = new QueryGroup( true, SetOperator.UNION_ALL, List.of( nested, querySpec( false ) ) );
		assertThat( translate( group, null, 1 ) )
				.contains( "order by 1 offset 1 rows fetch first 1 rows only" )
				.contains( "order by 1 offset 0 rows fetch first ? rows only" )
				.doesNotContain( "order by (select 0)" );
	}

	@Test
	void explicitOrdering() {
		final var group = queryGroup( true, SetOperator.UNION_ALL );
		group.addSortSpecification( new SortSpecification(
				new SqlSelectionExpression( group.getFirstQuerySpec().getSelectClause().getSqlSelections().get( 0 ) ),
				SortDirection.DESCENDING ) );
		assertThat( translate( group, null, 1 ) )
				.contains( "order by 1 desc offset 0 rows fetch first ? rows only" );
	}

	@Test
	void ordinaryQueryKeepsConstantOrdering() {
		assertThat( translate( querySpec( true ), 1, 1 ) )
				.contains( "order by (select 0) offset ? rows fetch first ? rows only" );
	}

	@Test
	void windowEmulationKeepsConstantOrdering() {
		final var group = queryGroup( true, SetOperator.UNION_ALL );
		group.setFetchClauseExpression( literal( 50 ), FetchClauseType.PERCENT_ONLY );
		assertThat( translate( group, null, null ) )
				.contains( "row_number() over(order by (select 0))" )
				.doesNotContain( "over(order by 1)" );
	}

	private QueryGroup queryGroup(boolean root, SetOperator operator) {
		return new QueryGroup( root, operator, List.of( querySpec( false ), querySpec( false ) ) );
	}

	private QuerySpec querySpec(boolean root) {
		final var querySpec = new QuerySpec( root );
		querySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, literal( 1 ) ) );
		return querySpec;
	}

	private QueryLiteral<Integer> literal(int value) {
		return new QueryLiteral<>( value, types.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER ) );
	}

	private String translate(QueryPart queryPart, Integer offset, Integer limit) {
		final var factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );
		when( factory.getTypeConfiguration() ).thenReturn( types );
		when( factory.getJdbcServices().getDialect() ).thenReturn( new SQLServerDialect() );
		when( factory.getJdbcServices().getParameterMarkerStrategy() ).thenReturn( ParameterMarkerStrategyStandard.INSTANCE );
		when( factory.getJdbcSelectWithActionsBuilder() ).thenAnswer( invocation -> new JdbcSelectWithActions.Builder() );
		final var options = new QueryOptionsImpl();
		options.getLimit().setFirstRow( offset );
		options.getLimit().setMaxRows( limit );
		return new SQLServerSqlAstTranslator<>(
				new SqlAstTranslationRequest.Select( factory, new SelectStatement( queryPart ) ) )
				.translate( null, options ).getSqlString();
	}
}
