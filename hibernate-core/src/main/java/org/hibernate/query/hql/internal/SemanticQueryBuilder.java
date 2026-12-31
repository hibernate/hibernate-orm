package org.hibernate.query.hql.internal;

import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.persistence.criteria.Nulls;
import org.antlr.v4.runtime.Token;
import org.hibernate.AssertionFailure;
import org.hibernate.boot.registry.classloading.spi.ClassLoadingException;
import org.hibernate.dialect.function.SqlColumn;
import org.hibernate.grammars.hql.HqlLexer;
import org.hibernate.grammars.hql.HqlParser;
import org.hibernate.grammars.hql.HqlParserBaseVisitor;
import org.hibernate.internal.util.CharSequenceHelper;
import org.hibernate.spi.Stack;
import org.hibernate.spi.StandardStack;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.internal.AnyKeyPart;
import org.hibernate.metamodel.model.domain.AnyMappingDomainType;
import org.hibernate.metamodel.model.domain.EmbeddableDomainType;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.metamodel.model.domain.IdentifiableDomainType;
import org.hibernate.metamodel.model.domain.JpaMetamodel;
import org.hibernate.metamodel.model.domain.ManagedDomainType;
import org.hibernate.metamodel.model.domain.PersistentAttribute;
import org.hibernate.metamodel.model.domain.PluralPersistentAttribute;
import org.hibernate.metamodel.model.domain.SingularPersistentAttribute;
import org.hibernate.metamodel.model.domain.internal.AbstractIdentifiableType;
import org.hibernate.metamodel.model.domain.internal.AnyDiscriminatorSqmPath;
import org.hibernate.query.ParameterLabelException;
import org.hibernate.query.PathException;
import org.hibernate.query.SemanticException;
import org.hibernate.query.SortDirection;
import org.hibernate.query.SyntaxException;
import org.hibernate.query.criteria.JpaCteCriteria;
import org.hibernate.query.criteria.JpaCteCriteriaAttribute;
import org.hibernate.query.criteria.JpaJsonQueryNode;
import org.hibernate.query.criteria.JpaJsonTableColumnsNode;
import org.hibernate.query.criteria.JpaJsonValueNode;
import org.hibernate.query.criteria.JpaRoot;
import org.hibernate.query.criteria.JpaSearchOrder;
import org.hibernate.query.spi.QueryEngine;
import org.hibernate.query.sqm.spi.SqmBindableType;
import org.hibernate.query.sqm.tree.spi.domain.SqmEntityDomainType;
import org.hibernate.query.sqm.tree.spi.expression.AbstractSqmParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmAny;
import org.hibernate.query.sqm.tree.spi.expression.SqmAnyDiscriminatorValue;
import org.hibernate.query.sqm.tree.spi.expression.SqmBinaryArithmetic;
import org.hibernate.query.sqm.tree.spi.expression.SqmByUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmCaseSearched;
import org.hibernate.query.sqm.tree.spi.expression.SqmCaseSimple;
import org.hibernate.query.sqm.tree.spi.expression.SqmCastTarget;
import org.hibernate.query.sqm.tree.spi.expression.SqmCollation;
import org.hibernate.query.sqm.tree.spi.expression.SqmCollectionSize;
import org.hibernate.query.sqm.tree.spi.expression.SqmDistinct;
import org.hibernate.query.sqm.tree.spi.expression.SqmDurationUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmEvery;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmExtractUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmFormat;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmHqlNumericLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmJsonExistsExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmJsonNullBehavior;
import org.hibernate.query.sqm.tree.spi.expression.SqmJsonObjectAggUniqueKeysBehavior;
import org.hibernate.query.sqm.tree.spi.expression.SqmJsonQueryExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmJsonTableFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmJsonValueExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralEntityType;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralNull;
import org.hibernate.query.sqm.tree.spi.expression.SqmNamedExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmNamedParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmOver;
import org.hibernate.query.sqm.tree.spi.expression.SqmOverflow;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameterizedEntityType;
import org.hibernate.query.sqm.tree.spi.expression.SqmPositionalParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmSetReturningFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmStar;
import org.hibernate.query.sqm.tree.spi.expression.SqmSummarization;
import org.hibernate.query.sqm.tree.spi.expression.SqmToDuration;
import org.hibernate.query.sqm.tree.spi.expression.SqmTrimSpecification;
import org.hibernate.query.sqm.tree.spi.expression.SqmTuple;
import org.hibernate.query.sqm.tree.spi.expression.SqmUnaryOperation;
import org.hibernate.query.sqm.tree.spi.expression.SqmXmlTableFunction;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleType;
import org.hibernate.query.hql.spi.DotIdentifierConsumer;
import org.hibernate.query.hql.spi.SemanticPathPart;
import org.hibernate.query.hql.spi.SqmCreationOptions;
import org.hibernate.query.hql.spi.SqmCreationProcessingState;
import org.hibernate.query.hql.spi.SqmCreationState;
import org.hibernate.query.hql.spi.SqmPathRegistry;
import org.hibernate.query.sqm.BinaryArithmeticOperator;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.common.FrameExclusion;
import org.hibernate.query.common.FrameKind;
import org.hibernate.query.common.FrameMode;
import org.hibernate.query.sqm.LiteralNumberFormatException;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.ParsingException;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.spi.SqmPathSource;
import org.hibernate.query.sqm.StrictJpaComplianceViolation;
import org.hibernate.query.common.TemporalUnit;
import org.hibernate.query.sqm.TerminalPathException;
import org.hibernate.query.sqm.TrimSpec;
import org.hibernate.query.sqm.UnaryArithmeticOperator;
import org.hibernate.query.sqm.UnknownEntityException;
import org.hibernate.query.sqm.function.FunctionKind;
import org.hibernate.query.sqm.function.NamedSqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SelfRenderingSqmFunction;
import org.hibernate.query.sqm.function.SqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SqmSetReturningFunctionDescriptor;
import org.hibernate.query.sqm.internal.ParameterCollector;
import org.hibernate.query.sqm.internal.SqmCreationProcessingStateImpl;
import org.hibernate.query.sqm.internal.SqmDmlCreationProcessingState;
import org.hibernate.query.sqm.internal.SqmQueryPartCreationProcessingStateStandardImpl;
import org.hibernate.query.sqm.internal.TypecheckUtil;
import org.hibernate.query.sqm.produce.function.FunctionArgumentException;
import org.hibernate.query.sqm.produce.function.StandardFunctionReturnTypeResolvers;
import org.hibernate.query.sqm.spi.ParameterDeclarationContext;
import org.hibernate.query.sqm.spi.SqmCreationContext;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.SqmQuery;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteContainer;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.domain.AbstractSqmFrom;
import org.hibernate.query.sqm.tree.spi.domain.SqmAnyValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmCorrelation;
import org.hibernate.query.sqm.tree.spi.domain.SqmCteRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmDerivedRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmElementAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmFkExpression;
import org.hibernate.query.sqm.tree.spi.domain.SqmFunctionRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmListJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmMapEntryReference;
import org.hibernate.query.sqm.tree.spi.domain.SqmMapJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralPartSelectionPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPolymorphicRootDescriptor;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCrossJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCteJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmDerivedJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmEntityJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.from.SqmFunctionJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.insert.SqmConflictClause;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertSelectStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertValuesStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmValues;
import org.hibernate.query.sqm.tree.spi.predicate.SqmBetweenPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmBooleanExpressionPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmComparisonPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmEmptinessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmExistsPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmGroupedPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmInListPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmInSubQueryPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmJunctionPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmLikePredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmMemberOfPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNegatablePredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNegatedPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNullnessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmTruthnessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmWhereClause;
import org.hibernate.query.sqm.tree.spi.select.AbstractSqmSelectQuery;
import org.hibernate.query.sqm.tree.spi.select.SqmAliasedNode;
import org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation;
import org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiationArgument;
import org.hibernate.query.sqm.tree.spi.select.SqmOrderByClause;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectClause;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectQuery;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.query.sqm.tree.spi.select.SqmSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmSortSpecification;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;
import org.hibernate.query.sqm.tree.spi.update.SqmAssignment;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.query.cte.CteMaterialization;
import org.hibernate.sql.ast.spi.query.cte.CteSearchClauseKind;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.PrimitiveByteArrayJavaType;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.descriptor.java.spi.UnknownBasicJavaType;
import org.hibernate.type.descriptor.jdbc.ObjectJdbcType;
import org.hibernate.type.internal.BasicTypeImpl;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.metamodel.Bindable;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

import static java.time.format.DateTimeFormatter.ISO_LOCAL_DATE;
import static java.time.format.DateTimeFormatter.ISO_LOCAL_TIME;
import static java.util.Arrays.asList;
import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.hibernate.grammars.hql.HqlParser.ELEMENTS;
import static org.hibernate.grammars.hql.HqlParser.EXCEPT;
import static org.hibernate.grammars.hql.HqlParser.INDICES;
import static org.hibernate.grammars.hql.HqlParser.INTERSECT;
import static org.hibernate.grammars.hql.HqlParser.KEYS;
import static org.hibernate.grammars.hql.HqlParser.ListaggFunctionContext;
import static org.hibernate.grammars.hql.HqlParser.PLUS;
import static org.hibernate.grammars.hql.HqlParser.QUOTED_IDENTIFIER;
import static org.hibernate.grammars.hql.HqlParser.UNION;
import static org.hibernate.grammars.hql.HqlParser.VALUES;
import static org.hibernate.internal.util.QuotingHelper.unquoteIdentifier;
import static org.hibernate.internal.util.QuotingHelper.unquoteJavaStringLiteral;
import static org.hibernate.internal.util.QuotingHelper.unquoteStringLiteral;
import static org.hibernate.query.hql.internal.HqlLogging.QUERY_LOGGER;
import static org.hibernate.query.common.TemporalUnit.DATE;
import static org.hibernate.query.common.TemporalUnit.DAY_OF_MONTH;
import static org.hibernate.query.common.TemporalUnit.DAY_OF_WEEK;
import static org.hibernate.query.common.TemporalUnit.DAY_OF_YEAR;
import static org.hibernate.query.common.TemporalUnit.NANOSECOND;
import static org.hibernate.query.common.TemporalUnit.OFFSET;
import static org.hibernate.query.common.TemporalUnit.TIME;
import static org.hibernate.query.common.TemporalUnit.TIMEZONE_HOUR;
import static org.hibernate.query.common.TemporalUnit.TIMEZONE_MINUTE;
import static org.hibernate.query.common.TemporalUnit.WEEK_OF_MONTH;
import static org.hibernate.query.common.TemporalUnit.WEEK_OF_YEAR;
import static org.hibernate.query.hql.internal.SqmTreeCreationHelper.handleRootAsCrossJoin;
import static org.hibernate.query.sqm.internal.SqmUtil.failIfSafeModeEnabled;
import static org.hibernate.query.sqm.internal.SqmUtil.resolveExpressibleJavaTypeClass;
import static org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation.forClassInstantiation;
import static org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation.forListInstantiation;
import static org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation.forMapInstantiation;
import static org.hibernate.type.descriptor.DateTimeUtils.DATE_TIME;
import static org.hibernate.type.spi.TypeConfiguration.isJdbcTemporalType;

/**
 * Responsible for producing an SQM using visitation over an HQL parse tree generated by
 * ANTLR via {@link HqlParseTreeBuilder}.
 *
 * @author Steve Ebersole
 */
public class SemanticQueryBuilder<R> extends HqlParserBaseVisitor<Object> implements SqmCreationState {

	private static final Set<String> JPA_STANDARD_FUNCTIONS = Set.of(
			"avg",
			"max",
			"min",
			"sum",
			"count",
			"length",
			"locate",
			"abs",
			"sqrt",
			"mod",
			"size",
			"index",
			"current_date",
			"current_time",
			"current_timestamp",
			"concat",
			"substring",
			"trim",
			"lower",
			"upper",
			"coalesce",
			"nullif",
			"left",
			"right",
			"replace"
	);

	private static final BasicTypeImpl<Object> OBJECT_BASIC_TYPE =
			new BasicTypeImpl<>( new UnknownBasicJavaType<>(Object.class), ObjectJdbcType.INSTANCE );

	/**
	 * Main entry point into analysis of HQL/JPQL parse tree - producing
	 * a semantic model of the query.
	 */
	public static <R> SqmStatement<R> buildSemanticModel(
			HqlParser.StatementContext hqlParseTree,
			Class<R> expectedResultType,
			SqmCreationOptions creationOptions,
			SqmCreationContext creationContext,
			String query) {
		return new SemanticQueryBuilder<>( expectedResultType, creationOptions, creationContext, query )
				.visitStatement( hqlParseTree );
	}

	private final Class<R> expectedResultType;
	private final String expectedResultTypeName;
	private final String expectedResultTypeShortName;
	private final String expectedResultEntity;
	private final SqmCreationOptions creationOptions;
	private final SqmCreationContext creationContext;
	private final String query;
	private final boolean safeModeEnabled;

	private final Stack<DotIdentifierConsumer> dotIdentifierConsumerStack;

	private final Stack<ParameterDeclarationContext> parameterDeclarationContextStack = new StandardStack<>();
	private final Stack<SqmCreationProcessingState> processingStateStack = new StandardStack<>();

	private final BasicType<Integer> integerDomainType;
	private final JavaType<List<?>> listJavaType;
	private final JavaType<Map<?,?>> mapJavaType;

	private ParameterCollector parameterCollector;
	private ParameterStyle parameterStyle;
	private Map<Object, AbstractSqmParameter<?>> parameters;

	private boolean isExtractingJdbcTemporalType;
	// Provides access to the current CTE that is being processed, which is potentially recursive
	// This is necessary, so that the recursive query part of a CTE can access its own structure.
	// Note that the structure is based on the non-recursive query part, so there is no cycle
	private JpaCteCriteria<?> currentPotentialRecursiveCte;
	// Whether the query being processed is an operand of a set operation
	private boolean inSetOperation;

	public SemanticQueryBuilder(
			Class<R> expectedResultType,
			SqmCreationOptions creationOptions,
			SqmCreationContext creationContext,
			String query) {
		this( expectedResultType,
				expectedResultType == null ? null : expectedResultType.getTypeName(),
				expectedResultType == null ? null : expectedResultType.getSimpleName(),
				null, creationOptions, creationContext, query );
	}

	public SemanticQueryBuilder(
			String expectedResultTypeName,
			String expectedResultTypeShortName,
			String expectedResultEntity,
			SqmCreationOptions creationOptions,
			SqmCreationContext creationContext,
			String query) {
		this( null,
				expectedResultTypeName,
				expectedResultTypeShortName,
				expectedResultEntity,
				creationOptions, creationContext,
				query );
	}

	public SemanticQueryBuilder(
			String expectedResultTypeName,
			String expectedResultTypeShortName,
			Class<R> expectedResultType,
			SqmCreationOptions creationOptions,
			SqmCreationContext creationContext,
			String query) {
		this( expectedResultType,
				expectedResultTypeName,
				expectedResultTypeShortName,
				null,
				creationOptions, creationContext,
				query );
	}

	private SemanticQueryBuilder(
			Class<R> expectedResultType,
			String expectedResultTypeName,
			String expectedResultTypeShortName,
			String expectedResultEntity,
			SqmCreationOptions creationOptions,
			SqmCreationContext creationContext,
			String query) {
		this.expectedResultType = expectedResultType;
		this.expectedResultTypeName = expectedResultTypeName;
		this.expectedResultTypeShortName = expectedResultTypeShortName;
		this.expectedResultEntity = expectedResultEntity;
		this.creationOptions = creationOptions;
		this.creationContext = creationContext;
		this.query = query;
		this.safeModeEnabled = creationOptions.isSafeModeEnabled();
		this.dotIdentifierConsumerStack = new StandardStack<>(
				new BasicDotIdentifierConsumer( this )
		);
		this.parameterStyle =
				creationOptions.useStrictJpaCompliance()
						? ParameterStyle.UNKNOWN
						: ParameterStyle.MIXED;

		final var typeConfiguration = creationContext.getTypeConfiguration();
		final var javaTypeRegistry = typeConfiguration.getJavaTypeRegistry();
		this.integerDomainType = typeConfiguration.standardBasicTypeForJavaType( Integer.class );
		//noinspection deprecation
		this.listJavaType = javaTypeRegistry.getDescriptor( List.class );
		//noinspection deprecation
		this.mapJavaType = javaTypeRegistry.getDescriptor( Map.class );
	}

	@Override
	public SqmCreationContext getCreationContext() {
		return creationContext;
	}

	@Override
	public SqmCreationOptions getCreationOptions() {
		return creationOptions;
	}

	public Stack<SqmCreationProcessingState> getProcessingStateStack() {
		return processingStateStack;
	}

	public String getQuery() {
		return query;
	}

	private NodeBuilder nodeBuilder() {
		return creationContext.getNodeBuilder();
	}

	private QueryEngine queryEngine() {
		return creationContext.getQueryEngine();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Grammar rules

	@Override
	public SqmStatement<R> visitStatement(HqlParser.StatementContext ctx) {
		// parameters allow multivalued bindings only in very limited cases, so for
		// the base case here we say false
		parameterDeclarationContextStack.push( () -> false );

		try {
			final var parseTree = ctx.getChild( 0 );
			if ( parseTree instanceof HqlParser.SelectStatementContext selectStatementContext ) {
				final var selectStatement = visitSelectStatement( selectStatementContext );
				selectStatement.getQueryPart().validateQueryStructureAndFetchOwners();
				return selectStatement;
			}
			else if ( parseTree instanceof HqlParser.InsertStatementContext insertStatementContext ) {
				return visitInsertStatement( insertStatementContext );
			}
			else if ( parseTree instanceof HqlParser.UpdateStatementContext updateStatementContext ) {
				return visitUpdateStatement( updateStatementContext );
			}
			else if ( parseTree instanceof HqlParser.DeleteStatementContext deleteStatementContext ) {
				return visitDeleteStatement( deleteStatementContext );
			}
		}
		finally {
			parameterDeclarationContextStack.pop();
		}

		throw new ParsingException( "Unexpected statement type [not INSERT, UPDATE, DELETE or SELECT] : " + ctx.getText() );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Top-level statements

	@Override
	public SqmSelectStatement<R> visitSelectStatement(HqlParser.SelectStatementContext ctx) {
		final var queryExpressionContext = ctx.queryExpression();
		final SqmSelectStatement<R> selectStatement = new SqmSelectStatement<>( nodeBuilder() );

		parameterCollector = selectStatement;

		processingStateStack.push(
				new SqmQueryPartCreationProcessingStateStandardImpl(
						processingStateStack.getCurrent(),
						selectStatement,
						this
				)
		);

		try {
			queryExpressionContext.accept( this );
		}
		finally {
			processingStateStack.pop();
		}

		return selectStatement;
	}

	@Override
	public SqmRoot<R> visitTargetEntity(HqlParser.TargetEntityContext dmlTargetContext) {
		//noinspection unchecked
		return new SqmRoot<>(
				(EntityDomainType<R>) visitEntityName( dmlTargetContext.entityName() ),
				extractAlias( dmlTargetContext.variable() ),
				false,
				nodeBuilder()
		);
	}

	@Override
	public SqmInsertStatement<R> visitInsertStatement(HqlParser.InsertStatementContext ctx) {
		final var dmlTargetContext = ctx.targetEntity();
		final var targetFieldsSpecContext = ctx.targetFields();
		final var root = visitTargetEntity( dmlTargetContext );
		if ( root.getModel() instanceof SqmPolymorphicRootDescriptor<?> ) {
			throw new SemanticException(
					"Target type '" + root.getModel().getHibernateEntityName()
							+ "' in 'insert' statement is not an entity",
					query
			);
		}

		final var queryExpressionContext = ctx.queryExpression();
		if ( queryExpressionContext != null ) {
			final SqmInsertSelectStatement<R> insertStatement =
					new SqmInsertSelectStatement<>( root, nodeBuilder() );
			parameterCollector = insertStatement;
			final var processingState =
					new SqmDmlCreationProcessingState( insertStatement, this );

			processingStateStack.push( processingState );

			try {
				final var stateFieldsProcessingState =
						new SqmCreationProcessingStateImpl( insertStatement, this );
				stateFieldsProcessingState.getPathRegistry().register( root );

				processingStateStack.push( stateFieldsProcessingState );
				try {
					for ( var stateFieldCtx : targetFieldsSpecContext.simplePath() ) {
						final var stateField = (SqmPath<?>) visitSimplePath( stateFieldCtx );
						insertStatement.addInsertTargetStateField( stateField );
					}
				}
				finally {
					processingStateStack.pop();
				}

				queryExpressionContext.accept( this );

				insertStatement.onConflict( visitConflictClause( ctx.conflictClause() ) );
				insertStatement.validate( query );
				return insertStatement;
			}
			finally {
				processingStateStack.pop();
			}

		}
		else {
			final SqmInsertValuesStatement<R> insertStatement =
					new SqmInsertValuesStatement<>( root, nodeBuilder() );
			parameterCollector = insertStatement;
			final var processingState =
					new SqmDmlCreationProcessingState( insertStatement, this );

			processingStateStack.push( processingState );
			processingState.getPathRegistry().register( root );

			try {
				for ( var stateFieldCtx : targetFieldsSpecContext.simplePath() ) {
					final var stateField = (SqmPath<?>) visitSimplePath( stateFieldCtx );
					insertStatement.addInsertTargetStateField( stateField );
				}

				final ArrayList<SqmValues> valuesList = new ArrayList<>();
				final var valuesListContext = ctx.valuesList();
				for ( int i = 1; i < valuesListContext.getChildCount(); i += 2 ) {
					final var values = valuesListContext.getChild( i );
					final ArrayList<SqmExpression<?>> valuesExpressions = new ArrayList<>();
					final var iterator = insertStatement.getInsertionTargetPaths().iterator();
					for ( int j = 1; j < values.getChildCount(); j += 2 ) {
						final var targetPath = iterator.next();
						final String targetPathJavaType = targetPath.getJavaTypeName();
						final boolean isEnum = targetPath.isEnum();
						final var valuesContext = values.getChild( j );
						final Set<String> possibleEnumTypes;
						final SqmExpression<?> value;
						if ( isEnum
								&& valuesContext.getChild( 0 ) instanceof HqlParser.ExpressionContext expressionContext
								&& ( possibleEnumTypes = getPossibleEnumTypes( expressionContext ) ) != null ) {
							value = resolveEnumShorthandLiteral(
									expressionContext,
									getPossibleEnumValue( expressionContext ),
									targetPathJavaType,
									possibleEnumTypes
							);
						}
						else {
							value = (SqmExpression<?>) valuesContext.accept( this );
						}
						valuesExpressions.add( value );
					}
					valuesList.add( new SqmValues( valuesExpressions ) );
				}

				insertStatement.values( valuesList );
				insertStatement.onConflict( visitConflictClause( ctx.conflictClause() ) );
				insertStatement.validate( query );
				return insertStatement;
			}
			finally {
				processingStateStack.pop();
			}
		}
	}

	@Override
	public SqmConflictClause<R> visitConflictClause(HqlParser.ConflictClauseContext ctx) {
		if ( ctx == null ) {
			return null;
		}
		final SqmCreationProcessingState processingState = processingStateStack.getCurrent();
		@SuppressWarnings("unchecked")
		final var statement = (SqmInsertStatement<R>) processingState.getProcessingQuery();
		final SqmConflictClause<R> conflictClause = new SqmConflictClause<>( statement );
		final var conflictTargetContext = ctx.conflictTarget();
		if ( conflictTargetContext != null ) {
			final var identifierCtx = conflictTargetContext.identifier();
			if ( identifierCtx != null ) {
				conflictClause.conflictOnConstraint( visitIdentifier( identifierCtx ) );
			}
			else {
				final List<SqmPath<?>> constraintAttributes = new ArrayList<>();
				for ( var pathContext : conflictTargetContext.simplePath() ) {
					constraintAttributes.add( consumeDomainPath( pathContext ) );
				}
				conflictClause.conflictOnConstraintPaths( constraintAttributes );
			}
		}
		final var conflictActionContext = ctx.conflictAction();
		final var setClauseContext = conflictActionContext.setClause();
		if ( setClauseContext != null ) {
			processingState.getPathRegistry().registerByAliasOnly( conflictClause.getExcludedRoot() );
			final var updateAction = conflictClause.onConflictDoUpdate();
			for ( var assignmentContext : setClauseContext.assignment() ) {
				updateAction.addAssignment( visitAssignment( assignmentContext ) );
			}
			updateAction.where( visitWhereClause( conflictActionContext.whereClause() ) );
		}
		return conflictClause;
	}

	@Override
	public SqmUpdateStatement<R> visitUpdateStatement(HqlParser.UpdateStatementContext ctx) {
		final SqmUpdateStatement<R> updateStatement = new SqmUpdateStatement<>( nodeBuilder() );
		parameterCollector = updateStatement;
		final var processingState =
				new SqmDmlCreationProcessingState( updateStatement, this );
		processingStateStack.push( processingState );

		try {
			updateStatement.versioned( ctx.VERSIONED() != null );
			//noinspection unchecked
			updateStatement.setTarget( (JpaRoot<R>) visitEntityWithJoins( ctx.entityWithJoins() ) );
			final var setClauseCtx = ctx.setClause();
			for ( ParseTree subCtx : setClauseCtx.children ) {
				if ( subCtx instanceof HqlParser.AssignmentContext assignmentContext ) {
					updateStatement.applyAssignment( visitAssignment( assignmentContext ) );
				}
			}

			final var whereClauseContext = ctx.whereClause();
			if ( whereClauseContext != null ) {
				updateStatement.applyPredicate( visitWhereClause( whereClauseContext ) );
			}

			updateStatement.validate( query );
			return updateStatement;
		}
		finally {
			processingStateStack.pop();
		}
	}

	@Override
	public SqmAssignment<?> visitAssignment(HqlParser.AssignmentContext ctx) {
		//noinspection unchecked
		final var targetPath = (SqmPath<Object>) consumeDomainPath( ctx.simplePath() );
		final String targetPathJavaType = targetPath.getJavaTypeName();
		final boolean isEnum = targetPath.isEnum();
		final var rightSide = ctx.expressionOrPredicate();
		final Set<String> possibleEnumValues;
		final SqmExpression<?> value;
		if ( isEnum
				&& rightSide.getChild( 0 ) instanceof HqlParser.ExpressionContext expressionContext
				&& ( possibleEnumValues = getPossibleEnumTypes( expressionContext ) ) != null ) {
			value = resolveEnumShorthandLiteral(
					expressionContext,
					getPossibleEnumValue( expressionContext ),
					targetPathJavaType,
					possibleEnumValues
			);
		}
		else {
			value = (SqmExpression<?>) rightSide.accept( this );
		}
		return new SqmAssignment<>( targetPath, value );
	}

	@Override
	public SqmDeleteStatement<R> visitDeleteStatement(HqlParser.DeleteStatementContext ctx) {
		final SqmDeleteStatement<R> deleteStatement = new SqmDeleteStatement<>( nodeBuilder() );
		parameterCollector = deleteStatement;
		final var sqmDeleteCreationState =
				new SqmDmlCreationProcessingState( deleteStatement, this );
		processingStateStack.push( sqmDeleteCreationState );
		try {
			//noinspection unchecked
			deleteStatement.setTarget( (JpaRoot<R>) visitEntityWithJoins( ctx.entityWithJoins() ) );
			final var whereClauseContext = ctx.whereClause();
			if ( whereClauseContext != null ) {
				deleteStatement.applyPredicate( visitWhereClause( whereClauseContext ) );
			}

			return deleteStatement;
		}
		finally {
			processingStateStack.pop();
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Query spec

	@Override
	public Object visitWithClause(HqlParser.WithClauseContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					StrictJpaComplianceViolation.Type.CTES
			);
		}
		final List<ParseTree> children = ctx.children;
		for ( int i = 1; i < children.size(); i += 2 ) {
			visitCte( (HqlParser.CteContext) children.get( i ) );
		}
		return null;
	}

	@Override
	public Object visitCte(HqlParser.CteContext ctx) {
		final var cteContainer = (SqmCteContainer) processingStateStack.getCurrent().getProcessingQuery();
		final String name = visitIdentifier( ctx.identifier() );
		final var thirdChild = (TerminalNode) ctx.getChild( 2 );
		final var materialization = switch ( thirdChild.getSymbol().getType() ) {
			case HqlParser.NOT -> CteMaterialization.NOT_MATERIALIZED;
			case HqlParser.MATERIALIZED -> CteMaterialization.MATERIALIZED;
			default -> null;
		};

		final var queryExpressionContext = ctx.queryExpression();
		final var cte =
				cteContainer instanceof SqmSubQuery<?> subQuery
						? new SqmSubQuery<>( subQuery.getParent(), nodeBuilder() )
						: new SqmSelectStatement<>( nodeBuilder() );
		processingStateStack.push(
				new SqmQueryPartCreationProcessingStateStandardImpl(
						processingStateStack.getCurrent(),
						cte,
						this
				)
		);
		final var oldCte = currentPotentialRecursiveCte;
		try {
			currentPotentialRecursiveCte = null;
			// A recursive query is only possible if there are 2 ordered queries e.g. `q1 op q2`
			final var queryExpressionBodyContext = queryExpressionContext.queryExpressionBody();
			if ( queryExpressionBodyContext.orderedQuery().size() == 2 ) {
				if ( handleRecursive( ctx, queryExpressionBodyContext, cteContainer, name, cte, materialization ) ) {
					return null;
				}
			}
			queryExpressionContext.accept( this );
			final var cteDefinition = cteContainer.with( name, cte );
			if ( materialization != null ) {
				cteDefinition.setMaterialization( materialization );
			}
		}
		finally {
			processingStateStack.pop();
			currentPotentialRecursiveCte = oldCte;
		}
		return null;
	}

	private boolean handleRecursive(
			HqlParser.CteContext cteContext,
			HqlParser.QueryExpressionBodyContext setContext,
			SqmCteContainer cteContainer,
			String name,
			SqmSelectQuery<Object> cte,
			CteMaterialization materialization) {
		final var setOperator = (SetOperator) setContext.setOperator(0).accept( this );
		switch ( setOperator ) {
			case UNION:
			case UNION_ALL:
				final var nonRecursiveQueryContext = setContext.orderedQuery(0);
				final var recursiveQueryContext = setContext.orderedQuery(1);
				// First visit the non-recursive part
				nonRecursiveQueryContext.accept( this );

				// Visiting the possibly recursive part must happen within the call to SqmCteContainer.with,
				// because in there, the SqmCteStatement/JpaCteCriteria is available for use in the recursive part.
				// The structure (SqmCteTable) for the SqmCteStatement is based on the non-recursive part,
				// which is necessary to have, so that the SqmCteRoot/SqmCteJoin can resolve sub-paths.
				final SqmSelectStatement<Object> recursivePart =
						new SqmSelectStatement<>( nodeBuilder() );

				processingStateStack.pop();
				processingStateStack.push(
						new SqmQueryPartCreationProcessingStateStandardImpl(
								processingStateStack.getCurrent(),
								recursivePart,
								this
						)
				);
				final JpaCteCriteria<Object> cteDefinition;
				if ( setOperator == SetOperator.UNION ) {
					cteDefinition = cteContainer.withRecursiveUnionDistinct(
							name,
							cte,
							cteCriteria -> {
								currentPotentialRecursiveCte = cteCriteria;
								recursiveQueryContext.accept( this );
								return recursivePart;
							}
					);
				}
				else {
					cteDefinition = cteContainer.withRecursiveUnionAll(
							name,
							cte,
							cteCriteria -> {
								currentPotentialRecursiveCte = cteCriteria;
								recursiveQueryContext.accept( this );
								return recursivePart;
							}
					);
				}
				if ( materialization != null ) {
					cteDefinition.setMaterialization( materialization );
				}
				final var cycleClauseContext = cteContext.cycleClause();
				if ( cycleClauseContext != null ) {
					applyCycleClause( cteDefinition, cycleClauseContext );
				}
				final var searchClauseContext = cteContext.searchClause();
				if ( searchClauseContext != null ) {
					applySearchClause( cteDefinition, searchClauseContext );
				}
				return true;
		}
		return false;
	}

	private void applyCycleClause(JpaCteCriteria<?> cteDefinition, HqlParser.CycleClauseContext ctx) {
		final var attributesContext = ctx.cteAttributes();
		final String cycleMarkAttributeName = visitIdentifier( ctx.identifier(0) );
		final List<JpaCteCriteriaAttribute> cycleAttributes =
				new ArrayList<>( ( attributesContext.getChildCount() + 1 ) >> 1 );
		final var identifiers = attributesContext.identifier();
		final var type = cteDefinition.getType();
		for ( int i = 0; i < identifiers.size(); i ++ ) {
			final String attributeName = visitIdentifier( identifiers.get( i ) );
			final JpaCteCriteriaAttribute attribute = type.getAttribute( attributeName );
			if ( attribute == null ) {
				throw new SemanticException(
						String.format(
								"Cycle attribute '%s' not found in the CTE %s",
								attributeName,
								cteDefinition.getName()
						),
						query
				);
			}
			cycleAttributes.add( attribute );
		}

		final String cyclePathAttributeName;
		final Object cycleValue;
		final Object noCycleValue;
		if ( ctx.TO() != null && ctx.DEFAULT() != null ) {
			final var cycleLiteral = (SqmLiteral<?>) visitLiteral( ctx.literal(0) );
			final var noCycleLiteral = (SqmLiteral<?>) visitLiteral( ctx.literal(1) );
			cycleValue = cycleLiteral.getLiteralValue();
			noCycleValue = noCycleLiteral.getLiteralValue();
		}
		else {
			cycleValue = Boolean.TRUE;
			noCycleValue = Boolean.FALSE;
		}
		cyclePathAttributeName = ctx.USING() == null ? null : visitIdentifier( ctx.identifier( 1 ) );
		cteDefinition.cycleUsing( cycleMarkAttributeName, cyclePathAttributeName, cycleValue, noCycleValue, cycleAttributes );
	}

	private void applySearchClause(JpaCteCriteria<?> cteDefinition, HqlParser.SearchClauseContext ctx) {
		final String searchAttributeName = visitIdentifier( ctx.identifier() );
		final var searchCtx = ctx.searchSpecifications();
		final List<JpaSearchOrder> searchOrders = new ArrayList<>( ( searchCtx.getChildCount() + 1 ) >> 1 );
		final var searchSpecifications = searchCtx.searchSpecification();
		final var type = cteDefinition.getType();
		for ( int i = 0; i < searchSpecifications.size(); i ++ ) {
			final var specCtx = searchSpecifications.get( i );
			final String attributeName = visitIdentifier( specCtx.identifier() );
			final var attribute = type.getAttribute( attributeName );
			if ( attribute == null ) {
				throw new SemanticException(
						String.format(
								"Search attribute '%s' not found in the CTE %s",
								attributeName,
								cteDefinition.getName()
						),
						query
				);
			}
			SortDirection sortOrder = SortDirection.ASCENDING;
			Nulls nullPrecedence = Nulls.NONE;
			int index = 1;
			if ( index < specCtx.getChildCount() ) {
				if ( specCtx.getChild( index ) instanceof HqlParser.SortDirectionContext ) {
					final var sortCtx = specCtx.sortDirection();
					final var symbol = ((TerminalNode) sortCtx.getChild( 0 )).getSymbol();
					sortOrder = switch ( symbol.getType() ) {
						case HqlParser.ASC -> SortDirection.ASCENDING;
						case HqlParser.DESC -> SortDirection.DESCENDING;
						default -> throw new UnsupportedOperationException(
								"Unrecognized sort ordering: " + sortCtx.getText() );
					};
					index++;
				}
				if ( index < specCtx.getChildCount() ) {
					final var nullsPrecedenceContext = specCtx.nullsPrecedence();
					final var symbol = ((TerminalNode) nullsPrecedenceContext.getChild( 1 )).getSymbol();
					nullPrecedence = switch ( symbol.getType() ) {
						case HqlParser.FIRST -> Nulls.FIRST;
						case HqlParser.LAST -> Nulls.LAST;
						default -> throw new UnsupportedOperationException(
								"Unrecognized null precedence: " + nullsPrecedenceContext.getText() );
					};
				}
			}
			searchOrders.add( nodeBuilder().search( attribute, sortOrder, nullPrecedence ) );
		}
		cteDefinition.search( getCteSearchClauseKind( ctx ), searchAttributeName, searchOrders );
	}

	private static CteSearchClauseKind getCteSearchClauseKind(HqlParser.SearchClauseContext ctx) {
		return ctx.BREADTH() != null ? CteSearchClauseKind.BREADTH_FIRST : CteSearchClauseKind.DEPTH_FIRST;
	}

	@Override
	public SqmQueryPart<?> visitQueryOrderExpression(HqlParser.QueryOrderExpressionContext ctx) {
		final var sqmQuerySpec = currentQuerySpec();
		final var fromClause = buildInferredFromClause(null);
		sqmQuerySpec.setFromClause( fromClause );
		sqmQuerySpec.setSelectClause( buildInferredSelectClause( fromClause ) );
		visitOrderBy( sqmQuerySpec, ctx.orderByClause() );
		visitLimitOffset( sqmQuerySpec, ctx.limitOffset() );
		return sqmQuerySpec;
	}

	@Override
	public SqmQueryPart<?> visitQuerySpecExpression(HqlParser.QuerySpecExpressionContext ctx) {
		final var queryPart = visitQuery( ctx.query() );
		visitOrderBy( queryPart, ctx.orderByClause() );
		visitLimitOffset( queryPart, ctx.limitOffset() );
		return queryPart;
	}

	@Override
	public SqmQueryPart<?> visitNestedQueryExpression(HqlParser.NestedQueryExpressionContext ctx) {
		final var nestedQueryPart = visitQueryExpressionBody( ctx.queryExpressionBody() );
		final var firstProcessingState = processingStateStack.pop();
		processingStateStack.push(
				new SqmQueryPartCreationProcessingStateStandardImpl(
						firstProcessingState.getParentProcessingState(),
						firstProcessingState.getProcessingQuery(),
						this
				)
		);
		final var orderByClauseContext = ctx.orderByClause();
		final var limitOffsetContext = ctx.limitOffset();
		final SqmQueryPart<?> queryPart;
		if ( ( orderByClauseContext != null || hasLimitOffset( limitOffsetContext ) )
				&& ( nestedQueryPart.getOffsetExpression() != null
					|| nestedQueryPart.getFetchExpression() != null ) ) {
			// The clauses apply to the result of the parenthesized query, after
			// its own 'limit' or 'offset', so they may not replace its clauses
			if ( orderByClauseContext == null
					// the limit of the query options replaces the clauses of the
					// query of a select statement, but not those of a nested query
					&& !isQueryOfSelectStatement( ctx )
					&& combineLimitOffset( nestedQueryPart, limitOffsetContext ) ) {
				return nestedQueryPart;
			}
			queryPart = new SqmQueryGroup<>( nestedQueryPart, SetOperator.UNION_ALL );
			setCurrentQueryPart( queryPart );
			if ( orderByClauseContext == null ) {
				// keep the ordering of the rows of the parenthesized query
				((SqmQueryGroup<?>) queryPart).inheritOrderByClause();
			}
		}
		else {
			queryPart = nestedQueryPart;
			if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
				// the 'order by' may refer to the select items by position or alias
				final var pathRegistry = processingStateStack.getCurrent().getPathRegistry();
				for ( var selection : querySpec.getSelectClause().getSelections() ) {
					pathRegistry.register( selection );
				}
			}
		}
		visitOrderBy( queryPart, orderByClauseContext );
		visitLimitOffset( queryPart, limitOffsetContext );
		return queryPart;
	}

	/**
	 * Apply literal {@code limit} and {@code offset} clauses of a parenthesized
	 * query to the rows selected by its own literal {@code limit} and
	 * {@code offset}, by adjusting them, so that its ordering still applies.
	 *
	 * @return {@code false} if the clauses could not be combined
	 */
	private boolean combineLimitOffset(SqmQueryPart<?> queryPart, HqlParser.LimitOffsetContext ctx) {
		final var limitClauseContext = ctx.limitClause();
		final var offsetClauseContext = ctx.offsetClause();
		final var fetchClauseContext = ctx.fetchClause();
		if ( getCreationOptions().useStrictJpaCompliance()
				|| limitClauseContext != null && fetchClauseContext != null
				|| fetchClauseContext != null && visitFetchClauseType( fetchClauseContext ) != FetchClauseType.ROWS_ONLY
				|| queryPart.getFetchClauseType() != FetchClauseType.ROWS_ONLY ) {
			return false;
		}
		final HqlParser.ParameterOrIntegerLiteralContext outerFetchContext;
		if ( limitClauseContext != null ) {
			outerFetchContext = limitClauseContext.parameterOrIntegerLiteral();
		}
		else if ( fetchClauseContext != null ) {
			outerFetchContext = fetchClauseContext.fetchCountOrPercent().parameterOrIntegerLiteral();
		}
		else {
			outerFetchContext = null;
		}
		final var outerOffsetContext =
				offsetClauseContext == null ? null : offsetClauseContext.parameterOrIntegerLiteral();
		final var innerFetch = integerValue( queryPart.getFetchExpression() );
		final var innerOffset = integerValue( queryPart.getOffsetExpression() );
		if ( outerFetchContext != null && outerFetchContext.INTEGER_LITERAL() == null
				|| outerOffsetContext != null && outerOffsetContext.INTEGER_LITERAL() == null
				|| queryPart.getFetchExpression() != null && innerFetch == null
				|| queryPart.getOffsetExpression() != null && innerOffset == null ) {
			return false;
		}
		final Integer outerFetch =
				outerFetchContext == null ? null
						: integerLiteral( outerFetchContext.INTEGER_LITERAL().getText() ).getLiteralValue();
		final int outerOffset =
				outerOffsetContext == null ? 0
						: integerLiteral( outerOffsetContext.INTEGER_LITERAL().getText() ).getLiteralValue();
		final long offset = ( innerOffset == null ? 0L : innerOffset.longValue() ) + outerOffset;
		if ( offset > Integer.MAX_VALUE ) {
			return false;
		}
		final Integer fetch;
		if ( innerFetch == null ) {
			fetch = outerFetch;
		}
		else {
			final int remaining = Math.max( innerFetch - outerOffset, 0 );
			fetch = outerFetch == null ? remaining : Math.min( remaining, outerFetch );
		}
		if ( fetch != null && fetch == 0 ) {
			// not every database accepts a limit of zero rows
			return false;
		}
		queryPart.setOffsetExpression( offset == 0 ? null : integerLiteral( Long.toString( offset ) ) );
		queryPart.setFetchExpression( fetch == null ? null : integerLiteral( Integer.toString( fetch ) ) );
		return true;
	}

	private static @Nullable Integer integerValue(@Nullable SqmExpression<?> expression) {
		return expression instanceof SqmLiteral<?> literal && literal.getLiteralValue() instanceof Integer value
				? value
				: null;
	}

	private static boolean hasLimitOffset(HqlParser.LimitOffsetContext ctx) {
		return ctx != null
			&& ( ctx.limitClause() != null || ctx.offsetClause() != null || ctx.fetchClause() != null );
	}

	/**
	 * Whether the given parenthesized query is the whole query of a select statement.
	 */
	private static boolean isQueryOfSelectStatement(HqlParser.NestedQueryExpressionContext ctx) {
		var nested = ctx;
		while ( nested.getParent() instanceof HqlParser.QueryExpressionBodyContext body
				&& body.orderedQuery().size() == 1 ) {
			final var parent = body.getParent();
			if ( parent instanceof HqlParser.NestedQueryExpressionContext enclosing
					&& enclosing.orderByClause() == null
					&& !hasLimitOffset( enclosing.limitOffset() ) ) {
				nested = enclosing;
			}
			else {
				return parent instanceof HqlParser.QueryExpressionContext
					&& parent.getParent() instanceof HqlParser.SelectStatementContext;
			}
		}
		return false;
	}

	@Override
	public SqmQueryPart<?> visitQueryExpression(HqlParser.QueryExpressionContext ctx) {
		var withClauseContext = ctx.withClause();
		if ( withClauseContext != null ) {
			withClauseContext.accept( this );
		}
		return visitQueryExpressionBody( ctx.queryExpressionBody() );
	}

	@Override
	public SqmQueryPart<?> visitQueryExpressionBody(HqlParser.QueryExpressionBodyContext ctx) {
		final var orderedQueryContexts = ctx.orderedQuery();
		if ( orderedQueryContexts.size() == 1 ) {
			return (SqmQueryPart<?>) orderedQueryContexts.get( 0 ).accept( this );
		}
		final boolean wasInSetOperation = inSetOperation;
		inSetOperation = true;
		try {
			return visitSetOperation( ctx, orderedQueryContexts );
		}
		finally {
			inSetOperation = wasInSetOperation;
		}
	}

	private SqmQueryPart<?> visitSetOperation(
			HqlParser.QueryExpressionBodyContext ctx,
			List<HqlParser.OrderedQueryContext> orderedQueryContexts) {
		final var firstQueryPart = (SqmQueryPart<?>) orderedQueryContexts.get( 0 ).accept( this );
		final var setOperatorContexts = ctx.setOperator();
		SqmQueryGroup<?> queryGroup =
				firstQueryPart instanceof SqmQueryGroup<?> sqmQueryGroup
						&& sqmQueryGroup.getOrderByClause() == null
						&& sqmQueryGroup.getOffsetExpression() == null
						&& sqmQueryGroup.getFetchExpression() == null
						? sqmQueryGroup
						: new SqmQueryGroup<>( firstQueryPart, visitSetOperator( setOperatorContexts.get( 0 ) ) );
		setCurrentQueryPart( queryGroup );
		final var firstProcessingState = processingStateStack.pop();
		try {
			for ( int i = 0; i < setOperatorContexts.size(); i++ ) {
				queryGroup = getSqmQueryGroup(
						visitSetOperator( setOperatorContexts.get(i) ),
						orderedQueryContexts.get( i + 1 ),
						queryGroup,
						setOperatorContexts.size(),
						firstProcessingState,
						i
				);
			}
			return queryGroup;
		}
		finally {
			processingStateStack.push( firstProcessingState );
		}
	}

	private <X> SqmQueryGroup<X> getSqmQueryGroup(
			SetOperator operator,
			HqlParser.OrderedQueryContext simpleQueryCtx,
			SqmQueryGroup<X> queryGroup,
			int size,
			SqmCreationProcessingState firstProcessingState,
			int i) {
		processingStateStack.push(
				new SqmQueryPartCreationProcessingStateStandardImpl(
						processingStateStack.getCurrent(),
						firstProcessingState.getProcessingQuery(),
						this
				)
		);
		final List<SqmQueryPart<X>> queryParts;
		if ( queryGroup.getSetOperator() == operator ) {
			queryParts = queryGroup.queryParts();
		}
		else {
			queryParts = new ArrayList<>( size - ( i >> 1 ) );
			queryParts.add( queryGroup );
			queryGroup = new SqmQueryGroup<>( nodeBuilder(), operator, queryParts );
			setCurrentQueryPart( queryGroup );
		}

		try {
			if ( simpleQueryCtx instanceof HqlParser.QuerySpecExpressionContext querySpecContext ) {
				final SqmQuerySpec<X> querySpec = new SqmQuerySpec<>( nodeBuilder() );
				queryParts.add( querySpec );
				visitQuerySpecExpression( querySpecContext );
			}
			else if ( simpleQueryCtx instanceof HqlParser.NestedQueryExpressionContext nestedQueryContext ) {
				// A parenthesized operand has its own query, but is not a subquery.
				// Replace the operand's state without adding a nesting level, but
				// keep it as the parent, since its query holds the CTEs in scope.
				final var selectStatement = new SqmSelectStatement<>( nodeBuilder() );
				final var operandProcessingState = processingStateStack.pop();
				processingStateStack.push(
						new SqmQueryPartCreationProcessingStateStandardImpl(
								operandProcessingState,
								selectStatement,
								this
						)
				);
				@SuppressWarnings("unchecked")
				final var queryPart = (SqmQueryPart<X>) visitNestedQueryExpression( nestedQueryContext );
				queryParts.add( queryPart );
			}
			// else if QueryOrderExpressionContext, nothing to do
		}
		finally {
			processingStateStack.pop();
		}
		return queryGroup;
	}

	@Override
	public SetOperator visitSetOperator(HqlParser.SetOperatorContext ctx) {
		final var token = ( (TerminalNode) ctx.getChild( 0 ) ).getSymbol();
		final boolean all = ctx.getChildCount() == 2;
		return switch ( token.getType() ) {
			case UNION -> all ? SetOperator.UNION_ALL : SetOperator.UNION;
			case INTERSECT -> all ? SetOperator.INTERSECT_ALL : SetOperator.INTERSECT;
			case EXCEPT -> all ? SetOperator.EXCEPT_ALL : SetOperator.EXCEPT;
			default -> throw new ParsingException( "Unrecognized set operator: " + token.getText() );
		};
	}

	protected void visitLimitOffset(SqmQueryPart<?> sqmQueryPart, HqlParser.LimitOffsetContext ctx) {
		if ( ctx != null ) {
			final var limitClauseContext = ctx.limitClause();
			final var offsetClauseContext = ctx.offsetClause();
			final var fetchClauseContext = ctx.fetchClause();
			if ( limitClauseContext != null || offsetClauseContext != null || fetchClauseContext != null ) {
				if ( getCreationOptions().useStrictJpaCompliance() ) {
					throw new StrictJpaComplianceViolation(
							StrictJpaComplianceViolation.Type.LIMIT_OFFSET_CLAUSE
					);
				}

				if ( processingStateStack.depth() > 1 && sqmQueryPart.getOrderByClause() == null ) {
					throw new SemanticException(
							"A 'limit', 'offset', or 'fetch' clause requires an 'order by' clause when used in a subquery",
							query
					);
				}

				setOffsetFetchLimit( sqmQueryPart, limitClauseContext, offsetClauseContext, fetchClauseContext );
			}
		}
	}

	protected void visitOrderBy(SqmQueryPart<?> sqmQueryPart, HqlParser.OrderByClauseContext ctx) {
		if ( ctx != null ) {
			if ( creationOptions.useStrictJpaCompliance() && processingStateStack.depth() > 1 ) {
				throw new StrictJpaComplianceViolation(
						StrictJpaComplianceViolation.Type.SUBQUERY_ORDER_BY
				);
			}
			sqmQueryPart.setOrderByClause( visitOrderByClause( ctx ) );
		}
	}

	@SuppressWarnings("unchecked")
	private void setOffsetFetchLimit(SqmQueryPart<?> sqmQueryPart, HqlParser.LimitClauseContext limitClauseContext, HqlParser.OffsetClauseContext offsetClauseContext, HqlParser.FetchClauseContext fetchClauseContext) {
		// these casts are all fine because the parser only accepts literals and parameters
		sqmQueryPart.setOffsetExpression( (SqmExpression<? extends Number>) visitOffsetClause(offsetClauseContext) );
		if ( limitClauseContext == null ) {
			sqmQueryPart.setFetchExpression(
					(SqmExpression<? extends Number>) visitFetchClause(fetchClauseContext),
					visitFetchClauseType(fetchClauseContext)
			);
		}
		else if ( fetchClauseContext == null ) {
			sqmQueryPart.setFetchExpression( (SqmExpression<? extends Number>) visitLimitClause(limitClauseContext) );
		}
		else {
			throw new SemanticException("The 'limit' and 'fetch' clauses may not be used together", query );
		}
	}

	@Override
	public SqmQuerySpec<?> visitQuery(HqlParser.QueryContext ctx) {
		final var sqmQuerySpec = currentQuerySpec();

		final var fromClauseContext = ctx.fromClause();
		final var whereClauseContext = ctx.whereClause();
		final var groupByClauseContext = ctx.groupByClause();
		final var havingClauseContext = ctx.havingClause();
		final var selectClauseContext = ctx.selectClause();

		if ( havingClauseContext != null && groupByClauseContext == null ) {
			throw new SemanticException( "Query has 'having' but no 'group by'", query );
		}

		// visit from clause first!!!
		final var fromClause =
				fromClauseContext == null
						? buildInferredFromClause( selectClauseContext )
						: visitFromClause( fromClauseContext );
		sqmQuerySpec.setFromClause( fromClause );

		final var selectClause =
				selectClauseContext == null
						? buildInferredSelectClause( fromClause )
						: visitSelectClause( selectClauseContext );
		sqmQuerySpec.setSelectClause( selectClause );

		final var whereClause = new SqmWhereClause( nodeBuilder() );
		if ( whereClauseContext != null ) {
			whereClause.setPredicate( (SqmPredicate) whereClauseContext.accept( this ) );
		}
		sqmQuerySpec.setWhereClause( whereClause );

		if ( groupByClauseContext != null ) {
			sqmQuerySpec.setGroupByClauseExpressions( visitGroupByClause( groupByClauseContext ) );
		}
		if ( havingClauseContext != null ) {
			sqmQuerySpec.setHavingClausePredicate( visitHavingClause( havingClauseContext ) );
		}

		return sqmQuerySpec;
	}

	private SqmFromClause buildInferredFromClause(HqlParser.SelectClauseContext selectClauseContext) {
		if ( selectClauseContext != null || processingStateStack.depth() > 1  ) {
			// when there's an explicit 'select', or in a subquery, we never infer the 'from'
			return new SqmFromClause();
		}
		else {
			if ( creationOptions.useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation(
						"Encountered implicit 'from' clause, but strict JPQL compliance was requested",
						StrictJpaComplianceViolation.Type.IMPLICIT_FROM
				);
			}

			final var fromClause = new SqmFromClause();
			final var entityDescriptor = getResultEntity();
			if ( entityDescriptor != null ) {
				final SqmRoot<R> sqmRoot =
						new SqmRoot<>( entityDescriptor, "_0", false, nodeBuilder() );
				processingStateStack.getCurrent().getPathRegistry().register( sqmRoot );
				fromClause.addRoot( sqmRoot );
			}
			return fromClause;
		}
	}

	private EntityDomainType<R> getResultEntity() {
		final var jpaMetamodel = creationContext.getJpaMetamodel();
		if ( expectedResultEntity != null ) {
			final var entityDescriptor = jpaMetamodel.findEntityType( expectedResultEntity );
			if ( entityDescriptor == null ) {
				throw new SemanticException( "Query has no 'from' clause, and the result type '"
						+ expectedResultEntity + "' is not an entity type", query );
			}
			//noinspection unchecked
			return (EntityDomainType<R>) entityDescriptor;
		}
		else if ( expectedResultType != null ) {
			final var entityDescriptor = jpaMetamodel.findEntityType( expectedResultType );
			if ( entityDescriptor == null ) {
				throw new SemanticException( "Query has no 'from' clause, and the result type '"
						+ expectedResultTypeShortName + "' is not an entity type", query );
			}
			return entityDescriptor;
		}
		else {
			return null;
		}
	}

	protected SqmSelectClause buildInferredSelectClause(SqmFromClause fromClause) {
		if ( fromClause.getNumberOfRoots() == 0 ) {
			throw new SemanticException( "query has no 'select' clause, and no root entities"
					+ " (every selection query must have an explicit 'select', an explicit 'from', or an explicit entity result type)",
					query );
		}

		final var nodeBuilder = nodeBuilder();
		for ( var sqmRoot : fromClause.getRoots() ) {
			if ( "this".equals( sqmRoot.getExplicitAlias() ) ) {
				// we found an entity with the alias 'this'
				// assigned explicitly, JPA says we should
				// infer the select list 'select this'
				final var selectClause =
						new SqmSelectClause( false, 1, nodeBuilder );
				selectClause.addSelection( new SqmSelection<>( sqmRoot, "this", nodeBuilder) );
				return selectClause;
			}
		}

		if ( expectedResultType == null ) {
			if ( processingStateStack.getCurrent().getProcessingQuery() instanceof SqmSubQuery ) {
				// a subquery ... the following is a bit arbitrary
				final var selectClause = new SqmSelectClause( false, nodeBuilder );
				fromClause.visitRoots( sqmRoot -> {
					selectClause.addSelection( new SqmSelection<>( sqmRoot, sqmRoot.getAlias(), nodeBuilder) );
					applyJoinsToInferredSelectClause( sqmRoot, selectClause );
				} );
				return selectClause;
			}
			else {
				// no result type was specified (and this isn't a subquery)
				// if there's a single root entity with no non-fetch joins,
				// we may safely assume the query returns that entity
				if ( fromClause.getNumberOfRoots() == 1 ) {
					final var sqmRoot = fromClause.getRoots().get(0);
					if ( sqmRoot.hasImplicitlySelectableJoin() ) {
						// the entity has joins, and doesn't explicitly have
						// the alias 'this', so the 'select' list cannot be
						// inferred
						throw new SemanticException( "Query has no 'select' clause, and joins, but no result type was given"
								+ " (pass an explicit result type to 'createQuery()')", query );
					}
					// exactly one root entity, and no joins - this includes
					// the case where JPA says the entity has an implicit alias
					// 'this', and that we should infer 'select this', but we
					// accept even the case where the entity has an explicit
					// alias, and infer 'select explicit_alias'
					final var selectClause =
							new SqmSelectClause( false, 1, nodeBuilder );
					selectClause.addSelection( new SqmSelection<>( sqmRoot, sqmRoot.getAlias(), nodeBuilder) );
					return selectClause;
				}
				else {
					// there's more than one entity, and no entity is 'this',
					// therefore the 'select' list cannot be inferred
					throw new SemanticException( "Query has no 'select' clause, and multiple root entities, but no result type was given"
							+ " (pass an explicit result type to 'createQuery()')", query );
				}
			}
		}
		else {
			// we have an explicit result type, so we can use that to
			// help infer the 'select' list
			if ( creationContext.getJpaMetamodel().findEntityType( expectedResultType ) != null ) {
				// the result type is an entity class
				if ( fromClause.getNumberOfRoots() > 1 ) {
					// multiple root entities
					throw new SemanticException( "Query has no 'select' clause, and multiple root entities, but query result type is an entity class"
							+ " (specify an explicit 'select' list, or a different result type, for example, 'Object[].class')",
							query );
				}
				else {
					final var sqmRoot = fromClause.getRoots().get(0);
					if ( sqmRoot instanceof SqmCteRoot ) {
						throw new SemanticException( "Query has no 'select' clause, and the 'from' clause refers to a CTE, but query result type is an entity class"
								+ " (specify an explicit 'select' list)",
								query );
					}
					else {
						// exactly one root entity, return it
						// (joined entities are not returned)
						final var selectClause =
								new SqmSelectClause( false, 1, nodeBuilder );
						selectClause.addSelection( new SqmSelection<>( sqmRoot, sqmRoot.getAlias(), nodeBuilder) );
						return selectClause;
					}
				}
			}
			else {
				// the result type is not an entity class, and so
				// it must be some sort of object which packages
				// a multi-element projection list - let's return
				// all root entities and non-fetch joins, and see
				// later on if the result type can really hold them
				final var selectClause = new SqmSelectClause( false, nodeBuilder );
				fromClause.visitRoots( sqmRoot -> {
					selectClause.addSelection( new SqmSelection<>( sqmRoot, sqmRoot.getAlias(), nodeBuilder) );
					applyJoinsToInferredSelectClause( sqmRoot, selectClause );
				} );
				return selectClause;
			}
		}
	}

	private void applyJoinsToInferredSelectClause(SqmFrom<?,?> sqm, SqmSelectClause selectClause) {
		sqm.visitSqmJoins( sqmJoin -> {
			if ( sqmJoin.isImplicitlySelectable() ) {
				selectClause.addSelection( new SqmSelection<>( sqmJoin, sqmJoin.getAlias(), nodeBuilder() ) );
				applyJoinsToInferredSelectClause( sqmJoin, selectClause );
			}
		} );
	}

	@Override
	public SqmSelectClause visitSelectClause(HqlParser.SelectClauseContext ctx) {
		// todo (6.0) : primer a select-clause-specific SemanticPathPart into the stack
		final var selectClause =
				new SqmSelectClause( ctx.DISTINCT() != null, nodeBuilder() );
		final var selectionListContext = ctx.selectionList();
		for ( HqlParser.SelectionContext selectionContext : selectionListContext.selection() ) {
			selectClause.addSelection( visitSelection( selectionContext ) );
		}
		return selectClause;
	}

	@Override
	public SqmSelection<?> visitSelection(HqlParser.SelectionContext ctx) {
		final var selectableNode = visitSelectableNode( ctx );
		final String resultIdentifier = extractAlias( ctx.variable() );

		final var selection = new SqmSelection<>(
				selectableNode,
				// NOTE: SqmSelection forces the alias down to its selectableNode.
				//		 - no need to do that here
				resultIdentifier,
				nodeBuilder()
		);

		// if the node is not a dynamic-instantiation, register it with
		// the path-registry
		if ( !(selectableNode instanceof SqmDynamicInstantiation) ) {
			processingStateStack.getCurrent().getPathRegistry().register( selection );
		}

		return selection;
	}

	private SqmSelectableNode<?> visitSelectableNode(HqlParser.SelectionContext ctx) {
		final var expressionOrPredicate = ctx.selectExpression().expressionOrPredicate();
		if ( expressionOrPredicate != null ) {
			final var pluralCollectionFunctionSelection =
					visitPluralCollectionFunctionSelection( expressionOrPredicate );
			return pluralCollectionFunctionSelection == null
					? pluralPathSelection( (SqmSelectableNode<?>) expressionOrPredicate.accept( this ) )
					: pluralCollectionFunctionSelection;
		}
		else {
			return (SqmSelectableNode<?>) ctx.selectExpression().accept( this );
		}
	}

	private SqmSelectableNode<?> pluralPathSelection(SqmSelectableNode<?> selectableNode) {
		if ( selectableNode instanceof SqmPluralValuedSimplePath<?> pluralPath ) {
			// Raw plural-attribute selections are not strictly JPA compliant.
			if ( creationOptions.useStrictJpaCompliance() ) {
				QUERY_LOGGER.rawPluralAttributeSelection( pluralPath.getAlias() );
			}
			return new SqmPluralPartSelectionPath<>( pluralPath, null );
		}
		else if ( selectableNode instanceof SqmPath<?> sqmPath
				&& (sqmPath.getReferencedPathSource() instanceof PluralPersistentAttribute
					|| sqmPath.getReferencedPathSource() instanceof AnonymousTupleType<?> tupleType
					&& tupleType.findSubPathSource( CollectionPart.Nature.ELEMENT.getName() ) != null ) ) {
			// for plural-join selections, use the element path as the selection
			//		- this is not strictly JPA compliant
			if ( creationOptions.useStrictJpaCompliance() ) {
				QUERY_LOGGER.rawPluralAttributeSelection( sqmPath.getAlias() );
			}
			final var elementPath =
					sqmPath.resolvePathPart( CollectionPart.Nature.ELEMENT.getName(), true, this );
			processingStateStack.getCurrent().getPathRegistry().register( elementPath );
			return elementPath;
		}
		return selectableNode;
	}

	private SqmSelectableNode<?> visitPluralCollectionFunctionSelection(
			HqlParser.ExpressionOrPredicateContext expressionOrPredicate) {
		if ( expressionOrPredicate.expression()
					instanceof HqlParser.BarePrimaryExpressionContext barePrimaryExpression
				&& barePrimaryExpression.primaryExpression()
						instanceof HqlParser.FunctionExpressionContext functionExpression
				&& functionExpression.pathContinuation() == null
				&& functionExpression.slicedPathAccessFragment() == null
				&& functionExpression.indexedPathAccessFragment() == null ) {
			final var collectionFunctionMisuse = functionExpression.function().collectionFunctionMisuse();
			if ( collectionFunctionMisuse != null ) {
				return visitCollectionFunctionSelection( collectionFunctionMisuse );
			}
		}
		return null;
	}

	private SqmPluralPartSelectionPath<?> visitCollectionFunctionSelection(
			HqlParser.CollectionFunctionMisuseContext ctx) {
		if ( getCreationOptions().useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
		}

		final var pluralAttributePath = consumeDomainPath( ctx.path() );
		final var firstNode = (TerminalNode) ctx.getChild( 0 ).getChild( 0 );

		if ( !( pluralAttributePath.getReferencedPathSource() instanceof PluralPersistentAttribute<?, ?, ?> ) ) {
			throw new FunctionArgumentException(
					String.format(
							"Argument '%s' of '%s()' function is not a plural path ",
							pluralAttributePath.getNavigablePath(),
							firstNode.getSymbol().getText()
					)
			);
		}

		return new SqmPluralPartSelectionPath<>(
				(SqmPluralValuedSimplePath<?>) pluralAttributePath,
				collectionFunctionNature( firstNode )
		);
	}

	@Override
	public SqmDynamicInstantiation<?> visitInstantiation(HqlParser.InstantiationContext ctx) {
		final var dynamicInstantiation = visitInstantiationTarget( ctx.instantiationTarget() );
		for ( var arg : ctx.instantiationArguments().instantiationArgument() ) {
			dynamicInstantiation.addArgument( visitInstantiationArgument( arg ) );
		}

		final var typeConfiguration = creationContext.getTypeConfiguration();
		if ( !dynamicInstantiation.checkInstantiation( typeConfiguration ) ) {
			throw new SemanticException( dynamicInstantiation.getInstantiationError( typeConfiguration ), query );
		}

		return dynamicInstantiation;
	}

	@Override
	public SqmDynamicInstantiation<?> visitInstantiationTarget(HqlParser.InstantiationTargetContext ctx) {
		if ( ctx.MAP() != null ) {
			return forMapInstantiation( mapJavaType, nodeBuilder() );
		}
		else if ( ctx.LIST() != null ) {
			return forListInstantiation( listJavaType, nodeBuilder() );
		}
		else {
			final var simplePath = ctx.simplePath();
			if ( simplePath == null ) {
				throw new SyntaxException( "Missing instantiation target type" );
			}
			final String className = instantiationClassName( simplePath );
			try {
				return forClassInstantiation( resolveInstantiationTargetType( className ), nodeBuilder() );
			}
			catch (ClassLoadingException e) {
				throw new SemanticException( "Could not resolve class '" + className + "' named for instantiation", query );
			}
		}
	}

	private String instantiationClassName(HqlParser.SimplePathContext ctx) {
		final String name = ctx.getText();
		return expectedResultTypeName != null && expectedResultTypeShortName.equals( name )
				? expectedResultTypeName
				: name;
	}

	private JavaType<?> resolveInstantiationTargetType(String className) {
		final String qualifiedName = creationContext.getJpaMetamodel().qualifyImportableName( className );
		final var targetJavaType = creationContext.classForName( qualifiedName );
		return creationContext.getTypeConfiguration().getJavaTypeRegistry().resolveDescriptor( targetJavaType );
	}

	@Override
	public SqmDynamicInstantiationArgument<?> visitInstantiationArgument(HqlParser.InstantiationArgumentContext ctx) {
		final var variable = ctx.variable();
		final String alias = variable == null ? null : extractAlias( variable );
		final var expressionOrPredicate = ctx.instantiationArgumentExpression().expressionOrPredicate();
		final var collectionFunctionSelection =
				expressionOrPredicate == null
						? null
						: visitPluralCollectionFunctionSelection( expressionOrPredicate );
		final var argExpression = collectionFunctionSelection == null
				? pluralPathSelection( (SqmSelectableNode<?>) ctx.instantiationArgumentExpression().accept( this ) )
				: collectionFunctionSelection;
		final var argument = new SqmDynamicInstantiationArgument<>( argExpression, alias, nodeBuilder() );
		if ( !(argExpression instanceof SqmDynamicInstantiation) ) {
			processingStateStack.getCurrent().getPathRegistry().register( argument );
		}
		return argument;
	}

	@Override
	public SqmPath<?> visitJpaSelectObjectSyntax(HqlParser.JpaSelectObjectSyntaxContext ctx) {
		final var alias = ctx.getChild( 2 ).getText();
		final var sqmFromByAlias =
				processingStateStack.getCurrent().getPathRegistry()
					.findFromByAlias( alias, true );
		if ( sqmFromByAlias == null ) {
			throw new SemanticException( "Could not resolve alias '" +  alias
					+ "' in selection [" + ctx.getText() + "]",
					query );
		}
		return sqmFromByAlias;
	}

	@Override
	public List<SqmExpression<?>> visitGroupByClause(HqlParser.GroupByClauseContext ctx) {
		final var groupByExpressionContexts = ctx.groupByExpression();
		final int size = groupByExpressionContexts.size();
		final List<SqmExpression<?>> expressions = new ArrayList<>( size );
		for ( int i = 0; i < size; i++ ) {
			expressions.add( (SqmExpression<?>) groupByExpressionContexts.get( i ).accept( this ) );
		}
		return expressions;
	}

	private SqmExpression<?> resolveOrderByOrGroupByExpression(
			String clause,
			ParseTree child,
			boolean definedCollate,
			boolean allowPositionalOrAliases) {
		final var nodeBuilder = nodeBuilder();
		final var processingState = processingStateStack.getCurrent();
		final var processingQuery = processingState.getProcessingQuery();
		final var queryPart = sqmQueryPart( processingQuery );
		if ( child instanceof TerminalNode ) {
			if ( definedCollate ) {
				// This is syntactically disallowed
				throw new SyntaxException( "'collate' is not allowed for position based 'order by' or 'group by' items" );
			}
			else if ( !allowPositionalOrAliases ) {
				// This is syntactically disallowed
				throw new SyntaxException( "Position based 'order by' is not allowed in 'over' or 'within group' clauses" );
			}

			final int position = Integer.parseInt( child.getText() );

			// make sure this selection exists
			final var nodeByPosition = nodeByPosition( queryPart, position, processingState );
			if ( nodeByPosition == null ) {
				throw new SemanticException( "Numeric literal '" + position
						+ "' used in '" + clause + "' does not match a registered select item",
						query );
			}

			return new SqmAliasedNodeRef(
					position,
					nodeBuilder.resolveExpressible( integerDomainType ),
					nodeBuilder
			);
		}
		else if ( child instanceof HqlParser.IdentifierContext identifierContext ) {
			final String identifierText = visitIdentifier( identifierContext );
			if ( queryPart instanceof SqmQueryGroup<?> ) {
				// If the current query part is a query group, check if the text matches
				// an attribute name of one of the selected SqmFrom elements or the path source name of a SqmPath
				SqmFrom<?, ?> found = null;
				int sqmPosition = 0;
				final var selections = queryPart.getFirstQuerySpec().getSelectClause().getSelections();
				for ( int i = 0; i < selections.size(); i++ ) {
					final var sqmSelection = selections.get( i );
					if ( identifierText.equals( sqmSelection.getAlias() ) ) {
						return new SqmAliasedNodeRef(
								i + 1,
								nodeBuilder.getIntegerType(),
								nodeBuilder
						);
					}
					final var selectableNode = sqmSelection.getSelectableNode();
					if ( selectableNode instanceof SqmFrom<?, ?> fromElement ) {
						if ( fromElement.getReferencedPathSource().findSubPathSource( identifierText ) != null ) {
							if ( sqmPosition != 0 ) {
								throw new IllegalStateException(
										"Multiple from elements expose unqualified attribute: " + identifierText );
							}
							found = fromElement;
							sqmPosition = i + 1;
						}
					}
					else if ( selectableNode instanceof SqmPath<?> path ) {
						if ( identifierText.equals( path.getReferencedPathSource().getPathName() ) ) {
							if ( sqmPosition != 0 ) {
								throw new IllegalStateException(
										"Multiple from elements expose unqualified attribute: " + identifierText );
							}
							sqmPosition = i + 1;
						}
					}
				}
				if ( found != null ) {
					return new SqmAliasedNodeRef(
							sqmPosition,
							found.getNavigablePath().append( identifierText ),
							nodeBuilder.getIntegerType(),
							nodeBuilder
					);
				}
				else if ( sqmPosition != 0 ) {
					return new SqmAliasedNodeRef(
							sqmPosition,
							nodeBuilder.getIntegerType(),
							nodeBuilder
					);
				}
			}
			else {
				final Integer correspondingPosition =
						allowPositionalOrAliases
								? processingState.getPathRegistry()
										.findAliasedNodePosition( identifierText )
								: null;
				if ( correspondingPosition != null ) {
					if ( definedCollate ) {
						// This is syntactically disallowed
						throw new SyntaxException( "'collate' is not allowed for alias-based 'order by' or 'group by' items" );
					}
					return new SqmAliasedNodeRef(
							correspondingPosition,
							nodeBuilder.resolveExpressible( integerDomainType ),
							nodeBuilder
					);
				}

				final var sqmFrom =
						processingState.getPathRegistry()
								.findFromByAlias( identifierText, true );
				if ( sqmFrom != null ) {
					if ( definedCollate ) {
						// This is syntactically disallowed
						throw new SyntaxException( "'collate' is not allowed for alias-based 'order by' or 'group by' items" );
					}
					// this will group-by all the sub-parts in the from-element's model part
					return sqmFrom;
				}

				final var dotIdentifierConsumer = dotIdentifierConsumerStack.getCurrent();
				dotIdentifierConsumer.consumeIdentifier( identifierText, true, true );
				return (SqmExpression<?>) dotIdentifierConsumer.getConsumedPart();
			}
		}

		return (SqmExpression<?>) child.accept( this );
	}

	private SqmAliasedNode<?> nodeByPosition(SqmQueryPart<?> queryPart, int position, SqmCreationProcessingState processingState) {
		if ( queryPart instanceof SqmQueryGroup<?> ) {
			final var selections = queryPart.getFirstQuerySpec().getSelectClause().getSelections();
			return position <= selections.size() ? selections.get( position - 1 ) : null;
		}
		else {
			return processingState.getPathRegistry().findAliasedNodeByPosition( position );
		}
	}

	private static SqmQueryPart<?> sqmQueryPart(SqmQuery<?> processingQuery) {
		if ( processingQuery instanceof SqmInsertSelectStatement<?> insertSelectStatement ) {
			return insertSelectStatement.getSelectQueryPart();
		}
		else if ( processingQuery instanceof SqmSelectQuery<?> selectQuery ) {
			return selectQuery.getQueryPart();
		}
		else {
			return null;
		}
	}

	@Override
	public SqmExpression<?> visitGroupByExpression(HqlParser.GroupByExpressionContext ctx) {
		return resolveOrderByOrGroupByExpression( "group by", ctx.getChild( 0 ), ctx.getChildCount() > 1, true );
	}

	@Override
	public SqmPredicate visitHavingClause(HqlParser.HavingClauseContext ctx) {
		return (SqmPredicate) ctx.getChild( 1 ).accept( this );
	}

	@Override
	public SqmOrderByClause visitOrderByClause(HqlParser.OrderByClauseContext ctx) {
		return visitOrderByClause( ctx, true );
	}

	private SqmOrderByClause visitOrderByClause(HqlParser.OrderByClauseContext ctx, boolean allowPositionalOrAliases) {
		final var sortSpecificationContexts = ctx.sortSpecification();
		final int size = sortSpecificationContexts.size();
		final var orderByClause = new SqmOrderByClause( size );
		for ( int i = 0; i < size; i++ ) {
			orderByClause.addSortSpecification( visitSortSpecification(
					sortSpecificationContexts.get( i ),
					allowPositionalOrAliases
			) );
		}
		return orderByClause;
	}

	@Override
	public SqmSortSpecification visitSortSpecification(HqlParser.SortSpecificationContext ctx) {
		return visitSortSpecification( ctx, true );
	}

	private SqmSortSpecification visitSortSpecification(
			HqlParser.SortSpecificationContext ctx,
			boolean allowPositionalOrAliases) {
		final var sortExpression = visitSortExpression( ctx.sortExpression(), allowPositionalOrAliases );
		if ( sortExpression == null ) {
			throw new SemanticException( "Could not resolve sort expression: '" + ctx.sortExpression().getText() + "'",
					query );
		}
		if ( sortExpression instanceof SqmLiteral || sortExpression instanceof SqmParameter ) {
			QUERY_LOGGER.sortingByConstant( sortExpression );
		}
		return new SqmSortSpecification( sortExpression, sortOrder( ctx ), nullPrecedence( ctx ) );
	}

	private static SortDirection sortOrder(HqlParser.SortSpecificationContext ctx) {
		return ctx.sortDirection() == null || ctx.sortDirection().DESC() == null
				? SortDirection.ASCENDING
				: SortDirection.DESCENDING;
	}

	private static Nulls nullPrecedence(HqlParser.SortSpecificationContext ctx) {
		if ( ctx.nullsPrecedence() == null ) {
			return Nulls.NONE;
		}
		else {
			if ( ctx.nullsPrecedence().FIRST() != null ) {
				return Nulls.FIRST;
			}
			else if ( ctx.nullsPrecedence().LAST() != null ) {
				return Nulls.LAST;
			}
			else {
				throw new ParsingException( "Unrecognized null precedence" );
			}
		}
	}

	@Override
	public SqmExpression<?> visitSortExpression(HqlParser.SortExpressionContext ctx) {
		return visitSortExpression( ctx, true );
	}

	public SqmExpression<?> visitSortExpression(HqlParser.SortExpressionContext ctx, boolean allowPositionalOrAliases) {
		return resolveOrderByOrGroupByExpression(
				"order by",
				ctx.getChild( 0 ),
				ctx.getChildCount() > 1,
				allowPositionalOrAliases
		);
	}

	private SqmQuerySpec<?> currentQuerySpec() {
		final var processingQuery = processingStateStack.getCurrent().getProcessingQuery();
		if ( processingQuery instanceof SqmInsertSelectStatement<?> insertSelectStatement ) {
			return insertSelectStatement.getSelectQueryPart().getLastQuerySpec();
		}
		else if ( processingQuery instanceof SqmSelectQuery<?> selectQuery ) {
			return selectQuery.getQueryPart().getLastQuerySpec();
		}
		else {
			throw new AssertionFailure( "Unrecognized SqmQuery type" );
		}
	}

	private <X> void setCurrentQueryPart(SqmQueryPart<X> queryPart) {
		@SuppressWarnings("unchecked")
		final var processingQuery = (SqmQuery<X>) processingStateStack.getCurrent().getProcessingQuery();
		if ( processingQuery instanceof SqmInsertSelectStatement<X> insertSelectStatement ) {
			insertSelectStatement.setSelectQueryPart( queryPart );
		}
		else if ( processingQuery instanceof AbstractSqmSelectQuery<X> selectQuery ) {
			selectQuery.setQueryPart( queryPart );
		}
		else {
			throw new AssertionFailure( "Unrecognized SqmQuery type" );
		}
	}

	@Override
	public SqmExpression<?> visitLimitClause(HqlParser.LimitClauseContext ctx) {
		return ctx == null ? null : (SqmExpression<?>) ctx.parameterOrIntegerLiteral().accept( this );

	}

	@Override
	public SqmExpression<?> visitOffsetClause(HqlParser.OffsetClauseContext ctx) {
		return ctx == null ? null : (SqmExpression<?>) ctx.parameterOrIntegerLiteral().accept( this );

	}

	@Override
	public SqmExpression<?> visitFetchClause(HqlParser.FetchClauseContext ctx) {
		if ( ctx == null ) {
			return null;
		}
		else {
			final var fetchCountOrPercent = ctx.fetchCountOrPercent();
			if ( fetchCountOrPercent.PERCENT() == null ) {
				return (SqmExpression<?>)
						fetchCountOrPercent.parameterOrIntegerLiteral().accept( this );
			}
			else {
				return (SqmExpression<?>)
						fetchCountOrPercent.parameterOrNumberLiteral().accept( this );
			}
		}
	}

	private FetchClauseType visitFetchClauseType(HqlParser.FetchClauseContext ctx) {
		if ( ctx == null ) {
			return FetchClauseType.ROWS_ONLY;
		}
		else if ( ctx.fetchCountOrPercent().PERCENT() == null ) {
			return ctx.TIES() == null ? FetchClauseType.ROWS_ONLY : FetchClauseType.ROWS_WITH_TIES;
		}
		else {
			return ctx.TIES() == null ? FetchClauseType.PERCENT_ONLY : FetchClauseType.PERCENT_WITH_TIES;
		}
	}

	@Override
	public Object visitSyntacticPathExpression(HqlParser.SyntacticPathExpressionContext ctx) {
		SemanticPathPart part = visitSyntacticDomainPath( ctx.syntacticDomainPath() );
		if ( ctx.getChildCount() == 2 ) {
			dotIdentifierConsumerStack.push(
					new BasicDotIdentifierConsumer( part, this ) {
						@Override
						protected void reset() {
						}
					}
			);
			try {
				part = (SemanticPathPart) ctx.pathContinuation().simplePath().accept( this );
			}
			finally {
				dotIdentifierConsumerStack.pop();
			}
		}
		return part instanceof DomainPathPart domainPathPart ? domainPathPart.getSqmExpression() : part;
	}

	@Override
	public Object visitGeneralPathExpression(HqlParser.GeneralPathExpressionContext ctx) {
		final var part = visitGeneralPathFragment( ctx.generalPathFragment() );
		return part instanceof DomainPathPart domainPathPart ? domainPathPart.getSqmExpression() : part;
	}

	@Override
	public Object visitFunctionExpression(HqlParser.FunctionExpressionContext ctx) {
		final var slicedFragmentsCtx = ctx.slicedPathAccessFragment();
		if ( slicedFragmentsCtx != null ) {
			final List<HqlParser.ExpressionContext> slicedFragments = slicedFragmentsCtx.expression();
			return getFunctionDescriptor( "array_slice" ).generateSqmExpression(
					List.of(
							(SqmTypedNode<?>) visitFunction( ctx.function() ),
							(SqmTypedNode<?>) slicedFragments.get( 0 ).accept( this ),
							(SqmTypedNode<?>) slicedFragments.get( 1 ).accept( this )
					),
					null,
					queryEngine()
			);
		}
		else {
			final var function = (SqmExpression<?>) visitFunction( ctx.function() );
			final var indexedPathAccessFragment = ctx.indexedPathAccessFragment();
			final var pathContinuation = ctx.pathContinuation();
			if ( indexedPathAccessFragment == null && pathContinuation == null ) {
				return function;
			}
			else {
				return visitPathContinuation(
						visitIndexedPathAccessFragment( (SemanticPathPart) function, indexedPathAccessFragment ),
						pathContinuation
				);
			}
		}
	}

	@Override
	public SqmExpression<?> visitParameterOrIntegerLiteral(HqlParser.ParameterOrIntegerLiteralContext ctx) {
		return ctx.INTEGER_LITERAL() != null
				? integerLiteral( ctx.INTEGER_LITERAL().getText() )
				: (SqmExpression<?>) ctx.parameter().accept( this );
	}

	@Override
	public SqmExpression<?> visitParameterOrNumberLiteral(HqlParser.ParameterOrNumberLiteralContext ctx) {
		if ( ctx.INTEGER_LITERAL() != null ) {
			return integerLiteral( ctx.INTEGER_LITERAL().getText() );
		}
		else if ( ctx.FLOAT_LITERAL() != null ) {
			return floatLiteral( ctx.FLOAT_LITERAL().getText() );
		}
		else if ( ctx.DOUBLE_LITERAL() != null ) {
			return doubleLiteral( ctx.DOUBLE_LITERAL().getText() );
		}
		else if ( ctx.parameter() != null ) {
			return (SqmExpression<?>) ctx.parameter().accept( this );
		}
		else if ( ctx.getChild( 0 ) instanceof TerminalNode firstChild ) {
			return switch ( firstChild.getSymbol().getType() ) {
				case HqlParser.INTEGER_LITERAL -> integerLiteral( ctx.getChild( 0 ).getText() );
				case HqlParser.FLOAT_LITERAL -> floatLiteral( ctx.getChild( 0 ).getText() );
				case HqlParser.DOUBLE_LITERAL -> doubleLiteral( ctx.getChild( 0 ).getText() );
				default -> throw new UnsupportedOperationException( "Unsupported literal: " + ctx.getChild( 0 ).getText() );
			};
		}
		else {
			return (SqmExpression<?>) ctx.getChild( 0 ).accept( this );
		}
	}

	public String getEntityName(HqlParser.EntityNameContext parserEntityName) {
		final var entityName = new StringBuilder();
		final var identifierList = parserEntityName.identifier();
		final int size = identifierList.size();
		for ( int i = 0; i < size; i++ ) {
			final var id = identifierList.get( i );
			if ( i > 0) {
				entityName.append( '.' );
			}
			entityName.append( visitIdentifier( id ) );
		}
		return entityName.toString();
	}

	@Override
	public String visitIdentifier(HqlParser.IdentifierContext ctx) {
		final var child = ctx.getChild( 0 );
		return child instanceof TerminalNode
				? child.getText()
				: visitNakedIdentifier( (HqlParser.NakedIdentifierContext) child );
	}

	@Override
	public String visitNakedIdentifier(HqlParser.NakedIdentifierContext ctx) {
		final var node = (TerminalNode) ctx.getChild( 0 );
		final String text = node.getText();
		return node.getSymbol().getType() == QUOTED_IDENTIFIER
				? unquoteIdentifier( text )
				: text;
	}

	@Override
	public EntityDomainType<?> visitEntityName(HqlParser.EntityNameContext parserEntityName) {
		final String entityName = getEntityName( parserEntityName );
		final var entityReference = getJpaMetamodel().getHqlEntityReference( entityName );
		if ( entityReference == null ) {
			throw new UnknownEntityException( "Could not resolve target entity '" + entityName + "'", entityName );
		}
		checkFQNEntityNameJpaComplianceViolationIfNeeded( entityName, entityReference );
		if ( entityReference instanceof SqmPolymorphicRootDescriptor<?>
				&& getCreationOptions().useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					"Encountered the use of a non entity name [" + entityName + "], " +
							"but strict JPQL compliance was requested which doesn't allow this",
					StrictJpaComplianceViolation.Type.NON_ENTITY_NAME
			);
		}
		return entityReference;
	}

	@Override
	public SqmFromClause visitFromClause(HqlParser.FromClauseContext parserFromClause) {
		final var roots = parserFromClause.entityWithJoins();
		final var fromClause = new SqmFromClause( roots.size() );

		//have to do this here because visiting the from-elements needs it
		currentQuerySpec().setFromClause( fromClause );

		SqmFrom<?, ?> primaryFrom = null;
		for ( var root : roots ) {
			final var sqmFrom = (SqmFrom<?, ?>) root.fromRoot().accept( this );
			// A correlated path is a join on a correlation already registered in the from clause.
			if ( sqmFrom instanceof SqmRoot<?> sqmRoot ) {
				if ( primaryFrom != null && creationOptions.useStrictJpaCompliance() ) {
					// JPA treats secondary roots as cross joins for alias scoping and join ordering.
					handleRootAsCrossJoin( primaryFrom, sqmRoot, this );
					consumeJoins( root, primaryFrom );
					continue;
				}
				// A join may introduce a correlation. Keep the root before it in the FROM clause.
				fromClause.addRoot( sqmRoot );
			}
			if ( primaryFrom == null ) {
				primaryFrom = sqmFrom;
			}
			consumeJoins( root, sqmFrom );
		}

		return fromClause;
	}

	@Override
	public SqmRoot<?> visitEntityWithJoins(HqlParser.EntityWithJoinsContext parserSpace) {
		final var sqmFrom = (SqmFrom<?, ?>) parserSpace.fromRoot().accept( this );
		consumeJoins( parserSpace, sqmFrom );
		return sqmFrom.findRoot();
	}

	private void consumeJoins(HqlParser.EntityWithJoinsContext parserSpace, SqmFrom<?, ?> sqmFrom) {
		final int size = parserSpace.getChildCount();
		for ( int i = 1; i < size; i++ ) {
			final var parseTree = parserSpace.getChild( i );
			if ( parseTree instanceof HqlParser.CrossJoinContext crossJoinContext ) {
				consumeCrossJoin( crossJoinContext, sqmFrom );
			}
			else if ( parseTree instanceof HqlParser.JoinContext joinContext ) {
				final var join = consumeJoin( joinContext, sqmFrom );
				if ( sqmFrom.getLhs() instanceof SqmCorrelation<?, ?>
						&& join.getLhs() instanceof SqmCorrelation<?, ?> ) {
					// Paths of outer aliases may belong to different correlations in the SQM tree.
					// Attach subsequent entity joins to the later path to preserve declaration order.
					sqmFrom = join;
				}
			}
			else if ( parseTree instanceof HqlParser.JpaCollectionJoinContext jpaCollectionJoinContext ) {
				consumeJpaCollectionJoin( jpaCollectionJoinContext, sqmFrom.findRoot() );
			}
		}
	}

	@Override
	public SqmFrom<?, ?> visitRootEntity(HqlParser.RootEntityContext ctx) {
		final var entityNameContext = ctx.entityName();
		final String name = getEntityName( entityNameContext );

		final var entityDescriptor = creationContext.getJpaMetamodel().getHqlEntityReference( name );

		final String alias = extractAlias( ctx.variable() );

		final var pathRegistry = processingStateStack.getCurrent().getPathRegistry();
		if ( entityDescriptor == null ) {
			return resolveRootEntity( entityNameContext, name, alias, pathRegistry );
		}
		checkFQNEntityNameJpaComplianceViolationIfNeeded( name, entityDescriptor );

		if ( entityDescriptor instanceof SqmPolymorphicRootDescriptor ) {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation(
						"Encountered unmapped polymorphic reference ["
								+ entityDescriptor.getHibernateEntityName()
								+ "], but strict JPQL compliance was requested",
						StrictJpaComplianceViolation.Type.UNMAPPED_POLYMORPHISM
				);
			}

			if ( processingStateStack.depth() > 1 ) {
				throw new SemanticException(
						"Implicitly-polymorphic domain path in subquery '" + entityDescriptor.getName() + "'",
						query
				);
			}
			if ( inSetOperation ) {
				throw new SemanticException(
						"Implicitly-polymorphic domain path in operand of set operation '"
								+ entityDescriptor.getName() + "'",
						query
				);
			}
		}

		final var sqmRoot = new SqmRoot<>( entityDescriptor, alias, true, nodeBuilder() );
		pathRegistry.register( sqmRoot );
		return sqmRoot;
	}

	private SqmFrom<?, ?> resolveRootEntity(
			HqlParser.EntityNameContext entityNameContext,
			String name, String alias,
			SqmPathRegistry pathRegistry) {
		final var entityNameParseTreeChildren = entityNameContext.children;
		final int size = entityNameParseTreeChildren.size();
		// Handle the use of a correlation path in subqueries
		if ( processingStateStack.depth() > 1 && size > 2 ) {
			final String parentAlias = entityNameParseTreeChildren.get( 0 ).getText();
			final var correlation = pathRegistry.findFromByAlias( parentAlias, true );
			if ( correlation instanceof SqmCorrelation<?, ?> ) {
				final var dotIdentifierConsumer = new QualifiedJoinPathConsumer(
						correlation,
						SqmJoinType.INNER,
						false,
						alias,
						this
				);
				final int lastIdx = size - 1;
				for ( int i = 2; i != lastIdx; i += 2 ) {
					dotIdentifierConsumer.consumeIdentifier(
							entityNameParseTreeChildren.get( i ).getText(),
							false,
							false
					);
				}
				dotIdentifierConsumer.consumeIdentifier(
						entityNameParseTreeChildren.get( lastIdx ).getText(),
						false,
						true
				);
				return (SqmFrom<?, ?>) dotIdentifierConsumer.getConsumedPart();
			}
			throw new SemanticException( "Could not resolve entity or correlation path '" + name + "'", query );
		}
		final var cteStatement = findCteStatement( name );
		if ( cteStatement != null ) {
			final var root = new SqmCteRoot<>( cteStatement, alias);
			pathRegistry.register( root );
			return root;
		}
		throw new UnknownEntityException( "Could not resolve root entity '" + name + "'", name);
	}

	@Override
	public SqmCteStatement<?> findCteStatement(String name) {
		if ( currentPotentialRecursiveCte != null
				&& name.equals( currentPotentialRecursiveCte.getName() ) ) {
			return (SqmCteStatement<?>) currentPotentialRecursiveCte;
		}
		// Follow the parent states, not the stack: the state of a parenthesized
		// operand of a set operation replaces the state of the query holding
		// the CTEs on the stack, but keeps it as its parent.
		for ( var processingState = processingStateStack.getCurrent();
				processingState != null;
				processingState = processingState.getParentProcessingState() ) {
			if ( processingState.getProcessingQuery() instanceof SqmCteContainer container ) {
				final var cteStatement = container.getCteStatement( name );
				if ( cteStatement != null ) {
					return cteStatement;
				}
			}
		}
		return null;
	}

	@Override
	public SqmRoot<?> visitRootSubquery(HqlParser.RootSubqueryContext ctx) {
		if ( getCreationOptions().useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					"The JPA specification does not support subqueries in the from clause. " +
							"Please disable the JPA query compliance if you want to use this feature.",
					StrictJpaComplianceViolation.Type.FROM_SUBQUERY
			);
		}

		final var subQuery = (SqmSubQuery<?>) ctx.subquery().accept( this );
		final String alias = extractAlias( ctx.variable() );
		final var sqmRoot = new SqmDerivedRoot<>( subQuery, alias );
		processingStateStack.getCurrent().getPathRegistry().register( sqmRoot );
		return sqmRoot;
	}

	@Override
	public SqmRoot<?> visitRootFunction(HqlParser.RootFunctionContext ctx) {
		if ( getCreationOptions().useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					"The JPA specification does not support functions in the from clause. " +
							"Please disable the JPA query compliance if you want to use this feature.",
					StrictJpaComplianceViolation.Type.FROM_FUNCTION
			);
		}

		final var function = (SqmSetReturningFunction<?>) ctx.setReturningFunction().accept( this );
		final String alias = extractAlias( ctx.variable() );
		final var sqmRoot = new SqmFunctionRoot<>( function, alias );
		processingStateStack.getCurrent().getPathRegistry().register( sqmRoot );
		return sqmRoot;
	}

	@Override
	public String visitVariable(HqlParser.VariableContext ctx) {
		return extractAlias( ctx );
	}

	protected String extractAlias(HqlParser.VariableContext ctx) {
		return SqmTreeCreationHelper.extractAlias( ctx, this );
	}

	@Override
	public final SqmCrossJoin<?, ?> visitCrossJoin(HqlParser.CrossJoinContext ctx) {
		throw new UnsupportedOperationException( "Unexpected call to #visitCrossJoin, see #consumeCrossJoin" );
	}

	protected <T> void consumeCrossJoin(HqlParser.CrossJoinContext parserJoin, SqmFrom<?, T> sqmFrom) {
		final String name = getEntityName( parserJoin.entityName() );

		final var entityDescriptor = getJpaMetamodel().resolveHqlEntityReference( name );

		if ( entityDescriptor instanceof SqmPolymorphicRootDescriptor ) {
			throw new SemanticException( "Unmapped polymorphic reference cannot be used as a target of 'cross join'",
					query );
		}
		final var join = new SqmCrossJoin<>(
				(SqmEntityDomainType<?>) entityDescriptor,
				extractAlias( parserJoin.variable() ),
				(SqmRoot<T>) sqmFrom.findRoot()
		);

		processingStateStack.getCurrent().getPathRegistry().register( join );

		sqmFrom.addSqmJoin( join );
	}

	private JpaMetamodel getJpaMetamodel() {
		return getCreationContext().getJpaMetamodel();
	}

	@Override
	public final SqmJoin<?, ?> visitJoin(HqlParser.JoinContext parserJoin) {
		throw new UnsupportedOperationException( "Unexpected call to #visitJoin, see #consumeJoin" );
	}

	protected <X> SqmJoin<X, ?> consumeJoin(HqlParser.JoinContext parserJoin, SqmFrom<?, X> sqmFrom) {
		final var sqmRoot = (SqmRoot<X>) sqmFrom.findRoot();
		final var joinType = getSqmJoinType( parserJoin.joinType() );
		final var qualifiedJoinTargetContext = parserJoin.joinTarget();
		final String alias = extractAlias( getVariable( qualifiedJoinTargetContext ) );
		final boolean fetch = parserJoin.FETCH() != null;

		if ( fetch && processingStateStack.depth() > 1 ) {
			throw new SemanticException( "The 'from' clause of a subquery has a 'fetch'", query );
		}
		if ( fetch && ( joinType == SqmJoinType.RIGHT || joinType == SqmJoinType.FULL ) ) {
			throw new SemanticException( "Fetch join is a " + joinType.getText()
					+ " join (only inner and left outer joins may be fetched)", query );
		}

		final var joinRestrictionContext = parserJoin.joinRestriction();
		// Joins are allowed to be reused if they don't have a join condition
		final var allowReuse = joinRestrictionContext == null;
		dotIdentifierConsumerStack.push( new QualifiedJoinPathConsumer( sqmRoot, joinType, fetch, alias, allowReuse, this ) );
		try {
			final var join = getJoin( sqmRoot, joinType, qualifiedJoinTargetContext, alias, fetch );
			// The path consumer already attaches attribute joins, including implicit unnest() joins.
			if ( !( qualifiedJoinTargetContext instanceof HqlParser.JoinPathContext )
					|| join instanceof SqmEntityJoin<?, ?> || join instanceof SqmCteJoin<?> ) {
				sqmFrom.addSqmJoin( join );
			}
			else if ( join instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
				if ( getCreationOptions().useStrictJpaCompliance() ) {
					if ( join.getExplicitAlias() != null && attributeJoin.isFetched() ) {
						throw new StrictJpaComplianceViolation(
								"Encountered aliased fetch join, but strict JPQL compliance was requested",
								StrictJpaComplianceViolation.Type.ALIASED_FETCH_JOIN
						);
					}
				}
				if ( joinRestrictionContext != null && attributeJoin.isFetched() ) {
					throw new SemanticException( "Fetch join has a 'with' clause (use a filter instead)", query );
				}
			}

			if ( joinRestrictionContext != null ) {
				dotIdentifierConsumerStack.push( new QualifiedJoinPredicatePathConsumer( join, this ) );
				try {
					join.setJoinPredicate( (SqmPredicate) joinRestrictionContext.getChild( 1 ).accept( this ) );
				}
				finally {
					dotIdentifierConsumerStack.pop();
				}
			}
			return join;
		}
		finally {
			dotIdentifierConsumerStack.pop();
		}
	}

	private static HqlParser.VariableContext getVariable(HqlParser.JoinTargetContext joinTargetContext) {
		if ( joinTargetContext instanceof HqlParser.JoinPathContext joinPathContext ) {
			return joinPathContext.variable();
		}
		else if ( joinTargetContext instanceof HqlParser.JoinSubqueryContext joinSubqueryContext ) {
			return joinSubqueryContext.variable();
		}
		else if ( joinTargetContext instanceof HqlParser.JoinFunctionContext joinFunctionContext ) {
			return joinFunctionContext.variable();
		}
		else {
			throw new ParsingException( "unexpected join type" );
		}
	}

	@SuppressWarnings("unchecked")
	private <X> SqmJoin<X, ?> getJoin(
			SqmRoot<X> sqmRoot,
			SqmJoinType joinType,
			HqlParser.JoinTargetContext joinTargetContext,
			String alias,
			boolean fetch) {
		if ( joinTargetContext instanceof HqlParser.JoinPathContext joinPathContext ) {
			return (SqmJoin<X, ?>) joinPathContext.path().accept( this );
		}
		else if ( joinTargetContext instanceof HqlParser.JoinSubqueryContext joinSubqueryContext ) {
			if ( fetch ) {
				throw new SemanticException( "The 'from' clause of a subquery has a 'fetch' join", query );
			}
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation(
						"The JPA specification does not support subqueries in the from clause. " +
								"Please disable the JPA query compliance if you want to use this feature.",
						StrictJpaComplianceViolation.Type.FROM_SUBQUERY
				);
			}

			final boolean lateral = joinSubqueryContext.LATERAL() != null;
			final var identifierConsumer = dotIdentifierConsumerStack.pop();
			final var subQuery = (SqmSubQuery<X>) joinSubqueryContext.subquery().accept( this );
			dotIdentifierConsumerStack.push( identifierConsumer );
			final var join = new SqmDerivedJoin<>( subQuery, alias, joinType, lateral, sqmRoot );
			processingStateStack.getCurrent().getPathRegistry().register( join );
			return join;
		}
		else if ( joinTargetContext instanceof HqlParser.JoinFunctionContext joinFunctionContext ) {
			if ( fetch ) {
				throw new SemanticException( "The 'from' clause of a set returning function has a 'fetch' join", query );
			}
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation(
						"The JPA specification does not support functions in the from clause. " +
								"Please disable the JPA query compliance if you want to use this feature.",
						StrictJpaComplianceViolation.Type.FROM_FUNCTION
				);
			}

			final boolean lateral = joinFunctionContext.LATERAL() != null;
			final var identifierConsumer = dotIdentifierConsumerStack.pop();
			final var function = (SqmSetReturningFunction<?>) joinFunctionContext.setReturningFunction().accept( this );
			dotIdentifierConsumerStack.push( identifierConsumer );
			final var join = new SqmFunctionJoin<>(
					function,
					alias,
					joinType,
					lateral,
					(SqmRoot<Object>) sqmRoot
			);
			processingStateStack.getCurrent().getPathRegistry().register( join );
			return (SqmJoin<X, ?>) join;
		}
		else {
			throw new ParsingException( "unexpected join type" );
		}
	}

	private static SqmJoinType getSqmJoinType(HqlParser.JoinTypeContext joinTypeContext) {
		if ( joinTypeContext == null || joinTypeContext.getChildCount() == 0 ) {
			return SqmJoinType.INNER;
		}
		else {
			final var firstChild = (TerminalNode) joinTypeContext.getChild(0);
			return switch ( firstChild.getSymbol().getType() ) {
				case HqlParser.FULL -> SqmJoinType.FULL;
				case HqlParser.RIGHT -> SqmJoinType.RIGHT;
				// For some reason, we also support `outer join` syntax..
				case HqlParser.OUTER, HqlParser.LEFT -> SqmJoinType.LEFT;
				default -> SqmJoinType.INNER;
			};
		}
	}

	@Override
	public SqmJoin<?, ?> visitJpaCollectionJoin(HqlParser.JpaCollectionJoinContext ctx) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Deprecated syntax dating back to EJB-QL prior to EJB 3, required by JPA, never documented in Hibernate
	 */
	protected void consumeJpaCollectionJoin(HqlParser.JpaCollectionJoinContext ctx, SqmRoot<?> sqmRoot) {
		final String alias = extractAlias( ctx.variable() );
		dotIdentifierConsumerStack.push(
				// According to JPA spec 4.4.6 this is an inner join
				new QualifiedJoinPathConsumer( sqmRoot, SqmJoinType.INNER, false, alias, true, this )
		);

		try {
			consumePluralAttributeReference( ctx.path() );
		}
		finally {
			dotIdentifierConsumerStack.pop();
		}
	}


	// Predicates (and `whereClause`)

	@Override
	public SqmPredicate visitWhereClause(HqlParser.WhereClauseContext ctx) {
		return ctx == null || ctx.predicate() == null ? null : (SqmPredicate) ctx.predicate().accept( this );

	}

	@Override
	public SqmGroupedPredicate visitGroupedPredicate(HqlParser.GroupedPredicateContext ctx) {
		return new SqmGroupedPredicate(
				(SqmPredicate) ctx.predicate().accept( this ),
				nodeBuilder()
		);
	}

	@Override
	public SqmPredicate visitAndPredicate(HqlParser.AndPredicateContext ctx) {
		return junction(
				Predicate.BooleanOperator.AND,
				(SqmPredicate) ctx.predicate( 0 ).accept( this ),
				(SqmPredicate) ctx.predicate( 1 ).accept( this )
		);
	}

	@Override
	public SqmPredicate visitOrPredicate(HqlParser.OrPredicateContext ctx) {
		return junction(
				Predicate.BooleanOperator.OR,
				(SqmPredicate) ctx.predicate( 0 ).accept( this ),
				(SqmPredicate) ctx.predicate( 1 ).accept( this )
		);
	}

	private SqmPredicate junction(Predicate.BooleanOperator operator, SqmPredicate lhs, SqmPredicate rhs) {
		if ( lhs instanceof SqmJunctionPredicate junction ) {
			if ( junction.getOperator() == operator ) {
				junction.getPredicates().add( rhs );
				return junction;
			}
		}
		if ( rhs instanceof SqmJunctionPredicate junction ) {
			if ( junction.getOperator() == operator ) {
				junction.getPredicates().add( 0, lhs );
				return junction;
			}
		}
		return new SqmJunctionPredicate( operator, lhs, rhs, nodeBuilder() );
	}

	@Override
	public SqmPredicate visitNegatedPredicate(HqlParser.NegatedPredicateContext ctx) {
		final var predicate = (SqmPredicate) ctx.predicate().accept( this );
		if ( predicate instanceof SqmNegatablePredicate negatablePredicate ) {
			negatablePredicate.negate();
			return predicate;
		}
		else {
			return new SqmNegatedPredicate( predicate, nodeBuilder() );
		}
	}

	@Override
	public SqmBetweenPredicate visitBetweenPredicate(HqlParser.BetweenPredicateContext ctx) {
		return new SqmBetweenPredicate(
				(SqmExpression<?>) ctx.expression( 0 ).accept( this ),
				(SqmExpression<?>) ctx.expression( 1 ).accept( this ),
				(SqmExpression<?>) ctx.expression( 2 ).accept( this ),
				ctx.NOT() != null,
				nodeBuilder()
		);
	}

	@Override
	public SqmPredicate visitUnaryIsPredicate(HqlParser.UnaryIsPredicateContext ctx) {
		final var expression = (SqmExpression<?>) ctx.expression().accept( this );
		final var negated = ctx.NOT() != null;
		final var nodeBuilder = nodeBuilder();
		return switch ( ((TerminalNode) ctx.getChild( ctx.getChildCount() - 1 )).getSymbol().getType() ) {
			case HqlParser.NULL -> new SqmNullnessPredicate( expression, negated, nodeBuilder );
			case HqlParser.EMPTY -> {
				if ( expression instanceof SqmPluralValuedSimplePath<?> pluralValuedSimplePath ) {
					yield new SqmEmptinessPredicate( pluralValuedSimplePath, negated, nodeBuilder );
				}
				else {
					throw new SemanticException( "Operand of 'is empty' operator must be a plural path", query );
				}
			}
			case HqlParser.TRUE -> new SqmTruthnessPredicate( expression, true, negated, nodeBuilder );
			case HqlParser.FALSE -> new SqmTruthnessPredicate( expression, false, negated, nodeBuilder );
			default -> throw new AssertionError( "Unknown unary is predicate: " + ctx.getChild( ctx.getChildCount() - 1 ) );
		};
	}

	@Override
	public SqmPredicate visitPredicateComparison(HqlParser.PredicateComparisonContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.PREDICATE_COMPARISON );
		}
		final var left = new SqmGroupedPredicate( (SqmPredicate) ctx.predicate( 0 ).accept( this ), nodeBuilder() );
		final var right = new SqmGroupedPredicate( (SqmPredicate) ctx.predicate( 1 ).accept( this ), nodeBuilder() );
		return new SqmComparisonPredicate(
				left,
				ctx.EQUAL() != null ? ComparisonOperator.EQUAL : ComparisonOperator.NOT_EQUAL,
				right,
				nodeBuilder()
		);
	}

	@Override
	public SqmPredicate visitBinaryExpressionPredicate(HqlParser.BinaryExpressionPredicateContext ctx) {
		final var firstSymbol = ((TerminalNode) ctx.getChild( 1 )).getSymbol();
		final boolean negated;
		final Token operationSymbol;
		if ( firstSymbol.getType() == HqlParser.NOT ) {
			negated = true;
			operationSymbol = ((TerminalNode) ctx.getChild( 2 )).getSymbol();
		}
		else {
			negated = firstSymbol.getType() == HqlParser.IS
					&& ((TerminalNode) ctx.getChild( 2 )).getSymbol().getType() == HqlParser.NOT;
			operationSymbol = firstSymbol;
		}
		final var expressions = ctx.expression();
		final var lhsCtx = expressions.get( 0 );
		final var rhsCtx = expressions.get( 1 );
		return switch ( operationSymbol.getType() ) {
			case HqlParser.CONTAINS -> {
				final var lhs = (SqmExpression<?>) lhsCtx.accept( this );
				final var rhs = (SqmExpression<?>) rhsCtx.accept( this );
				final var lhsExpressible = lhs.getExpressible();
				if ( lhsExpressible != null && !(lhsExpressible.getSqmType() instanceof BasicPluralType<?, ?>) ) {
					throw new SemanticException(
							"First operand for contains predicate must be a basic plural type expression, but found: " + lhsExpressible.getSqmType(),
							query
					);
				}
				final SelfRenderingSqmFunction<Boolean> contains = getFunctionDescriptor(
						"array_contains" ).generateSqmExpression(
						asList( lhs, rhs ),
						null,
						queryEngine()
				);
				yield new SqmBooleanExpressionPredicate( contains, negated, nodeBuilder() );
			}
			case HqlParser.INCLUDES -> {
				final var lhs = (SqmExpression<?>) lhsCtx.accept( this );
				final var rhs = (SqmExpression<?>) rhsCtx.accept( this );
				final var lhsExpressible = lhs.getExpressible();
				final var rhsExpressible = rhs.getExpressible();
				if ( lhsExpressible != null && !( lhsExpressible.getSqmType() instanceof BasicPluralType<?, ?>) ) {
					throw new SemanticException(
							"First operand for includes predicate must be a basic plural type expression, but found: "
							+ lhsExpressible.getSqmType(),
							query
					);
				}
				if ( rhsExpressible != null && !( rhsExpressible.getSqmType() instanceof BasicPluralType<?, ?>) ) {
					throw new SemanticException(
							"Second operand for includes predicate must be a basic plural type expression, but found: "
							+ rhsExpressible.getSqmType(),
							query
					);
				}
				final SelfRenderingSqmFunction<Boolean> contains = getFunctionDescriptor( "array_includes" ).generateSqmExpression(
						asList( lhs, rhs ),
						null,
						queryEngine()
				);
				yield new SqmBooleanExpressionPredicate( contains, negated, nodeBuilder() );
			}
			case HqlParser.INTERSECTS -> {
				final var lhs = (SqmExpression<?>) lhsCtx.accept( this );
				final var rhs = (SqmExpression<?>) rhsCtx.accept( this );
				final var lhsExpressible = lhs.getExpressible();
				if ( lhsExpressible != null && !( lhsExpressible.getSqmType() instanceof BasicPluralType<?, ?>) ) {
					throw new SemanticException(
							"First operand for intersects predicate must be a basic plural type expression, but found: "
							+ lhsExpressible.getSqmType(),
							query
					);
				}
				final SelfRenderingSqmFunction<Boolean> contains =
						getFunctionDescriptor( "array_intersects" )
								.generateSqmExpression(
										asList( lhs, rhs ),
										null,
										queryEngine()
								);
				yield new SqmBooleanExpressionPredicate( contains, negated, nodeBuilder() );
			}
			case HqlParser.EQUAL ->
					createComparisonPredicate( ComparisonOperator.EQUAL, lhsCtx, rhsCtx );
			case HqlParser.NOT_EQUAL ->
					createComparisonPredicate( ComparisonOperator.NOT_EQUAL, lhsCtx, rhsCtx );
			case HqlParser.LESS ->
					createComparisonPredicate( ComparisonOperator.LESS_THAN, lhsCtx, rhsCtx );
			case HqlParser.LESS_EQUAL ->
					createComparisonPredicate( ComparisonOperator.LESS_THAN_OR_EQUAL, lhsCtx, rhsCtx );
			case HqlParser.GREATER ->
					createComparisonPredicate( ComparisonOperator.GREATER_THAN, lhsCtx, rhsCtx );
			case HqlParser.GREATER_EQUAL ->
					createComparisonPredicate( ComparisonOperator.GREATER_THAN_OR_EQUAL, lhsCtx, rhsCtx );
			case HqlParser.IS -> {
				final var comparisonOperator = !negated
						? ComparisonOperator.DISTINCT_FROM
						: ComparisonOperator.NOT_DISTINCT_FROM;
				yield createComparisonPredicate( comparisonOperator, lhsCtx, rhsCtx );
			}
			default -> throw new AssertionError( "Unknown binary expression predicate: " + operationSymbol );
		};
	}

	private SqmComparisonPredicate createComparisonPredicate(
			ComparisonOperator comparisonOperator,
			HqlParser.ExpressionContext leftExpressionContext,
			HqlParser.ExpressionContext rightExpressionContext) {
		final SqmExpression<?> right;
		final SqmExpression<?> left;
		Set<String> possibleEnumTypes;
		if ( ( possibleEnumTypes = getPossibleEnumTypes( leftExpressionContext ) ) != null ) {
			right = (SqmExpression<?>) rightExpressionContext.accept( this );
			left = resolveEnumShorthandLiteral(
					leftExpressionContext,
					getPossibleEnumValue( leftExpressionContext ),
					right.getJavaTypeName(),
					possibleEnumTypes
			);
		}
		else if ( ( possibleEnumTypes = getPossibleEnumTypes( rightExpressionContext ) ) != null ) {
			left = (SqmExpression<?>) leftExpressionContext.accept( this );
			right = resolveEnumShorthandLiteral(
					rightExpressionContext,
					getPossibleEnumValue( rightExpressionContext ),
					left.getJavaTypeName(),
					possibleEnumTypes
			);
		}
		else {
			final var l = (SqmExpression<?>) leftExpressionContext.accept( this );
			final var r = (SqmExpression<?>) rightExpressionContext.accept( this );
			if ( l instanceof AnyDiscriminatorSqmPath<?> anyDiscriminatorPath && r instanceof SqmLiteralEntityType ) {
				left = l;
				right = createDiscriminatorValue( anyDiscriminatorPath, rightExpressionContext );
			}
			else if ( r instanceof AnyDiscriminatorSqmPath<?> anyDiscriminatorPath && l instanceof SqmLiteralEntityType ) {
				left = createDiscriminatorValue( anyDiscriminatorPath, leftExpressionContext );
				right = r;
			}
			else {
				left = l;
				right = r;
			}
		}
		return new SqmComparisonPredicate(
				left,
				comparisonOperator,
				right,
				nodeBuilder()
		);
	}

	private SqmExpression<?> createDiscriminatorValue(
			AnyDiscriminatorSqmPath<?> anyDiscriminatorTypeSqmPath,
			HqlParser.ExpressionContext valueExpressionContext) {
		final var expressible = anyDiscriminatorTypeSqmPath.getExpressible();
		return new SqmAnyDiscriminatorValue<>(
				expressible.getPathName(),
				getJpaMetamodel().resolveHqlEntityReference( valueExpressionContext.getText() ),
				expressible.getPathType(),
				nodeBuilder()
		);
	}

	private SqmExpression<?> resolveEnumShorthandLiteral(
			HqlParser.ExpressionContext expressionContext,
			String enumValue, @Nullable String enumType, Set<String> enumTypes) {
		if ( enumValue != null && enumType != null && enumTypes.contains(enumType) ) {
			final var dotIdentifierConsumer = dotIdentifierConsumerStack.getCurrent();
			dotIdentifierConsumer.consumeIdentifier( enumType, true, false );
			dotIdentifierConsumer.consumeIdentifier( enumValue, false, true );
			return (SqmExpression<?>) dotIdentifierConsumerStack.getCurrent().getConsumedPart();
		}
		else {
			return (SqmExpression<?>) expressionContext.accept( this );
		}
	}

	private Set<String> getPossibleEnumTypes(HqlParser.ExpressionContext expressionContext) {
		ParseTree ctx;
		// Traverse the expression structure according to the grammar
		if ( expressionContext instanceof HqlParser.BarePrimaryExpressionContext && expressionContext.getChildCount() == 1 ) {
			ctx = expressionContext.getChild( 0 );
			while ( ctx instanceof HqlParser.PrimaryExpressionContext && ctx.getChildCount() == 1 ) {
				ctx = ctx.getChild( 0 );
			}
			if ( ctx instanceof HqlParser.GeneralPathFragmentContext && ctx.getChildCount() == 1 ) {
				ctx = ctx.getChild( 0 );

				if ( ctx instanceof HqlParser.SimplePathContext ) {
					return creationContext.getJpaMetamodel().getEnumTypesForValue( ctx.getText() );
				}
			}
		}
		return null;
	}

	private String getPossibleEnumValue(HqlParser.ExpressionContext expressionContext) {
		ParseTree ctx;
		// Traverse the expression structure according to the grammar
		if ( expressionContext instanceof HqlParser.BarePrimaryExpressionContext && expressionContext.getChildCount() == 1 ) {
			ctx = expressionContext.getChild( 0 );
			while ( ctx instanceof HqlParser.PrimaryExpressionContext && ctx.getChildCount() == 1 ) {
				ctx = ctx.getChild( 0 );
			}
			if ( ctx instanceof HqlParser.GeneralPathFragmentContext && ctx.getChildCount() == 1 ) {
				ctx = ctx.getChild( 0 );

				if ( ctx instanceof HqlParser.SimplePathContext simplePathContext ) {
					final int size = simplePathContext.simplePathElement().size();
					return size == 0
							? simplePathContext.getText()
							: simplePathContext.simplePathElement( size - 1 ).identifier().getText();
				}
			}
		}
		return null;
	}

	@Override
	public SqmExpression<?> visitJsonValueFunction(HqlParser.JsonValueFunctionContext ctx) {
		final var jsonDocument = (SqmExpression<?>) ctx.expression( 0 ).accept( this );
		final var jsonPath = (SqmExpression<?>) ctx.expression( 1 ).accept( this );
		final var returningClause = ctx.jsonValueReturningClause();
		final var castTarget =
				returningClause == null
						? null
						: (SqmCastTarget<?>) returningClause.castTarget().accept( this );

		final var jsonValue = (SqmJsonValueExpression<?>) getFunctionDescriptor( "json_value" ).generateSqmExpression(
				castTarget == null
						? asList( jsonDocument, jsonPath )
						: asList( jsonDocument, jsonPath, castTarget ),
				null,
				queryEngine()
		);
		visitJsonValueOnErrorOrEmptyClause( jsonValue, ctx.jsonValueOnErrorOrEmptyClause() );
		final var passingClause = ctx.jsonPassingClause();
		if ( passingClause != null ) {
			final var expressionContexts = passingClause.expressionOrPredicate();
			final var identifierContexts = passingClause.identifier();
			for ( int i = 0; i < expressionContexts.size(); i++ ) {
				jsonValue.passing(
						visitIdentifier( identifierContexts.get( i ) ),
						(SqmExpression<?>) expressionContexts.get( i ).accept( this )
				);
			}
		}
		return jsonValue;
	}

	private void visitJsonValueOnErrorOrEmptyClause(JpaJsonValueNode<?> jsonValue, List<HqlParser.JsonValueOnErrorOrEmptyClauseContext> errorOrEmptyClauseContexts) {
		for ( var subCtx : errorOrEmptyClauseContexts ) {
			final var firstToken = (TerminalNode) subCtx.getChild( 0 );
			final var lastToken = (TerminalNode) subCtx.getChild( subCtx.getChildCount() - 1 );
			if ( lastToken.getSymbol().getType() == HqlParser.ERROR ) {
				switch ( firstToken.getSymbol().getType() ) {
					case HqlParser.NULL -> jsonValue.nullOnError();
					case HqlParser.ERROR -> jsonValue.errorOnError();
					case HqlParser.DEFAULT ->
							jsonValue.defaultOnError( (SqmExpression<?>) subCtx.expression().accept( this ) );
				}
			}
			else {
				switch ( firstToken.getSymbol().getType() ) {
					case HqlParser.NULL -> jsonValue.nullOnEmpty();
					case HqlParser.ERROR -> jsonValue.errorOnEmpty();
					case HqlParser.DEFAULT ->
							jsonValue.defaultOnEmpty( (SqmExpression<?>) subCtx.expression().accept( this ) );
				}
			}
		}
	}

	@Override
	public SqmExpression<?> visitJsonQueryFunction(HqlParser.JsonQueryFunctionContext ctx) {
		final var jsonDocument = (SqmExpression<?>) ctx.expression( 0 ).accept( this );
		final var jsonPath = (SqmExpression<?>) ctx.expression( 1 ).accept( this );
		final var jsonQuery = (SqmJsonQueryExpression) getFunctionDescriptor( "json_query" ).<String>generateSqmExpression(
				asList( jsonDocument, jsonPath ),
				null,
				queryEngine()
		);
		visitJsonQueryWrapperClause( jsonQuery, ctx.jsonQueryWrapperClause() );
		visitJsonQueryOnErrorOrEmptyClause( jsonQuery, ctx.jsonQueryOnErrorOrEmptyClause() );
		final var passingClause = ctx.jsonPassingClause();
		if ( passingClause != null ) {
			final var expressionContexts = passingClause.expressionOrPredicate();
			final var identifierContexts = passingClause.identifier();
			for ( int i = 0; i < expressionContexts.size(); i++ ) {
				jsonQuery.passing(
						visitIdentifier( identifierContexts.get( i ) ),
						(SqmExpression<?>) expressionContexts.get( i ).accept( this )
				);
			}
		}
		return jsonQuery;
	}

	private static void visitJsonQueryWrapperClause(JpaJsonQueryNode jsonQuery, HqlParser.JsonQueryWrapperClauseContext wrapperClause) {
		if ( wrapperClause != null ) {
			final var firstToken = (TerminalNode) wrapperClause.getChild( 0 );
			if ( firstToken.getSymbol().getType() == HqlParser.WITH ) {
				final var secondToken = (TerminalNode) wrapperClause.getChild( 1 );
				if ( wrapperClause.getChildCount() > 2 && secondToken.getSymbol().getType() == HqlParser.CONDITIONAL ) {
					jsonQuery.withConditionalWrapper();
				}
				else {
					jsonQuery.withWrapper();
				}
			}
			else {
				jsonQuery.withoutWrapper();
			}
		}
	}

	private static void visitJsonQueryOnErrorOrEmptyClause(JpaJsonQueryNode jsonQuery, List<HqlParser.JsonQueryOnErrorOrEmptyClauseContext> jsonQueryOnErrorOrEmptyClauseContexts) {
		for ( var subCtx : jsonQueryOnErrorOrEmptyClauseContexts ) {
			final var firstToken = (TerminalNode) subCtx.getChild( 0 );
			final var lastToken = (TerminalNode) subCtx.getChild( subCtx.getChildCount() - 1 );
			if ( lastToken.getSymbol().getType() == HqlParser.ERROR ) {
				switch ( firstToken.getSymbol().getType() ) {
					case HqlParser.NULL -> jsonQuery.nullOnError();
					case HqlParser.ERROR -> jsonQuery.errorOnError();
					case HqlParser.EMPTY -> {
						final var secondToken = (TerminalNode) subCtx.getChild( 1 );
						if ( secondToken.getSymbol().getType() == HqlParser.OBJECT ) {
							jsonQuery.emptyObjectOnError();
						}
						else {
							jsonQuery.emptyArrayOnError();
						}
					}
				}
			}
			else {
				switch ( firstToken.getSymbol().getType() ) {
					case HqlParser.NULL -> jsonQuery.nullOnEmpty();
					case HqlParser.ERROR -> jsonQuery.errorOnEmpty();
					case HqlParser.EMPTY -> {
						final var secondToken = (TerminalNode) subCtx.getChild( 1 );
						if ( secondToken.getSymbol().getType() == HqlParser.OBJECT ) {
							jsonQuery.emptyObjectOnEmpty();
						}
						else {
							jsonQuery.emptyArrayOnEmpty();
						}
					}
				}
			}
		}
	}

	@Override
	public SqmExpression<?> visitJsonExistsFunction(HqlParser.JsonExistsFunctionContext ctx) {
		final var jsonDocument = (SqmExpression<?>) ctx.expression( 0 ).accept( this );
		final var jsonPath = (SqmExpression<?>) ctx.expression( 1 ).accept( this );

		final var jsonExists = (SqmJsonExistsExpression) getFunctionDescriptor( "json_exists" ).<Boolean>generateSqmExpression(
				asList( jsonDocument, jsonPath ),
				null,
				queryEngine()
		);
		final var errorClause = ctx.jsonExistsOnErrorClause();
		if ( errorClause != null ) {
			final var firstToken = (TerminalNode) errorClause.getChild( 0 );
			switch ( firstToken.getSymbol().getType() ) {
				case HqlParser.ERROR -> jsonExists.errorOnError();
				case HqlParser.TRUE -> jsonExists.trueOnError();
				case HqlParser.FALSE -> jsonExists.falseOnError();
			}
		}
		final var passingClause = ctx.jsonPassingClause();
		if ( passingClause != null ) {
			final var expressionContexts = passingClause.expressionOrPredicate();
			final var identifierContexts = passingClause.identifier();
			for ( int i = 0; i < expressionContexts.size(); i++ ) {
				jsonExists.passing(
						visitIdentifier( identifierContexts.get( i ) ),
						(SqmExpression<?>) expressionContexts.get( i ).accept( this )
				);
			}
		}
		return jsonExists;
	}

	@Override
	public SqmExpression<?> visitJsonArrayFunction(HqlParser.JsonArrayFunctionContext ctx) {
		final var nullClause = ctx.jsonNullClause();
		final var argumentContexts = ctx.expressionOrPredicate();
		int count = argumentContexts.size();
		final List<SqmTypedNode<?>> arguments = new ArrayList<>( count + (nullClause == null ? 0 : 1 ) );
		for ( int i = 0; i < count; i++ ) {
			arguments.add( (SqmTypedNode<?>) argumentContexts.get(i).accept( this ) );
		}
		if ( nullClause != null ) {
			final var firstToken = (TerminalNode) nullClause.getChild( 0 );
			arguments.add(
					firstToken.getSymbol().getType() == HqlParser.ABSENT
							? SqmJsonNullBehavior.ABSENT
							: SqmJsonNullBehavior.NULL
			);
		}
		return getFunctionDescriptor( "json_array" ).generateSqmExpression(
				arguments,
				null,
				queryEngine()
		);
	}

	@Override
	public SqmExpression<?> visitJsonObjectFunction(HqlParser.JsonObjectFunctionContext ctx) {
		final var entries = ctx.jsonObjectFunctionEntries();
		final List<SqmTypedNode<?>> arguments;
		if ( entries == null ) {
			arguments = emptyList();
		}
		else {
			final var nullClause = ctx.jsonNullClause();
			final var argumentContexts = entries.expressionOrPredicate();
			int count = argumentContexts.size();
			arguments = new ArrayList<>( count + ( nullClause == null ? 0 : 1 ) );
			for ( int i = 0; i < count; i++ ) {
				arguments.add( (SqmTypedNode<?>) argumentContexts.get( i ).accept( this ) );
			}
			if ( nullClause != null ) {
				final var firstToken = (TerminalNode) nullClause.getChild( 0 );
				arguments.add(
						firstToken.getSymbol().getType() == HqlParser.ABSENT
								? SqmJsonNullBehavior.ABSENT
								: SqmJsonNullBehavior.NULL
				);
			}
		}
		return getFunctionDescriptor( "json_object" ).generateSqmExpression(
				arguments,
				null,
				queryEngine()
		);
	}

	@Override
	public Object visitJsonArrayAggFunction(HqlParser.JsonArrayAggFunctionContext ctx) {
		final var jsonNullClauseContext = ctx.jsonNullClause();
		final ArrayList<SqmTypedNode<?>> arguments = new ArrayList<>( jsonNullClauseContext == null ? 1 : 2 );
		arguments.add( (SqmTypedNode<?>) ctx.expressionOrPredicate().accept( this ) );
		if ( jsonNullClauseContext != null ) {
			final var firstToken = (TerminalNode) jsonNullClauseContext.getChild( 0 );
			arguments.add(
					firstToken.getSymbol().getType() == HqlParser.ABSENT
							? SqmJsonNullBehavior.ABSENT
							: SqmJsonNullBehavior.NULL
			);
		}
		return getFunctionDescriptor( "json_arrayagg" ).generateOrderedSetAggregateSqmExpression(
				arguments,
				getFilterExpression( ctx ),
				ctx.orderByClause() == null
						? null
						: visitOrderByClause( ctx.orderByClause(), false ),
				null,
				queryEngine()
		);
	}

	@Override
	public Object visitJsonObjectAggFunction(HqlParser.JsonObjectAggFunctionContext ctx) {
		final var jsonNullClauseContext = ctx.jsonNullClause();
		final var jsonUniqueKeysClauseContext = ctx.jsonUniqueKeysClause();
		final ArrayList<SqmTypedNode<?>> arguments = new ArrayList<>( 4 );
		for ( var subCtx : ctx.expressionOrPredicate() ) {
			arguments.add( (SqmTypedNode<?>) subCtx.accept( this ) );
		}
		if ( jsonNullClauseContext != null ) {
			final var firstToken = (TerminalNode) jsonNullClauseContext.getChild( 0 );
			arguments.add(
					firstToken.getSymbol().getType() == HqlParser.ABSENT
							? SqmJsonNullBehavior.ABSENT
							: SqmJsonNullBehavior.NULL
			);
		}
		if ( jsonUniqueKeysClauseContext != null ) {
			final var firstToken = (TerminalNode) jsonUniqueKeysClauseContext.getChild( 0 );
			arguments.add(
					firstToken.getSymbol().getType() == HqlParser.WITH
							? SqmJsonObjectAggUniqueKeysBehavior.WITH
							: SqmJsonObjectAggUniqueKeysBehavior.WITHOUT
			);
		}
		return getFunctionDescriptor( "json_objectagg" ).generateAggregateSqmExpression(
				arguments,
				getFilterExpression( ctx ),
				null,
				queryEngine()
		);
	}

	@Override
	public Object visitJsonTableFunction(HqlParser.JsonTableFunctionContext ctx) {
		final var argumentsContexts = ctx.expression();
		final var jsonDocument = (SqmExpression<?>) argumentsContexts.get( 0 ).accept( this );
		final SqmJsonTableFunction<?> jsonTable;
		if ( argumentsContexts.size() == 1 ) {
			jsonTable = nodeBuilder().jsonTable( jsonDocument );
		}
		else {
			//noinspection unchecked
			final var jsonPath = (SqmExpression<String>) argumentsContexts.get( 1 ).accept( this );
			jsonTable = nodeBuilder().jsonTable( jsonDocument, jsonPath );
		}
		final var passingClauseContext = ctx.jsonPassingClause();
		if ( passingClauseContext != null ) {
			final var expressionContexts = passingClauseContext.expressionOrPredicate();
			final var identifierContexts = passingClauseContext.identifier();
			for ( int i = 0; i < expressionContexts.size(); i++ ) {
				jsonTable.passing(
						visitIdentifier( identifierContexts.get( i ) ),
						(SqmExpression<?>) expressionContexts.get( i ).accept( this )
				);
			}
		}
		visitColumns( jsonTable, ctx.jsonTableColumnsClause().jsonTableColumns().jsonTableColumn() );

		final var errorClauseContext = ctx.jsonTableErrorClause();
		if ( errorClauseContext != null ) {
			if ( ( (TerminalNode) errorClauseContext.getChild( 0 ) ).getSymbol().getType() == HqlParser.ERROR ) {
				jsonTable.errorOnError();
			}
			else {
				jsonTable.nullOnError();
			}
		}
		return jsonTable;
	}

	private void visitColumns(JpaJsonTableColumnsNode columnsNode, List<HqlParser.JsonTableColumnContext> columnContexts) {
		for ( var columnContext : columnContexts ) {
			if ( columnContext instanceof HqlParser.JsonTableQueryColumnContext queryContext ) {
				final String attributeName = visitIdentifier( queryContext.identifier() );
				final var jsonPath = queryContext.STRING_LITERAL();
				final var queryNode = jsonPath == null
						? columnsNode.queryColumn( attributeName )
						: columnsNode.queryColumn( attributeName, unquoteStringLiteral( jsonPath.getText() ) );
				visitJsonQueryOnErrorOrEmptyClause( queryNode, queryContext.jsonQueryOnErrorOrEmptyClause() );
			}
			else if ( columnContext instanceof HqlParser.JsonTableValueColumnContext valueContext ) {
				final String attributeName = visitIdentifier( valueContext.identifier() );
				final var sqmCastTarget = visitCastTarget( valueContext.castTarget() );
				final var jsonPath = valueContext.STRING_LITERAL();
				final var valueNode =
						jsonPath == null
								? columnsNode.valueColumn( attributeName, sqmCastTarget )
								: columnsNode.valueColumn( attributeName, sqmCastTarget,
										unquoteStringLiteral( jsonPath.getText() ) );
				visitJsonValueOnErrorOrEmptyClause( valueNode, valueContext.jsonValueOnErrorOrEmptyClause() );
			}
			else if ( columnContext instanceof HqlParser.JsonTableOrdinalityColumnContext ordinalityContext ) {
				columnsNode.ordinalityColumn( visitIdentifier( ordinalityContext.identifier() ) );
			}
			else if ( columnContext instanceof HqlParser.JsonTableExistsColumnContext existsContext ) {
				final String attributeName = visitIdentifier( existsContext.identifier() );
				final var jsonPath = existsContext.STRING_LITERAL();
				final var existsNode = jsonPath == null
						? columnsNode.existsColumn( attributeName )
						: columnsNode.existsColumn( attributeName, unquoteStringLiteral( jsonPath.getText() ) );
				final var errorClauseContext = existsContext.jsonExistsOnErrorClause();
				if ( errorClauseContext != null ) {
					switch ( ( (TerminalNode) errorClauseContext.getChild( 0 ) ).getSymbol().getType() ) {
						case HqlParser.ERROR -> existsNode.errorOnError();
						case HqlParser.TRUE -> existsNode.trueOnError();
						case HqlParser.FALSE -> existsNode.falseOnError();
					}
				}
			}
			else {
				final var nestedColumnContext = (HqlParser.JsonTableNestedColumnContext) columnContext;
				visitColumns(
						columnsNode.nested( unquoteStringLiteral( nestedColumnContext.STRING_LITERAL().getText() ) ),
						nestedColumnContext.jsonTableColumnsClause().jsonTableColumns().jsonTableColumn()
				);
			}
		}
	}

	@Override
	public SqmExpression<?> visitXmlelementFunction(HqlParser.XmlelementFunctionContext ctx) {
		final String elementName = visitIdentifier( ctx.identifier() );
		final var xmlelement = nodeBuilder().xmlelement( elementName );
		final var attributeCtx = ctx.xmlattributesFunction();
		if ( attributeCtx != null ) {
			final var expressions = attributeCtx.expressionOrPredicate();
			final var attributeNames = attributeCtx.identifier();
			for ( int i = 0; i < expressions.size(); i++ ) {
				xmlelement.attribute(
						visitIdentifier( attributeNames.get( i ) ),
						(Expression<?>) expressions.get( i ).accept( this )
				);
			}
		}
		xmlelement.content( visitExpressions( ctx ) );
		return xmlelement;
	}

	@Override
	public SqmExpression<?> visitXmlforestFunction(HqlParser.XmlforestFunctionContext ctx) {
		final ArrayList<SqmExpression<?>> elementExpressions = new ArrayList<>( ctx.getChildCount() >> 1 );
		for ( int i = 2; i < ctx.getChildCount(); i++ ) {
			if ( ctx.getChild( i ) instanceof HqlParser.ExpressionOrPredicateContext exprCtx ) {
				final var expression = (SqmExpression<?>) exprCtx.accept( this );
				if ( i + 2 < ctx.getChildCount() && ctx.getChild( i + 2 ) instanceof HqlParser.IdentifierContext identifierContext ) {
					final String name = visitIdentifier( identifierContext );
					elementExpressions.add( new SqmNamedExpression<>( expression, name ) );
					i += 2;
				}
				else {
					if ( !( expression instanceof SqmPath<?> path )
							|| !( path.getModel() instanceof PersistentAttribute<?, ?> attribute ) ) {
						throw new SemanticException(
								"Can't use expression '" + exprCtx.getText() + " without explicit name in xmlforest function" +
										", because XML element names can only be derived from path expressions.",
								query
						);
					}
					elementExpressions.add( new SqmNamedExpression<>( expression, attribute.getName() ) );
				}
			}
		}
		return nodeBuilder().xmlforest( elementExpressions );
	}

	@Override
	public SqmExpression<?> visitXmlpiFunction(HqlParser.XmlpiFunctionContext ctx) {
		final String name = visitIdentifier( ctx.identifier() );
		final var exprCtx = ctx.expression();
		//noinspection unchecked
		return exprCtx == null
				? nodeBuilder().xmlpi( name )
				: nodeBuilder().xmlpi( name, (Expression<String>) exprCtx.accept( this ) );
	}

	@Override
	public SqmExpression<?> visitXmlqueryFunction(HqlParser.XmlqueryFunctionContext ctx) {
		final var query = (SqmExpression<String>) ctx.expression( 0 ).accept( this );
		final var xmlDocument = (SqmExpression<?>) ctx.expression( 1 ).accept( this );
		return nodeBuilder().xmlquery( query, xmlDocument );
	}

	@Override
	public SqmExpression<?> visitXmlexistsFunction(HqlParser.XmlexistsFunctionContext ctx) {
		final var query = (SqmExpression<String>) ctx.expression( 0 ).accept( this );
		final var xmlDocument = (SqmExpression<?>) ctx.expression( 1 ).accept( this );
		return nodeBuilder().xmlexists( query, xmlDocument );
	}

	@Override
	public SqmExpression<?> visitXmlaggFunction(HqlParser.XmlaggFunctionContext ctx) {
		final ArrayList<SqmTypedNode<?>> arguments = new ArrayList<>( 1 );
		arguments.add( (SqmTypedNode<?>) ctx.expression().accept( this ) );
		return applyOverClause(
				ctx.overClause(),
				getFunctionDescriptor( "xmlagg" ).generateOrderedSetAggregateSqmExpression(
						arguments,
						getFilterExpression( ctx ),
						ctx.orderByClause() == null
								? null
								: visitOrderByClause( ctx.orderByClause(), false ),
						null,
						queryEngine()
				)
		);
	}

	@Override
	public Object visitXmltableFunction(HqlParser.XmltableFunctionContext ctx) {
		final var argumentsContexts = ctx.expression();
		//noinspection unchecked
		final var xpath = (SqmExpression<String>) argumentsContexts.get( 0 ).accept( this );
		final var document = (SqmExpression<?>) argumentsContexts.get( 1 ).accept( this );
		final var xmlTable = nodeBuilder().xmlTable( xpath, document);
		visitColumns( xmlTable, ctx.xmltableColumnsClause().xmltableColumn() );
		return xmlTable;
	}

	private void visitColumns(SqmXmlTableFunction<?> xmlTable, List<HqlParser.XmltableColumnContext> columnContexts) {
		for ( var columnContext : columnContexts ) {
			if ( columnContext instanceof HqlParser.XmlTableQueryColumnContext queryColumnContext ) {
				final String columnName = visitIdentifier( queryColumnContext.identifier() );
				final var pathNode = queryColumnContext.STRING_LITERAL();
				final String xpath = pathNode == null ? null : unquoteStringLiteral( pathNode.getText() );
				final var node = xmlTable.queryColumn( columnName, xpath );
				final var defaultClause = queryColumnContext.xmltableDefaultClause();
				if ( defaultClause != null ) {
					//noinspection unchecked
					node.defaultExpression( (Expression<String>) defaultClause.expression().accept( this ) );
				}
			}
			else if ( columnContext instanceof HqlParser.XmlTableValueColumnContext valueColumnContext ) {
				final String columnName = visitIdentifier( valueColumnContext.identifier() );
				//noinspection unchecked
				final var castTarget = (SqmCastTarget<Object>) visitCastTarget( valueColumnContext.castTarget() );
				final var pathNode = valueColumnContext.STRING_LITERAL();
				final String xpath = pathNode == null ? null : unquoteStringLiteral( pathNode.getText() );
				final var node = xmlTable.valueColumn( columnName, castTarget, xpath );
				final var defaultClause = valueColumnContext.xmltableDefaultClause();
				if ( defaultClause != null ) {
					//noinspection unchecked
					node.defaultExpression( (Expression<Object>) defaultClause.expression().accept( this ) );
				}
			}
			else {
				final var ordinalityColumnContext
						= (HqlParser.XmlTableOrdinalityColumnContext) columnContext;
				xmlTable.ordinalityColumn( visitIdentifier( ordinalityColumnContext.identifier() ) );
			}
		}
	}

	@Override
	public SqmPredicate visitLikePredicate(HqlParser.LikePredicateContext ctx) {
		final boolean negated = ctx.NOT() != null;
		final boolean caseSensitive = ctx.LIKE() != null;
		final var expression = (SqmExpression<?>) ctx.expression( 0 ).accept( this );
		final var pattern = (SqmExpression<?>) ctx.expression( 1 ).accept( this );
		if ( ctx.REGEXP() != null ) {
			if ( ctx.likeEscape() != null ) {
				throw new SemanticException( "'ESCAPE' may not be used with 'LIKE REGEXP'", query );
			}
			return new SqmBooleanExpressionPredicate(
					getFunctionDescriptor( "regexp_like" )
							.generateSqmExpression(
									caseSensitive
											? asList( expression, pattern )
											: asList( expression, pattern,
													new SqmLiteral<>( "i",
															nodeBuilder().getStringType(),
															nodeBuilder()
													)
											),
									null,
									queryEngine()
							),
					negated,
					nodeBuilder()
			);
		}
		else if ( ctx.likeEscape() == null ) {
			return new SqmLikePredicate(
					expression,
					pattern,
					negated,
					caseSensitive,
					nodeBuilder()
			);
		}
		else {
			return new SqmLikePredicate(
					expression,
					pattern,
					(SqmExpression<?>) ctx.likeEscape().accept( this ),
					negated,
					caseSensitive,
					nodeBuilder()
			);
		}
	}

	@Override
	public Object visitLikeEscape(HqlParser.LikeEscapeContext ctx) {
		final var parameter = ctx.parameter();
		final var characterType = nodeBuilder().getCharacterType();
		if ( parameter instanceof HqlParser.NamedParameterContext namedParameterContext ) {
			return visitNamedParameter( namedParameterContext, characterType );
		}
		else if ( parameter instanceof HqlParser.PositionalParameterContext positionalParameterContext ) {
			return visitPositionalParameter( positionalParameterContext, characterType );
		}
		else {
			final var terminalNode = (TerminalNode) ctx.getChild( 1 );
			final String escape = unquoteStringLiteral( terminalNode.getText() );
			if ( escape.length() != 1 ) {
				throw new SemanticException(
						"Escape character literals must have exactly a single character, but found: " + escape,
						query
				);
			}
			return new SqmLiteral<>( escape.charAt( 0 ), characterType, nodeBuilder() );
		}
	}

	@Override
	public SqmPredicate visitMemberOfPredicate(HqlParser.MemberOfPredicateContext ctx) {
		final boolean negated = ctx.NOT() != null;
		if ( consumeDomainPath( ctx.path() )
				instanceof SqmPluralValuedSimplePath<?> pluralValuedSimplePath ) {
			return new SqmMemberOfPredicate(
					(SqmExpression<?>) ctx.expression().accept( this ),
					pluralValuedSimplePath,
					negated,
					nodeBuilder()
			);
		}
		else {
			throw new SemanticException( "Operand of 'member of' operator must be a plural path", query );
		}
	}

	@Override
	@SuppressWarnings({ "unchecked", "rawtypes" })
	public SqmPredicate visitInPredicate(HqlParser.InPredicateContext ctx) {
		final boolean negated = ctx.getChildCount() == 4;
		final var testExpression = (SqmExpression<?>) ctx.expression().accept( this );
		final var inListContext = ctx.inList();
		if ( inListContext instanceof HqlParser.ExplicitTupleInListContext tupleExpressionListContext ) {
			final int size = tupleExpressionListContext.getChildCount();
			final int estimatedSize = size >> 1;
			final String testExpressionJavaType = testExpression.getJavaTypeName();
			final boolean isEnum = testExpression.isEnum();
			// Multivalued bindings are only allowed if there is a single list item, hence size 3 (LP, RP and param)
			parameterDeclarationContextStack.push( () -> size == 3 );
			try {
				final List<SqmExpression<?>> listExpressions = new ArrayList<>( estimatedSize );
				for ( int i = 1; i < size; i++ ) {
					final var parseTree = tupleExpressionListContext.getChild( i );
					if ( parseTree instanceof HqlParser.ExpressionOrPredicateContext ) {
						final var child = parseTree.getChild( 0 );
						final Set<String> possibleEnumTypes;
						if ( isEnum && child instanceof HqlParser.ExpressionContext expressionContext
								&& ( possibleEnumTypes = getPossibleEnumTypes( expressionContext ) ) != null ) {
							listExpressions.add(
									resolveEnumShorthandLiteral(
											expressionContext,
											getPossibleEnumValue( expressionContext ),
											testExpressionJavaType,
											possibleEnumTypes
									)
							);
						}
						else {
							listExpressions.add( (SqmExpression<?>) child.accept( this ) );
						}
					}
				}

				return new SqmInListPredicate(
						testExpression,
						listExpressions,
						negated,
						nodeBuilder()
				);
			}
			finally {
				parameterDeclarationContextStack.pop();
			}
		}
		else if ( inListContext instanceof HqlParser.ParamInListContext tupleExpressionListContext ) {
			parameterDeclarationContextStack.push( () -> true );
			try {
				return new SqmInListPredicate(
						testExpression,
						singletonList( tupleExpressionListContext.parameter().accept( this ) ),
						negated,
						nodeBuilder()
				);
			}
			finally {
				parameterDeclarationContextStack.pop();
			}
		}
		else if ( inListContext instanceof HqlParser.SubqueryInListContext subQueryOrParamInListContext ) {
			return new SqmInSubQueryPredicate(
					testExpression,
					visitSubquery( subQueryOrParamInListContext.subquery() ),
					negated,
					nodeBuilder()
			);
		}
		else if ( inListContext instanceof HqlParser.PersistentCollectionReferenceInListContext collectionReferenceInListContext ) {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
			}
			return new SqmInSubQueryPredicate<>(
					testExpression,
					createCollectionReferenceSubQuery(
							collectionReferenceInListContext.simplePath(),
							(TerminalNode) collectionReferenceInListContext.collectionQuantifier().getChild(0).getChild(0)
					),
					negated,
					nodeBuilder()
			);
		}
		else if ( inListContext instanceof HqlParser.ArrayInListContext arrayInListContext ) {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
			}

			final var arrayExpr = (SqmExpression<?>) arrayInListContext.expression().accept( this );
			final var arrayExpressible = arrayExpr.getExpressible();
			if ( arrayExpressible != null ) {
				if ( !(arrayExpressible.getSqmType() instanceof BasicPluralType<?, ?> pluralType) ) {
					throw new SemanticException(
							"Right operand for in-array predicate must be a basic plural type expression, but found: "
								+ arrayExpressible.getSqmType(),
							query
					);
				}
				testExpression.applyInferableType( pluralType.getElementType() );
			}
			final SelfRenderingSqmFunction<Boolean> contains = getFunctionDescriptor( "array_contains" ).generateSqmExpression(
					asList( arrayExpr, testExpression ),
					null,
					queryEngine()
			);
			return new SqmBooleanExpressionPredicate( contains, negated, nodeBuilder() );
		}
		else {
			throw new ParsingException( "Unexpected IN predicate type [" + ctx.getClass().getSimpleName() + "] : "
					+ ctx.getText() );
		}
	}

	@Override
	public SqmPredicate visitExistsCollectionPartPredicate(HqlParser.ExistsCollectionPartPredicateContext ctx) {
		final var subQuery = createCollectionReferenceSubQuery( ctx.simplePath(), null );
		return new SqmExistsPredicate( subQuery, nodeBuilder() );
	}

	@Override
	public SqmPredicate visitExistsPredicate(HqlParser.ExistsPredicateContext ctx) {
		final var expression = (SqmExpression<?>) ctx.expression().accept( this );
		return new SqmExistsPredicate( expression, nodeBuilder() );
	}

	@Override
	public SqmPredicate visitBooleanExpressionPredicate(HqlParser.BooleanExpressionPredicateContext ctx) {
		final var expression = (SqmExpression<?>) ctx.expression().accept( this );
		if ( resolveExpressibleJavaTypeClass( expression ) != Boolean.class ) {
			throw new SemanticException(
					"Non-boolean expression used in predicate context: " + ctx.getText(),
					query
			);
		}
		@SuppressWarnings("unchecked")
		final var booleanExpression = (SqmExpression<Boolean>) expression;
		return new SqmBooleanExpressionPredicate( booleanExpression, nodeBuilder() );
	}

	@Override
	public Object visitEntityTypeExpression(HqlParser.EntityTypeExpressionContext ctx) {
		final var entityTypeReferenceContext = ctx.entityTypeReference();
		// can be one of 2 forms:
		//		1) TYPE( some.path )
		//		2) TYPE( :someParam )
		final var parameter = entityTypeReferenceContext.parameter();
		final var path = entityTypeReferenceContext.path();
		if ( parameter != null ) {
			// we have form (2)
			return new SqmParameterizedEntityType<>(
					(SqmParameter<?>) parameter.accept( this ),
					nodeBuilder()
			);
		}
		else if ( path != null ) {
			// we have form (1)
			final var sqmPath = (SqmPath<?>) path.accept( this );
			return sqmPath.type();
		}
		else {
			throw new ParsingException( "Could not interpret grammar context as entity type expression: " + ctx.getText() );
		}
	}

	@Override
	public SqmExpression<?> visitEntityIdExpression(HqlParser.EntityIdExpressionContext ctx) {
		return visitEntityIdReference( ctx.entityIdReference() );
	}

	@Override
	public SqmPath<?> visitEntityIdReference(HqlParser.EntityIdReferenceContext ctx) {
		if ( ctx.pathContinuation() != null ) {
			throw new UnsupportedOperationException( "Path continuation from 'id()' reference not yet implemented" );
		}

		final var sqmPath = consumeDomainPath( ctx.path() );
		if ( sqmPath.getReferencedPathSource().getPathType()
				instanceof IdentifiableDomainType<?> identifiableType ) {
			final var identifierDescriptor = identifiableType.getIdentifierDescriptor();
			if ( identifierDescriptor == null ) {
				// mainly for benefit of Hibernate Processor
				throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
						+ "' of 'id()' is a '" + identifiableType.getTypeName()
						+ "' and does not have a well-defined '@Id' attribute" );
			}
			return sqmPath.get( identifierDescriptor.getPathName(), true );
		}
		else if ( sqmPath instanceof SqmAnyValuedSimplePath<?> ) {
			return sqmPath.resolvePathPart( AnyKeyPart.KEY_NAME, true,
					processingStateStack.getCurrent().getCreationState() );
		}
		else {
			throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
					+ "' of 'id()' does not resolve to an entity type" );
		}
	}

	@Override
	public SqmExpression<?> visitEntityVersionExpression(HqlParser.EntityVersionExpressionContext ctx) {
		return visitEntityVersionReference( ctx.entityVersionReference() );
	}

	@Override
	public SqmPath<?> visitEntityVersionReference(HqlParser.EntityVersionReferenceContext ctx) {
		return handleVersionPath( consumeDomainPath( ctx.path() ) );
	}

	@Nonnull
	private static <U> SqmPath<?> handleVersionPath(SqmPath<U> sqmPath) {
		if ( sqmPath.getReferencedPathSource().getPathType()
				instanceof AbstractIdentifiableType<U> identifiableType ) {
			if ( !identifiableType.hasVersionAttribute() ) {
				throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
							+ "' of 'version()' is a '" + identifiableType.getTypeName()
							+ "' and does not have a '@Version' attribute" );
			}
			final var versionAttribute = identifiableType.findVersionAttribute();
			assert versionAttribute != null; // Safe, we just checked hasVersionAttribute()
			return sqmPath.get( versionAttribute );
		}
		else {
			throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
						+ "' of 'version()' does not resolve to an entity type" );
		}
	}

	@Override
	public SqmPath<?> visitEntityNaturalIdExpression(HqlParser.EntityNaturalIdExpressionContext ctx) {
		return visitEntityNaturalIdReference( ctx.entityNaturalIdReference() );
	}

	@Override
	public SqmPath<?> visitEntityNaturalIdReference(HqlParser.EntityNaturalIdReferenceContext ctx) {
		if ( ctx.pathContinuation() != null ) {
			throw new UnsupportedOperationException( "Path continuation from 'naturalid()' reference not yet implemented" );
		}
		return handleNaturalIdPath( consumeDomainPath( ctx.path() ) );
	}

	private static <U> SqmPath<?> handleNaturalIdPath(SqmPath<U> sqmPath) {
		if ( sqmPath.getReferencedPathSource().getPathType()
				instanceof AbstractIdentifiableType<U> identifiableType ) {
			final var attributes = identifiableType.findNaturalIdAttributes();
			if ( attributes == null ) {
				throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
							+ "' of 'naturalid()' is a '" + identifiableType.getTypeName()
							+ "' and does not have a natural id"
				);
			}
			else if ( attributes.size() > 1 ) {
				throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
							+ "' of 'naturalid()' is a '" + identifiableType.getTypeName()
							+ "' and has a composite natural id"
				);
			}

			final var naturalIdAttribute =
					(SingularPersistentAttribute<? super U, ?>)
							attributes.get( 0 );
			return sqmPath.get( naturalIdAttribute );
		}
		throw new FunctionArgumentException( "Argument '" + sqmPath.getNavigablePath()
				+ "' of 'naturalid()' does not resolve to an entity type" );
	}

	@Override
	public SqmFkExpression<?> visitToOneFkReference(HqlParser.ToOneFkReferenceContext ctx) {
		final var sqmPath = consumeDomainPath( (HqlParser.PathContext) ctx.getChild( 2 ) );
		final var toOneReference = sqmPath.getResolvedModel();
		final boolean validToOneRef =
				toOneReference.getBindableType() == Bindable.BindableType.SINGULAR_ATTRIBUTE
						&& toOneReference.getPathType() instanceof SqmEntityDomainType<?>;
		if ( !validToOneRef ) {
			throw new FunctionArgumentException(
					String.format(
							Locale.ROOT,
							"Argument '%s' of 'fk()' function is not a single-valued association",
							sqmPath.getNavigablePath()
					)
			);

		}
		return new SqmFkExpression<>( sqmPath );
	}

	@Override
	public SqmMapEntryReference<?, ?> visitMapEntrySelection(HqlParser.MapEntrySelectionContext ctx) {
		return new SqmMapEntryReference<>(
				consumePluralAttributeReference( ctx.path() ),
				nodeBuilder()
		);
	}

	@Override
	public SqmExpression<?> visitConcatenationExpression(HqlParser.ConcatenationExpressionContext ctx) {
		if ( ctx.getChildCount() != 3 ) {
			throw new SyntaxException( "Expecting two operands to the '||' operator" );
		}
		final var lhs = (SqmExpression<?>) ctx.expression( 0 ).accept( this );
		final var rhs = (SqmExpression<?>) ctx.expression( 1 ).accept( this );
		final var lhsExpressible = lhs.getExpressible();
		final var rhsExpressible = rhs.getExpressible();
		if ( lhsExpressible != null && lhsExpressible.getSqmType() instanceof BasicPluralType<?, ?> ) {
			// Assume that appending null means appending a null element
			if ( rhsExpressible == null && !(rhs instanceof SqmLiteralNull<?>)
				|| rhsExpressible != null && rhsExpressible.getSqmType() instanceof BasicPluralType<?, ?> ) {
				// Both sides are array, so use array_concat
				return getFunctionDescriptor( "array_concat" ).generateSqmExpression(
						asList( lhs, rhs ),
						null,
						queryEngine()
				);
			}
			else {
				// The RHS seems to be of the element type, so use array_append
				return getFunctionDescriptor( "array_append" ).generateSqmExpression(
						asList( lhs, rhs ),
						null,
						queryEngine()
				);
			}
		}
		else if ( rhsExpressible != null && rhsExpressible.getSqmType() instanceof BasicPluralType<?, ?> ) {
			// Assume that prepending null means prepending a null element
			if ( lhsExpressible == null && !(lhs instanceof SqmLiteralNull<?>) ) {
				// The RHS is an array and the LHS doesn't have a clear type, so use array_concat
				return getFunctionDescriptor( "array_concat" ).generateSqmExpression(
						asList( lhs, rhs ),
						null,
						queryEngine()
				);
			}
			else {
				// The LHS seems to be of the element type, so use array_prepend
				return getFunctionDescriptor( "array_prepend" ).generateSqmExpression(
						asList( lhs, rhs ),
						null,
						queryEngine()
				);
			}
		}
		else {
			return getFunctionDescriptor( "concat" ).generateSqmExpression(
					asList( lhs, rhs ),
					null,
					queryEngine()
			);
		}
	}

	@Override
	public Object visitSignOperator(HqlParser.SignOperatorContext ctx) {
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.PLUS -> UnaryArithmeticOperator.UNARY_PLUS;
			case HqlParser.MINUS -> UnaryArithmeticOperator.UNARY_MINUS;
			default -> throw new ParsingException( "Unrecognized sign operator" );
		};
	}

	@Override
	public Object visitAdditiveOperator(HqlParser.AdditiveOperatorContext ctx) {
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.PLUS -> BinaryArithmeticOperator.ADD;
			case HqlParser.MINUS -> BinaryArithmeticOperator.SUBTRACT;
			default -> throw new ParsingException( "Unrecognized additive operator" );
		};
	}

	@Override
	public Object visitMultiplicativeOperator(HqlParser.MultiplicativeOperatorContext ctx) {
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.ASTERISK -> BinaryArithmeticOperator.MULTIPLY;
			case HqlParser.PERCENT_OP -> BinaryArithmeticOperator.MODULO;
			case HqlParser.SLASH ->
					creationOptions.isPortableIntegerDivisionEnabled()
							? BinaryArithmeticOperator.DIVIDE_PORTABLE
							: BinaryArithmeticOperator.DIVIDE;
			default -> throw new ParsingException( "Unrecognized multiplicative operator" );
		};
	}

	@Override
	public Object visitAdditionExpression(HqlParser.AdditionExpressionContext ctx) {
		if ( ctx.getChildCount() != 3 ) {
			throw new SyntaxException( "Expecting two operands to the additive operator" );
		}

		final var left = (SqmExpression<?>) ctx.expression(0).accept(this);
		final var right = (SqmExpression<?>) ctx.expression(1).accept(this);
		final BinaryArithmeticOperator operator = (BinaryArithmeticOperator) ctx.additiveOperator().accept(this);
		TypecheckUtil.assertOperable( left, right, operator );

		return new SqmBinaryArithmetic<>(
				operator,
				left,
				right,
				nodeBuilder()
		);
	}

	@Override
	public Object visitMultiplicationExpression(HqlParser.MultiplicationExpressionContext ctx) {
		if ( ctx.getChildCount() != 3 ) {
			throw new SyntaxException( "Expecting two operands to the multiplicative operator" );
		}

		final var left = (SqmExpression<?>) ctx.expression(0).accept( this );
		final var right = (SqmExpression<?>) ctx.expression(1).accept( this );
		final var operator = (BinaryArithmeticOperator) ctx.multiplicativeOperator().accept( this );
		TypecheckUtil.assertOperable( left, right, operator );

		if ( operator == BinaryArithmeticOperator.MODULO ) {
			return getFunctionDescriptor("mod").generateSqmExpression(
					asList( left, right ),
					null,
					queryEngine()
			);
		}
		else {
			return new SqmBinaryArithmetic<>(
					operator,
					left,
					right,
					nodeBuilder()
			);
		}
	}

	@Override
	public Object visitToDurationExpression(HqlParser.ToDurationExpressionContext ctx) {
		return new SqmToDuration<>(
				(SqmExpression<?>) ctx.expression().accept( this ),
				toDurationUnit( (SqmExtractUnit<?>) ctx.datetimeField().accept( this ) ),
				resolveExpressibleTypeBasic( Duration.class ),
				nodeBuilder()
		);
	}

	private SqmDurationUnit<Long> toDurationUnit(SqmExtractUnit<?> extractUnit) {
		return new SqmDurationUnit<>(
				extractUnit.getUnit(),
				nodeBuilder().getLongType(),
				nodeBuilder()
		);
	}

	@Override
	public Object visitFromDurationExpression(HqlParser.FromDurationExpressionContext ctx) {
		final var expression = (SqmExpression<?>) ctx.expression().accept( this );
		TypecheckUtil.assertDuration( expression );
		return new SqmByUnit(
				toDurationUnit( (SqmExtractUnit<?>) ctx.datetimeField().accept( this ) ),
				expression,
				nodeBuilder().getLongType(),
				nodeBuilder()
		);
	}

	@Override
	public SqmUnaryOperation<?> visitUnaryExpression(HqlParser.UnaryExpressionContext ctx) {
		final var expression = (SqmExpression<?>) ctx.expression().accept(this);
		final UnaryArithmeticOperator operator = (UnaryArithmeticOperator) ctx.signOperator().accept(this);
		TypecheckUtil.assertNumeric( expression, operator );
		return new SqmUnaryOperation<>( operator, expression, nodeBuilder() );
	}

	@Override
	public Object visitGroupedExpression(HqlParser.GroupedExpressionContext ctx) {
		return ctx.getChild( 1 ).accept( this );
	}

	@Override
	public Object visitCollateFunction(HqlParser.CollateFunctionContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					StrictJpaComplianceViolation.Type.COLLATIONS
			);
		}

		final var expressionToCollate = (SqmExpression<?>) ctx.expression().accept( this );
		final SqmCollation castTargetExpression = (SqmCollation) ctx.collation().accept( this );

		return getFunctionDescriptor("collate").generateSqmExpression(
				asList( expressionToCollate, castTargetExpression ),
				null, //why not string?
				queryEngine()
		);
	}

	@Override
	public Object visitCollation(HqlParser.CollationContext ctx) {
		final var collation = new StringBuilder();
		final var simplePathContext = ctx.simplePath();
		final boolean quoted = simplePathContext.getStart().getType() == QUOTED_IDENTIFIER;
		if ( quoted ) {
			collation.append("\"");
		}
		collation.append( visitIdentifier( simplePathContext.identifier() ) );
		for ( var pathElementContext : simplePathContext.simplePathElement() ) {
			collation.append( visitIdentifier( pathElementContext.identifier() ) );
		}
		if ( quoted ) {
			collation.append("\"");
		}
		return new SqmCollation( collation.toString(), null, nodeBuilder() );
	}

	@Override
	public Object visitTupleExpression(HqlParser.TupleExpressionContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					StrictJpaComplianceViolation.Type.TUPLES
			);
		}
		return new SqmTuple<>( visitExpressions( ctx ), nodeBuilder() );
	}

	private List<SqmExpression<?>> visitExpressions(ParserRuleContext parentContext) {
		final int size = parentContext.getChildCount();
		// Shift 1 bit instead of division by 2
		final int estimateExpressionsCount = ( size >> 1 ) - 1;
		final List<SqmExpression<?>> expressions = new ArrayList<>( estimateExpressionsCount );
		for ( int i = 0; i < size; i++ ) {
			final var parseTree = parentContext.getChild( i );
			if ( parseTree instanceof HqlParser.ExpressionOrPredicateContext ) {
				expressions.add( (SqmExpression<?>) parseTree.accept( this ) );
			}
		}
		return expressions;
	}

	@Override
	public Object visitCaseExpression(HqlParser.CaseExpressionContext ctx) {
		return ctx.getChild( 0 ).accept( this );
	}

	@Override @SuppressWarnings({"rawtypes", "unchecked"})
	public SqmCaseSimple<?, ?> visitSimpleCaseList(HqlParser.SimpleCaseListContext ctx) {
		final int size = ctx.simpleCaseWhen().size();
		final var expression = (SqmExpression<?>) ctx.expressionOrPredicate().accept(this);
		final SqmCaseSimple caseExpression = new SqmCaseSimple<>( expression, size, nodeBuilder() );

		for ( int i = 0; i < size; i++ ) {
			final var simpleCaseWhenContext = ctx.simpleCaseWhen( i );
			final var testExpression = simpleCaseWhenContext.expression();
			final SqmExpression<?> test;
			final Set<String> possibleEnumTypes;
			if ( ( possibleEnumTypes = getPossibleEnumTypes( testExpression ) ) != null ) {
				test = resolveEnumShorthandLiteral(
						testExpression,
						getPossibleEnumValue( testExpression ),
						expression.getJavaTypeName(),
						possibleEnumTypes
				);
			}
			else {
				test = (SqmExpression<?>) testExpression.accept( this );
			}
			final var result =
					(SqmExpression<?>) simpleCaseWhenContext.expressionOrPredicate().accept(this);
			caseExpression.when( test, result );
		}

		final var caseOtherwiseContext = ctx.caseOtherwise();
		if ( caseOtherwiseContext != null ) {
			caseExpression.otherwise( (SqmExpression<?>) caseOtherwiseContext.expressionOrPredicate().accept( this ) );
		}

		return caseExpression;
	}

	@Override @SuppressWarnings({"rawtypes", "unchecked"})
	public SqmCaseSearched<?> visitSearchedCaseList(HqlParser.SearchedCaseListContext ctx) {
		final int size = ctx.searchedCaseWhen().size();
		final SqmCaseSearched caseExpression = new SqmCaseSearched<>( size, nodeBuilder() );

		for ( int i = 0; i < size; i++ ) {
			final var searchedCaseWhenContext = ctx.searchedCaseWhen( i );
			caseExpression.when(
					(SqmPredicate) searchedCaseWhenContext.predicate().accept( this ),
					(SqmExpression<?>) searchedCaseWhenContext.expressionOrPredicate().accept( this )
			);
		}

		final var caseOtherwiseContext = ctx.caseOtherwise();
		if ( caseOtherwiseContext != null ) {
			caseExpression.otherwise( (SqmExpression<?>) caseOtherwiseContext.expressionOrPredicate().accept( this ) );
		}

		return caseExpression;
	}

	@Override
	public SqmExpression<?> visitCurrentDateFunction(HqlParser.CurrentDateFunctionContext ctx) {
		return getFunctionDescriptor("current_date")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( Date.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitCurrentTimeFunction(HqlParser.CurrentTimeFunctionContext ctx) {
		return getFunctionDescriptor("current_time")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( Time.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitCurrentTimestampFunction(HqlParser.CurrentTimestampFunctionContext ctx) {
		return getFunctionDescriptor("current_timestamp")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( Timestamp.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitInstantFunction(HqlParser.InstantFunctionContext ctx) {
		return getFunctionDescriptor("instant")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( Instant.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitLocalDateFunction(HqlParser.LocalDateFunctionContext ctx) {
		return getFunctionDescriptor("local_date")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( LocalDate.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitLocalTimeFunction(HqlParser.LocalTimeFunctionContext ctx) {
		return getFunctionDescriptor("local_time")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( LocalTime.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitLocalDateTimeFunction(HqlParser.LocalDateTimeFunctionContext ctx) {
		return getFunctionDescriptor("local_datetime")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( LocalDateTime.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitOffsetDateTimeFunction(HqlParser.OffsetDateTimeFunctionContext ctx) {
		return getFunctionDescriptor("offset_datetime")
				.generateSqmExpression(
						resolveExpressibleTypeBasic( OffsetDateTime.class ),
						queryEngine()
				);
	}

	@Override
	public SqmExpression<?> visitLiteralExpression(HqlParser.LiteralExpressionContext ctx) {
		return (SqmExpression<?>) ctx.getChild( 0 ).accept( this );
	}

	@Override
	public SqmExpression<?> visitUnaryNumericLiteralExpression(HqlParser.UnaryNumericLiteralExpressionContext ctx) {
		final var node = (TerminalNode) ctx.getChild( 1 ).getChild( 0 );
		final var symbol = ((TerminalNode) ctx.getChild( 0 ).getChild( 0 )).getSymbol();
		final String text = symbol.getType() == HqlParser.MINUS ? "-" + node.getText() : node.getText();
		return switch ( node.getSymbol().getType() ) {
			case HqlParser.INTEGER_LITERAL -> integerLiteral( text );
			case HqlParser.LONG_LITERAL -> longLiteral( text );
			case HqlParser.BIG_INTEGER_LITERAL -> bigIntegerLiteral( text );
			case HqlParser.HEX_LITERAL -> hexLiteral( text );
			case HqlParser.FLOAT_LITERAL -> floatLiteral( text );
			case HqlParser.DOUBLE_LITERAL -> doubleLiteral( text );
			case HqlParser.BIG_DECIMAL_LITERAL -> bigDecimalLiteral( text );
			default -> throw new ParsingException( "Unexpected terminal node [" + text + "]" );
		};
	}

	@Override
	public Object visitBinaryLiteral(HqlParser.BinaryLiteralContext ctx) {
		final var firstNode = (TerminalNode) ctx.getChild( 0 );
		if ( firstNode.getSymbol().getType() == HqlParser.BINARY_LITERAL ) {
			return binaryLiteral( firstNode.getText() );
		}
		else {
			final var text = new StringBuilder( "x'" );
			final int size = ctx.getChildCount();
			for ( int i = 0; i < size; i++ ) {
				final var hex = (TerminalNode) ctx.getChild( i );
				if ( hex.getSymbol().getType() == HqlParser.HEX_LITERAL ) {
					final String hexText = hex.getText();
					if ( hexText.length() != 4 ) {
						throw new LiteralNumberFormatException( "not a byte: " + hexText );
					}
					text.append( hexText, 2, hexText.length() );
				}
			}
			return binaryLiteral( text.append( "'" ).toString() );
		}
	}

	@Override
	public Object visitArrayLiteral(HqlParser.ArrayLiteralContext ctx) {
		final var expressionContexts = ctx.expression();
		final int count = expressionContexts.size();
		final List<SqmTypedNode<?>> arguments = new ArrayList<>( count );
		for ( var expressionContext : expressionContexts ) {
			arguments.add( (SqmTypedNode<?>) expressionContext.accept( this ) );
		}
		return getFunctionDescriptor( "array" ).generateSqmExpression(
				arguments,
				null,
				queryEngine()
		);
	}

	@Override
	public Object visitGeneralizedLiteral(HqlParser.GeneralizedLiteralContext ctx) {
		throw new UnsupportedOperationException();
	}

	@Override
	public SqmExpression<?> visitTerminal(TerminalNode node) {
		return switch ( node.getSymbol().getType() ) {
			case HqlLexer.EOF -> null;
			case HqlParser.STRING_LITERAL -> stringLiteral( node.getText() );
			case HqlParser.JAVA_STRING_LITERAL -> javaStringLiteral( node.getText() );
			case HqlParser.INTEGER_LITERAL -> integerLiteral( node.getText() );
			case HqlParser.LONG_LITERAL -> longLiteral( node.getText() );
			case HqlParser.BIG_INTEGER_LITERAL -> bigIntegerLiteral( node.getText() );
			case HqlParser.HEX_LITERAL -> hexLiteral( node.getText() );
			case HqlParser.FLOAT_LITERAL -> floatLiteral( node.getText() );
			case HqlParser.DOUBLE_LITERAL -> doubleLiteral( node.getText() );
			case HqlParser.BIG_DECIMAL_LITERAL -> bigDecimalLiteral( node.getText() );
			case HqlParser.FALSE -> booleanLiteral( false );
			case HqlParser.TRUE -> booleanLiteral( true );
			case HqlParser.NULL -> new SqmLiteralNull<>( nodeBuilder() );
			case HqlParser.BINARY_LITERAL -> binaryLiteral( node.getText() );
			default -> throw new ParsingException( "Unexpected terminal node [" + node.getText() + "]" );
		};
	}

	@Override
	public Object visitDateTimeLiteral(HqlParser.DateTimeLiteralContext ctx) {
		return ctx.getChild( 0 ).accept( this );
	}

	@Override
	public Object visitLocalDateTimeLiteral(HqlParser.LocalDateTimeLiteralContext ctx) {
		return ctx.localDateTime().accept( this );
	}

	@Override
	public Object visitZonedDateTimeLiteral(HqlParser.ZonedDateTimeLiteralContext ctx) {
		return ctx.zonedDateTime().accept( this );
	}

	@Override
	public Object visitOffsetDateTimeLiteral(HqlParser.OffsetDateTimeLiteralContext ctx) {
		if ( ctx.offsetDateTime() != null ) {
			return ctx.offsetDateTime().accept(this);
		}
		else if ( ctx.offsetDateTimeWithMinutes() != null ) {
			return ctx.offsetDateTimeWithMinutes().accept(this);
		}
		else {
			return null;
		}
	}

	@Override
	public Object visitDateLiteral(HqlParser.DateLiteralContext ctx) {
		return ctx.date().accept( this );
	}

	@Override
	public Object visitTimeLiteral(HqlParser.TimeLiteralContext ctx) {
		return ctx.time().accept( this );
	}

	@Override
	public Object visitJdbcTimestampLiteral(HqlParser.JdbcTimestampLiteralContext ctx) {
		final var dateTime = ctx.dateTime();
		return dateTime != null
				? dateTime.accept( this )
				: sqlTimestampLiteralFrom( ctx.genericTemporalLiteralText().getText() );
	}

	@Override
	public Object visitJdbcDateLiteral(HqlParser.JdbcDateLiteralContext ctx) {
		final var date = ctx.date();
		return date != null
				? date.accept( this )
				: sqlDateLiteralFrom( ctx.genericTemporalLiteralText().getText() );
	}

	@Override
	public Object visitJdbcTimeLiteral(HqlParser.JdbcTimeLiteralContext ctx) {
		final var time = ctx.time();
		return time != null
				? time.accept( this )
				: sqlTimeLiteralFrom( ctx.genericTemporalLiteralText().getText() );
	}

	@Override
	public Object visitDateTime(HqlParser.DateTimeContext ctx) {
		return ctx.getChild( 0 ).accept( this );
	}

	@Override
	public Object visitLocalDateTime(HqlParser.LocalDateTimeContext ctx) {
		return localDateTimeLiteralFrom( ctx.date(), ctx.time() );
	}

	@Override
	public Object visitOffsetDateTime(HqlParser.OffsetDateTimeContext ctx) {
		return offsetDatetimeLiteralFrom( ctx.date(), ctx.time(), ctx.offset() );
	}

	@Override
	public Object visitOffsetDateTimeWithMinutes(HqlParser.OffsetDateTimeWithMinutesContext ctx) {
		return offsetDatetimeLiteralFrom( ctx.date(), ctx.time(), ctx.offsetWithMinutes() );
	}

	@Override
	public Object visitZonedDateTime(HqlParser.ZonedDateTimeContext ctx) {
		return zonedDateTimeLiteralFrom( ctx.date(), ctx.time(), ctx.zoneId() );
	}

	private SqmLiteral<?> localDateTimeLiteralFrom(
			HqlParser.DateContext date,
			HqlParser.TimeContext time) {
		return new SqmLiteral<>(
				LocalDateTime.of( localDate( date ), localTime( time ) ),
				resolveExpressibleTypeBasic( LocalDateTime.class ),
				nodeBuilder()
		);
	}

	private SqmLiteral<?> zonedDateTimeLiteralFrom(
			HqlParser.DateContext date,
			HqlParser.TimeContext time,
			HqlParser.ZoneIdContext timezone) {
		return new SqmLiteral<>(
				ZonedDateTime.of( localDate( date ), localTime( time ), visitZoneId( timezone ) ),
				resolveExpressibleTypeBasic( ZonedDateTime.class ),
				nodeBuilder()
		);
	}

	@Override
	public ZoneId visitZoneId(HqlParser.ZoneIdContext ctx) {
		final var firstChild = (TerminalNode) ctx.getChild( 0 );
		final String timezoneText =
				firstChild.getSymbol().getType() == HqlParser.STRING_LITERAL
						? unquoteStringLiteral( ctx.getText() )
						: ctx.getText();
		final String timezoneFullName = ZoneId.SHORT_IDS.get( timezoneText );
		return timezoneFullName == null ? ZoneId.of( timezoneText ) : ZoneId.of( timezoneFullName );
	}

	private SqmLiteral<?> offsetDatetimeLiteralFrom(
			HqlParser.DateContext date,
			HqlParser.TimeContext time,
			HqlParser.OffsetContext offset) {
		return new SqmLiteral<>(
				OffsetDateTime.of( localDate( date ), localTime( time ), zoneOffset( offset ) ),
				resolveExpressibleTypeBasic( OffsetDateTime.class ),
				nodeBuilder()
		);
	}

	private SqmLiteral<?> offsetDatetimeLiteralFrom(
			HqlParser.DateContext date,
			HqlParser.TimeContext time,
			HqlParser.OffsetWithMinutesContext offset) {
		return new SqmLiteral<>(
				OffsetDateTime.of( localDate( date ), localTime( time ), zoneOffset( offset ) ),
				resolveExpressibleTypeBasic( OffsetDateTime.class ),
				nodeBuilder()
		);
	}

	@Override
	public Object visitDate(HqlParser.DateContext ctx) {
		return new SqmLiteral<>(
				localDate( ctx ),
				resolveExpressibleTypeBasic( LocalDate.class ),
				nodeBuilder()
		);
	}

	@Override
	public Object visitTime(HqlParser.TimeContext ctx) {
		return new SqmLiteral<>(
				localTime( ctx ),
				resolveExpressibleTypeBasic( LocalTime.class ),
				nodeBuilder()
		);
	}

	private static LocalTime localTime(HqlParser.TimeContext ctx) {
		final int hour = Integer.parseInt( ctx.hour().getText() );
		final int minute = Integer.parseInt( ctx.minute().getText() );
		final var secondContext = ctx.second();
		if ( secondContext != null ) {
			final String secondText = secondContext.getText();
			final int index = secondText.indexOf( '.' );
			if ( index < 0 ) {
				return LocalTime.of(
						hour,
						minute,
						Integer.parseInt( secondText )
				);
			}
			else {
				final String secondFractions = secondText.substring( index + 1 );
				return LocalTime.of(
						hour,
						minute,
						Integer.parseInt( secondText.substring( 0, index ) ),
						Integer.parseInt( secondFractions ) * (int) Math.pow( 10, 9 - secondFractions.length() )
				);
			}
		}
		else {
			return LocalTime.of( hour, minute );
		}
	}

	private static LocalDate localDate(HqlParser.DateContext ctx) {
		return LocalDate.of(
				Integer.parseInt( ctx.year().getText() ),
				Integer.parseInt( ctx.month().getText() ),
				Integer.parseInt( ctx.day().getText() )
		);
	}

	private static ZoneOffset zoneOffset(HqlParser.OffsetContext offset) {
		final int factor = ( (TerminalNode) offset.getChild( 0 ) ).getSymbol().getType() == PLUS ? 1 : -1;
		final int hour = factor * Integer.parseInt( offset.hour().getText() );
		if ( offset.getChildCount() == 2 ) {
			return ZoneOffset.ofHours( hour );
		}
		else {
			return ZoneOffset.ofHoursMinutes(
					hour,
					factor * Integer.parseInt( offset.minute().getText() )
			);
		}
	}

	private static ZoneOffset zoneOffset(HqlParser.OffsetWithMinutesContext offset) {
		final int factor = ( (TerminalNode) offset.getChild( 0 ) ).getSymbol().getType() == PLUS ? 1 : -1;
		final int hour = factor * Integer.parseInt( offset.hour().getText() );
		if ( offset.getChildCount() == 2 ) {
			return ZoneOffset.ofHours( hour );
		}
		else {
			return ZoneOffset.ofHoursMinutes(
					hour,
					factor * Integer.parseInt( offset.minute().getText() )
			);
		}
	}

	private static CharSequence stripQuotes(String literalText) {
		return literalText.subSequence( 1, literalText.length() - 1 );
	}

	private SqmLiteral<?> sqlTimestampLiteralFrom(String literalText) {
		final TemporalAccessor parsed = DATE_TIME.parse( stripQuotes( literalText ) );
		try {
			return new SqmLiteral<>(
					GregorianCalendar.from( ZonedDateTime.from( parsed ) ),
					resolveExpressibleTypeBasic( Calendar.class ),
					nodeBuilder()
			);
		}
		catch (DateTimeException dte) {
			return new SqmLiteral<>(
					Timestamp.valueOf( LocalDateTime.from( parsed ) ),
					resolveExpressibleTypeBasic( Timestamp.class ),
					nodeBuilder()
			);
		}
	}

	private SqmLiteral<Date> sqlDateLiteralFrom(String literalText) {
		final var localDate = LocalDate.from( ISO_LOCAL_DATE.parse( stripQuotes( literalText ) ) );
		return new SqmLiteral<>(
				Date.valueOf( localDate ),
				resolveExpressibleTypeBasic( Date.class ),
				nodeBuilder()
		);
	}

	private SqmLiteral<Time> sqlTimeLiteralFrom(String literalText) {
		final var localTime = LocalTime.from( ISO_LOCAL_TIME.parse( stripQuotes( literalText ) ) );
		return new SqmLiteral<>(
				Time.valueOf( localTime ),
				resolveExpressibleTypeBasic( Time.class ),
				nodeBuilder()
		);
	}

	private SqmLiteral<Boolean> booleanLiteral(boolean value) {
		return new SqmLiteral<>(
				value,
				nodeBuilder().getBooleanType(),
				nodeBuilder()
		);
	}

	private SqmLiteral<String> stringLiteral(String text) {
		return new SqmLiteral<>(
				unquoteStringLiteral( text ),
				nodeBuilder().getStringType(),
				nodeBuilder()
		);
	}

	private SqmLiteral<String> javaStringLiteral(String text) {
		return new SqmLiteral<>(
				unquoteJavaStringLiteral( text ),
				nodeBuilder().getStringType(),
				nodeBuilder()
		);
	}

	private SqmLiteral<byte[]> binaryLiteral(String text) {
		return new SqmLiteral<>(
				PrimitiveByteArrayJavaType.INSTANCE.fromString(
						CharSequenceHelper.subSequence( text, 2, text.length() - 1 )
				),
				resolveExpressibleTypeBasic( byte[].class ),
				nodeBuilder()
		);
	}

	private SqmHqlNumericLiteral<Integer> integerLiteral(String text) {
		text = text.replace( "_", "" );
		// special handling for octal and hexadecimal literals
		if ( isHexOrOctal( text ) ) {
			final int intValue = Integer.decode( text );
			text = Integer.toString( intValue );
		}
		return new SqmHqlNumericLiteral<>( text, integerDomainType, nodeBuilder() );
	}

	@SuppressWarnings("RedundantIfStatement")
	private boolean isHexOrOctal(String text) {
		if ( text.startsWith( "0x" ) || text.startsWith( "-0x" ) ) {
			return true;
		}
		if ( ( text.startsWith( "0" ) && text.length() > 1 )
				|| ( text.startsWith( "-0" ) && text.length() > 2 ) ) {
			return true;
		}
		return false;
	}

	private SqmHqlNumericLiteral<Long> longLiteral(String text) {
		assert text.endsWith( "l" ) || text.endsWith( "L" );
		return new SqmHqlNumericLiteral<>(
				text.substring( 0, text.length() - 1 ).replace( "_", "" ),
				nodeBuilder().getLongType(),
				nodeBuilder()
		);
	}

	private SqmHqlNumericLiteral<BigInteger> bigIntegerLiteral(String text) {
		assert text.endsWith( "bi" ) || text.endsWith( "BI" );
		return new SqmHqlNumericLiteral<>(
				text.substring( 0, text.length() - 2 ).replace( "_", "" ),
				resolveExpressibleTypeBasic( BigInteger.class ),
				nodeBuilder()
		);
	}

	private SqmHqlNumericLiteral<? extends Number> floatLiteral(String text) {
		assert text.endsWith( "f" ) || text.endsWith( "F" );
		return new SqmHqlNumericLiteral<>(
				text.substring( 0, text.length() - 1 ).replace( "_", "" ),
				resolveExpressibleTypeBasic( Float.class ),
				nodeBuilder()
		);
	}

	private SqmHqlNumericLiteral<Double> doubleLiteral(String text) {
		if ( text.endsWith( "d" ) || text.endsWith( "D" ) ) {
			text = text.substring( 0, text.length() - 1 );
		}
		return new SqmHqlNumericLiteral<>(
				text.replace( "_", "" ),
				resolveExpressibleTypeBasic( Double.class ),
				nodeBuilder()
		);
	}

	private SqmHqlNumericLiteral<BigDecimal> bigDecimalLiteral(String text) {
		assert text.endsWith( "bd" ) || text.endsWith( "BD" );
		return new SqmHqlNumericLiteral<>(
				text.substring( 0, text.length() - 2 ).replace( "_", "" ),
				resolveExpressibleTypeBasic( BigDecimal.class ),
				nodeBuilder()
		);
	}

	private SqmHqlNumericLiteral<? extends Number> hexLiteral(String text) {
		if ( text.endsWith( "l" ) || text.endsWith( "L" ) ) {
			return longLiteral( text );
		}
		else {
			return integerLiteral( text );
		}
	}

	private <J> BasicType<J> resolveExpressibleTypeBasic(Class<J> javaType) {
		return creationContext.getTypeConfiguration().standardBasicTypeForJavaType( javaType );
	}

	@Override
	public Object visitParameterExpression(HqlParser.ParameterExpressionContext ctx) {
		return ctx.getChild( 0 ).accept( this );
	}

	@Override
	public SqmNamedParameter<?> visitNamedParameter(HqlParser.NamedParameterContext ctx) {
		return visitNamedParameter( ctx, null );
	}

	private <T> SqmNamedParameter<T> visitNamedParameter(
			HqlParser.NamedParameterContext ctx,
			SqmBindableType<T> expressibleType) {
		parameterStyle = parameterStyle.withNamed();
		return resolveParameter(
				new SqmNamedParameter<>(
						ctx.getChild( 1 ).getText(),
						parameterDeclarationContextStack.getCurrent().isMultiValuedBindingAllowed(),
						expressibleType,
						nodeBuilder()
				)
		);
	}

	@Override
	public SqmPositionalParameter<?> visitPositionalParameter(HqlParser.PositionalParameterContext ctx) {
		return visitPositionalParameter( ctx, null );
	}

	private <T> SqmPositionalParameter<T> visitPositionalParameter(
			HqlParser.PositionalParameterContext ctx,
			SqmBindableType<T> expressibleType) {
		if ( ctx.getChildCount() == 1 ) {
			throw new ParameterLabelException( "Unlabeled ordinal parameter ('?' rather than ?1)" );
		}
		parameterStyle = parameterStyle.withPositional();
		return resolveParameter(
				new SqmPositionalParameter<>(
						Integer.parseInt( ctx.getChild( 1 ).getText() ),
						parameterDeclarationContextStack.getCurrent().isMultiValuedBindingAllowed(),
						expressibleType,
						nodeBuilder()
				)
		);
	}

	private <T extends AbstractSqmParameter<?>> T resolveParameter(T parameter) {
		if ( parameters == null ) {
			parameters = new HashMap<>();
		}
		final Object key = parameter.getName() == null ? parameter.getPosition() : parameter.getName();
		final var existingParameter = parameters.putIfAbsent( key, parameter );
		if ( existingParameter == null ) {
			parameterCollector.addParameter( parameter );
			return parameter;
		}
		else if ( existingParameter.allowMultiValuedBinding() && !parameter.allowMultiValuedBinding() ) {
			existingParameter.disallowMultiValuedBinding();
		}
		//noinspection unchecked
		return (T) existingParameter;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Functions

	private String toName(HqlParser.JpaNonstandardFunctionNameContext ctx) {
		return ctx.STRING_LITERAL() == null
				? ctx.identifier().getText().toLowerCase()
				: unquoteStringLiteral( ctx.STRING_LITERAL().getText() ).toLowerCase();
	}

	@Override
	public SqmSetReturningFunction<?> visitSimpleSetReturningFunction(HqlParser.SimpleSetReturningFunctionContext ctx) {
		final String functionName = visitIdentifier( ctx.identifier() );
		final var argumentsContext = ctx.genericFunctionArguments();
		@SuppressWarnings("unchecked")
		final List<SqmTypedNode<?>> functionArguments =
				argumentsContext == null
						? emptyList()
						: (List<SqmTypedNode<?>>) argumentsContext.accept(this);

		SqmSetReturningFunctionDescriptor functionTemplate = getSetReturningFunctionDescriptor( functionName );
		if ( functionTemplate == null ) {
			throw new SemanticException(
					"The %s() set-returning function was not registered for the dialect".formatted( functionName ),
					query
			);
		}
		return functionTemplate.generateSqmExpression( functionArguments, queryEngine() );
	}

	@Override
	public SqmExpression<?> visitJpaNonstandardFunction(HqlParser.JpaNonstandardFunctionContext ctx) {
		final String functionName = toName( ctx.jpaNonstandardFunctionName() );
		final var argumentsContext = ctx.genericFunctionArguments();
		@SuppressWarnings("unchecked")
		final List<SqmTypedNode<?>> functionArguments =
				argumentsContext == null
						? emptyList()
						: (List<SqmTypedNode<?>>) argumentsContext.accept(this);

		final var returnableType = returnType( ctx.castTarget() );
		SqmFunctionDescriptor functionTemplate = getFunctionDescriptor( functionName );
		if ( functionTemplate == null ) {
			failIfSafeModeEnabled( safeModeEnabled, functionName, query );
			functionTemplate = new NamedSqmFunctionDescriptor(
					functionName,
					true,
					null,
					StandardFunctionReturnTypeResolvers.invariant(returnableType),
					null
			);
		}
		else if ( safeModeEnabled && "sql".equals( functionName ) ) {
			failIfSafeModeEnabled( safeModeEnabled, functionName, query );
		}
		return functionTemplate.generateSqmExpression(
				functionArguments,
				returnableType,
				queryEngine()
		);
	}

	@Override
	public SqmExpression<?> visitColumnFunction(HqlParser.ColumnFunctionContext ctx) {
		failIfSafeModeEnabled( safeModeEnabled, "column", query );
		final String columnName = toName( ctx.jpaNonstandardFunctionName() );
		final var semanticPathPart = visitPath( ctx.path() );
		final var resultType = returnType( ctx.castTarget() );
		return new SqlColumn( columnName, resultType ).generateSqmExpression(
				(SqmTypedNode<?>) semanticPathPart,
				resultType,
				queryEngine()
		);
	}

	private BasicType<?> returnType(HqlParser.CastTargetContext castTarget) {
		return castTarget == null
				? OBJECT_BASIC_TYPE
				: (BasicType<?>) visitCastTarget( castTarget ).getType();
	}

	@Override
	public String visitGenericFunctionName(HqlParser.GenericFunctionNameContext ctx) {
		final var functionName = new StringBuilder( visitIdentifier( ctx.simplePath().identifier() ) );
		for ( var sp: ctx.simplePath().simplePathElement() ) {
			// allow function names of form foo.bar to be located in the registry
			functionName.append('.').append( visitIdentifier( sp.identifier() ) );
		}
		return functionName.toString();
	}

	private String getFunctionName(HqlParser.GenericFunctionContext ctx) {
		final String originalFunctionName = visitGenericFunctionName( ctx.genericFunctionName() );
		final String functionName = originalFunctionName.toLowerCase();
		if ( creationOptions.useStrictJpaCompliance() && !JPA_STANDARD_FUNCTIONS.contains( functionName ) ) {
			throw new StrictJpaComplianceViolation(
					"Encountered non-compliant non-standard function call [" +
							originalFunctionName + "], but strict JPA " +
							"compliance was requested; use FUNCTION(functionName[,...]) " +
							"syntax name instead",
					StrictJpaComplianceViolation.Type.FUNCTION_CALL
			);
		}
		return functionName;
	}

	@Override
	public Object visitGenericFunction(HqlParser.GenericFunctionContext ctx) {
		final var nameContext = ctx.genericFunctionName();
		if ( getFunctionDescriptor( visitGenericFunctionName( nameContext ).toLowerCase() ) == null
				&& isEmbeddableValuedPath( nameContext.simplePath() ) ) {
			// not a function at all, but an embeddable pattern
			return embeddablePattern( ctx );
		}

		final var functionTemplate = getFunctionTemplate(  ctx );
		final var functionArguments = getFunctionArguments( ctx );
		final var filterExpression = getFilterExpression( ctx );
		final var function = switch ( functionTemplate.getFunctionKind() ) {
			case ORDERED_SET_AGGREGATE -> functionTemplate.generateOrderedSetAggregateSqmExpression(
					functionArguments,
					filterExpression,
					ctx.withinGroupClause() == null
							? null // this is allowed for e.g. rank(), but not for all
							: visitOrderByClause( ctx.withinGroupClause().orderByClause(), false ),
					null,
					queryEngine()
			);
			case AGGREGATE -> functionTemplate.generateAggregateSqmExpression(
					functionArguments,
					filterExpression,
					null,
					queryEngine()
			);
			case WINDOW -> functionTemplate.generateWindowSqmExpression(
					functionArguments,
					filterExpression,
					null,
					null,
					null,
					queryEngine()
			);
			default -> functionTemplate.generateSqmExpression(
					functionArguments,
					null,
					queryEngine()
			);
		};
		return applyOverClause( ctx.overClause(), function );
	}

	/**
	 * Determine if the given path, which occurs in the position of a function
	 * name, refers to something of embeddable type, without actually resolving
	 * the path, since that could result in the creation of implicit joins.
	 */
	private boolean isEmbeddableValuedPath(HqlParser.SimplePathContext pathContext) {
		final String base = visitIdentifier( pathContext.identifier() );
		final var continuations = pathContext.simplePathElement();
		final var fromByAlias = findFromByAlias( base );
		if ( fromByAlias != null ) {
			return isEmbeddableValuedPath( fromByAlias.getReferencedPathSource(), continuations );
		}
		else {
			// an ambiguous unqualified attribute reference is not an error here,
			// since this might just be a function with the same name; if it could
			// be an embeddable, the ambiguity is reported when the path is resolved
			final var fromsExposing =
					processingStateStack.getCurrent().getPathRegistry()
							.findAllFromExposing( base );
			for ( var fromExposing : fromsExposing ) {
				final var pathSource = findSingularSubPathSource( fromExposing.getReferencedPathSource(), base );
				if ( isEmbeddableValuedPath( pathSource, continuations ) ) {
					return true;
				}
			}
			return false;
		}
	}

	private boolean isEmbeddableValuedPath(
			@Nullable SqmPathSource<?> pathSource,
			List<HqlParser.SimplePathElementContext> continuations) {
		for ( var continuation : continuations ) {
			if ( pathSource == null ) {
				return false;
			}
			pathSource = findSingularSubPathSource( pathSource, visitIdentifier( continuation.identifier() ) );
		}
		return pathSource != null
			&& pathSource.getPathType() instanceof EmbeddableDomainType;
	}

	/**
	 * Find a from element with the given alias in the current query or in
	 * a parent query, but without creating a correlation.
	 */
	private @Nullable SqmFrom<?, ?> findFromByAlias(String alias) {
		for ( var processingState = processingStateStack.getCurrent();
				processingState != null;
				processingState = processingState.getParentProcessingState() ) {
			final SqmFrom<?, ?> from =
					processingState.getPathRegistry()
							.findFromByAlias( alias, false );
			if ( from != null ) {
				return from;
			}
		}
		return null;
	}

	private static @Nullable SqmPathSource<?> findSingularSubPathSource(SqmPathSource<?> pathSource, String name) {
		if ( pathSource.getPathType() instanceof ManagedDomainType ) {
			final var subPathSource = pathSource.findSubPathSource( name, true );
			return subPathSource instanceof PluralPersistentAttribute ? null : subPathSource;
		}
		else {
			return null;
		}
	}

	/**
	 * An <em>embeddable pattern</em> like {@code address(street, city, zip)}
	 * destructures an embeddable-valued path to a tuple of its attributes,
	 * here {@code (address.street, address.city, address.zip)}.
	 * <p>
	 * Syntactically, this is indistinguishable from a function invocation.
	 */
	private SqmExpression<?> embeddablePattern(HqlParser.GenericFunctionContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					StrictJpaComplianceViolation.Type.TUPLES
			);
		}
		final var pathContext = ctx.genericFunctionName().simplePath();
		final var argumentsContext = ctx.genericFunctionArguments();
		if ( argumentsContext == null
				|| argumentsContext.DISTINCT() != null
				|| ctx.nthSideClause() != null
				|| ctx.nullsClause() != null
				|| ctx.withinGroupClause() != null
				|| ctx.filterClause() != null
				|| ctx.overClause() != null ) {
			throw illegalEmbeddablePattern( pathContext );
		}
		final var embeddablePath = consumeDomainPath( pathContext );
		final var argumentContexts = argumentsContext.expressionOrPredicate();
		final List<SqmExpression<?>> attributePaths = new ArrayList<>( argumentContexts.size() + 1 );
		final var datetimeFieldContext = argumentsContext.datetimeField();
		if ( datetimeFieldContext != null ) {
			// an attribute which happens to have the same name as a datetime field
			attributePaths.add( resolveAttribute( embeddablePath, datetimeFieldContext.getText() ) );
		}
		for ( var argumentContext : argumentContexts ) {
			final var attributeName = attributeName( argumentContext );
			if ( attributeName == null ) {
				throw illegalEmbeddablePattern( pathContext );
			}
			attributePaths.add( resolveAttribute( embeddablePath, attributeName ) );
		}
		// just as (x) is not a tuple, a pattern with a single attribute is not a tuple
		return attributePaths.size() == 1
				? attributePaths.get( 0 )
				: new SqmTuple<>( attributePaths, nodeBuilder() );
	}

	private SqmExpression<?> resolveAttribute(SqmPath<?> embeddablePath, String attributeName) {
		return (SqmExpression<?>) embeddablePath.resolvePathPart( attributeName, true, this );
	}

	/**
	 * If the given argument is syntactically just an identifier, return it.
	 */
	private @Nullable String attributeName(HqlParser.ExpressionOrPredicateContext argumentContext) {
		if ( argumentContext.expression() instanceof HqlParser.BarePrimaryExpressionContext expressionContext
				&& expressionContext.primaryExpression() instanceof HqlParser.GeneralPathExpressionContext generalPathContext ) {
			final var fragmentContext = generalPathContext.generalPathFragment();
			final var simplePathContext = fragmentContext.simplePath();
			if ( fragmentContext.indexedPathAccessFragment() == null
					&& simplePathContext.simplePathElement().isEmpty() ) {
				return visitIdentifier( simplePathContext.identifier() );
			}
		}
		return null;
	}

	private SemanticException illegalEmbeddablePattern(HqlParser.SimplePathContext pathContext) {
		final String path = pathContext.getText();
		return new SemanticException( "Path '" + path + "' is of embeddable type, and so '"
				+ path + "(...)' must be a list of names of attributes of the embeddable",
				query );
	}

	private SqmFunctionDescriptor getFunctionTemplate(HqlParser.GenericFunctionContext ctx) {
		final String functionName = getFunctionName( ctx );
		final var functionTemplate = getFunctionDescriptor( functionName );
		if ( functionTemplate == null ) {
			failIfSafeModeEnabled( safeModeEnabled, functionName, query );
			return new NamedSqmFunctionDescriptor(
					functionName,
					true,
					null,
					StandardFunctionReturnTypeResolvers.invariant(
							resolveExpressibleTypeBasic( Object.class )
					),
					null,
					functionName,
					inferFunctionKind( ctx ),
					null,
					SqlAstNodeRenderingMode.DEFAULT
			);
		}
		else {
			if ( safeModeEnabled && "sql".equals( functionName ) ) {
				failIfSafeModeEnabled( safeModeEnabled, functionName, query );
			}
			final var functionKind = functionTemplate.getFunctionKind();
			if ( ctx.filterClause() != null && functionKind == FunctionKind.NORMAL ) {
				throw new SemanticException( "'FILTER' clause is illegal for non-aggregate function: "
						+ functionName,
						query );
			}
			if ( ctx.overClause() != null && functionKind == FunctionKind.NORMAL ) {
				throw new SemanticException( "'OVER' clause is illegal for non-aggregate function: "
						+ functionName,
						query );
			}
			if ( ctx.withinGroupClause() != null && functionKind == FunctionKind.NORMAL ) {
				throw new SemanticException( "'WITHIN' GROUP clause is illegal for non-aggregate function: "
						+ functionName,
						query );
			}
			if ( ctx.overClause() == null && functionKind == FunctionKind.WINDOW ) {
				throw new SemanticException( "'OVER' clause is mandatory for window-only function: "
						+ functionName,
						query );
			}
			if ( ctx.withinGroupClause() == null && ctx.overClause() == null
					&& functionKind == FunctionKind.ORDERED_SET_AGGREGATE ) {
				throw new SemanticException( "'WITHIN GROUP' or 'OVER' clause is mandatory for ordered set aggregate function: "
						+ functionName,
						query );
			}

			if ( ctx.nullsClause() != null ) {
				switch ( functionName ) {
					case "lag":
					case "lead":
					case "first_value":
					case "last_value":
					case "nth_value":
						break;
					default:
						throw new SemanticException( "'RESPECT NULLS' or 'IGNORE NULLS' are illegal for function: "
								+ functionName,
								query );
				}
			}
			if ( ctx.nthSideClause() != null && !"nth_value".equals( functionName ) ) {
				throw new SemanticException( "'FROM FIRST' or 'FROM LAST' are illegal for function: "
						+ functionName,
						query );
			}
			return functionTemplate;
		}
	}

	private static FunctionKind inferFunctionKind(HqlParser.GenericFunctionContext ctx) {
		if ( ctx.withinGroupClause() != null ) {
			return FunctionKind.ORDERED_SET_AGGREGATE;
		}
		else if ( ctx.overClause() != null ) {
			return FunctionKind.WINDOW;
		}
		else if ( ctx.filterClause() != null ) {
			return FunctionKind.AGGREGATE;
		}
		else {
			return FunctionKind.NORMAL;
		}
	}

	private List<SqmTypedNode<?>> getFunctionArguments(HqlParser.GenericFunctionContext ctx) {
		if ( ctx.genericFunctionArguments() != null ) {
			@SuppressWarnings("unchecked")
			final var node = (List<SqmTypedNode<?>>)
					ctx.genericFunctionArguments().accept(this);
			return node;
		}
		else if ( ctx.ASTERISK() != null ) {
			return singletonList( new SqmStar( getCreationContext().getNodeBuilder() ) );
		}
		else {
			return emptyList();
		}
	}

	@Override
	public Object visitListaggFunction(ListaggFunctionContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation(
					"Encountered non-compliant non-standard function call [listagg], but strict JPA " +
							"compliance was requested; use FUNCTION(functionName[,...]) " +
							"syntax name instead",
					StrictJpaComplianceViolation.Type.FUNCTION_CALL
			);
		}

		final SqmFunctionDescriptor functionTemplate = getFunctionDescriptor( "listagg" );
		if ( functionTemplate == null ) {
			throw new SemanticException( "The listagg() function was not registered for the dialect", query );
		}

		return applyOverClause(
				ctx.overClause(),
				functionTemplate.generateOrderedSetAggregateSqmExpression(
						getListaggArguments( ctx ),
						getFilterExpression( ctx ),
						ctx.withinGroupClause() == null
								? null // this is allowed
								: visitOrderByClause( ctx.withinGroupClause().orderByClause(), false ),
						null,
						queryEngine()
				)
		);
	}

	private List<SqmTypedNode<?>> getListaggArguments(ListaggFunctionContext ctx) {
		final var firstArgument = (SqmExpression<?>) ctx.expressionOrPredicate(0).accept( this );
		final var secondArgument = (SqmExpression<?>) ctx.expressionOrPredicate(1).accept( this );
		final var overflowCtx = ctx.onOverflowClause();
		final List<SqmTypedNode<?>> functionArguments = new ArrayList<>( 3 );
		if ( ctx.DISTINCT() != null ) {
			functionArguments.add( new SqmDistinct<>( firstArgument, nodeBuilder() ) );
		}
		else {
			functionArguments.add( firstArgument );
		}
		if ( overflowCtx != null ) {
			if ( overflowCtx.ERROR() != null ) {
				// ON OVERFLOW ERROR
				functionArguments.add( new SqmOverflow<>( secondArgument, null, false ) );
			}
			else {
				// ON OVERFLOW TRUNCATE
				final var fillerExpression = fillerExpression( overflowCtx, secondArgument );
				final boolean withCount = overflowCtx.WITH() != null;
				functionArguments.add( overflow( secondArgument, fillerExpression, withCount ) );
			}
		}
		else {
			functionArguments.add( secondArgument );
		}
		return functionArguments;
	}

	private SqmExpression<?> fillerExpression(HqlParser.OnOverflowClauseContext overflowCtx, SqmExpression<?> secondArgument) {
		if ( overflowCtx.expression() != null ) {
			return (SqmExpression<?>) overflowCtx.expression().accept( this );
		}
		else {
			// The SQL standard says the default is three periods `...`
			return new SqmLiteral<>(
					"...",
					nodeBuilder().getStringType(),
					secondArgument.nodeBuilder()
			);
		}
	}

	private static <T> SqmOverflow<T> overflow(
			SqmExpression<T> separatorExpression,
			SqmExpression<?> fillerExpression,
			boolean withCount) {
		@SuppressWarnings("unchecked")
		final var typedFillerExpression = (SqmExpression<T>) fillerExpression;
		return new SqmOverflow<>( separatorExpression, typedFillerExpression, withCount );
	}

	@Override
	public List<SqmTypedNode<?>> visitGenericFunctionArguments(HqlParser.GenericFunctionArgumentsContext ctx) {
		final var argumentContexts = ctx.expressionOrPredicate();
		int count = argumentContexts.size();
		final List<SqmTypedNode<?>> arguments = new ArrayList<>( count+1 );
		final var datetimeFieldContext = ctx.datetimeField();
		if ( datetimeFieldContext != null  ) {
			arguments.add( toDurationUnit( (SqmExtractUnit<?>) datetimeFieldContext.accept( this ) ) );
		}
		for ( int i = 0; i < count-1; i++ ) {
			final var argumentContext = argumentContexts.get(i);
			arguments.add( (SqmTypedNode<?>) argumentContext.accept( this ) );
		}
		// we handle the last argument differently...
		final var argumentContext = argumentContexts.get( count-1 );
		arguments.add( visitFinalFunctionArgument( argumentContext ) );

		if ( ctx.DISTINCT() != null ) {
			final var nodeBuilder = getCreationContext().getNodeBuilder();
			if ( arguments.size() == 1 ) {
				arguments.set( 0, new SqmDistinct<>( (SqmExpression<?>) arguments.get( 0 ), nodeBuilder ) );
			}
			else {
				final List<SqmExpression<?>> expressions = new ArrayList<>( arguments.size() );
				for ( var argument : arguments ) {
					expressions.add( (SqmExpression<?>) argument );
				}
				final List<SqmTypedNode<?>> newArguments = new ArrayList<>( 1 );
				newArguments.add( new SqmDistinct<>( new SqmTuple<>( expressions, nodeBuilder ), nodeBuilder ) );
				return newArguments;
			}
		}
		return arguments;
	}

	private SqmExpression<?> visitFinalFunctionArgument(ParseTree expression) {
		// the final argument to a function may accept multi-value parameter (varargs),
		// 		but only if we are operating in non-strict JPA mode
		parameterDeclarationContextStack.push( () -> !creationOptions.useStrictJpaCompliance() );
		try {
			return (SqmExpression<?>) expression.accept( this );
		}
		finally {
			parameterDeclarationContextStack.pop();
		}
	}

	private SqmFunctionDescriptor getFunctionDescriptor(String name) {
		return queryEngine().getSqmFunctionRegistry().findFunctionDescriptor( name );
	}

	private SqmSetReturningFunctionDescriptor getSetReturningFunctionDescriptor(String name) {
		return queryEngine().getSqmFunctionRegistry().findSetReturningFunctionDescriptor( name );
	}

	@Override
	public SqmExtractUnit<?> visitDatetimeField(HqlParser.DatetimeFieldContext ctx) {
		final var nodeBuilder = nodeBuilder();
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.DAY -> new SqmExtractUnit<>(
					TemporalUnit.DAY,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.MONTH -> new SqmExtractUnit<>(
					TemporalUnit.MONTH,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.YEAR -> new SqmExtractUnit<>(
					TemporalUnit.YEAR,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.HOUR -> new SqmExtractUnit<>(
					TemporalUnit.HOUR,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.MINUTE -> new SqmExtractUnit<>(
					TemporalUnit.MINUTE,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.SECOND -> new SqmExtractUnit<>(
					TemporalUnit.SECOND,
					resolveExpressibleTypeBasic( Float.class ),
					nodeBuilder
			);
			case HqlParser.NANOSECOND -> new SqmExtractUnit<>(
					NANOSECOND,
					nodeBuilder().getLongType(),
					nodeBuilder
			);
			case HqlParser.WEEK -> new SqmExtractUnit<>(
					TemporalUnit.WEEK,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.QUARTER -> new SqmExtractUnit<>(
					TemporalUnit.QUARTER,
					nodeBuilder().getIntegerType(),
					nodeBuilder
			);
			case HqlParser.EPOCH -> new SqmExtractUnit<>(
					TemporalUnit.EPOCH,
					nodeBuilder().getLongType(),
					nodeBuilder
			);
			default -> throw new ParsingException( "Unsupported datetime field [" + ctx.getText() + "]" );
		};
	}

	@Override
	public Object visitDayField(HqlParser.DayFieldContext ctx) {
		final var nodeBuilder = nodeBuilder();
		final var symbol = ((TerminalNode) ctx.getChild( 2 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.MONTH ->
					new SqmExtractUnit<>( DAY_OF_MONTH, nodeBuilder().getIntegerType(), nodeBuilder );
			case HqlParser.WEEK ->
					new SqmExtractUnit<>( DAY_OF_WEEK, nodeBuilder().getIntegerType(), nodeBuilder );
			case HqlParser.YEAR ->
					new SqmExtractUnit<>( DAY_OF_YEAR, nodeBuilder().getIntegerType(), nodeBuilder );
			default -> throw new ParsingException( "Unsupported day field [" + ctx.getText() + "]" );
		};
	}

	@Override
	public Object visitWeekField(HqlParser.WeekFieldContext ctx) {
		final var nodeBuilder = nodeBuilder();
		final var symbol = ((TerminalNode) ctx.getChild( 2 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.MONTH ->
				//this is computed from DAY_OF_MONTH/7
					new SqmExtractUnit<>( WEEK_OF_MONTH, nodeBuilder().getIntegerType(), nodeBuilder );
			case HqlParser.YEAR ->
				//this is computed from DAY_OF_YEAR/7
					new SqmExtractUnit<>( WEEK_OF_YEAR, nodeBuilder().getIntegerType(), nodeBuilder );
			default -> throw new ParsingException( "Unsupported week field [" + ctx.getText() + "]" );
		};
	}

	@Override
	public Object visitDateOrTimeField(HqlParser.DateOrTimeFieldContext ctx) {
		final var nodeBuilder = nodeBuilder();
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.DATE -> isExtractingJdbcTemporalType
					? new SqmExtractUnit<>( DATE, resolveExpressibleTypeBasic( Date.class ), nodeBuilder )
					: new SqmExtractUnit<>( DATE, resolveExpressibleTypeBasic( LocalDate.class ), nodeBuilder );
			case HqlParser.TIME -> isExtractingJdbcTemporalType
					? new SqmExtractUnit<>( TIME, resolveExpressibleTypeBasic( Time.class ), nodeBuilder )
					: new SqmExtractUnit<>( TIME, resolveExpressibleTypeBasic( LocalTime.class ), nodeBuilder );
			default -> throw new ParsingException( "Unsupported date or time field [" + ctx.getText() + "]" );
		};
	}

	@Override
	public Object visitTimeZoneField(HqlParser.TimeZoneFieldContext ctx) {
		final var nodeBuilder = nodeBuilder();
		final var symbol = ((TerminalNode) ctx.getChild( ctx.getChildCount() - 1 )).getSymbol();
		// should never happen
		return switch ( symbol.getType() ) {
			case HqlParser.TIMEZONE_HOUR, HqlParser.HOUR ->
					new SqmExtractUnit<>( TIMEZONE_HOUR, nodeBuilder().getIntegerType(), nodeBuilder );
			case HqlParser.TIMEZONE_MINUTE, HqlParser.MINUTE ->
					new SqmExtractUnit<>( TIMEZONE_MINUTE, nodeBuilder().getIntegerType(), nodeBuilder );
			case HqlParser.OFFSET ->
					new SqmExtractUnit<>( OFFSET, resolveExpressibleTypeBasic( ZoneOffset.class ), nodeBuilder );
			default -> throw new ParsingException( "Unsupported time zone field [" + ctx.getText() + "]" );
		};
	}

	@Override
	public Object visitExtractFunction(HqlParser.ExtractFunctionContext ctx) {
		final SqmExtractUnit<?> extractFieldExpression;
		if ( ctx.extractField() != null ) {
			//for the case of the full ANSI syntax "extract(field from arg)"
			extractFieldExpression = (SqmExtractUnit<?>) ctx.extractField().accept(this);
		}
		else {
			//for the shorter legacy Hibernate syntax "field(arg)"
			extractFieldExpression = (SqmExtractUnit<?>) ctx.datetimeField().accept(this);
//			//Prefer an existing native version if available
//			final SqmFunctionDescriptor functionDescriptor = getFunctionDescriptor( extractFieldExpression.getUnit().name() );
//			if ( functionDescriptor != null ) {
//				return functionDescriptor.generateSqmExpression(
//						expressionToExtract,
//						null,
//						creationContext.getQueryEngine(),
//						creationContext.getTypeConfiguration()
//				);
//			}
		}

		final var expressionToExtract = (SqmExpression<?>) ctx.expression().accept( this );
		// visitDateOrTimeField() needs to know if we're extracting from a
		// JDBC Timestamp or from a java.time LocalDateTime/OffsetDateTime
		isExtractingJdbcTemporalType = isJdbcTemporalType( expressionToExtract.getNodeType() );

		return getFunctionDescriptor("extract").generateSqmExpression(
				asList( extractFieldExpression, expressionToExtract ),
				extractFieldExpression.getType(),
				queryEngine()
		);
	}

	@Override
	public Object visitTruncFunction(HqlParser.TruncFunctionContext ctx) {
		final var expression = (SqmExpression<?>) ctx.expression(0).accept( this );
		final SqmTypedNode<?> secondArg;
		if ( ctx.expression().size() > 1 ) {
			secondArg = (SqmTypedNode<?>) ctx.expression(1).accept( this );
		}
		else if ( ctx.datetimeField() != null ) {
			secondArg = (SqmTypedNode<?>) ctx.datetimeField().accept( this );
		}
		else {
			secondArg = null;
		}

		return getFunctionDescriptor( "trunc" ).generateSqmExpression(
				secondArg == null ? singletonList( expression ) : asList( expression, secondArg ),
				null,
				queryEngine()
		);
	}

	@Override
	public Object visitFormat(HqlParser.FormatContext ctx) {
		final String format = unquoteStringLiteral( ctx.STRING_LITERAL().getText() );
		return new SqmFormat(
				format,
				nodeBuilder().getStringType(),
				nodeBuilder()
		);
	}

	@Override
	public SqmExpression<?> visitFormatFunction(HqlParser.FormatFunctionContext ctx) {
		final var expressionToCast = (SqmExpression<?>) ctx.expression().accept( this );
		final var format = (SqmLiteral<?>) ctx.format().accept( this );
		return getFunctionDescriptor("format").generateSqmExpression(
				asList( expressionToCast, format ),
				null, //why not string?
				queryEngine()
		);
	}

	@Override
	public SqmExpression<?> visitCastFunction(HqlParser.CastFunctionContext ctx) {
		final var expressionToCast = (SqmExpression<?>) ctx.expression().accept( this );
		final var castTargetExpression = (SqmCastTarget<?>) ctx.castTarget().accept( this );
		return getFunctionDescriptor("cast").generateSqmExpression(
				asList( expressionToCast, castTargetExpression ),
				castTargetExpression.getType(),
				queryEngine()
		);
	}

	@Override
	public SqmCastTarget<?> visitCastTarget(HqlParser.CastTargetContext castTargetContext) {
		final var castTargetTypeContext = castTargetContext.castTargetType();
		final String targetName = castTargetTypeContext.fullTargetName;

		final var firstArg = castTargetContext.INTEGER_LITERAL(0);
		final var secondArg = castTargetContext.INTEGER_LITERAL(1);
		final Long length = firstArg == null ? null : Long.valueOf( firstArg.getText() );
		final Integer precision = firstArg == null ? null : Integer.valueOf( firstArg.getText() );
		final Integer scale = secondArg == null ? null : Integer.valueOf( secondArg.getText() );

		return new SqmCastTarget<>(
				creationContext.getTypeConfiguration()
						.resolveCastTargetType( targetName ),
				//TODO: is there some way to interpret as length vs precision/scale here at this point?
				length,
				precision,
				scale,
				nodeBuilder()
		);
	}

	@Override
	public Object visitPositionFunction(HqlParser.PositionFunctionContext ctx) {
		final var patternOrElement = (SqmExpression<?>) ctx.positionFunctionPatternArgument().accept( this );
		final var stringOrArray = (SqmExpression<?>) ctx.positionFunctionStringArgument().accept( this );
		final var stringOrArrayExpressible = stringOrArray.getExpressible();
		if ( stringOrArrayExpressible != null
				&& stringOrArrayExpressible.getSqmType() instanceof BasicPluralType<?, ?> ) {
			return getFunctionDescriptor( "array_position" ).generateSqmExpression(
					asList( stringOrArray, patternOrElement ),
					null,
					queryEngine()
			);
		}
		else {
			return getFunctionDescriptor( "position" ).generateSqmExpression(
					asList( patternOrElement, stringOrArray ),
					null,
					queryEngine()
			);
		}
	}

	@Override
	public Object visitOverlayFunction(HqlParser.OverlayFunctionContext ctx) {
		final var string = (SqmExpression<?>) ctx.overlayFunctionStringArgument().accept( this );
		final var replacement = (SqmExpression<?>) ctx.overlayFunctionReplacementArgument().accept( this );
		final var start = (SqmExpression<?>) ctx.overlayFunctionStartArgument().accept( this );
		final var lengthArgumentContext = ctx.overlayFunctionLengthArgument();
		final var length =
				lengthArgumentContext != null
						? (SqmExpression<?>) lengthArgumentContext.accept( this )
						: null;
		return getFunctionDescriptor("overlay").generateSqmExpression(
				length == null
						? asList( string, replacement, start )
						: asList( string, replacement, start, length ),
				null,
				queryEngine()
		);
	}

	@Override
	public SqmExpression<?> visitEveryFunction(HqlParser.EveryFunctionContext ctx) {
		final var subqueryContext = ctx.subquery();
		final var predicate = ctx.predicate();
		if ( subqueryContext != null ) {
			final var subquery = (SqmSubQuery<?>) subqueryContext.accept( this );
			return new SqmEvery<>( subquery, nodeBuilder() );
		}
		else if ( predicate != null ) {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.FUNCTION_CALL );
			}
			final var argument = (SqmExpression<?>) predicate.accept( this );
			return applyOverClause(
					ctx.overClause(),
					getFunctionDescriptor( "every" ).generateAggregateSqmExpression(
							singletonList( argument ),
							getFilterExpression( ctx ),
							nodeBuilder().getBooleanType(),
							queryEngine()
					)
			);
		}
		else {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
			}
			return new SqmEvery<>(
					createCollectionReferenceSubQuery(
							ctx.simplePath(),
							(TerminalNode) ctx.collectionQuantifier().getChild(0).getChild(0)
					),
					nodeBuilder()
			);
		}
	}

	@Override
	public SqmExpression<?> visitAnyFunction(HqlParser.AnyFunctionContext ctx) {
		if ( ctx.subquery() != null ) {
			final var subquery = (SqmSubQuery<?>) ctx.subquery().accept( this );
			return new SqmAny<>( subquery, nodeBuilder() );
		}
		else if ( ctx.predicate() != null ) {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.FUNCTION_CALL );
			}
			final var argument = (SqmExpression<?>) ctx.predicate().accept( this );
			return applyOverClause(
					ctx.overClause(),
					getFunctionDescriptor( "any" ).generateAggregateSqmExpression(
							singletonList( argument ),
							getFilterExpression( ctx ),
							nodeBuilder().getBooleanType(),
							queryEngine()
					)
			);
		}
		else {
			if ( getCreationOptions().useStrictJpaCompliance() ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
			}
			return new SqmAny<>(
					createCollectionReferenceSubQuery(
							ctx.simplePath(),
							(TerminalNode) ctx.collectionQuantifier().getChild(0).getChild(0)
					),
					nodeBuilder()
			);
		}
	}

	private <X> SqmSubQuery<X> createCollectionReferenceSubQuery(
			HqlParser.SimplePathContext pathCtx,
			TerminalNode collectionReferenceCtx) {
		final var pluralAttributePath = consumeDomainPath( pathCtx );
		final var referencedPathSource = pluralAttributePath.getReferencedPathSource();

		if ( !(referencedPathSource instanceof PluralPersistentAttribute ) ) {
			//TODO: improve this message
			throw new SemanticException( "Path is not a plural path '" + pluralAttributePath.getNavigablePath() + "'",
					query );
		}
		final SqmSubQuery<X> subQuery = new SqmSubQuery<>(
				processingStateStack.getCurrent().getProcessingQuery(),
				nodeBuilder()
		);
		final var selectClause = new SqmSelectClause( false, 1, nodeBuilder() );
		final var fromClause = new SqmFromClause( 1 );
		SqmPath<?> lhs = pluralAttributePath.getLhs();
		final List<String> implicitJoinPaths = new ArrayList<>();
		while ( !(lhs instanceof AbstractSqmFrom<?, ?> correlationBase) ) {
			implicitJoinPaths.add( lhs.getNavigablePath().getLocalName() );
			lhs = lhs.getLhs();
		}
		final var correlation = correlationBase.createCorrelation();
		SqmFrom<?, ?> joinBase = correlation;
		for ( int i = implicitJoinPaths.size() - 1; i >= 0; i-- ) {
			joinBase = joinBase.join( implicitJoinPaths.get( i ) );
		}
		final var collectionJoin = joinBase.join( pluralAttributePath.getNavigablePath().getLocalName() );
		fromClause.addRoot( correlation.getCorrelatedRoot() );
		if ( collectionReferenceCtx == null ) {
			final var literal = new SqmLiteral<>(
					1,
					nodeBuilder().getIntegerType(),
					nodeBuilder()
			);
			subQuery.applyInferableType( literal.getNodeType() );
			selectClause.setSelection( literal );
		}
		else {
			final String partName = switch ( collectionReferenceCtx.getSymbol().getType() ) {
				case HqlParser.ELEMENTS -> CollectionPart.Nature.ELEMENT.getName();
				case HqlParser.INDICES -> CollectionPart.Nature.INDEX.getName();
				default -> throw new ParsingException( "Unexpected collection reference: "
						+ collectionReferenceCtx.getText() );
			};
			final var path = collectionJoin.resolvePathPart( partName, true, this );
			subQuery.applyInferableType( path.getNodeType() );
			selectClause.setSelection( path );
		}
		final var querySpec = subQuery.getQuerySpec();
		querySpec.setFromClause( fromClause );
		querySpec.setSelectClause( selectClause );
		return subQuery;
	}

	private SqmPredicate getFilterExpression(ParseTree functionCtx) {
		final int childCount = functionCtx.getChildCount();
		for ( int i = childCount - 2; i < childCount; i++ ) {
			final var child = functionCtx.getChild( i );
			if ( child instanceof HqlParser.FilterClauseContext ) {
				return (SqmPredicate) child.getChild( 2 ).getChild( 1 ).accept( this );
			}
		}
		return null;
	}

	private SqmExpression<?> applyOverClause(HqlParser.OverClauseContext ctx, SqmFunction<?> function) {
		if ( ctx == null) {
			return function;
		}

		final List<SqmExpression<?>> partitions;
		final var partitionClauseContext = ctx.partitionClause();
		if ( partitionClauseContext != null ) {
			final int childCount = partitionClauseContext.getChildCount();
			partitions = new ArrayList<>( (childCount >> 1 ) - 1 );
			for ( int i = 2; i < childCount; i += 2 ) {
				partitions.add( (SqmExpression<?>) partitionClauseContext.getChild( i ).accept( this ) );
			}
		}
		else {
			partitions = emptyList();
		}

		final var orderByClauseContext = ctx.orderByClause();
		final List<SqmSortSpecification> orderList =
				orderByClauseContext != null
						? visitOrderByClause( orderByClauseContext, false ).getSortSpecifications()
						: emptyList();

		final FrameMode mode;
		final FrameKind startKind;
		final SqmExpression<?> startExpression;
		final FrameKind endKind;
		final SqmExpression<?> endExpression;
		final FrameExclusion exclusion;
		final var frameClause = ctx.frameClause();
		if ( frameClause != null ) {
			final var symbol = ((TerminalNode) frameClause.getChild( 0 )).getSymbol();
			mode = switch ( symbol.getType() ) {
				case HqlParser.RANGE -> FrameMode.RANGE;
				case HqlParser.ROWS -> FrameMode.ROWS;
				case HqlParser.GROUPS -> FrameMode.GROUPS;
				default -> throw new IllegalArgumentException( "Unexpected frame mode: " + frameClause.getChild( 0 ) );
			};
			final int frameStartIndex;
			if ( frameClause.getChild( 1 ) instanceof TerminalNode ) {
				frameStartIndex = 2;
				endKind = getFrameKind( frameClause.getChild( 4 ) );
				endExpression = endKind == FrameKind.OFFSET_FOLLOWING || endKind == FrameKind.OFFSET_PRECEDING
						? (SqmExpression<?>) frameClause.getChild( 4 ).getChild( 0 ).accept( this )
						: null;
			}
			else {
				frameStartIndex = 1;
				endKind = FrameKind.CURRENT_ROW;
				endExpression = null;
			}
			startKind = getFrameKind( frameClause.getChild( frameStartIndex ) );
			startExpression =
					startKind == FrameKind.OFFSET_FOLLOWING || startKind == FrameKind.OFFSET_PRECEDING
							? (SqmExpression<?>) frameClause.getChild( frameStartIndex ).getChild( 0 ).accept( this )
							: null;
			final var lastChild = frameClause.getChild( frameClause.getChildCount() - 1 );
			if ( lastChild instanceof HqlParser.FrameExclusionContext ) {
				final var token = ((TerminalNode) lastChild.getChild( 1 )).getSymbol();
				exclusion = switch ( token.getType() ) {
					case HqlParser.CURRENT -> FrameExclusion.CURRENT_ROW;
					case HqlParser.GROUP -> FrameExclusion.GROUP;
					case HqlParser.TIES -> FrameExclusion.TIES;
					case HqlParser.NO -> FrameExclusion.NO_OTHERS;
					default -> throw new IllegalArgumentException( "Unexpected frame exclusion: " + lastChild );
				};
			}
			else {
				exclusion = FrameExclusion.NO_OTHERS;
			}
		}
		else {
			mode = FrameMode.RANGE;
			startKind = FrameKind.UNBOUNDED_PRECEDING;
			startExpression = null;
			endKind = FrameKind.CURRENT_ROW;
			endExpression = null;
			exclusion = FrameExclusion.NO_OTHERS;
		}
		return new SqmOver<>(
				function,
				partitions,
				orderList,
				mode,
				startKind,
				startExpression,
				endKind,
				endExpression,
				exclusion
		);
	}

	private FrameKind getFrameKind(ParseTree child) {
		final var symbol = ((TerminalNode) child.getChild( 1 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.PRECEDING ->
					child.getChild( 0 ) instanceof TerminalNode
							? FrameKind.UNBOUNDED_PRECEDING
							: FrameKind.OFFSET_PRECEDING;
			case HqlParser.FOLLOWING ->
					child.getChild( 0 ) instanceof TerminalNode
							? FrameKind.UNBOUNDED_FOLLOWING
							: FrameKind.OFFSET_FOLLOWING;
			case HqlParser.ROW -> FrameKind.CURRENT_ROW;
			default -> throw new IllegalArgumentException( "Illegal frame kind: " + child );
		};
	}

	@Override
	public SqmExpression<?> visitCube(HqlParser.CubeContext ctx) {
		return new SqmSummarization<>(
				SqmSummarization.Kind.CUBE,
				visitExpressions( ctx ),
				nodeBuilder()
		);
	}

	@Override
	public SqmExpression<?> visitRollup(HqlParser.RollupContext ctx) {
		return new SqmSummarization<>(
				SqmSummarization.Kind.ROLLUP,
				visitExpressions( ctx ),
				nodeBuilder()
		);
	}

	@Override
	public SqmExpression<?> visitSubstringFunction(HqlParser.SubstringFunctionContext ctx) {
		final var source = (SqmExpression<?>) ctx.expression().accept( this );
		final var start = (SqmExpression<?>) ctx.substringFunctionStartArgument().accept( this );
		final var lengthCtx = ctx.substringFunctionLengthArgument();
		final var length = lengthCtx == null ? null : (SqmExpression<?>) lengthCtx.accept( this );
		return getFunctionDescriptor("substring").generateSqmExpression(
				length == null ? asList( source, start ) : asList( source, start, length ),
				null,
				queryEngine()
		);
	}

	@Override
	public SqmExpression<?> visitPadFunction(HqlParser.PadFunctionContext ctx) {
		final var source = (SqmExpression<?>) ctx.expression().accept( this );
		final var length = (SqmExpression<?>) ctx.padLength().accept(this);
		final var padSpec = visitPadSpecification( ctx.padSpecification() );
		final var padChar =
				ctx.padCharacter() != null
						? visitPadCharacter( ctx.padCharacter() )
						: null;
		return getFunctionDescriptor("pad").generateSqmExpression(
				padChar != null
						? asList( source, length, padSpec, padChar )
						: asList( source, length, padSpec ),
				null,
				queryEngine()
		);
	}

	@Override
	public SqmTrimSpecification visitPadSpecification(HqlParser.PadSpecificationContext ctx) {
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.LEADING -> new SqmTrimSpecification( TrimSpec.LEADING, nodeBuilder() );
			case HqlParser.TRAILING -> new SqmTrimSpecification( TrimSpec.TRAILING, nodeBuilder() );
			default -> throw new ParsingException( "Unsupported pad specification [" + ctx.getText() + "]" );
		};
	}

	@Override
	public SqmLiteral<Character> visitPadCharacter(HqlParser.PadCharacterContext ctx) {
		final String padCharText = ctx.STRING_LITERAL().getText();
		if ( padCharText.length() != 3 ) {
			throw new SemanticException( "Pad character for pad() function must be single character, found '"
					+ padCharText + "'",
					query );
		}
		return new SqmLiteral<>(
				padCharText.charAt( 1 ),
				nodeBuilder().getCharacterType(),
				nodeBuilder()
		);
	}

	@Override
	public SqmExpression<?> visitTrimFunction(HqlParser.TrimFunctionContext ctx) {
		final var source = (SqmExpression<?>) ctx.expression().accept( this );
		return getFunctionDescriptor("trim").generateSqmExpression(
				asList(
						visitTrimSpecification( ctx.trimSpecification() ),
						visitTrimCharacter( ctx.trimCharacter() ),
						source
				),
				null,
				queryEngine()
		);
	}

	@Override
	public SqmTrimSpecification visitTrimSpecification(HqlParser.TrimSpecificationContext ctx) {
		// JPA says the default is BOTH
		final var trimSpec = ctx != null ? trimSpec( ctx ) : TrimSpec.BOTH;
		return new SqmTrimSpecification( trimSpec, nodeBuilder() );
	}

	private static TrimSpec trimSpec(HqlParser.TrimSpecificationContext ctx) {
		final var symbol = ((TerminalNode) ctx.getChild( 0 )).getSymbol();
		return switch ( symbol.getType() ) {
			case HqlParser.LEADING -> TrimSpec.LEADING;
			case HqlParser.TRAILING -> TrimSpec.TRAILING;
			case HqlParser.BOTH -> TrimSpec.BOTH;
			default -> throw new ParsingException( "Unrecognized trim specification" );
		};
	}

	@Override
	public SqmExpression<Character> visitTrimCharacter(HqlParser.TrimCharacterContext ctx) {
		final String trimCharText;
		if ( ctx == null ) {
			// JPA says space is the default
			trimCharText = " ";
		}
		else {
			final var parameter = ctx.parameter();
			if ( parameter != null ) {
				//noinspection unchecked
				return (SqmExpression<Character>) parameter.accept( this );
			}
			else {
				trimCharText = unquoteStringLiteral( ctx.getText() );
				if ( trimCharText.length() != 1 ) {
					throw new SemanticException( "Trim character for trim() function must be single character, found '"
							+ trimCharText + "'",
							query );
				}
			}
		}
		return new SqmLiteral<>(
				trimCharText.charAt( 0 ),
				nodeBuilder().getCharacterType(),
				nodeBuilder()
		);
	}

	@Override
	public SqmCollectionSize visitCollectionSizeFunction(HqlParser.CollectionSizeFunctionContext ctx) {
		return new SqmCollectionSize(
				consumeDomainPath( (HqlParser.PathContext) ctx.getChild( 2 ) ),
				nodeBuilder().getIntegerType(),
				nodeBuilder()
		);
	}

	private boolean isIndexedPluralAttribute(SqmPath<?> path) {
		return path.getReferencedPathSource() instanceof PluralPersistentAttribute;
	}

	@Override
	public SqmPath<?> visitCollectionFunctionMisuse(HqlParser.CollectionFunctionMisuseContext ctx) {

		// Note: this is a total misuse of the elements() and indices() functions,
		//       which are supposed to be a shortcut way to write a subquery!
		//       used this way, they're just a worse way to write value()/index()
		QUERY_LOGGER.misuseOfElementsOrIndices();

		if ( getCreationOptions().useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
		}

		final var pluralAttributePath = consumeDomainPath( ctx.path() );
		final var referencedPathSource = pluralAttributePath.getReferencedPathSource();
		final var firstNode = (TerminalNode) ctx.getChild( 0 ).getChild( 0 );

		if ( !(referencedPathSource instanceof PluralPersistentAttribute<?, ?, ?> ) ) {
			throw new FunctionArgumentException(
					String.format(
							"Argument '%s' of '%s()' function is not a plural path ",
							pluralAttributePath.getNavigablePath(),
							firstNode.getSymbol().getText()
					)
			);
		}

		return pluralAttributePath.resolvePathPart( collectionFunctionNature( firstNode ).getName(), true, this );
	}

	private CollectionPart.Nature collectionFunctionNature(TerminalNode firstNode) {
		return switch ( firstNode.getSymbol().getType() ) {
			case ELEMENTS, VALUES -> CollectionPart.Nature.ELEMENT;
			case INDICES, KEYS -> CollectionPart.Nature.INDEX;
			default -> throw new ParsingException( "Impossible symbol" );
		};
	}

	@Override
	public SqmExpression<?> visitElementAggregateFunction(HqlParser.ElementAggregateFunctionContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
		}

		// the actual function name might be 'minelement' or 'maxelement', so trim it
		final String functionName = ctx.getChild(0).getText().substring(0, 3);

		final var path = consumePluralAttributeReference( ctx.path() );
		if ( path instanceof SqmPluralValuedSimplePath<?> pluralPath ) {
			return new SqmElementAggregateFunction<>( pluralPath, functionName );
		}
		else {
			// elements() and values() and only apply to compound paths
			if ( path instanceof SqmMapJoin ) {
				throw new FunctionArgumentException( "Path '" + ctx.path().getText()
						+ "' resolved to a joined map instead of a compound path" );
			}
			else if ( path instanceof SqmListJoin ) {
				throw new FunctionArgumentException( "Path '" + ctx.path().getText()
						+ "' resolved to a joined list instead of a compound path" );
			}
			else {
				throw new FunctionArgumentException( "Path '" + ctx.path().getText()
						+ "' did not resolve to a many-valued attribute" );
			}
		}
	}

	@Override
	public SqmExpression<?> visitIndexAggregateFunction(HqlParser.IndexAggregateFunctionContext ctx) {
		if ( creationOptions.useStrictJpaCompliance() ) {
			throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.HQL_COLLECTION_FUNCTION );
		}

		// the actual function name might be 'minindex' or 'maxindex', so trim it
		final String functionName = ctx.getChild(0).getText().substring(0, 3);

		final var path = consumePluralAttributeReference( ctx.path() );
		if ( path instanceof SqmPluralValuedSimplePath<?> pluralPath ) {
			if ( isIndexedPluralAttribute( pluralPath ) ) {
				return new SqmIndexAggregateFunction<>( pluralPath, functionName );
			}
			else {
				throw new FunctionArgumentException( "Path '" + ctx.path()
						+  "' resolved to '"
						+ pluralPath.getReferencedPathSource()
						+ "' which is not an indexed collection" );
			}
		}
		else {
			// indices() and keys() only apply to compound paths
			if ( path instanceof SqmMapJoin ) {
				throw new FunctionArgumentException( "Path '" + ctx.path().getText()
						+ "' resolved to a joined map instead of a compound path" );
			}
			else if ( path instanceof SqmListJoin ) {
				throw new FunctionArgumentException( "Path '" + ctx.path().getText()
						+ "' resolved to a joined list instead of a compound path" );
			}
			else {
				throw new FunctionArgumentException( "Path '" + ctx.path().getText()
						+ "' did not resolve to a many-valued attribute" );
			}
		}
	}

	@Override
	public SqmSubQuery<?> visitSubqueryExpression(HqlParser.SubqueryExpressionContext ctx) {
		return visitSubquery( (HqlParser.SubqueryContext) ctx.getChild( 1 ) );
	}

	@Override
	public SqmSubQuery<?> visitSubquery(HqlParser.SubqueryContext ctx) {
		final var queryExpressionContext = ctx.queryExpression();
		final var subQuery = new SqmSubQuery<>(
				processingStateStack.getCurrent().getProcessingQuery(),
				nodeBuilder()
		);

		processingStateStack.push(
				new SqmQueryPartCreationProcessingStateStandardImpl(
						processingStateStack.getCurrent(),
						subQuery,
						this
				)
		);

		try {
			queryExpressionContext.accept( this );

			final var selections = subQuery.getQuerySpec().getSelectClause().getSelections();
			if ( selections.size() == 1 ) {
				final var expressible = selections.get( 0 ).getExpressible();
				if ( expressible != null ) {
					subQuery.applyInferableType( expressible.getSqmType() );
				}
			}
			return subQuery;
		}
		finally {
			processingStateStack.pop();
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Path structures

	@Override
	public SemanticPathPart visitPath(HqlParser.PathContext ctx) {
		final var syntacticDomainPath = ctx.syntacticDomainPath();
		final var generalPathFragment = ctx.generalPathFragment();
		if ( syntacticDomainPath != null ) {
			return visitPathContinuation( visitSyntacticDomainPath( syntacticDomainPath ), ctx.pathContinuation() );
		}
		else if ( generalPathFragment != null ) {
			return (SemanticPathPart) generalPathFragment.accept(this);
		}
		else {
			throw new ParsingException("Illegal path '" + ctx.getText() + "'");
		}
	}

	@Override
	public SemanticPathPart visitGeneralPathFragment(HqlParser.GeneralPathFragmentContext ctx) {
		return visitIndexedPathAccessFragment( visitSimplePath( ctx.simplePath() ), ctx.indexedPathAccessFragment() );
	}

	@Override
	public SemanticPathPart visitSyntacticDomainPath(HqlParser.SyntacticDomainPathContext ctx) {
		if ( ctx.treatedNavigablePath() != null ) {
			return visitTreatedNavigablePath( ctx.treatedNavigablePath() );
		}
		else if ( ctx.collectionValueNavigablePath() != null ) {
			return visitCollectionValueNavigablePath( ctx.collectionValueNavigablePath() );
		}
		else if ( ctx.mapKeyNavigablePath() != null ) {
			return visitMapKeyNavigablePath( ctx.mapKeyNavigablePath() );
		}
		else if ( ctx.simplePath() != null && ctx.indexedPathAccessFragment() != null ) {
			return visitIndexedPathAccessFragment( visitSimplePath( ctx.simplePath() ), ctx.indexedPathAccessFragment() );
		}
		else if ( ctx.simplePath() != null && ctx.slicedPathAccessFragment() != null ) {
			final var slicedFragments = ctx.slicedPathAccessFragment().expression();
			final var lhs = (SqmTypedNode<?>) visitSimplePath( ctx.simplePath() );
			final var lhsExpressible = lhs.getExpressible();
			if ( lhsExpressible == null ) {
				throw new SemanticException( "Slice operator applied to expression of unknown type", query );
			}
			else if ( lhsExpressible.getSqmType() instanceof BasicPluralType<?, ?> ) {
				return getFunctionDescriptor( "array_slice" ).generateSqmExpression(
						List.of(
								lhs,
								(SqmTypedNode<?>) slicedFragments.get( 0 ).accept( this ),
								(SqmTypedNode<?>) slicedFragments.get( 1 ).accept( this )
						),
						null,
						queryEngine()
				);
			}
			else if ( lhsExpressible.getRelationalJavaType() instanceof StringJavaType
					&& !(lhs instanceof SqmPluralValuedSimplePath) ) {
				final var start = (SqmExpression<?>) slicedFragments.get( 0 ).accept( this );
				final var end = (SqmExpression<?>) slicedFragments.get( 1 ).accept( this );
				return getFunctionDescriptor( "substring" ).generateSqmExpression(
						List.of(
								lhs,
								start,
								new SqmBinaryArithmetic<>(
										BinaryArithmeticOperator.ADD,
										new SqmBinaryArithmetic<>(
												BinaryArithmeticOperator.SUBTRACT,
												end,
												start,
												nodeBuilder()
										),
										new SqmLiteral<>(
												1,
												nodeBuilder().getIntegerType(),
												nodeBuilder()
										),
										nodeBuilder()
								)
						),
						null,
						queryEngine()
				);
			}
			else {
				throw new SemanticException( "Slice operator applied to expression which is not a string or SQL array", query );
			}
		}
		else {
			throw new ParsingException( "Illegal domain path '" + ctx.getText() + "'" );
		}
	}

	private SemanticPathPart visitIndexedPathAccessFragment(
			SemanticPathPart pathPart,
			HqlParser.IndexedPathAccessFragmentContext idxCtx) {
		if ( idxCtx == null ) {
			return pathPart;
		}

		final var indexExpression = (SqmExpression<?>) idxCtx.expression().accept(this );
		final boolean hasIndexContinuation = idxCtx.DOT() != null;
		final var indexedPath =
				pathPart.resolveIndexedAccess( indexExpression, !hasIndexContinuation, this );
		if ( hasIndexContinuation ) {
			dotIdentifierConsumerStack.push(
					new BasicDotIdentifierConsumer( indexedPath, this ) {
						@Override
						protected void reset() {
						}
					}
			);
			try {
				return (SemanticPathPart) idxCtx.generalPathFragment().accept( this );
			}
			finally {
				dotIdentifierConsumerStack.pop();
			}
		}
		return indexedPath;
	}

	private SemanticPathPart visitPathContinuation(
			SemanticPathPart pathPart,
			HqlParser.PathContinuationContext pathContinuation) {
		if ( pathContinuation == null ) {
			return pathPart;
		}
		dotIdentifierConsumerStack.push(
				new BasicDotIdentifierConsumer( pathPart, this ) {
					@Override
					protected void reset() {
					}
				}
		);
		try {
			return (SemanticPathPart) pathContinuation.simplePath().accept( this );
		}
		finally {
			dotIdentifierConsumerStack.pop();
		}
	}

	@Override
	public SemanticPathPart visitIndexedPathAccessFragment(HqlParser.IndexedPathAccessFragmentContext idxCtx) {
		throw new UnsupportedOperationException( "Should be handled by #visitIndexedPathAccessFragment" );
	}

	@Override
	public SemanticPathPart visitSimplePath(HqlParser.SimplePathContext ctx) {
		final int numberOfContinuations = ctx.simplePathElement().size();

		final var dotIdentifierConsumer = dotIdentifierConsumerStack.getCurrent();
		final var identifierContext = ctx.identifier();
		assert identifierContext.getChildCount() == 1;

		dotIdentifierConsumer.consumeIdentifier(
				visitIdentifier( identifierContext ),
				true,
				numberOfContinuations == 0
		);

		for ( int i = 0; i < numberOfContinuations; i++ ) {
			final var continuation = ctx.simplePathElement( i );
			final var identifier = continuation.identifier();
			assert identifier.getChildCount() == 1;
			dotIdentifierConsumer.consumeIdentifier(
					visitIdentifier( identifier ),
					false,
					i+1 == numberOfContinuations
			);
		}

		return dotIdentifierConsumer.getConsumedPart();
	}

	@Override
	public SqmPath<?> visitTreatedNavigablePath(HqlParser.TreatedNavigablePathContext ctx) {
		final var consumer = dotIdentifierConsumerStack.getCurrent();
		final boolean madeNested;
		if ( consumer instanceof QualifiedJoinPathConsumer qualifiedJoinPathConsumer ) {
			madeNested = !qualifiedJoinPathConsumer.isNested();
			if ( madeNested ) {
				qualifiedJoinPathConsumer.setNested( true );
			}
		}
		else {
			madeNested = false;
		}
		consumeManagedTypeReference( ctx.path() );

		final String treatTargetName = ctx.simplePath().getText();
		final String importableName = getJpaMetamodel().qualifyImportableName( treatTargetName );
		if ( importableName == null ) {
			throw new SemanticException( "Could not resolve treat target type '" + treatTargetName + "'", query );
		}

		final boolean hasContinuation = ctx.getChildCount() == 7;
		consumer.consumeTreat( importableName, !hasContinuation );
		SqmPath<?> result = (SqmPath<?>) consumer.getConsumedPart();

		if ( hasContinuation ) {
			if ( madeNested ) {
				// Reset the nested state before consuming the terminal identifier
				( (QualifiedJoinPathConsumer) consumer ).setNested( false );
			}
			final boolean addConsumer = !( consumer instanceof QualifiedJoinPathConsumer );
			if ( addConsumer ) {
				dotIdentifierConsumerStack.push(
						new BasicDotIdentifierConsumer( result, this ) {
							@Override
							protected void reset() {
							}
						}
				);
			}
			try {
				result = consumeDomainPath( ctx.pathContinuation().simplePath() );
			}
			finally {
				if ( addConsumer ) {
					dotIdentifierConsumerStack.pop();
				}
			}
		}

		return result;
	}

	@Override
	public SqmPath<?> visitCollectionValueNavigablePath(HqlParser.CollectionValueNavigablePathContext ctx) {
		final var consumer = dotIdentifierConsumerStack.getCurrent();
		final boolean madeNested;
		if ( consumer instanceof QualifiedJoinPathConsumer qualifiedJoinPathConsumer ) {
			madeNested = !qualifiedJoinPathConsumer.isNested();
			if ( madeNested ) {
				qualifiedJoinPathConsumer.setNested( true );
			}
		}
		else {
			madeNested = false;
		}
		final var sqmPath = consumeDomainPath( ctx.path() );
		final boolean hasContinuation = ctx.getChildCount() == 5;

		final var referencedPathSource = sqmPath.getReferencedPathSource();
		final var firstNode = (TerminalNode) ctx.elementValueQuantifier().getChild(0);
		checkPluralPath( sqmPath, referencedPathSource, firstNode );

		if ( getCreationOptions().useStrictJpaCompliance() ) {
			final var attribute = (PluralPersistentAttribute<?, ?, ?>) referencedPathSource;
			if ( attribute.getCollectionClassification() != CollectionClassification.MAP
					&& firstNode.getSymbol().getType() == HqlParser.VALUE ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.VALUE_FUNCTION_ON_NON_MAP );
			}
		}

		SqmPath<?> result;
		if ( consumer instanceof QualifiedJoinPathConsumer qualifiedJoinPathConsumer ) {
			if ( madeNested && !hasContinuation ) {
				// Reset the nested state before consuming the terminal identifier
				qualifiedJoinPathConsumer.setNested( false );
			}
			consumer.consumeIdentifier( CollectionPart.Nature.ELEMENT.getName(), false, !hasContinuation );
			result = (SqmPath<?>) consumer.getConsumedPart();
		}
		else {
			result = sqmPath.resolvePathPart( CollectionPart.Nature.ELEMENT.getName(), true, this );
		}

		if ( hasContinuation ) {
			if ( madeNested ) {
				// Reset the nested state before consuming the terminal identifier
				( (QualifiedJoinPathConsumer) consumer ).setNested( false );
			}
			final var identCtx = ctx.pathContinuation().simplePath();
			if ( consumer instanceof QualifiedJoinPathConsumer ) {
				result = consumeDomainPath( identCtx );
			}
			else {
				dotIdentifierConsumerStack.push(
						new BasicDotIdentifierConsumer( result, this ) {
							@Override
							protected void reset() {
							}
						}
				);
				try {
					result = consumeDomainPath( identCtx );
				}
				finally {
					dotIdentifierConsumerStack.pop();
				}
			}
		}

		return result;
	}


	@Override
	public SqmPath<?> visitMapKeyNavigablePath(HqlParser.MapKeyNavigablePathContext ctx) {
		final var consumer = dotIdentifierConsumerStack.getCurrent();
		final boolean madeNested;
		if ( consumer instanceof QualifiedJoinPathConsumer qualifiedJoinPathConsumer ) {
			madeNested = !qualifiedJoinPathConsumer.isNested();
			if ( madeNested ) {
				qualifiedJoinPathConsumer.setNested( true );
			}
		}
		else {
			madeNested = false;
		}
		final var sqmPath = consumeDomainPath( ctx.path() );
		final boolean hasContinuation = ctx.getChildCount() == 5;

		final var referencedPathSource = sqmPath.getReferencedPathSource();
		final var firstNode = (TerminalNode) ctx.indexKeyQuantifier().getChild( 0 );
		if ( firstNode.getSymbol().getType() == HqlParser.INDEX
				&& referencedPathSource instanceof AnonymousTupleType<?> tupleType ) {
			if ( tupleType.findSubPathSource( CollectionPart.Nature.INDEX.getName() ) == null ) {
				throw new FunctionArgumentException(
						String.format(
								"The set-returning from node '%s' does not specify an index/ordinality",
								sqmPath.getNavigablePath()
						)
				);
			}
		}
		else {
			checkPluralPath( sqmPath, referencedPathSource, firstNode );
		}

		if ( getCreationOptions().useStrictJpaCompliance() ) {
			final var attribute = (PluralPersistentAttribute<?, ?, ?>) referencedPathSource;
			if ( attribute.getCollectionClassification() != CollectionClassification.MAP
					&& firstNode.getSymbol().getType() == HqlParser.KEY ) {
				throw new StrictJpaComplianceViolation( StrictJpaComplianceViolation.Type.KEY_FUNCTION_ON_NON_MAP );
			}
		}

		SqmPath<?> result;
		if ( sqmPath instanceof SqmMapJoin<?, ?, ?> sqmMapJoin ) {
			if ( consumer instanceof QualifiedJoinPathConsumer pathConsumer ) {
				if ( madeNested && !hasContinuation ) {
					// Reset the nested state before consuming the terminal identifier
					pathConsumer.setNested( false );
				}
				consumer.consumeIdentifier( CollectionPart.Nature.INDEX.getName(), false, !hasContinuation );
				result = (SqmPath<?>) consumer.getConsumedPart();
			}
			else {
				result = sqmMapJoin.key();
			}
		}
		else if ( sqmPath instanceof SqmListJoin<?, ?> listJoin ) {
			if ( hasContinuation ) {
				throw new TerminalPathException("List index has no attributes");
			}
			result = listJoin.resolvePathPart( CollectionPart.Nature.INDEX.getName(), true, this );
		}
		else if ( sqmPath instanceof SqmFunctionRoot<?> functionRoot ) {
			if ( hasContinuation ) {
				throw new TerminalPathException("List index has no attributes");
			}
			result = functionRoot.index();
		}
		else if ( sqmPath instanceof SqmFunctionJoin<?> functionJoin ) {
			if ( hasContinuation ) {
				throw new TerminalPathException("List index has no attributes");
			}
			result = functionJoin.index();
		}
		else {
			assert sqmPath instanceof SqmPluralValuedSimplePath;
			final SqmPluralValuedSimplePath<?> mapPath = (SqmPluralValuedSimplePath<?>) sqmPath;
			result = mapPath.resolvePathPart( CollectionPart.Nature.INDEX.getName(), !hasContinuation, this );
		}

		if ( hasContinuation ) {
			if ( madeNested ) {
				// Reset the nested state before consuming the terminal identifier
				( (QualifiedJoinPathConsumer) consumer ).setNested( false );
			}
			final var identCtx = ctx.pathContinuation().simplePath();
			if ( consumer instanceof QualifiedJoinPathConsumer ) {
				result = consumeDomainPath( identCtx );
			}
			else {
				dotIdentifierConsumerStack.push(
						new BasicDotIdentifierConsumer( result, this ) {
							@Override
							protected void reset() {
							}
						}
				);
				try {
					result = consumeDomainPath( identCtx );
				}
				finally {
					dotIdentifierConsumerStack.pop();
				}
			}
		}

		return result;
	}

	private void checkPluralPath(SqmPath<?> pluralAttributePath, SqmPathSource<?> referencedPathSource, TerminalNode firstNode) {
		if ( !( referencedPathSource instanceof PluralPersistentAttribute<?, ?, ?> ) ) {
			throw new FunctionArgumentException(
					String.format(
							"Argument of '%s' is not a plural path '%s'",
							firstNode.getSymbol().getText(),
							pluralAttributePath.getNavigablePath()
					)
			);
		}
	}

	private SqmPath<?> consumeDomainPath(HqlParser.PathContext parserPath) {
		final var consumedPart = (SemanticPathPart) parserPath.accept( this );
		if ( consumedPart instanceof SqmPath<?> sqmPath ) {
			return sqmPath;
		}
		else {
			throw new PathException( "Expecting domain-model path, but found: " + consumedPart );
		}
	}


	private SqmPath<?> consumeDomainPath(HqlParser.SimplePathContext sequence) {
		final var consumedPart = (SemanticPathPart) sequence.accept( this );
		if ( consumedPart instanceof SqmPath<?> sqmPath ) {
			return sqmPath;
		}
		else {
			throw new PathException( "Expecting domain-model path, but found: " + consumedPart );
		}
	}

	private SqmPath<?> consumeManagedTypeReference(HqlParser.PathContext parserPath) {
		final var sqmPath = consumeDomainPath( parserPath );
		final var pathType = sqmPath.getReferencedPathSource().getPathType();
		if ( pathType instanceof ManagedDomainType<?> || pathType instanceof AnyMappingDomainType<?> ) {
			return sqmPath;
		}
		else {
			throw new PathException( "Expecting ManagedType or @Any valued path ["
						+ sqmPath.getNavigablePath() + "], but found: " + pathType );
		}
	}

	private SqmPath<?> consumePluralAttributeReference(HqlParser.PathContext parserPath) {
		final var sqmPath = consumeDomainPath( parserPath );
		final var pathSource = sqmPath.getReferencedPathSource();
		if ( pathSource instanceof PluralPersistentAttribute ) {
			return sqmPath;
		}
		else {
			throw new PathException( "Expecting plural attribute valued path ["
						+ sqmPath.getNavigablePath() + "], but found: "
						+ pathSource.getPathType() );
		}
	}

	private void checkFQNEntityNameJpaComplianceViolationIfNeeded(String name, EntityDomainType<?> entityDescriptor) {
		if ( getCreationOptions().useStrictJpaCompliance() && ! name.equals( entityDescriptor.getName() ) ) {
			// FQN is the only possible reason
			throw new StrictJpaComplianceViolation("Encountered FQN entity name [" + name + "], " +
					"but strict JPQL compliance was requested ( [" + entityDescriptor.getName() + "] should be used instead )",
					StrictJpaComplianceViolation.Type.FQN_ENTITY_NAME
			);
		}
	}

	private enum ParameterStyle {
		UNKNOWN {
			@Override
			ParameterStyle withNamed() {
				return NAMED;
			}

			@Override
			ParameterStyle withPositional() {
				return POSITIONAL;
			}
		},
		NAMED {
			@Override
			ParameterStyle withNamed() {
				return NAMED;
			}

			@Override
			ParameterStyle withPositional() {
				throw new StrictJpaComplianceViolation(
						"Cannot mix ordinal and named parameters",
						StrictJpaComplianceViolation.Type.MIXED_POSITIONAL_NAMED_PARAMETERS
				);
			}
		},
		POSITIONAL {
			@Override
			ParameterStyle withNamed() {
				throw new StrictJpaComplianceViolation(
						"Cannot mix positional and named parameters",
						StrictJpaComplianceViolation.Type.MIXED_POSITIONAL_NAMED_PARAMETERS
				);
			}

			@Override
			ParameterStyle withPositional() {
				return POSITIONAL;
			}
		},
		MIXED {
			@Override
			ParameterStyle withNamed() {
				return MIXED;
			}

			@Override
			ParameterStyle withPositional() {
				return MIXED;
			}
		};
		abstract ParameterStyle withNamed();
		abstract ParameterStyle withPositional();
	}
}
