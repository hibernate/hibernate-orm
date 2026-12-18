package org.hibernate.orm.test.sql.ast;

import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.query.sqm.BinaryArithmeticOperator;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.transform.DerivedTableProjection;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.java.LongJavaType;
import org.hibernate.type.spi.TypeConfiguration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DerivedTableProjectionTest {
	private static final TypeConfiguration TYPES = new TypeConfiguration();
	private static final BasicType<Integer> INTEGER = TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );
	private static final BasicType<Long> LONG = TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.LONG );

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void sharesColumnProjectionAcrossJdbcMappings() {
		final var projection = new DerivedTableProjection( "d" );
		final var integerColumn = new ColumnReference( "t", "id", false, null, INTEGER );
		final var longColumn = new ColumnReference( "t", "id", false, null, LONG );
		final var exposed = projection.projectColumn( integerColumn );
		assertThat( projection.projectColumn( longColumn ) ).isSameAs( exposed );

		final var rewriter = new DerivedTableProjection.Rewriter( projection );
		final var rewrittenInteger = (ColumnReference) rewriter.rewrite( integerColumn );
		final var rewrittenLong = (ColumnReference) rewriter.rewrite( longColumn );
		assertThat( rewrittenInteger.getQualifier() ).isEqualTo( "d" );
		assertThat( rewrittenLong.getQualifier() ).isEqualTo( rewrittenInteger.getQualifier() );
		assertThat( rewrittenLong.getColumnExpression() ).isEqualTo( rewrittenInteger.getColumnExpression() );
		assertThat( rewrittenInteger.getJdbcMapping() ).isSameAs( INTEGER );
		assertThat( rewrittenLong.getJdbcMapping() ).isSameAs( LONG );
		assertThat( projection.size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void distinguishesColumnFromFormulaWithSameSql() {
		final var projection = new DerivedTableProjection( "d" );
		final var column = new ColumnReference( "t", "id", false, null, INTEGER );
		final var formula = new ColumnReference( "t", "t.id", true, null, INTEGER );
		final var projectedColumn = projection.projectColumn( column );
		final var projectedFormula = projection.projectColumn( formula );
		assertThat( projectedFormula.reference() ).isNotEqualTo( projectedColumn.reference() );
		assertThat( projectedFormula.selection().getExpression() ).isSameAs( formula );
		assertThat( projection.size() ).isEqualTo( 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void distinguishesRawColumnsFromCustomReads() {
		final var projection = new DerivedTableProjection( "d" );
		final var raw = new ColumnReference( "t", "amount", false, null, INTEGER );
		final var transformer = SqlColumnTransformer.forRead( "t.amount / 100" );
		final var transformed = new ColumnReference( "t", "amount", false, transformer, INTEGER );
		final var rawProjection = projection.projectColumn( raw );
		final var transformedProjection = projection.projectColumn( transformed );
		assertThat( transformedProjection.reference() ).isNotEqualTo( rawProjection.reference() );
		assertThat( transformedProjection.selection().getExpression() ).isSameAs( transformed );
		assertThat( transformedProjection.reference().getValueTransformer() ).isNull();
	}

	@Test
	void projectsWholeExpressionsWithoutCombiningSeparateOccurrences() {
		final var projection = new DerivedTableProjection( "d" );
		final var column = new ColumnReference( "t", "amount", false, null, INTEGER );
		final var first = new BinaryArithmeticExpression(
				column,
				BinaryArithmeticOperator.ADD,
				new QueryLiteral<>( 1, INTEGER ),
				INTEGER
		);
		final var second = new BinaryArithmeticExpression(
				column,
				BinaryArithmeticOperator.ADD,
				new QueryLiteral<>( 1, INTEGER ),
				INTEGER
		);
		final var firstProjection = projection.projectExpression( first, "computed" );
		assertThat( projection.projectExpression( first, "computed" ) ).isSameAs( firstProjection );
		final var secondProjection = projection.projectExpression( second, "computed" );
		assertThat( secondProjection.reference() ).isNotEqualTo( firstProjection.reference() );
		final var rewriter = new DerivedTableProjection.Rewriter( projection );
		assertThat( rewriter.rewrite( first ) ).isSameAs( firstProjection.reference() );
		assertThat( rewriter.rewrite( second ) ).isSameAs( secondProjection.reference() );
		assertThat( rewriter.rewrite( column ) ).isSameAs( column );
	}

	@Test
	void keepsSelectionPositionsAndExtractorsWhenRewritingOrderBy() {
		final var projection = new DerivedTableProjection( "d" );
		final var column = new ColumnReference( "t", "id", false, null, INTEGER );
		projection.projectColumn( column );
		final var original = new SqlSelectionImpl( 3, 7, LongJavaType.INSTANCE, column, true );
		final var rewriter = new DerivedTableProjection.Rewriter( projection );
		final var rewritten = rewriter.rewriteSelection( original );
		assertThat( rewritten.getJdbcResultSetIndex() ).isEqualTo( 3 );
		assertThat( rewritten.getValuesArrayPosition() ).isEqualTo( 7 );
		assertThat( rewritten.isVirtual() ).isTrue();
		assertThat( rewritten.getJdbcValueExtractor() ).isSameAs( original.getJdbcValueExtractor() );
		assertThat( rewritten.getJdbcJavaType() ).isSameAs( LongJavaType.INSTANCE );
		final var order = (SqlSelectionExpression) rewriter.rewrite( new SqlSelectionExpression( original ) );
		assertThat( order.getSelection() ).isSameAs( rewritten );

		final var identifier = new ResultRowIdentifierSelection( 4, 8, column, INTEGER );
		assertThat( rewriter.rewriteSelection( identifier ).isResultRowIdentifier() ).isTrue();
	}

	@Test
	void keepsNamesAndPositionsAlignedAcrossQueryLayers() {
		final var projection = new DerivedTableProjection( "d" );
		final var column = new ColumnReference( "t", "id", false, null, INTEGER );
		projection.projectColumn( column );
		projection.projectExpression( new QueryLiteral<>( 1, INTEGER ), "hibernate_col_0" );
		final var inner = new SelectClause();
		projection.applySelections( inner );
		final var names = projection.getColumnNames();
		final var outer = new SelectClause();
		projection.selectColumns( outer );
		final var identifier = projection.append( column, "hibernate_col_0" );
		outer.addSqlSelection( identifier.selection() );

		assertThat( names ).containsExactly( "hibernate_col_0", "hibernate_col_0_" );
		assertThat( inner.getSqlSelections() ).hasSize( 2 );
		assertThat( projection.getColumnNames() )
				.containsExactly( "hibernate_col_0", "hibernate_col_0_", "hibernate_col_0__" );
		assertThat( outer.getSqlSelections() ).hasSize( 3 );
		for ( int i = 0; i < outer.getSqlSelections().size(); i++ ) {
			assertThat( outer.getSqlSelections().get( i ).getValuesArrayPosition() ).isEqualTo( i );
			assertThat( outer.getSqlSelections().get( i ).getJdbcResultSetIndex() ).isEqualTo( i + 1 );
		}
		assertThat( new DerivedTableProjection.Rewriter( projection ).rewrite( column ) )
				.isSameAs( projection.get( 0 ).reference() );
	}
}
