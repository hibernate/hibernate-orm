package org.hibernate.dialect.function.array;

import java.util.Arrays;
import java.util.List;

import org.hibernate.dialect.aggregate.spi.AggregateComponentReadRequest;
import org.hibernate.dialect.function.UnnestSetReturningFunctionTypeResolver;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.internal.SelectableMappingImpl;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.sql.ast.spi.query.SetReturningFunctionType;
import org.hibernate.query.spi.QueryEngine;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.SelfRenderingSqmSetReturningFunction;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.Template;
import org.hibernate.sql.ast.spi.creation.FromClauseAccess;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.NestedColumnReference;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.from.FunctionTableGroup;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateContainer;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * H2 unnest function.
 * <p>
 * H2 does not support "lateral" i.e. the use of a from node within another,
 * but we can apply the same trick that we already applied everywhere else for H2,
 * which is to join a sequence table to emulate array element rows
 * and eliminate non-existing array elements by checking the index against array length.
 * Finally, we rewrite the selection expressions to access the array by joined sequence index.
 */
public class H2UnnestFunction extends UnnestFunction {

	private final int maximumArraySize;

	public H2UnnestFunction(int maximumArraySize) {
		super( new H2UnnestSetReturningFunctionTypeResolver(), false );
		this.maximumArraySize = maximumArraySize;
	}

	@Override
	protected <T> SelfRenderingSqmSetReturningFunction<T> generateSqmSetReturningFunctionExpression(
			List<? extends SqmTypedNode<?>> arguments,
			QueryEngine queryEngine) {
		return new SelfRenderingSqmSetReturningFunction<>(
				this,
				this,
				arguments,
				getArgumentsValidator(),
				getSetReturningTypeResolver(),
				queryEngine.getCriteriaBuilder(),
				getName()
		) {
			@Nonnull
			@Override
			public TableGroup convertToSqlAst(
					@Nonnull NavigablePath navigablePath,
					@Nonnull String identifierVariable,
					boolean lateral,
					boolean canUseInnerJoins,
					boolean withOrdinality,
					@Nonnull SqmToSqlAstConverter walker) {
				// Register a transformer that adds a join predicate "array_length(array) <= index"
				final FunctionTableGroup functionTableGroup = (FunctionTableGroup) super.convertToSqlAst(
						navigablePath,
						identifierVariable,
						lateral,
						canUseInnerJoins,
						withOrdinality,
						walker
				);
				//noinspection unchecked
				final List<SqlAstNode> sqlArguments = (List<SqlAstNode>) functionTableGroup.getPrimaryTableReference()
						.getFunctionExpression()
						.getArguments();
				// Can only do this transformation if the argument is a column reference
				final ColumnReference columnReference = ( (Expression) sqlArguments.get( 0 ) ).getColumnReference();
				if ( columnReference != null ) {
					final String tableQualifier = columnReference.getQualifier();
					// Find the table group which the unnest argument refers to
					final FromClauseAccess fromClauseAccess = walker.getFromClauseAccess();
					final TableGroup sourceTableGroup =
							fromClauseAccess.findTableGroupByIdentificationVariable( tableQualifier );
					if ( sourceTableGroup != null ) {
						// Register a query transformer to register a join predicate
						walker.registerQueryTransformer( (cteContainer, querySpec, converter) -> {
							final TableGroup parentTableGroup = querySpec.getFromClause().queryTableGroups(
									tg -> tg.findTableGroupJoin( functionTableGroup ) == null ? null : tg
							);
							final PredicateContainer predicateContainer;
							final boolean innerJoin;
							if ( parentTableGroup != null ) {
								final var tableGroupJoin = parentTableGroup.findTableGroupJoin( functionTableGroup );
								predicateContainer = tableGroupJoin;
								innerJoin = tableGroupJoin.getJoinType() == SqlAstJoinType.INNER;
							}
							else {
								predicateContainer = querySpec;
								innerJoin = true;
							}
							final BasicType<Integer> integerType = walker.getSqmCreationContext()
									.getNodeBuilder()
									.getIntegerType();
							final Expression lhs = new SelfRenderingExpression() {
								@Override
								public void renderToSql(
										SqlAppender sqlAppender,
										SqlAstTranslator<?> walker,
										SessionFactoryImplementor sessionFactory) {
									sqlAppender.append( "coalesce(array_length(" );
									columnReference.accept( walker );
									sqlAppender.append( "),0)" );
								}

								@Override
								public JdbcMappingContainer getExpressionType() {
									return integerType;
								}
							};
							final Expression rhs = new ColumnReference(
									functionTableGroup.getPrimaryTableReference().getIdentificationVariable(),
									// The default column name for the system_range function
									"x",
									false,
									null,
									integerType
							);
							final var lengthCheck =
									new ComparisonPredicate( lhs, ComparisonOperator.GREATER_THAN_OR_EQUAL, rhs );
							predicateContainer.applyPredicate( lengthCheck );
							// The following is necessary because of https://github.com/h2database/h2database/issues/4364
							if ( innerJoin ) {
								querySpec.applyPredicate( lengthCheck );
							}
							else {
								querySpec.applyPredicate( new Junction(
										Junction.Nature.DISJUNCTION,
										Arrays.asList( lengthCheck, new NullnessPredicate( rhs ) ),
										lengthCheck.getExpressionType()
								) );
							}
							return querySpec;
						} );
					}
				}
				return functionTableGroup;
			}
		};
	}

	@Override
	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	protected void renderJsonTable(
			SqlAppender sqlAppender,
			Expression array,
			BasicPluralType<?, ?> pluralType,
			@Nullable SqlTypedMapping sqlTypedMapping,
			SetReturningFunctionType tupleType,
			String tableIdentifierVariable,
			SqlAstTranslator<?> walker) {
		renderUnnest( sqlAppender, array, pluralType, sqlTypedMapping, tupleType, tableIdentifierVariable, walker );
	}

	@Override
	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	protected void renderUnnest(
			SqlAppender sqlAppender,
			Expression array,
			BasicPluralType<?, ?> pluralType,
			@Nullable SqlTypedMapping sqlTypedMapping,
			SetReturningFunctionType tupleType,
			String tableIdentifierVariable,
			SqlAstTranslator<?> walker) {
		final ColumnReference columnReference = array.getColumnReference();
		if ( columnReference != null ) {
			sqlAppender.append( "system_range(1," );
			sqlAppender.append( Integer.toString( maximumArraySize ) );
			sqlAppender.append( ")" );
		}
		else {
			super.renderUnnest( sqlAppender, array, pluralType, sqlTypedMapping, tupleType, tableIdentifierVariable, walker );
		}
	}

	@org.hibernate.Internal
	private static class H2UnnestSetReturningFunctionTypeResolver extends UnnestSetReturningFunctionTypeResolver {

		public H2UnnestSetReturningFunctionTypeResolver() {
			// c1 is the default column name for the "unnest()" function
			super( "c1", "nord" );
		}

		@Override
		public SelectableMapping[] resolveFunctionReturnType(
				List<? extends SqlAstNode> arguments,
				String tableIdentifierVariable,
				boolean lateral,
				boolean withOrdinality,
				SqmToSqlAstConverter converter) {
			final Expression expression = (Expression) arguments.get( 0 );
			final JdbcMappingContainer expressionType = expression.getExpressionType();
			if ( expressionType == null ) {
				throw new IllegalArgumentException( "Couldn't determine array type of argument to function 'unnest'" );
			}
			if ( !( expressionType.getSingleJdbcMapping() instanceof BasicPluralType<?,?> pluralType ) ) {
				throw new IllegalArgumentException( "Argument passed to function 'unnest' is not a BasicPluralType. Found: " + expressionType );
			}

			final SelectableMapping indexMapping = withOrdinality ? new SelectableMappingImpl(
					"",
					expression.getColumnReference() != null ? "x" : defaultIndexSelectionExpression,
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

			final var elementType = pluralType.getElementType();
			final var array = expression.getColumnReference();
			// A lateral unnest joins system_range(), whose x column indexes the source array.
			final var element = array == null ? null : SqlColumnTransformer.readExpression(
					Template.TEMPLATE + "[" + tableIdentifierVariable + ".x]",
					array,
					elementType
			);
			final SelectableMapping[] returnType;
			if ( elementType.getJdbcType() instanceof AggregateJdbcType aggregateJdbcType
					&& aggregateJdbcType.getEmbeddableMappingType() != null ) {
				if ( element == null ) {
					throw new IllegalArgumentException( "Argument passed to function 'unnest' is not a column reference, but an aggregate type, which is not yet supported." );
				}
				final var embeddableMappingType = aggregateJdbcType.getEmbeddableMappingType();
				final int jdbcValueCount = embeddableMappingType.getJdbcValueCount();
				returnType = new SelectableMapping[jdbcValueCount + (indexMapping == null ? 0 : 1)];
				for ( int i = 0; i < jdbcValueCount; i++ ) {
					final SelectableMapping selectableMapping = embeddableMappingType.getJdbcValueSelectable( i );
					final var component = new NestedColumnReference( element, selectableMapping );
					returnType[i] = new SelectableMappingImpl(
							selectableMapping.getContainingTableExpression(),
							selectableMapping.getSelectablePath().getSelectableName(),
							new SelectablePath( selectableMapping.getSelectablePath().getSelectableName() ),
							SqlColumnTransformer.forRead( component ),
							selectableMapping.getLength(),
							selectableMapping.getArrayLength(),
							selectableMapping.getPrecision(),
							selectableMapping.getScale(),
							selectableMapping.getTemporalPrecision(),
							selectableMapping.isLob(),
							true,
							false,
							false,
							false,
							selectableMapping.isFormula(),
							selectableMapping.getJdbcMapping()
					);
				}
				if ( indexMapping != null ) {
					returnType[jdbcValueCount] = indexMapping;
				}
			}
			else {
				final var type = expressionType instanceof SqlTypedMapping typed ? typed : null;
				final var elementMappingType = type == null
						? new SqlTypedMappingImpl( elementType )
						: new SqlTypedMappingImpl(
								type.getLength(),
								type.getPrecision(),
								type.getScale(),
								type.getTemporalPrecision(),
								elementType
						);
				final int sqlType = pluralType.getJdbcType().getDefaultSqlTypeCode();
				final Expression read;
				if ( element != null && ( sqlType == SqlTypes.JSON_ARRAY || sqlType == SqlTypes.XML_ARRAY ) ) {
					final var context = converter.getCreationContext();
					final var aggregateSupport = context.getDialect().getAggregateSupport();
					final var template = aggregateSupport.aggregateComponentCustomReadExpression(
							new AggregateComponentReadRequest(
									"",
									"",
									"",
									Template.TEMPLATE,
									sqlType,
									elementMappingType,
									context.getTypeConfiguration()
							)
					);
					read = SqlColumnTransformer.readExpression( template, element, elementType );
				}
				else {
					read = element;
				}
				final var elementMapping = new SelectableMappingImpl(
						"",
						array == null ? defaultBasicArrayColumnName : array.getColumnExpression(),
						new SelectablePath( CollectionPart.Nature.ELEMENT.getName() ),
						read == null ? null : SqlColumnTransformer.forRead( read ),
						elementMappingType.getLength(),
						type == null ? null : type.getArrayLength(),
						elementMappingType.getPrecision(),
						elementMappingType.getScale(),
						elementMappingType.getTemporalPrecision(),
						type != null && type.isLob(),
						true,
						false,
						false,
						false,
						false,
						elementType
				);
				if ( indexMapping == null ) {
					returnType = new SelectableMapping[]{ elementMapping };
				}
				else {
					returnType = new SelectableMapping[] {elementMapping, indexMapping};
				}
			}
			return returnType;
		}
	}
}
