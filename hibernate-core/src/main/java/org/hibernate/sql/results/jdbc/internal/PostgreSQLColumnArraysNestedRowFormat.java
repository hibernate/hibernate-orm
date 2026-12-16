package org.hibernate.sql.results.jdbc.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.query.SortDirection;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.results.jdbc.spi.NestedRowFormat;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.SqlTypes;

/**
 * Aggregates the rows as a PostgreSQL record of one array per column:
 * <pre>
 * row(array_agg(b.id order by b.title, b.id, b.author_id),
 *     array_agg(b.title order by b.title, b.id, b.author_id),
 *     array_agg(b.author_id order by b.title, b.id, b.author_id))
 * </pre>
 * received in the binary wire format, in which every array carries the type of its elements,
 * and read as a {@link PostgreSQLColumnArraysResultSet}. PgJDBC must be connected with
 * {@code binaryTransferEnable=2249&prepareThreshold=-1}.
 * <p>
 * PostgreSQL serializes an array of a base type several times faster than an array of records.
 * The n-th row is the n-th element of every array, so every array must have its elements in
 * the same order. Since PostgreSQL 16, aggregates with the same {@code order by} share one sort,
 * but before, each sorts its input itself, and the sort is not stable, so the columns of the row
 * break the ties of the {@code order by}, leaving ties only between equal rows.
 *
 * @since 8.1
 */
public class PostgreSQLColumnArraysNestedRowFormat implements NestedRowFormat {

	public static final PostgreSQLColumnArraysNestedRowFormat INSTANCE = new PostgreSQLColumnArraysNestedRowFormat();

	@Override
	public boolean supportsSqlType(int sqlTypeCode) {
		return PostgreSQLColumnArraysResultSet.supportsSqlType( sqlTypeCode );
	}

	@Override
	public Aggregate aggregate(
			List<Expression> row,
			List<SortSpecification> orderBy,
			SqlAstCreationState creationState) {
		final var bytesType = creationState.getCreationContext().getTypeConfiguration()
				.getBasicTypeRegistry().resolve( byte[].class, SqlTypes.VARBINARY );
		final List<SortSpecification> sorting;
		if ( orderBy.isEmpty() ) {
			// every aggregate receives the rows in the order they are scanned
			sorting = orderBy;
		}
		else {
			sorting = new ArrayList<>( orderBy.size() + row.size() );
			sorting.addAll( orderBy );
			for ( var column : row ) {
				sorting.add( new SortSpecification( column, SortDirection.ASCENDING ) );
			}
		}
		return new ColumnArraysAggregate( new RowOfArrayAggs( row, sorting, bytesType ) );
	}

	private record ColumnArraysAggregate(Expression expression) implements Aggregate {
		@Override
		public ResultSet rows(Object value, int[] columnTypes, Dialect dialect) throws SQLException {
			return new PostgreSQLColumnArraysResultSet(
					(byte[]) value,
					columnTypes,
					dialect.convertsJdbcTemporalsUsingJavaTime()
			);
		}
	}

	/**
	 * Renders {@code row(array_agg(a order by c, a, b), array_agg(b order by c, a, b))}, which is
	 * a record of null arrays for an empty collection.
	 */
	private record RowOfArrayAggs(List<Expression> row, List<SortSpecification> orderBy, JdbcMappingContainer type)
			implements SelfRenderingExpression {
		@Override
		public void renderToSql(SqlAppender sqlAppender, SqlAstTranslator<?> walker, SessionFactoryImplementor sf) {
			sqlAppender.appendSql( "row(" );
			for ( int i = 0; i < row.size(); i++ ) {
				if ( i > 0 ) {
					sqlAppender.appendSql( ',' );
				}
				sqlAppender.appendSql( "array_agg(" );
				row.get( i ).accept( walker );
				if ( !orderBy.isEmpty() ) {
					sqlAppender.appendSql( " order by " );
					for ( int j = 0; j < orderBy.size(); j++ ) {
						if ( j > 0 ) {
							sqlAppender.appendSql( ',' );
						}
						orderBy.get( j ).accept( walker );
					}
				}
				sqlAppender.appendSql( ')' );
			}
			sqlAppender.appendSql( ')' );
		}

		@Override
		public JdbcMappingContainer getExpressionType() {
			return type;
		}
	}
}
