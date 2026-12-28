package org.hibernate.sql.results.jdbc.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.function.json.MariaDBJsonArrayAggFunction;
import org.hibernate.dialect.function.json.MySQLJsonArrayAggFunction;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingOrderedSetAggregateFunctionSqlAstExpression;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JsonNullBehavior;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.results.jdbc.spi.NestedRowFormat;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.format.JsonDocumentItemType;
import org.hibernate.type.format.JsonDocumentReader;
import org.hibernate.type.format.StringJsonDocumentReader;

/**
 * Aggregates the rows as a JSON array of positional JSON arrays:
 * <pre>
 * json_arrayagg(json_array(b.id, b.title, b.author_id null on null))
 * </pre>
 * read as a {@link JsonArrayResultSet}.
 * <p>
 * On MySQL and MariaDB, {@code json_arrayagg} is built on {@code group_concat}, which
 * silently truncates its result to {@code group_concat_max_len}, so the number of rows
 * is aggregated too, and a truncation is detected.
 *
 * @since 8.1
 */
public class JsonNestedRowFormat implements NestedRowFormat {

	public static final JsonNestedRowFormat INSTANCE = new JsonNestedRowFormat();

	@Override
	public boolean supportsSqlType(int sqlTypeCode) {
		return JsonArrayResultSet.supportsSqlType( sqlTypeCode );
	}

	@Override
	public @Nullable Aggregate aggregate(
			List<Expression> row,
			List<SortSpecification> orderBy,
			SqlAstCreationState creationState) {
		final var creationContext = creationState.getCreationContext();
		final var functionRegistry = creationContext.getSqmFunctionRegistry();
		final var typeConfiguration = creationContext.getTypeConfiguration();
		if ( functionRegistry.findFunctionDescriptor( "json_array" ) instanceof FunctionRenderer jsonArray
				&& functionRegistry.findFunctionDescriptor( "json_arrayagg" ) instanceof FunctionRenderer jsonArrayAgg ) {
			final List<SqlAstNode> arguments = new ArrayList<>( row.size() + 1 );
			arguments.addAll( row );
			arguments.add( JsonNullBehavior.NULL );
			final var jsonType = typeConfiguration.getBasicTypeRegistry().resolve( String.class, SqlTypes.JSON );
			final var aggregate = new SelfRenderingOrderedSetAggregateFunctionSqlAstExpression<>(
					"json_arrayagg",
					jsonArrayAgg,
					List.of( new SelfRenderingFunctionSqlAstExpression<>(
							"json_array", jsonArray, arguments, jsonType, jsonType ) ),
					null,
					orderBy,
					jsonType,
					// read the aggregated value as text
					typeConfiguration.getBasicTypeForJavaType( String.class )
			);
			final boolean counted = jsonArrayAgg instanceof MySQLJsonArrayAggFunction
					|| jsonArrayAgg instanceof MariaDBJsonArrayAggFunction;
			return new JsonAggregate( counted ? new Counted( aggregate ) : aggregate, counted );
		}
		else {
			return null;
		}
	}

	/**
	 * Reads {@code [[1,"a",null],[2,"b",3]]}, or {@code [2,[[1,"a",null],[2,"b",3]]]} when the
	 * number of rows is aggregated too.
	 */
	private record JsonAggregate(Expression expression, boolean counted) implements Aggregate {
		@Override
		public ResultSet rows(Object value, int[] columnTypes, Dialect dialect) throws SQLException {
			final var reader = new StringJsonDocumentReader( (String) value );
			final boolean javaTimeCalendar = dialect.convertsJdbcTemporalsUsingJavaTime();
			if ( counted ) {
				expect( reader, JsonDocumentItemType.ARRAY_START );
				expect( reader, JsonDocumentItemType.NUMERIC_VALUE );
				return new CountedJsonArrayResultSet( reader, columnTypes, javaTimeCalendar, reader.getIntegerValue() );
			}
			else {
				return new JsonArrayResultSet( reader, columnTypes, javaTimeCalendar );
			}
		}
	}

	/**
	 * Checks, after the last row, that every row was read.
	 */
	private static class CountedJsonArrayResultSet extends JsonArrayResultSet {
		private final JsonDocumentReader reader;
		private final int count;
		private int read;

		private CountedJsonArrayResultSet(JsonDocumentReader reader, int[] columnTypes, boolean javaTimeCalendar, int count)
				throws SQLException {
			super( reader, columnTypes, javaTimeCalendar );
			this.reader = reader;
			this.count = count;
		}

		@Override
		public boolean next() throws SQLException {
			if ( super.next() ) {
				read++;
				return true;
			}
			else if ( read != count ) {
				throw new SQLException( "Nested rows were truncated, " + read + " of " + count
						+ " rows were read, group_concat_max_len must be increased" );
			}
			else {
				expect( reader, JsonDocumentItemType.ARRAY_END );
				return false;
			}
		}
	}

	private static void expect(JsonDocumentReader reader, JsonDocumentItemType expected) throws SQLException {
		if ( !reader.hasNext() || reader.next() != expected ) {
			// the JSON itself is not part of the message, since it contains the values of every element
			throw new SQLException( "Malformed nested collection, expected " + expected );
		}
	}

	/**
	 * Renders {@code concat('[',count(*),',',aggregate,']')}, that is, {@code [2,[[1,"a"],[2,"b"]]]},
	 * which is null for an empty collection.
	 */
	private record Counted(Expression aggregate) implements SelfRenderingExpression {
		@Override
		public void renderToSql(SqlAppender sqlAppender, SqlAstTranslator<?> walker, SessionFactoryImplementor sf) {
			sqlAppender.appendSql( "concat('[',count(*),','," );
			aggregate.accept( walker );
			sqlAppender.appendSql( ",']')" );
		}

		@Override
		public JdbcMappingContainer getExpressionType() {
			return aggregate.getExpressionType();
		}
	}
}
