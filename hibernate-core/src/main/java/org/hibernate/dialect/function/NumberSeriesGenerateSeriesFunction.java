package org.hibernate.dialect.function;

import jakarta.annotation.Nullable;
import org.hibernate.internal.util.NullnessHelper;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.internal.SelectableMappingImpl;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.sql.ast.spi.query.SetReturningFunctionType;
import org.hibernate.query.sqm.BinaryArithmeticOperator;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.produce.function.SetReturningFunctionTypeResolver;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.expression.NumericTypeCategory;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.DurationUnit;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.QueryTransformer;
import org.hibernate.sql.ast.spi.query.expression.UnparsedNumericLiteral;
import org.hibernate.sql.ast.spi.query.from.FunctionTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateContainer;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;

import static org.hibernate.sql.ast.internal.ColumnQualifierCollectorSqlAstWalker.determineColumnQualifiers;

/**
 * The base for generate_series function implementations that use a static number source.
 */
public abstract class NumberSeriesGenerateSeriesFunction extends GenerateSeriesFunction {

	protected final int maxSeriesSize;

	public NumberSeriesGenerateSeriesFunction(@Nullable String defaultValueColumnName, String defaultIndexSelectionExpression, boolean coerceToTimestamp, TypeConfiguration typeConfiguration, int maxSeriesSize) {
		super( defaultValueColumnName, defaultIndexSelectionExpression, coerceToTimestamp, typeConfiguration );
		this.maxSeriesSize = maxSeriesSize;
	}

	public NumberSeriesGenerateSeriesFunction(SetReturningFunctionTypeResolver setReturningFunctionTypeResolver, BasicType<Duration> durationType, int maxSeriesSize) {
		super( setReturningFunctionTypeResolver, durationType );
		this.maxSeriesSize = maxSeriesSize;
	}

	public NumberSeriesGenerateSeriesFunction(SetReturningFunctionTypeResolver setReturningFunctionTypeResolver, BasicType<Duration> durationType, boolean coerceToTimestamp, int maxSeriesSize) {
		super( setReturningFunctionTypeResolver, durationType, coerceToTimestamp );
		this.maxSeriesSize = maxSeriesSize;
	}

	@Override
	protected abstract void renderGenerateSeries(
			SqlAppender sqlAppender,
			Expression start,
			Expression stop,
			@Nullable Expression step,
			SetReturningFunctionType tupleType,
			String tableIdentifierVariable,
			SqlAstTranslator<?> walker);

	/**
	 * Returns whether a variable (e.g. through values clause) shall be introduced for an expression,
	 * which is passed as argument to the {@code generate_series} function.
	 * A non-lateral variable table cannot see preceding aliases. Keep
	 * correlated expressions in the iteration expression itself.
	 */
	protected static boolean needsVariable(Expression expression) {
		return !( expression instanceof Literal ) && expression.getColumnReference() == null
				&& determineColumnQualifiers( expression ).isEmpty();
	}

	// The select list and the range predicate must compute the same value.
	private static Expression seriesValue(
			Expression start,
			@Nullable Expression step,
			Expression ordinal,
			SqmToSqlAstConverter converter
	) {
		final var integerType = converter.getSqmCreationContext().getNodeBuilder().getIntegerType();
		final var index = new BinaryArithmeticExpression(
				ordinal,
				BinaryArithmeticOperator.SUBTRACT,
				new QueryLiteral<>( 1, integerType ),
				integerType
		);
		return add( start, step == null ? index : multiply( step, index ), converter );
	}

	public static Expression add(Expression left, Expression right, SqmToSqlAstConverter converter) {
		if ( right instanceof org.hibernate.sql.ast.spi.query.expression.Duration duration ) {
			final BasicType<?> nodeType = (BasicType<?>) left.getExpressionType().getSingleJdbcMapping();
			final FunctionRenderer timestampadd = (FunctionRenderer) converter.getCreationContext()
					.getSqmFunctionRegistry().findFunctionDescriptor( "timestampadd" );
			return new SelfRenderingFunctionSqlAstExpression<>(
					"timestampadd",
					timestampadd,
					List.of(
							new DurationUnit( duration.getUnit(), duration.getExpressionType() ),
							duration.getMagnitude(),
							left
					),
					nodeType,
					nodeType
			);
		}
		else {
			return new BinaryArithmeticExpression(
					left,
					BinaryArithmeticOperator.ADD,
					right,
					(BasicValuedMapping) left.getExpressionType()
			);
		}
	}

	public static Expression multiply(Expression left, int multiplier, BasicType<Integer> integerType) {
		return multiply( left, new UnparsedNumericLiteral<>( Integer.toString( multiplier ), NumericTypeCategory.INTEGER, integerType ) );
	}

	public static Expression multiply(Expression left, Expression multiplier) {
		if ( left instanceof org.hibernate.sql.ast.spi.query.expression.Duration duration ) {
			return new org.hibernate.sql.ast.spi.query.expression.Duration(
					multiply( duration.getMagnitude(), multiplier ),
					duration.getUnit(),
					duration.getExpressionType()
			);
		}
		else {
			return new BinaryArithmeticExpression(
					left,
					BinaryArithmeticOperator.MULTIPLY,
					multiplier,
					(BasicValuedMapping) left.getExpressionType()
			);
		}
	}

	static Expression castToTimestamp(SqlAstNode node, SqmToSqlAstConverter converter) {
		final BasicType<?> nodeType = (BasicType<?>) ((Expression) node).getExpressionType().getSingleJdbcMapping();
		final FunctionRenderer cast = (FunctionRenderer)
				converter.getCreationContext().getSqmFunctionRegistry().findFunctionDescriptor( "cast" );
		final BasicType<?> timestampType =
				converter.getCreationContext().getTypeConfiguration()
						.getBasicTypeForJavaType( Timestamp.class );
		return new SelfRenderingFunctionSqlAstExpression(
				"cast",
				cast,
				List.of( node, new CastTarget( timestampType ) ),
				nodeType,
				nodeType
		);
	}

	protected static class NumberSeriesQueryTransformer implements QueryTransformer {

		protected final FunctionTableGroup functionTableGroup;
		protected final TableGroup targetTableGroup;
		protected final String positionColumnName;
		protected final boolean coerceToTimestamp;

		public NumberSeriesQueryTransformer(FunctionTableGroup functionTableGroup, TableGroup targetTableGroup, String positionColumnName, boolean coerceToTimestamp) {
			this.functionTableGroup = functionTableGroup;
			this.targetTableGroup = targetTableGroup;
			this.positionColumnName = positionColumnName;
			this.coerceToTimestamp = coerceToTimestamp;
		}

		@Override
		public QuerySpec transform(CteContainer cteContainer, QuerySpec querySpec, SqmToSqlAstConverter converter) {
			//noinspection unchecked
			final List<SqlAstNode> arguments = (List<SqlAstNode>) functionTableGroup.getPrimaryTableReference()
					.getFunctionExpression()
					.getArguments();
			final JdbcType boundType = ((Expression) arguments.get( 0 )).getExpressionType().getSingleJdbcMapping().getJdbcType();
			final boolean castTimestamp = coerceToTimestamp
					&& (boundType.getDdlTypeCode() == SqlTypes.DATE || boundType.getDdlTypeCode() == SqlTypes.TIME);
			final Expression start = castTimestamp
					? castToTimestamp( arguments.get( 0 ), converter )
					: (Expression) arguments.get( 0 );
			final Expression stop = castTimestamp
					? castToTimestamp( arguments.get( 1 ), converter )
					: (Expression) arguments.get( 1 );
			final Expression explicitStep = arguments.size() > 2
					? (Expression) arguments.get( 2 )
					: null;

			final TableGroup parentTableGroup = querySpec.getFromClause().queryTableGroups(
					tg -> tg.findTableGroupJoin( targetTableGroup ) == null ? null : tg
			);
			final PredicateContainer predicateContainer;
			if ( parentTableGroup != null ) {
				predicateContainer = parentTableGroup.findTableGroupJoin( targetTableGroup );
			}
			else {
				predicateContainer = querySpec;
			}
			final BasicType<Integer> integerType = converter.getSqmCreationContext()
					.getNodeBuilder()
					.getIntegerType();
			final Expression oneBasedOrdinal = new ColumnReference(
					functionTableGroup.getPrimaryTableReference().getIdentificationVariable(),
					positionColumnName,
					false,
					null,
					integerType
			);
			final var nextValue = seriesValue( start, explicitStep, oneBasedOrdinal, converter );

			// Add a predicate to ensure the current value is valid
			if ( explicitStep == null ) {
				// The default step is 1, so just check if value <= stop
				predicateContainer.applyPredicate(
						new ComparisonPredicate(
								nextValue,
								ComparisonOperator.LESS_THAN_OR_EQUAL,
								stop
						)
				);
			}
			else {
				// When start < stop, step must be positive and value is only valid if it's less than or equal to stop
				final BasicType<Boolean> booleanType = converter.getSqmCreationContext()
						.getNodeBuilder()
						.getBooleanType();
				final Predicate positiveProgress = new Junction(
						Junction.Nature.CONJUNCTION,
						List.of(
								new ComparisonPredicate(
										start,
										ComparisonOperator.LESS_THAN,
										stop
								),
								new ComparisonPredicate(
										explicitStep,
										ComparisonOperator.GREATER_THAN,
										multiply( explicitStep, -1, integerType )
								),
								new ComparisonPredicate(
										nextValue,
										ComparisonOperator.LESS_THAN_OR_EQUAL,
										stop
								)
						),
						booleanType
				);
				// When start > stop, step must be negative and value is only valid if it's greater than or equal to stop
				final Predicate negativeProgress = new Junction(
						Junction.Nature.CONJUNCTION,
						List.of(
								new ComparisonPredicate(
										start,
										ComparisonOperator.GREATER_THAN,
										stop
								),
								new ComparisonPredicate(
										explicitStep,
										ComparisonOperator.LESS_THAN,
										multiply( explicitStep, -1, integerType )
								),
								new ComparisonPredicate(
										nextValue,
										ComparisonOperator.GREATER_THAN_OR_EQUAL,
										stop
								)
						),
						booleanType
				);
				final Predicate initialValue = new Junction(
						Junction.Nature.CONJUNCTION,
						List.of(
								new ComparisonPredicate(
										start,
										ComparisonOperator.EQUAL,
										stop
								),
								new ComparisonPredicate(
										oneBasedOrdinal,
										ComparisonOperator.EQUAL,
										new QueryLiteral<>( 1, integerType )
								)
						),
						booleanType
				);
				predicateContainer.applyPredicate(
						new Junction(
								Junction.Nature.DISJUNCTION,
								List.of( positiveProgress, negativeProgress, initialValue ),
								booleanType
						)
				);
			}

			return querySpec;
		}
	}

	protected static class NumberSeriesGenerateSeriesSetReturningFunctionTypeResolver extends GenerateSeriesSetReturningFunctionTypeResolver {

		public NumberSeriesGenerateSeriesSetReturningFunctionTypeResolver(@Nullable String defaultValueColumnName, String defaultIndexSelectionExpression) {
			super( defaultValueColumnName, defaultIndexSelectionExpression );
		}

		@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
		protected SelectableMapping[] resolveIterationVariableBasedFunctionReturnType(
				List<? extends SqlAstNode> arguments,
				String tableIdentifierVariable,
				boolean lateral,
				boolean withOrdinality,
				SqmToSqlAstConverter converter) {
			final Expression start = (Expression) arguments.get( 0 );
			final Expression stop = (Expression) arguments.get( 1 );
			final JdbcMappingContainer expressionType = NullnessHelper.coalesce(
					start.getExpressionType(),
					stop.getExpressionType()
			);
			final Expression explicitStep = arguments.size() > 2
					? (Expression) arguments.get( 2 )
					: null;
			final JdbcMapping type = expressionType.getSingleJdbcMapping();
			if ( type == null ) {
				throw new IllegalArgumentException(
						"Couldn't determine types of arguments to function 'generate_series'" );
			}

			final SelectableMapping indexMapping = withOrdinality ? new SelectableMappingImpl(
					"",
					defaultIndexSelectionExpression,
					new SelectablePath( CollectionPart.Nature.INDEX.getName() ),
					null,
					null,
					null,
					null,
					null,
					null,
					false,
					false,
					false,
					false,
					false,
					false,
					converter.getCreationContext().getTypeConfiguration().getBasicTypeForJavaType( Long.class )
			) : null;

			final var ordinal = new ColumnReference(
					tableIdentifierVariable,
					defaultIndexSelectionExpression,
					false,
					null,
					converter.getSqmCreationContext().getNodeBuilder().getIntegerType()
			);
			final var value = seriesValue(
					argument( start, tableIdentifierVariable, "b" ),
					explicitStep == null ? null : argument( explicitStep, tableIdentifierVariable, "s" ),
					ordinal,
					converter
			);
			final var transformer = SqlColumnTransformer.forRead( value );
			final String elementSelectionExpression = defaultValueColumnName == null
					? tableIdentifierVariable
					: defaultValueColumnName;
			final SelectableMapping elementMapping;
			if ( expressionType instanceof SqlTypedMapping typedMapping ) {
				elementMapping = new SelectableMappingImpl(
						"",
						elementSelectionExpression,
						new SelectablePath( CollectionPart.Nature.ELEMENT.getName() ),
						transformer,
						typedMapping.getLength(),
						typedMapping.getArrayLength(),
						typedMapping.getPrecision(),
						typedMapping.getScale(),
						typedMapping.getTemporalPrecision(),
						typedMapping.isLob(),
						true,
						false,
						false,
						false,
						false,
						type
				);
			}
			else {
				elementMapping = new SelectableMappingImpl(
						"",
						elementSelectionExpression,
						new SelectablePath( CollectionPart.Nature.ELEMENT.getName() ),
						transformer,
						null,
						null,
						null,
						null,
						null,
						false,
						true,
						false,
						false,
						false,
						false,
						type
				);
			}
			final SelectableMapping[] returnType;
			if ( indexMapping == null ) {
				returnType = new SelectableMapping[] {elementMapping};
			}
			else {
				returnType = new SelectableMapping[] {elementMapping, indexMapping};
			}
			return returnType;
		}

		private static Expression argument(Expression expression, String alias, String name) {
			if ( !needsVariable( expression ) ) {
				return expression;
			}
			if ( expression instanceof org.hibernate.sql.ast.spi.query.expression.Duration duration ) {
				final var magnitude = new ColumnReference(
						alias + "_",
						name,
						false,
						null,
						duration.getMagnitude().getExpressionType().getSingleJdbcMapping()
				);
				return new org.hibernate.sql.ast.spi.query.expression.Duration(
						magnitude,
						duration.getUnit(),
						duration.getExpressionType()
				);
			}
			return new ColumnReference(
					alias + "_",
					name,
					false,
					null,
					expression.getExpressionType().getSingleJdbcMapping()
			);
		}
	}
}
