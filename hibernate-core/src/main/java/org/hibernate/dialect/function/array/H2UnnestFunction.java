package org.hibernate.dialect.function.array;

import java.util.Arrays;
import java.util.List;

import org.hibernate.dialect.aggregate.spi.AggregateSupport;
import org.hibernate.dialect.aggregate.spi.AggregateComponentReadRequest;
import org.hibernate.dialect.function.UnnestSetReturningFunctionTypeResolver;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.internal.SelectableMappingImpl;
import org.hibernate.metamodel.mapping.internal.SqlColumnTransformer;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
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
import org.hibernate.type.descriptor.sql.DdlType;
import org.hibernate.type.spi.TypeConfiguration;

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
					null,
					false,
					false,
					false,
					false,
					false,
					false,
					converter.getCreationContext().getTypeConfiguration().getBasicTypeForJavaType( Long.class )
			) : null;

			final BasicType<?> elementType = pluralType.getElementType();
			final SelectableMapping[] returnType;
			if ( elementType.getJdbcType() instanceof AggregateJdbcType aggregateJdbcType
					&& aggregateJdbcType.getEmbeddableMappingType() != null ) {
				final ColumnReference arrayColumnReference = expression.getColumnReference();
				if ( arrayColumnReference == null ) {
					throw new IllegalArgumentException( "Argument passed to function 'unnest' is not a column reference, but an aggregate type, which is not yet supported." );
				}
				// For column references we render an emulation through system_range(),
				// so we need to render an array access to get to the element
				final String elementReadExpression = arrayColumnReference.getExpressionText() + "[" + Template.TEMPLATE + ".x]";
				final EmbeddableMappingType embeddableMappingType = aggregateJdbcType.getEmbeddableMappingType();
				final int jdbcValueCount = embeddableMappingType.getJdbcValueCount();
				returnType = new SelectableMapping[jdbcValueCount + (indexMapping == null ? 0 : 1)];
				for ( int i = 0; i < jdbcValueCount; i++ ) {
					final SelectableMapping selectableMapping = embeddableMappingType.getJdbcValueSelectable( i );
					// The array expression has to be replaced with the actual array_get read expression in this emulation
					final var customReadExpression = new ColumnReference( elementReadExpression, selectableMapping )
							.getExpressionText();
					returnType[i] = new SelectableMappingImpl(
							selectableMapping.getContainingTableExpression(),
							selectableMapping.getSelectablePath().getSelectableName(),
							new SelectablePath( selectableMapping.getSelectablePath().getSelectableName() ),
							SqlColumnTransformer.forRead( customReadExpression ),
							selectableMapping.getWriteExpression(),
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
				final String elementSelectionExpression;
				final String elementReadExpression;
				final ColumnReference columnReference = expression.getColumnReference();
				if ( columnReference != null ) {
					// For column references we render an emulation through system_range(),
					// so we need to render an array access to get to the element
					elementSelectionExpression = columnReference.getColumnExpression();
					elementReadExpression = columnReference.getExpressionText() + "[" + Template.TEMPLATE + ".x]";
				}
				else {
					elementSelectionExpression = defaultBasicArrayColumnName;
					elementReadExpression = null;
				}
				final TypeConfiguration typeConfiguration = converter.getCreationContext().getTypeConfiguration();
				final DdlType ddlType = typeConfiguration.getDdlTypeRegistry()
						.getDescriptor( elementType.getJdbcType().getDefaultSqlTypeCode() );
				final AggregateSupport aggregateSupport =
						converter.getCreationContext().getDialect().getAggregateSupport();
				final SelectableMapping elementMapping;
				final int pluralSqlTypeCode = pluralType.getJdbcType().getDefaultSqlTypeCode();
				if ( expressionType instanceof SqlTypedMapping typedMapping ) {
					final String columnTypeName = ddlType.getTypeName(
							new Size(
									typedMapping.getPrecision(),
									typedMapping.getScale(),
									typedMapping.getLength()
							),
							elementType,
							typeConfiguration.getDdlTypeRegistry()
					);
					final String readExpression;
					if ( pluralSqlTypeCode == SqlTypes.JSON_ARRAY || pluralSqlTypeCode == SqlTypes.XML_ARRAY ) {
						readExpression = aggregateSupport.aggregateComponentCustomReadExpression(
								new AggregateComponentReadRequest(
										"",
										"",
										"",
										elementReadExpression,
										pluralSqlTypeCode,
										new SqlTypedMappingImpl(
												typedMapping.getLength(),
												null,
												typedMapping.getPrecision(),
												typedMapping.getScale(),
												typedMapping.getTemporalPrecision(),
												elementType
										),
										typeConfiguration
								)
						);
					}
					else {
						readExpression = elementReadExpression;
					}
					elementMapping = new SelectableMappingImpl(
							"",
							elementSelectionExpression,
							new SelectablePath( CollectionPart.Nature.ELEMENT.getName() ),
							SqlColumnTransformer.forRead( readExpression ),
							null,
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
							elementType
					);
				}
				else {
					final String columnTypeName = ddlType.getTypeName(
							Size.nil(),
							elementType,
							typeConfiguration.getDdlTypeRegistry()
					);
					final String readExpression;
					if ( pluralSqlTypeCode == SqlTypes.JSON_ARRAY || pluralSqlTypeCode == SqlTypes.XML_ARRAY ) {
						readExpression = aggregateSupport.aggregateComponentCustomReadExpression(
								new AggregateComponentReadRequest(
										"",
										"",
										"",
										elementReadExpression,
										pluralSqlTypeCode,
										new SqlTypedMappingImpl(
												null,
												null,
												null,
												null,
												null,
												elementType
										),
										typeConfiguration
								)
						);
					}
					else {
						readExpression = elementReadExpression;
					}
					elementMapping = new SelectableMappingImpl(
							"",
							elementSelectionExpression,
							new SelectablePath( CollectionPart.Nature.ELEMENT.getName() ),
							SqlColumnTransformer.forRead( readExpression ),
							null,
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
							elementType
					);
				}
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
