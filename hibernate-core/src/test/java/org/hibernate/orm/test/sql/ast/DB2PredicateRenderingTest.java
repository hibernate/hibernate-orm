package org.hibernate.orm.test.sql.ast;

import org.hibernate.boot.model.TypeContributions;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.DB2iDialect;
import org.hibernate.dialect.DB2zDialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.DatabaseVersion;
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
import org.hibernate.sql.ast.spi.query.predicate.BooleanExpressionPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ThruthnessPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.SqlTypes;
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
		final var dialect = new DB2iDialect( DatabaseVersion.make( 7, 4 ) );
		final var translator = new DB2iSqlAstTranslator<JdbcSelect>( request( dialect ), dialect.getVersion() );

		assertEmulated( translator );
	}

	@Test
	void db2i75RendersNativePredicate() {
		final var dialect = new DB2iDialect( DatabaseVersion.make( 7, 5 ) );
		final var translator = new DB2iSqlAstTranslator<JdbcSelect>( request( dialect ), dialect.getVersion() );

		assertThat( sql( translator ) ).startsWith( "selectcount(*)>0from" )
				.endsWith( "wherew.id>0" );
	}

	@Test
	void db2zEmulatesBooleanWhereExpression() {
		final var dialect = new DB2zDialect();
		assertThat( sql( new DB2zSqlAstTranslator<>( request( dialect, false ), dialect.getVersion() ) ) )
				.endsWith( "where(w.active=1)" );
		assertThat( sql( new DB2zSqlAstTranslator<>( request( dialect, true ), dialect.getVersion() ) ) )
				.endsWith( "where(w.active=0)" );
	}

	@Test
	void db2iPreservesNativeBooleanWhereExpressionOnlyOn75AndLater() {
		final var legacy = new DB2iDialect( DatabaseVersion.make( 7, 4 ) );
		final var modern = new DB2iDialect( DatabaseVersion.make( 7, 5 ) );
		assertThat( sql( new DB2iSqlAstTranslator<>( request( legacy, false ), legacy.getVersion() ) ) )
				.endsWith( "where(w.active=1)" );
		assertThat( sql( new DB2iSqlAstTranslator<>( request( legacy, true ), legacy.getVersion() ) ) )
				.endsWith( "where(w.active=0)" );
		assertThat( sql( new DB2iSqlAstTranslator<>( request( modern, false ), modern.getVersion() ) ) )
				.endsWith( "wherew.active" );
		assertThat( sql( new DB2iSqlAstTranslator<>( request( modern, true ), modern.getVersion() ) ) )
				.endsWith( "wherenot(w.active)" );
	}

	@Test
	void db2LuwRendersNativePredicate() {
		final var translator = new DB2SqlAstTranslator<JdbcSelect>( request( new DB2Dialect() ) );

		assertThat( sql( translator ) ).startsWith( "selectcount(*)>0from" )
				.endsWith( "wherew.id>0" );
	}

	@Test
	void legacyTruthnessIncludesNullInNegatedCase() {
		final var z = new DB2zDialect();
		final var i = new DB2iDialect( DatabaseVersion.make( 7, 4 ) );
		final var modern = new DB2iDialect( DatabaseVersion.make( 7, 5 ) );
		assertThat( sql( new DB2zSqlAstTranslator<>( request( z, false, true ), z.getVersion() ) ) )
				.endsWith( "where(casew.activewhen1then1when0then0else0end=1)" );
		assertThat( sql( new DB2zSqlAstTranslator<>( request( z, true, true ), z.getVersion() ) ) )
				.endsWith( "where(casew.activewhen1then0when0then1else1end=1)" );
		assertThat( sql( new DB2iSqlAstTranslator<>( request( i, true, false ), i.getVersion() ) ) )
				.endsWith( "where(casew.activewhen0then0when1then1else1end=1)" );
		assertThat( sql( new DB2iSqlAstTranslator<>( request( modern, true, true ), modern.getVersion() ) ) )
				.endsWith( "wherew.activeisnottrue" );
	}

	@Test
	void booleanTypesMatchNativeSupport() {
		assertBooleanTypes( new DB2zDialect(), SqlTypes.SMALLINT, "smallint" );
		assertBooleanTypes( new DB2iDialect( DatabaseVersion.make( 7, 4 ) ), SqlTypes.SMALLINT, "smallint" );
		assertBooleanTypes( new DB2iDialect( DatabaseVersion.make( 7, 5 ) ), SqlTypes.BOOLEAN, "boolean" );
		assertBooleanTypes( new DB2Dialect(), SqlTypes.BOOLEAN, "boolean" );
	}

	private static void assertBooleanTypes(Dialect dialect, int jdbcType, String ddlType) {
		final var types = new TypeConfiguration();
		final var contributions = mock( TypeContributions.class );
		when( contributions.getTypeConfiguration() ).thenReturn( types );
		dialect.contributeTypes( contributions, null );
		assertThat( types.getJdbcTypeRegistry().getDescriptor( SqlTypes.BOOLEAN ).getJdbcTypeCode() )
				.isEqualTo( jdbcType );
		assertThat( types.getDdlTypeRegistry().getDescriptor( SqlTypes.BOOLEAN ).getRawTypeNames() )
				.contains( ddlType );
	}

	private static void assertEmulated(DB2SqlAstTranslator<JdbcSelect> translator) {
		assertThat( sql( translator ) ).startsWith( "selectcasewhencount(*)>0then1else0endfrom" )
				.endsWith( "wherew.id>0" );
	}

	private static String sql(DB2SqlAstTranslator<JdbcSelect> translator) {
		return translator.translate( null, new QueryOptionsImpl() ).getSqlString().replaceAll( "\\s+", "" );
	}

	private static SqlAstTranslationRequest.Select request(Dialect dialect) {
		return request( dialect, null );
	}

	private static SqlAstTranslationRequest.Select request(Dialect dialect, Boolean negated) {
		return request( dialect, negated, null );
	}

	private static SqlAstTranslationRequest.Select request(Dialect dialect, Boolean negated, Boolean truthness) {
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
		if ( negated == null ) {
			query.applyPredicate( new ComparisonPredicate( new SelfRenderingSqlFragmentExpression( "w.id", longType ),
					ComparisonOperator.GREATER_THAN, zero, booleanType ) );
		}
		else if ( truthness != null ) {
			query.applyPredicate( new ThruthnessPredicate(
					new SelfRenderingSqlFragmentExpression( "w.active", booleanType ), truthness, negated, booleanType ) );
		}
		else {
			query.applyPredicate( new BooleanExpressionPredicate(
					new SelfRenderingSqlFragmentExpression( "w.active", booleanType ), negated, booleanType ) );
		}
		return new SqlAstTranslationRequest.Select( factory, new SelectStatement( query ) );
	}
}
