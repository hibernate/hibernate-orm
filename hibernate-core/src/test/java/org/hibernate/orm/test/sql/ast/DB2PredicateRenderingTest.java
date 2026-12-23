package org.hibernate.orm.test.sql.ast;

import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.DB2iDialect;
import org.hibernate.dialect.DB2zDialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.sql.ast.internal.DB2iSqlAstTranslator;
import org.hibernate.dialect.sql.ast.internal.DB2zSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.DB2SqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseConstant;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@JiraKey( "HHH-20843" )
class DB2PredicateRenderingTest {
	@Test
	void db2zEmulatesSelectedPredicate() {
		final var dialect = new DB2zDialect();
		final var translator = new DB2zSqlAstTranslator<JdbcSelect>( request( dialect ), dialect.getVersion() );

		assertEmulated( translator );
	}

	@Test
	void db2iEmulatesSelectedPredicate() {
		final var dialect = new DB2iDialect();
		final var translator = new DB2iSqlAstTranslator<JdbcSelect>( request( dialect ), dialect.getVersion() );

		assertEmulated( translator );
	}

	@Test
	void db2LuwRendersNativePredicate() {
		final var translator = new DB2SqlAstTranslator<JdbcSelect>( request( new DB2Dialect() ) );

		assertThat( sql( translator ) ).startsWith( "selectcount(*)>0from" )
				.endsWith( "wherew.id>0" );
	}

	private static void assertEmulated(DB2SqlAstTranslator<JdbcSelect> translator) {
		assertThat( sql( translator ) ).startsWith( "selectcasewhencount(*)>0then1else0endfrom" )
				.endsWith( "wherew.id>0" );
	}

	private static String sql(DB2SqlAstTranslator<JdbcSelect> translator) {
		return translator.translate( null, new QueryOptionsImpl() ).getSqlString().replaceAll( "\\s+", "" );
	}

	private static SqlAstTranslationRequest.Select request(Dialect dialect) {
		final var factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );
		final var types = new TypeConfiguration();
		when( factory.getTypeConfiguration() ).thenReturn( types );
		when( factory.getJdbcServices().getDialect() ).thenReturn( dialect );
		when( factory.getJdbcSelectWithActionsBuilder() ).thenAnswer( invocation -> new JdbcSelectWithActions.Builder() );
		final var longType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.LONG );
		final var booleanType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.BOOLEAN );
		final var zero = new QueryLiteral<>( 0L, longType );

		final var query = new QuerySpec( true );
		query.getFromClause().addRoot( new StandardTableGroup(
				true, new NavigablePath( "work_item" ), mock( TableGroupProducer.class ), "w",
				new NamedTableReference( "work_item", "w" ), new SqlAliasBaseConstant( "w" ), factory ) );
		query.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, new ComparisonPredicate(
				new SelfRenderingSqlFragmentExpression( "count(*)", longType ),
				ComparisonOperator.GREATER_THAN, zero, booleanType ) ) );
		query.applyPredicate( new ComparisonPredicate( new SelfRenderingSqlFragmentExpression( "w.id", longType ),
				ComparisonOperator.GREATER_THAN, zero, booleanType ) );
		return new SqlAstTranslationRequest.Select( factory, new SelectStatement( query ) );
	}
}
