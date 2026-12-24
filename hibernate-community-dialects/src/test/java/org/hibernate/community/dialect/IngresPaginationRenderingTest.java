package org.hibernate.community.dialect;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseConstant;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@JiraKey("HHH-17366")
class IngresPaginationRenderingTest {
	@ParameterizedTest
	@CsvSource({ "2, 3", "5, 7" })
	void rendersOffsetAndFetchAsLiterals(int offset, int limit) {
		assertPagination( offset, limit );
	}

	@Test
	void retainsLegacyFirstRendering() {
		final var sql = render( DatabaseVersion.make( 9, 2 ), 0, 3 );
		assertThat( sql ).contains( "first ?", "where x.a=?" );
	}

	private static void assertPagination(int offset, int limit) {
		final var sql = render( DatabaseVersion.make( 11, 2 ), offset, limit );
		assertThat( sql ).contains( "where x.a=?", "offset " + offset, limit + " rows only" );
		assertThat( sql.chars().filter( c -> c == '?' ).count() ).isEqualTo( 1 );
	}

	private static String render(DatabaseVersion version, int offset, int limit) {
		final var dialect = new IngresDialect( version );
		final var factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );
		final var types = new TypeConfiguration();
		final var integerType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );
		when( factory.getTypeConfiguration() ).thenReturn( types );
		when( factory.getJdbcServices().getDialect() ).thenReturn( dialect );
		when( factory.getJdbcServices().getParameterMarkerStrategy() )
				.thenReturn( ParameterMarkerStrategyStandard.INSTANCE );
		when( factory.getJdbcSelectWithActionsBuilder() ).thenAnswer( invocation -> new JdbcSelectWithActions.Builder() );
		final var table = new NamedTableReference( "t", "x" );
		final var column = new ColumnReference( table, "a", integerType );
		final var parameter = new JdbcParameterImpl( integerType );
		final var query = new QuerySpec( true );
		query.getFromClause().addRoot( new StandardTableGroup(
				true, new NavigablePath( "T" ), mock( TableGroupProducer.class ), "x", table,
				new SqlAliasBaseConstant( "x" ), factory ) );
		query.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, column ) );
		query.applyPredicate( new ComparisonPredicate( column, ComparisonOperator.EQUAL, parameter ) );
		final var bindings = new JdbcParameterBindingsImpl( 1 );
		bindings.addBinding( parameter, new JdbcParameterBindingImpl( integerType, 9 ) );
		final var options = new QueryOptionsImpl();
		options.getLimit().setFirstRow( offset );
		options.getLimit().setMaxRows( limit );
		return dialect.getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( factory, new SelectStatement( query ) ) )
				.translate( bindings, options )
				.getSqlString();
	}
}
