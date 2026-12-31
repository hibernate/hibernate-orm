package org.hibernate.dialect.sql.ast.spi;

import java.util.Locale;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.criteria.Nulls;
import org.hibernate.AssertionFailure;
import org.hibernate.Incubating;
import org.hibernate.Internal;
import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.Locking;
import org.hibernate.SPI;
import org.hibernate.Timeouts;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer.Equality;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer;
import org.hibernate.sql.ast.internal.TransformedColumnsQuery;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.query.SqlAstTreeHelper;
import org.hibernate.sql.spi.StringBuilderDialectSqlAppender;
import org.hibernate.sql.spi.mutation.jdbc.JdbcInsertMutation;
import org.hibernate.temporal.TemporalTableStrategy;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.array.spi.ArraySupport;
import org.hibernate.dialect.jdbc.spi.InsertSelectExecution;
import org.hibernate.dialect.lock.spi.LockingClauseRequest;
import org.hibernate.dialect.lock.spi.LockingClauseStrategy;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.lock.spi.PessimisticLockKind;
import org.hibernate.dialect.function.array.DdlTypeHelper;
import org.hibernate.dialect.function.spi.ExpressionCoercionSupport;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.dialect.lock.internal.TableLockHintRendererSupport;
import org.hibernate.dialect.lock.internal.NonNullLockTargetChecker;
import org.hibernate.dialect.sql.ast.internal.CorrelationChecker;
import org.hibernate.dialect.sql.ast.internal.NestedOrTargetTableCorrelationVisitor;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MathHelper;
import org.hibernate.internal.util.QuotingHelper;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.spi.Stack;
import org.hibernate.spi.StandardStack;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.EntityVersionMapping;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.query.SemanticException;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.SortDirection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.common.FrameExclusion;
import org.hibernate.query.common.FrameKind;
import org.hibernate.query.common.FrameMode;
import org.hibernate.query.common.TemporalUnit;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.sqm.BinaryArithmeticOperator;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.UnaryArithmeticOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.MultipatternSqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.spi.query.PathInterpretation;
import org.hibernate.query.sqm.tree.spi.expression.Conversion;
import org.hibernate.sql.ast.spi.query.SetReturningFunctionType;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.analysis.AggregateFunctionChecker;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.ast.spi.creation.SqlTreeCreationException;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.ast.internal.TableGroupHelper;
import org.hibernate.sql.ast.spi.query.AbstractUpdateOrDeleteStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.cte.CteMaterialization;
import org.hibernate.sql.ast.spi.query.cte.CteObject;
import org.hibernate.sql.ast.spi.query.cte.CteSearchClauseKind;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTableGroup;
import org.hibernate.sql.ast.spi.query.cte.SelfRenderingCteObject;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.AggregateColumnWriteExpression;
import org.hibernate.sql.ast.spi.query.expression.Any;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSimpleExpression;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.Collation;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Distinct;
import org.hibernate.sql.ast.spi.query.expression.Duration;
import org.hibernate.sql.ast.spi.query.expression.DurationUnit;
import org.hibernate.sql.ast.spi.query.expression.EmbeddableTypeLiteral;
import org.hibernate.sql.ast.spi.query.expression.EntityTypeLiteral;
import org.hibernate.sql.ast.spi.query.expression.Every;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.ExtractUnit;
import org.hibernate.sql.ast.spi.query.expression.Format;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameterFactory;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.LiteralAsParameter;
import org.hibernate.sql.ast.spi.query.expression.ModifiedSubQueryExpression;
import org.hibernate.sql.ast.spi.query.expression.NestedColumnReference;
import org.hibernate.sql.ast.spi.query.expression.OrderedSetAggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.Overflow;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.expression.SqlTypedExpression;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.expression.Summarization;
import org.hibernate.sql.ast.spi.query.expression.TrimSpecification;
import org.hibernate.sql.ast.spi.query.expression.UnaryOperation;
import org.hibernate.sql.ast.spi.query.expression.UnparsedNumericLiteral;
import org.hibernate.sql.ast.spi.query.from.ChangeTableReference;
import org.hibernate.sql.ast.spi.query.from.DerivedTableReference;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.FunctionTableReference;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.from.ValuesTableReference;
import org.hibernate.sql.ast.spi.query.insert.ConflictClause;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.BetweenPredicate;
import org.hibernate.sql.ast.spi.query.predicate.BooleanExpressionPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate.FilterFragmentParameter;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate.FilterFragmentPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InArrayPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.SelfRenderingPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ThruthnessPredicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.update.Assignable;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.internal.FilterJdbcParameter;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.LimitJdbcParameter;
import org.hibernate.sql.exec.internal.OffsetJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcLockingApplication;
import org.hibernate.sql.exec.spi.JdbcPaginationApplication;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.spi.JdbcOperations;
import org.hibernate.sql.exec.internal.VersionTypeSeedParameterSpecification;
import org.hibernate.sql.exec.internal.lock.LockingHelper;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.JdbcParameterBinding;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.jdbc.internal.NonNullTargetJdbcValuesMappingProducer;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.MutationTarget;
import org.hibernate.sql.spi.ParameterMarkerStrategy;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.TenantIdColumnValueBinding;
import org.hibernate.sql.ast.spi.model.LogicalTableUpdate;
import org.hibernate.sql.ast.spi.model.TableMutation;
import org.hibernate.sql.ast.spi.model.OptionalTableInsert;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.ast.spi.model.TableDeleteCustomSql;
import org.hibernate.sql.ast.spi.model.TableDeleteStandard;
import org.hibernate.sql.ast.spi.model.TableInsertCustomSql;
import org.hibernate.sql.ast.spi.model.TableInsertSelect;
import org.hibernate.sql.ast.spi.model.TableInsertStandard;
import org.hibernate.sql.ast.spi.model.TableUpdateCustomSql;
import org.hibernate.sql.ast.spi.model.TableUpdateStandard;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcLiteralFormatter;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Period;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.Collections.emptyList;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import static org.hibernate.persister.entity.DiscriminatorHelper.jdbcLiteral;
import static org.hibernate.persister.filter.internal.FilterHelper.indexOfFilterParameter;
import static org.hibernate.query.common.TemporalUnit.DAY;
import static org.hibernate.query.common.TemporalUnit.MONTH;
import static org.hibernate.query.common.TemporalUnit.NANOSECOND;
import static org.hibernate.query.common.TemporalUnit.SECOND;
import static org.hibernate.query.internal.NullsHelper.isDefaultOrdering;
import static org.hibernate.query.sqm.BinaryArithmeticOperator.DIVIDE_PORTABLE;
import static org.hibernate.dialect.sql.ast.spi.PredicateSupport.Capability.DISTINCT_FROM;
import static org.hibernate.dialect.sql.ast.spi.PredicateSupport.Capability.TRUTHNESS;
import static org.hibernate.dialect.sql.ast.spi.NullOrderingSupport.Capability.NULLS_FIRST_LAST;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.DISTINCTNESS_COMPARISON;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.EQUALITY_COMPARISON;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.IN_LIST;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.IN_SUBQUERY;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.ORDERING_COMPARISON;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.QUANTIFIED_COMPARISON;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.ROW_CONSTRUCTOR;
import static org.hibernate.dialect.sql.ast.spi.SetOperationSupport.Capability.DUPLICATE_SELECT_ITEMS;
import static org.hibernate.dialect.sql.ast.spi.SetOperationSupport.Capability.SIMPLE_QUERY_GROUPING;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.JOIN_PREDICATE;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.LATERAL;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.MUTATION_JOIN;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.NESTED_CORRELATION;
import static org.hibernate.sql.ast.internal.SqlTreePrinter.logSqlAst;
import static org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer.getSqlTuple;
import static org.hibernate.sql.results.graph.DomainResultGraphPrinter.logDomainResultGraph;
import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Supported generic base for translating query and model-mutation SQL ASTs.
///
/// This class owns the single-use translation lifecycle, SQL buffer, parameter
/// bindings, traversal stacks, and other mutable rendering context. A custom
/// Dialect which renders SQL should extend this class, or a supported
/// database-family subclass. A JDBC driver with a fundamentally different
/// command language may instead implement
/// [org.hibernate.sql.ast.spi.translation.SqlAstTranslator] directly, normally
/// on top of [org.hibernate.sql.ast.spi.AbstractSqlAstWalker].
///
/// ## Extension contract
///
/// - Final `visit...` entry points and final standard helpers own traversal
///   infrastructure: validation, stacks, flags, clause scopes and parameter
///   modes. Enter child nodes through their visitors or `accept(this)` so that
///   this lifecycle is preserved. Do not replace a scope owner with SQL output.
/// - Protected, overridable `render...` callbacks provide grammar extension
///   points. They inherit the context documented on the callback; for example,
///   [#renderWhereClause(Predicate, Predicate)] runs inside WHERE, while the
///   standard model-delete callback runs inside DELETE. Orchestration callbacks
///   such as [#renderQuerySpec(QuerySpec)] and [#renderQueryGroup(QueryGroup)]
///   inherit caller context before making that query part current. Reuse their
///   final standard rendering paths to establish the query-part lifecycle.
/// - Focused `get...Support()` hooks select immutable rendering plans without
///   emitting SQL. Prefer these composition hooks when an existing plan can
///   express the difference. Required plan validation precedes the associated
///   grammar callback and cannot be bypassed by replacing its default body.
/// - Protected final rendering utilities are callable standard operations,
///   not override points. Some have bookkeeping side effects; for example,
///   [#determineRootTableGroupLockMode(TableGroup)] registers a rendered root.
///
/// Call a grammar callback's `super` implementation once to decorate its
/// standard body, or replace the grammar and preserve its requested semantics,
/// binders, aliases and affected tables. Calling `super` does not re-enter the
/// enclosing visitor or repeat its CTE, plan-selection or returning lifecycle.
/// In particular, do not separately repeat root registration before delegating
/// to standard root rendering.
///
/// Use scoped operations such as [#withClause(Clause, Runnable)] and
/// `withParameterRenderingMode`, and read context through [#getCurrentClause()],
/// [#getCurrentQueryPart()] and [#getCurrentStatement()]. Do not mutate the
/// deprecated live stack accessors. Callback ASTs, predicate trees, requests
/// and lists are borrowed for synchronous rendering; do not retain or mutate
/// them. Scope owners restore their context on return or failure, but SQL,
/// binders and other recorded side effects are not rolled back.
///
/// Each instance translates exactly the [SqlAstTranslationRequest] supplied to
/// its constructor and must not be cached or reused.
///
/// @since 8.0
/// @author Steve Ebersole
@SPI({ USE, IMPLEMENT })
public abstract class AbstractSqlAstTranslator<T extends JdbcOperation> implements SqlAstTranslator<T>, SqlAppender {

	/**
	 * When emulating the recursive WITH clause subclauses SEARCH and CYCLE,
	 * we need to build a string path and some databases like MySQL require that
	 * we cast the expression to a char with certain size.
	 * To estimate the size, we need to assume a certain max recursion depth.
	 */
	private static final int MAX_RECURSION_DEPTH_ESTIMATE = 1000;
	private static final String UNION_ALL = " union all ";
	/* The following are size estimates for various temporal types */
	private static final int DATE_CHAR_SIZE_ESTIMATE =
					// year
					4 +
					// separator
					1 +
					// month
					2 +
					// separator
					1 +
					// day
					2;
	private static final int TIME_CHAR_SIZE_ESTIMATE =
					// hour
					2 +
					// separator
					1 +
					// minute
					2 +
					// separator
					1 +
					// second
					2;
	private static final int TIMESTAMP_CHAR_SIZE_ESTIMATE =
					DATE_CHAR_SIZE_ESTIMATE +
					// separator
					1 +
					TIME_CHAR_SIZE_ESTIMATE +
					// separator
					1 +
					// nanos
					9;
	private static final int OFFSET_TIMESTAMP_CHAR_SIZE_ESTIMATE =
					TIMESTAMP_CHAR_SIZE_ESTIMATE +
					// separator
					1 +
					// zone offset
					6;

	// pre-req state
	private final SqlAstTranslationRequest<? extends Statement, T> translationRequest;
	private final SessionFactoryImplementor sessionFactory;

	// In-flight state
	private final StringBuilder sqlBuffer = new StringBuilder();
	// Offset of the repeatable source of an INSERT SELECT which JDBC cannot batch.
	private int insertSelectSourceStart;

	private final List<JdbcParameterBinder> parameterBinders = new ArrayList<>();
	private final List<JdbcParameterBinder> parameterBindersView = Collections.unmodifiableList( parameterBinders );
	private int[] parameterIdToBinderIndex;
	private JdbcParameterBindings jdbcParameterBindings;
	private Map<JdbcParameter, JdbcParameterBinding> appliedParameterBindings = Collections.emptyMap();
	private SqlAstNodeRenderingMode parameterRenderingMode = SqlAstNodeRenderingMode.DEFAULT;
	private final ParameterMarkerStrategy parameterMarkerStrategy;

	private final Stack<Clause> clauseStack = new StandardStack<>();
	private final Stack<QueryPart> queryPartStack = new StandardStack<>();
	private final Stack<Statement> statementStack = new StandardStack<>();

	/**
	 * Used to identify the QuerySpec to which locking (for update, e.g.) should
	 * be applied.  Generally this will be the root QuerySpec, but, well, Oracle...
	 */
	private QuerySpec lockingTarget;
	private LockingClauseStrategy lockingClauseStrategy;
	private Boolean nonNullTargetsEligible;
	/// The locking decision recorded for the current locking target, or `null`
	/// while it is unresolved. See [#resolveLockingDecision()].
	private LockStrategy lockingDecision;
	private LockOptions lockOptions;
	private boolean scrollExecution;

	private final Dialect dialect;
	private final CteSupport cteSupport;
	private final MutationSyntaxSupport mutationSyntaxSupport;
	private @Nullable String setAssignmentJoinEmulationTargetAlias;
	private ValuesRowReferenceStyle currentValuesRowReferenceStyle;
	private final Set<String> affectedTableNames = new HashSet<>();
	private final Set<String> affectedTableNamesView = Collections.unmodifiableSet( affectedTableNames );
	private CteStatement currentCteStatement;
	private CteStatement cteSelectHintPending;
	private DerivedTableRenderingContext currentDerivedTableRenderingContext;
	private boolean needsSelectAliases;
	// Column aliases that need to be injected
	private List<String> columnAliases;
	private Predicate additionalWherePredicate;
	private boolean additionalWherePredicateClosed;
	private Predicate lateralJoinPredicate;
	// We must reset the queryPartForRowNumbering fields to null if a query part is visited that does not
	// contribute to the row numbering i.e. if the query part is a sub-query in the where clause.
	// To determine whether a query part contributes to row numbering, we remember the clause depth
	// and when visiting a query part, compare the current clause depth against the remembered one.
	private QueryPart queryPartForRowNumbering;
	private int queryPartForRowNumberingClauseDepth = -1;
	private int queryPartForRowNumberingAliasCounter;
	private int queryGroupAliasCounter;
	private int transformedColumnsQueryCounter;
	private TransformedColumnsQuery transformedColumnsQuery;
	// This field is used to remember the index of the most recently rendered top level with clause element in the sqlBuffer.
	// See #visitCteContainer for details about the usage.
	private int topLevelWithClauseIndex;
	// This field holds the index of where the "recursive" keyword should appear in the sqlBuffer.
	// See #visitCteContainer for details about the usage.
	private int withClauseRecursiveIndex = -1;
	private transient FunctionRenderer castFunction;
	private transient BasicType<Integer> integerType;
	private transient BasicType<String> stringType;
	private transient BasicType<Boolean> booleanType;

	private Limit limit;
	private JdbcParameter offsetParameter;
	private JdbcParameter limitParameter;

	/// Creates a translator for one complete, typed translation request.
	///
	/// Subclass constructors should only initialize immutable dialect-specific
	/// state. Translation does not begin until
	/// [org.hibernate.sql.ast.spi.translation.SqlAstTranslator#translate] is
	/// invoked.
	@SPI(IMPLEMENT)
	protected AbstractSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		this.translationRequest = request;
		this.sessionFactory = request.sessionFactory();
		final var statement = request.statement();
		final var sessionFactory = request.sessionFactory();
		final var jdbcServices = sessionFactory.getJdbcServices();
		this.dialect = jdbcServices.getDialect();
		this.cteSupport = dialect.getCteSupport();
		this.mutationSyntaxSupport = dialect.getMutationSyntaxSupport();
		this.statementStack.push( statement );
		this.parameterMarkerStrategy = jdbcServices.getParameterMarkerStrategy();

		if ( statement instanceof SelectStatement selectStatement ) {
			// ideally we'd only do this if there are LockOptions,
			// but we do not know that until later (#translate) unfortunately
			lockingTarget = selectStatement.getQuerySpec();
		}
	}

	protected final SqlAstTranslationRequest<? extends Statement, T> getTranslationRequest() {
		return translationRequest;
	}

	protected final void setLockingTarget(QuerySpec querySpec) {
		if ( lockingTarget != querySpec ) {
			lockingClauseStrategy = null;
			nonNullTargetsEligible = null;
			lockingDecision = null;
		}
		lockingTarget = querySpec;
	}

	@Override
	public final Statement getSqlAst() {
		return statementStack.getRoot();
	}

	private static Clause matchWithClause(Clause clause) {
		if ( clause == Clause.WITH ) {
			return Clause.WITH;
		}
		return null;
	}

	protected Dialect getDialect() {
		return dialect;
	}

	private CteSupport getCteSupport() {
		return cteSupport;
	}

	@Override
	public final SessionFactoryImplementor getSessionFactory() {
		return sessionFactory;
	}

	protected final FunctionRenderer castFunction() {
		if ( castFunction == null ) {
			castFunction = findSelfRenderingFunction( "cast", 2 );
		}
		return castFunction;
	}

	protected final WrapperOptions getWrapperOptions() {
		return sessionFactory.getWrapperOptions();
	}

	protected final BasicType<Integer> getIntegerType() {
		if ( integerType == null ) {
			integerType = sessionFactory.getTypeConfiguration()
					.getBasicTypeRegistry()
					.resolve( StandardBasicTypes.INTEGER );
		}
		return integerType;
	}

	protected final BasicType<String> getStringType() {
		if ( stringType == null ) {
			stringType = sessionFactory.getTypeConfiguration().getBasicTypeRegistry()
					.resolve( StandardBasicTypes.STRING );
		}
		return stringType;
	}

	protected final BasicType<Boolean> getBooleanType() {
		if ( booleanType == null ) {
			booleanType = sessionFactory.getTypeConfiguration()
					.getBasicTypeRegistry()
					.resolve( StandardBasicTypes.BOOLEAN );
		}
		return booleanType;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// for tests, for now
	protected final String getSql() {
		return sqlBuffer.toString();
	}

	/// Render and atomically prepend a statement-level SQL prefix without exposing
	/// the mutable main SQL buffer.
	protected final void renderStatementPrefix(Consumer<SqlAppender> renderer) {
		final var prefixBuffer = new StringBuilder();
		renderer.accept( new StringBuilderDialectSqlAppender( getDialect(), prefixBuffer ) );
		sqlBuffer.insert( 0, prefixBuffer );
	}

	// For Blaze-Persistence until its function rendering code doesn't depend on SQL fragments anymore
	@Internal
	public final StringBuilder getSqlBuffer() {
		return sqlBuffer;
	}

	private void cleanup() {
		this.jdbcParameterBindings = null;
		this.lockOptions = null;
		this.limit = null;
		this.scrollExecution = false;
		setLockingTarget( null );
		setOffsetParameter( null );
		setLimitParameter( null );
	}

	protected final List<JdbcParameterBinder> getParameterBinders() {
		return parameterBindersView;
	}
	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public final Set<String> getAffectedTableNames() {
		return affectedTableNamesView;
	}

	@Override
	public final void addAffectedTableName(String tableName) {
		affectedTableNames.add( tableName );
	}

	protected final Statement getStatement() {
		return statementStack.getRoot();
	}

	protected final MutationStatement getCurrentDmlStatement() {
		return statementStack.findCurrentFirst( AbstractSqlAstTranslator::matchMutationStatement );
	}

	private static MutationStatement matchMutationStatement(Statement stmt) {
		return stmt instanceof MutationStatement mutationStatement ? mutationStatement : null;
	}

	protected final SqlAstNodeRenderingMode getParameterRenderingMode() {
		return parameterRenderingMode;
	}

	protected final void addAdditionalWherePredicate(Predicate predicate) {
		if ( predicate != null && !predicate.isEmpty() ) {
			if ( additionalWherePredicateClosed ) {
				throw new IllegalStateException( "Cannot add restrictions while the current WHERE clause is rendering" );
			}
			additionalWherePredicate = Predicate.combinePredicates( additionalWherePredicate, predicate );
		}
	}

	@Override
	public final void appendSql(String fragment) {
		sqlBuffer.append( fragment );
	}

	@Override
	public final void appendSql(char fragment) {
		sqlBuffer.append( fragment );
	}

	@Override
	public final void appendSql(int value) {
		sqlBuffer.append( value );
	}

	@Override
	public final void appendSql(long value) {
		sqlBuffer.append( value );
	}

	@Override
	public final void appendSql(double value) {
		sqlBuffer.append( value );
	}

	@Override
	public final void appendSql(float value) {
		sqlBuffer.append( value );
	}

	@Override
	public final void appendSql(boolean value) {
		sqlBuffer.append( value );
	}

	@Override
	public final void appendDoubleQuoteEscapedString(String value) {
		QuotingHelper.appendDoubleQuoteEscapedString( sqlBuffer, value );
	}

	@Override
	public final void appendSingleQuoteEscapedString(String value) {
		QuotingHelper.appendSingleQuoteEscapedString( sqlBuffer, value );
	}

	@Override
	public final void appendLiteral(String value) {
		dialect.getLiteralSupport().appendLiteral( this, value );
	}

	@Override
	public final void appendLiteralContent(String value) {
		dialect.getLiteralSupport().appendLiteralContent( this, value );
	}

	@Override
	public final Appendable append(CharSequence csq) {
		sqlBuffer.append( csq );
		return this;
	}

	@Override
	public final Appendable append(CharSequence csq, int start, int end) {
		sqlBuffer.append( csq, start, end );
		return this;
	}

	@Override
	public final Appendable append(char c) {
		sqlBuffer.append( c );
		return this;
	}

	protected final JdbcServices getJdbcServices() {
		return getSessionFactory().getJdbcServices();
	}

	private void addAppliedParameterBinding(JdbcParameter parameter, JdbcParameterBinding binding) {
		if ( appliedParameterBindings.isEmpty() ) {
			appliedParameterBindings = new IdentityHashMap<>();
		}
		if ( binding == null ) {
			appliedParameterBindings.put( parameter, null );
		}
		else {
			// If the binding has no explicit type, fall back to the SQL AST parameter's expression type.
			final var bindType = binding.getBindType() == null
					? parameter.getExpressionType().getSingleJdbcMapping()
					: binding.getBindType();
			//noinspection unchecked
			final Object value = ( (JavaType<Object>) bindType.getJdbcJavaType() )
					.getMutabilityPlan()
					.deepCopy( binding.getBindValue() );
			appliedParameterBindings.put( parameter, new JdbcParameterBindingImpl( bindType, value ) );
		}
	}

	private Map<JdbcParameter, JdbcParameterBinding> getAppliedParameterBindings() {
		return appliedParameterBindings;
	}

	private JdbcLockingApplication getJdbcLockingApplication() {
		if ( !needsLocking() ) {
			return JdbcLockingApplication.NONE;
		}
		return switch ( resolveLockingDecision() ) {
			case CLAUSE -> JdbcLockingApplication.RENDERED;
			case FOLLOW_ON -> JdbcLockingApplication.FOLLOW_ON;
			case NONE -> JdbcLockingApplication.NONE;
		};
	}

	protected final JdbcParameterBindings getJdbcParameterBindings() {
		return jdbcParameterBindings;
	}

	protected final LockOptions getLockOptions() {
		return lockOptions;
	}

	protected final Limit getLimit() {
		return limit;
	}

	protected final boolean hasLimit() {
		return limit != null && !limit.isEmpty();
	}

	protected final boolean hasLimit(QueryPart queryPart) {
		return queryPart.isRoot() && hasLimit() && limit.getMaxRows() != null
			|| queryPart.getFetchClauseExpression() != null;
	}

	protected final boolean hasOffset(QueryPart queryPart) {
		return queryPart.isRoot() && hasLimit() && limit.getFirstRow() != null
			|| queryPart.getOffsetClauseExpression() != null;
	}

	protected final boolean useOffsetFetchClause(QueryPart queryPart) {
		return !queryPart.isRoot() || limit == null || limit.isEmpty();
	}

	protected final boolean isRowsOnlyFetchClauseType(QueryPart queryPart) {
		return queryPart.isRoot() && hasLimit()
			|| queryPart.getFetchClauseType() == null
			|| queryPart.getFetchClauseType() == FetchClauseType.ROWS_ONLY;
	}

	protected final JdbcParameter getOffsetParameter() {
		return offsetParameter;
	}

	private void setOffsetParameter(JdbcParameter offsetParameter) {
		this.offsetParameter = offsetParameter;
	}

	protected final JdbcParameter getLimitParameter() {
		return limitParameter;
	}

	private void setLimitParameter(JdbcParameter limitParameter) {
		this.limitParameter = limitParameter;
	}

	@Override
	public final <X> X getLiteralValue(Expression expression) {
		return interpretExpression( expression, jdbcParameterBindings );
	}

	@SuppressWarnings("unchecked")
	protected <R> R interpretExpression(Expression expression, JdbcParameterBindings jdbcParameterBindings) {
		if ( expression instanceof Literal literal ) {
			return (R) literal.getLiteralValue();
		}
		else if ( expression instanceof JdbcParameter jdbcParameter ) {
			if ( jdbcParameterBindings == null ) {
				throw new IllegalArgumentException( "Can't interpret expression because no parameter bindings are available" );
			}
			return (R) getParameterBindValue( jdbcParameter );
		}
		else if ( expression instanceof SqmParameterInterpretation parameterInterpretation ) {
			if ( jdbcParameterBindings == null ) {
				throw new IllegalArgumentException( "Can't interpret expression because no parameter bindings are available" );
			}
			return (R) getParameterBindValue( (JdbcParameter) parameterInterpretation.getResolvedExpression() );
		}
		else if ( expression instanceof FunctionExpression functionExpression ) {
			if ( "concat".equals( functionExpression.getFunctionName() ) ) {
				final var sb = new StringBuilder();
				for ( var argument : functionExpression.getArguments() ) {
					final Object argumentLiteral = interpretExpression( (Expression) argument, jdbcParameterBindings );
					if ( argumentLiteral == null ) {
						return null;
					}
					sb.append( argumentLiteral );
				}
				return (R) sb.toString();
			}
		}
		throw new UnsupportedOperationException( "Can't interpret expression: " + expression );
	}

	protected void renderExpressionAsLiteral(Expression expression, JdbcParameterBindings jdbcParameterBindings) {
		if ( expression instanceof Literal ) {
			expression.accept( this );
		}
		else if ( expression instanceof JdbcParameter parameter ) {
			if ( jdbcParameterBindings == null ) {
				throw new IllegalArgumentException( "Can't interpret expression because no parameter bindings are available" );
			}
			renderAsLiteral( parameter, getParameterBindValue( parameter ) );
		}
		else if ( expression instanceof SqmParameterInterpretation parameterInterpretation ) {
			if ( jdbcParameterBindings == null ) {
				throw new IllegalArgumentException( "Can't interpret expression because no parameter bindings are available" );
			}
			final var parameter = (JdbcParameter) parameterInterpretation.getResolvedExpression();
			renderAsLiteral( parameter, getParameterBindValue( parameter ) );
		}
		else {
			throw new UnsupportedOperationException( "Can't render expression as literal: " + expression );
		}
	}

	protected Object getParameterBindValue(JdbcParameter parameter) {
		final JdbcParameterBinding binding;
		if ( parameter == getOffsetParameter() ) {
			binding = new JdbcParameterBindingImpl( getIntegerType(), getLimit().getFirstRow() );
		}
		else if ( parameter == getLimitParameter() ) {
			binding = new JdbcParameterBindingImpl( getIntegerType(), getLimit().getMaxRows() );
		}
		else {
			binding = jdbcParameterBindings.getBinding( parameter );
		}
		addAppliedParameterBinding( parameter, binding );
		return binding.getBindValue();
	}

	protected Expression getLeftHandExpression(Predicate predicate) {
		if ( predicate instanceof NullnessPredicate nullnessPredicate ) {
			return nullnessPredicate.getExpression();
		}
		else if ( predicate instanceof ComparisonPredicate comparisonPredicate ) {
			return comparisonPredicate.getLeftHandExpression();
		}
		else {
			throw new AssertionFailure( "Unrecognized predicate" );
		}
	}

	protected boolean inOverOrWithinGroupClause() {
		return clauseStack.findCurrentFirst( AbstractSqlAstTranslator::matchOverOrWithinGroupClauses ) != null;
	}

	@Nullable
	private static Boolean matchOverOrWithinGroupClauses(final Clause clause) {
		return switch (clause) {
			case OVER, WITHIN_GROUP -> Boolean.TRUE;
			default -> null;
		};
	}

	/// @deprecated Exposes the translator's mutable state. Use [#getCurrentClause()],
	/// [#isWithinClause(Clause)] and [#withClause(Clause, Runnable)].
	@Deprecated(since = "8.0", forRemoval = true)
	protected final Stack<Clause> getClauseStack() {
		return clauseStack;
	}

	/// @deprecated Exposes the translator's mutable state. Use [#getStatement()]
	/// and [#getCurrentStatement()].
	@Deprecated(since = "8.0", forRemoval = true)
	protected final Stack<Statement> getStatementStack() {
		return statementStack;
	}

	/// @deprecated Exposes the translator's mutable state. Use [#getCurrentQueryPart()],
	/// [#getParentQueryPart()] and [#isWithinQueryGroup()].
	@Deprecated(since = "8.0", forRemoval = true)
	protected final Stack<QueryPart> getQueryPartStack() {
		return queryPartStack;
	}

	@Override
	public final QueryPart getCurrentQueryPart() {
		return queryPartStack.getCurrent();
	}

	/// The query part enclosing the current one, or `null` when the current query
	/// part is outermost or there is none.
	protected final QueryPart getParentQueryPart() {
		return queryPartStack.depth() > 1 ? queryPartStack.peek( 1 ) : null;
	}

	/// Whether the current query part, or any query part enclosing it, is a
	/// query group.
	protected final boolean isWithinQueryGroup() {
		return queryPartStack.findCurrentFirst( AbstractSqlAstTranslator::matchQueryGroup ) != null;
	}

	private static QueryPart matchQueryGroup(QueryPart queryPart) {
		return queryPart instanceof QueryGroup ? queryPart : null;
	}

	/// The innermost statement being rendered. [#getStatement()] is the outermost.
	protected final Statement getCurrentStatement() {
		return statementStack.getCurrent();
	}

	@Override
	public final Clause getCurrentClause() {
		return clauseStack.getCurrent();
	}

	/// Whether the given clause is the current clause or encloses it.
	protected final boolean isWithinClause(Clause clause) {
		return clauseStack.findCurrentFirstWithParameter( clause, AbstractSqlAstTranslator::matchClause ) != null;
	}

	private static Clause matchClause(Clause candidate, Clause clause) {
		return candidate == clause ? candidate : null;
	}

	@Override
	public final void withClause(Clause clause, Runnable renderer) {
		clauseStack.push( clause );
		try {
			renderer.run();
		}
		finally {
			clauseStack.pop();
		}
	}

	/// @deprecated Exposes the translator's mutable state. Use [#getCurrentClause()]
	/// and [#withClause(Clause, Runnable)].
	@Deprecated(since = "8.0", forRemoval = true)
	@Override
	public final Stack<Clause> getCurrentClauseStack() {
		return clauseStack;
	}

	protected final CteStatement getCteStatement(final String cteName) {
		return statementStack.findCurrentFirstWithParameter( cteName, AbstractSqlAstTranslator::matchCteStatement );
	}

	private static CteStatement matchCteStatement(final Statement stmt, final String cteName) {
		return stmt instanceof CteContainer cteContainer ? cteContainer.getCteStatement( cteName ) : null;
	}

	private static CteContainer matchCteContainerByStatement(final Statement stmt, final String cteName) {
		return stmt instanceof CteContainer cteContainer
			&& cteContainer.getCteStatement( cteName ) != null
				? cteContainer
				: null;
	}

	@Override
	public final T translate(JdbcParameterBindings jdbcParameterBindings, QueryOptions queryOptions) {
		try {
			this.jdbcParameterBindings = jdbcParameterBindings;
			final var statement = statementStack.pop();
			if ( statement instanceof TableMutation<?> tableMutation ) {
				return translateTableMutation( tableMutation );
			}
			else {
				lockOptions = queryOptions.getLockOptions().makeCopy();
				limit = queryOptions.getLimit().makeCopy();
				scrollExecution = queryOptions.isScrollExecution();
				final var jdbcOperation = getJdbcOperation( statement );
				//noinspection unchecked
				return (T) jdbcOperation;
			}
		}
		finally {
			cleanup();
		}
	}

	private JdbcOperation getJdbcOperation(Statement statement) {
		if ( statement instanceof DeleteStatement deleteStatement ) {
			return translateDelete( deleteStatement );
		}
		else if ( statement instanceof UpdateStatement updateStatement) {
			return translateUpdate( updateStatement );
		}
		else if ( statement instanceof InsertSelectStatement insertSelectStatement ) {
			return translateInsert( insertSelectStatement );
		}
		else if ( statement instanceof SelectStatement selectStatement ) {
			return translateSelect( selectStatement );
		}
		else {
			throw new IllegalArgumentException( "Unexpected statement - " + statement );
		}
	}

	private JdbcOperationQueryMutation translateDelete(DeleteStatement sqlAst) {
		visitDeleteStatement( sqlAst );
		return queryMutationBuilder().build();
	}

	@Nonnull
	private JdbcOperationQueryMutation translateUpdate(UpdateStatement sqlAst) {
		visitUpdateStatement( sqlAst );
		return queryMutationBuilder().build();
	}

	@Nonnull
	private JdbcOperationQueryMutation translateInsert(InsertSelectStatement sqlAst) {
		final var conflictPlan = determineInsertConflictPlan( sqlAst );
		renderMutationLockingHint( sqlAst.getSourceSelectStatement() );
		visitInsertStatement( sqlAst, conflictPlan );

		final var builder = queryMutationBuilder().rowCountParameter( usesInsertRowCountParameter( sqlAst ) );
		if ( conflictPlan instanceof InsertConflictRenderingPlan.ConstraintViolation ) {
			builder.uniqueConstraintNameThatMayFail( determineUniqueConstraintNameThatMayFail( sqlAst ) );
		}
		return builder.build();
	}

	private JdbcOperations.QueryMutationBuilder queryMutationBuilder() {
		return JdbcOperations.queryMutation( queryMutationRequest() )
				.command( getSql() )
				.parameterBinders( getParameterBinders() )
				.affectedQuerySpaces( getAffectedTableNames() )
				.appliedParameterBindings( getAppliedParameterBindings() );
	}

	private SqlAstTranslationRequest.QueryMutation queryMutationRequest() {
		if ( getTranslationRequest() instanceof SqlAstTranslationRequest.QueryMutation request ) {
			return request;
		}
		throw new AssertionFailure( "Query mutation statement used with a non-query-mutation request" );
	}

	protected String determineUniqueConstraintNameThatMayFail(InsertSelectStatement sqlAst) {
		final var conflictClause = sqlAst.getConflictClause();
		assert conflictClause != null;
		if ( sqlAst.getSourceSelectStatement() != null && !isFetchFirstRowOnly( sqlAst.getSourceSelectStatement() )
				|| sqlAst.getValuesList().size() > 1 ) {
			throw new IllegalQueryOperationException( "Can't emulate conflict clause with constraint name for more than one row to insert" );
		}
		return conflictClause.getConstraintName() == null ? "" : conflictClause.getConstraintName();
	}

	private JdbcSelect translateSelect(SelectStatement selectStatement) {
		logDomainResultGraph( selectStatement.getDomainResultDescriptors() );
		logSqlAst( selectStatement );

		final var paginationPlan =
				determinePaginationRenderingPlan( selectStatement.getQueryPart() );
		if ( hasLimit() && !( paginationPlan instanceof PaginationRenderingPlan.None ) ) {
			prepareLimitOffsetParameters();
		}
		renderMutationLockingHint( selectStatement.getQueryPart() );
		visitSelectStatement( selectStatement );

		final int rowsToSkip;
		final var selectBuilder = JdbcOperations.select( selectRequest() )
				.command( getSql() )
				.parameterBinders( getParameterBinders() )
				.affectedQuerySpaces( getAffectedTableNames() )
				.rowsToSkip( rowsToSkip = getRowsToSkip(
						selectStatement,
						getJdbcParameterBindings(),
						paginationPlan
				) )
				.maxRows( getMaxRows( selectStatement, getJdbcParameterBindings(), rowsToSkip, paginationPlan ) )
				.appliedParameterBindings( getAppliedParameterBindings() )
				.lockingApplication( getJdbcLockingApplication() )
				.paginationApplication( getJdbcPaginationApplication( selectStatement, paginationPlan ) )
				.offsetParameter( getOffsetParameter() )
				.limitParameter( getLimitParameter() )
				.scrollExecution( scrollExecution );
		if ( Boolean.TRUE.equals( nonNullTargetsEligible ) ) {
			selectBuilder.jdbcValuesMappingProducer( new NonNullTargetJdbcValuesMappingProducer(
					getSessionFactory().getJdbcValuesMappingProducerProvider().buildMappingProducer( selectStatement, getSessionFactory() ),
					lockingTarget.getFromClause().getRoots().get( 0 ).getSourceAlias() ) );
		}
		final var jdbcSelect = selectBuilder.build();

		if ( !needsLocking() ) {
			return jdbcSelect;
		}

		final var lockingSupport = getDialect().getLockingSupport();
		final var lockingSupportMetadata = lockingSupport.getMetadata();
		// the decision recorded while rendering; resolved here only when the locking
		// target was never rendered through the standard path
		final var lockStrategy = resolveLockingDecision();
		if ( lockStrategy == LockStrategy.FOLLOW_ON ) {
			LockingHelper.validateFollowOnLocking( lockOptions );
			LockingHelper.validateFollowOnLockingResults( selectStatement, lockingTarget, lockingClauseStrategy );
		}

		return getSessionFactory().getJdbcSelectWithActionsBuilder()
				.setPrimaryAction( jdbcSelect )
				.setLockTimeoutType( lockingSupportMetadata.getLockTimeoutType( lockOptions.getTimeout() ) )
				.setLockingSupport( lockingSupport )
				.setLockOptions( lockOptions )
				.setLockingTarget( lockingTarget )
				.setLockingClauseStrategy( lockingClauseStrategy )
				.setIsFollowOnLockStrategy( lockStrategy == LockStrategy.FOLLOW_ON )
				.build();
	}

	private JdbcPaginationApplication getJdbcPaginationApplication(
			SelectStatement selectStatement,
			PaginationRenderingPlan paginationPlan) {
		final var queryPart = selectStatement.getQueryPart();
		final boolean hasPagination = hasLimit()
				|| queryPart.getOffsetClauseExpression() != null
				|| queryPart.getFetchClauseExpression() != null;
		if ( hasPagination ) {
			return paginationPlan instanceof PaginationRenderingPlan.None
					? JdbcPaginationApplication.JDBC
					: JdbcPaginationApplication.RENDERED;
		}
		else {
			return JdbcPaginationApplication.NONE;
		}
	}

	private SqlAstTranslationRequest.Select selectRequest() {
		if ( getTranslationRequest() instanceof SqlAstTranslationRequest.Select request ) {
			return request;
		}
		throw new AssertionFailure( "Select statement used with a non-select request" );
	}

	private int getRowsToSkip(
			SelectStatement sqlAstSelect,
			JdbcParameterBindings jdbcParameterBindings,
			PaginationRenderingPlan paginationPlan) {
		if ( hasLimit() ) {
			if ( offsetParameter != null && requiresJdbcRowsToSkip( paginationPlan ) ) {
				return interpretExpression( offsetParameter, jdbcParameterBindings );
			}
		}
		else {
			final var offsetClauseExpression = sqlAstSelect.getQueryPart().getOffsetClauseExpression();
			if ( offsetClauseExpression != null && requiresJdbcRowsToSkip( paginationPlan ) ) {
				return interpretExpression( offsetClauseExpression, jdbcParameterBindings );
			}
		}
		return 0;
	}

	private int getMaxRows(
			SelectStatement sqlAstSelect,
			JdbcParameterBindings jdbcParameterBindings,
			int rowsToSkip,
			PaginationRenderingPlan paginationPlan) {
		if ( hasLimit() ) {
			if ( limitParameter != null && requiresJdbcMaxRows( paginationPlan ) ) {
				final Number fetchCount = interpretExpression( limitParameter, jdbcParameterBindings );
				return rowsToSkip + fetchCount.intValue();
			}
		}
		else {
			final var fetchClauseExpression = sqlAstSelect.getQueryPart().getFetchClauseExpression();
			if ( fetchClauseExpression != null && requiresJdbcMaxRows( paginationPlan ) ) {
				final Number fetchCount = interpretExpression( fetchClauseExpression, jdbcParameterBindings );
				return rowsToSkip + fetchCount.intValue();
			}
		}
		return Integer.MAX_VALUE;
	}

	private static boolean requiresJdbcRowsToSkip(PaginationRenderingPlan paginationPlan) {
		return paginationPlan instanceof PaginationRenderingPlan.Top top && top.addOffset()
			|| paginationPlan instanceof PaginationRenderingPlan.First
			|| paginationPlan instanceof PaginationRenderingPlan.FetchPlusOffset
			|| paginationPlan instanceof PaginationRenderingPlan.None;
	}

	private static boolean requiresJdbcMaxRows(PaginationRenderingPlan paginationPlan) {
		return paginationPlan instanceof PaginationRenderingPlan.None;
	}

	private void prepareLimitOffsetParameters() {
		final var limit = getLimit();
		if ( limit.getFirstRow() != null ) {
			setOffsetParameter( JdbcParameterFactory.queryOffset( sessionFactory.getTypeConfiguration() ) );
		}
		if ( limit.getMaxRows() != null ) {
			setLimitParameter( JdbcParameterFactory.queryLimit( sessionFactory.getTypeConfiguration() ) );
		}
	}

	protected final void renderMergeUpdateValue(ColumnValueBinding binding, String targetAlias, String sourceAlias) {
		if ( binding.isUpdateConditional() ) {
			binding.forUpdate( targetAlias ).getValueExpression().accept( this );
		}
		else {
			binding.getColumnReference().appendColumnForWrite( this, sourceAlias );
		}
	}

	protected void renderColumnWrite(@Nonnull ColumnValueBinding selectionBinding) {
		final var value = selectionBinding.getValueExpression();
		final var mapping = selectionBinding.getSelectableMapping();
		// A transformer that returns the bare parameter leaves its SQL type undetermined.
		if ( mapping.getValueTransformer() != null && !(value instanceof JdbcParameter)
				|| mapping.getJdbcMapping().getJdbcType().isWriteExpressionTyped( getDialect() ) ) {
			value.accept( this );
		}
		else {
			renderCasted( value, castTarget( mapping ) );
		}
	}

	@Override
	public final void visitSelectStatement(SelectStatement statement) {
		final var oldParameterRenderingMode = getParameterRenderingMode();
		try {
			statementStack.push( statement );
			parameterRenderingMode = currentDerivedTableRenderingContext != null
					&& currentDerivedTableRenderingContext.plan().renderingMode() != null
							? currentDerivedTableRenderingContext.plan().renderingMode()
							: SqlAstNodeRenderingMode.DEFAULT;
			renderSelectStatement( statement );
		}
		finally {
			parameterRenderingMode = oldParameterRenderingMode;
			statementStack.pop();
		}
	}

	/**
	 * Render the SQL for a select statement after the base has established its
	 * statement-stack and parameter-rendering-mode invariants.  Overrides may
	 * decorate or replace the standard rendering and may delegate to
	 * {@code super} to retain it.
	 */
	protected void renderSelectStatement(SelectStatement statement) {
		final boolean needsParenthesis = !statement.getQueryPart().isRoot();
		if ( needsParenthesis ) {
			appendSql( OPEN_PARENTHESIS );
		}
		visitCteContainer( statement );
		statement.getQueryPart().accept( this );
		if ( needsParenthesis ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	@Override
	public final void visitDeleteStatement(DeleteStatement statement) {
		try {
			statementStack.push( statement );
			visitCteContainer( statement );
			renderReturningMutation(
					MutationKind.DELETE,
					ReturningMutationSource.QUERY,
					statement.getReturningColumns(),
					() -> renderDeleteStatementOnly( statement )
			);
		}
		finally {
			statementStack.pop();
		}
	}

	@Override
	public final void visitUpdateStatement(UpdateStatement statement) {
		try {
			statementStack.push( statement );
			visitCteContainer( statement );
			renderReturningMutation(
					MutationKind.UPDATE,
					ReturningMutationSource.QUERY,
					statement.getReturningColumns(),
					() -> renderUpdateStatementOnly( statement )
			);
		}
		finally {
			statementStack.pop();
		}
	}

	@Override
	public final void visitAssignment(Assignment assignment) {
		renderAssignment( assignment );
	}

	protected void renderAssignment(Assignment assignment) {
		throw new SqlTreeCreationException( "Encountered unexpected assignment clause" );
	}

	@Override
	public final void visitInsertStatement(InsertSelectStatement statement) {
		visitInsertStatement( statement, determineInsertConflictPlan( statement ) );
	}

	private void visitInsertStatement(
			InsertSelectStatement statement,
			InsertConflictRenderingPlan conflictPlan) {
		if ( statement.getConflictClause() != null && hasValueTransformer( statement.getTargetColumns() ) ) {
			throw new UnsupportedOperationException( "Conflict clauses are not supported for transformed columns" );
		}
		try {
			statementStack.push( statement );
			visitCteContainer( statement );
			renderReturningMutation(
					MutationKind.INSERT,
					ReturningMutationSource.QUERY,
					statement.getReturningColumns(),
					() -> renderInsertStatement( statement, conflictPlan )
			);
		}
		finally {
			statementStack.pop();
		}
	}

	protected void renderDeleteStatementOnly(DeleteStatement statement) {
		final var plan = determineDeleteRenderingPlan(
				new DeleteRenderingRequestImpl(
						hasNonTrivialFromClause( statement.getFromClause() ),
						!statement.getReturningColumns().isEmpty(),
						mutationSyntaxSupport
				)
		);
		if ( plan instanceof DeleteRenderingPlan.Direct ) {
			renderDeleteStatementDirect( statement );
		}
		else if ( plan instanceof DeleteRenderingPlan.JoinEmulation joinEmulation ) {
			renderDeleteStatementWithJoinEmulation( statement, joinEmulation.targetAlias() );
		}
		else {
			throw new IllegalStateException( "Unsupported delete rendering plan: " + plan );
		}
	}

	/// Supplies the strategy which selects query update and delete rendering
	/// plans.
	///
	/// Override this hook to compose database-specific plan selection without
	/// taking ownership of statement traversal. The returned support must be
	/// non-null and must not retain supplied requests or translator state.
	@SPI({ IMPLEMENT, SUPPLY })
	protected QueryMutationRenderingSupport getQueryMutationRenderingSupport() {
		return StandardQueryMutationRenderingSupport.STANDARD;
	}

	@Nonnull
	private DeleteRenderingPlan determineDeleteRenderingPlan(DeleteRenderingRequest request) {
		final var support = getQueryMutationRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Query mutation rendering support must not be null" );
		}
		final var plan = support.determineDeletePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Delete rendering plan must not be null" );
		}
		return plan;
	}

	protected final void renderDeleteStatementDirect(DeleteStatement statement) {
		visitDeleteClause( statement );
		renderMutationWhereClause( statement.getRestriction(), MutationKind.DELETE );
	}

	protected final void renderDeleteStatementWithJoinEmulation(
			DeleteStatement statement,
			@Nullable String targetAlias) {
		visitDeleteClause( statement, targetAlias );
		visitWhereClause( determineWhereClauseRestrictionWithJoinEmulation( statement, targetAlias ) );
	}

	protected final void visitDeleteClause(DeleteStatement statement) {
		visitDeleteClause( statement, null );
	}

	private void visitDeleteClause(DeleteStatement statement, @Nullable String targetAlias) {
		try {
			clauseStack.push( Clause.DELETE );
			if ( targetAlias == null ) {
				renderDeleteClause( statement );
			}
			else {
			appendSql( "delete from " );
				renderStandardDmlTargetTableExpression( statement.getTargetTable() );
				appendSql( ' ' );
				appendSql( targetAlias );
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	@SPI(IMPLEMENT)
	protected void renderDeleteClause(DeleteStatement statement) {
		appendSql( "delete from " );
		renderDmlTargetTableExpression( statement.getTargetTable() );
	}

	protected void renderUpdateStatementOnly(UpdateStatement statement) {
		final var plan = determineUpdateRenderingPlan(
				new UpdateRenderingRequestImpl(
						hasNonTrivialFromClause( statement.getFromClause() ),
						!statement.getReturningColumns().isEmpty(),
						mutationSyntaxSupport
				)
		);
		if ( plan instanceof UpdateRenderingPlan.Direct ) {
			renderUpdateStatementDirect( statement );
		}
		else if ( plan instanceof UpdateRenderingPlan.ScalarSubquery scalarSubquery ) {
			renderUpdateStatementAsScalarSubquery( statement, scalarSubquery.targetAlias() );
		}
		else if ( plan instanceof UpdateRenderingPlan.Merge ) {
			renderUpdateStatementAsMerge( statement );
		}
		else if ( plan instanceof UpdateRenderingPlan.InlineView ) {
			renderUpdateStatementAsInlineView( statement );
		}
		else if ( plan instanceof UpdateRenderingPlan.TupleSet ) {
			renderUpdateStatementAsTupleSet( statement );
		}
		else {
			throw new IllegalStateException( "Unsupported update rendering plan: " + plan );
		}
	}

	@Nonnull
	private UpdateRenderingPlan determineUpdateRenderingPlan(UpdateRenderingRequest request) {
		final var support = getQueryMutationRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Query mutation rendering support must not be null" );
		}
		final var plan = support.determineUpdatePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Update rendering plan must not be null" );
		}
		return plan;
	}

	protected final void renderUpdateStatementDirect(UpdateStatement statement) {
		visitUpdateClause( statement );
		renderSetClause( statement.getAssignments() );
		renderFromClauseAfterUpdateSet( statement );
		renderMutationWhereClause( statement.getRestriction(), MutationKind.UPDATE );
	}

	protected final void renderUpdateStatementAsScalarSubquery(UpdateStatement statement) {
		renderUpdateStatementAsScalarSubquery( statement, null );
	}

	private void renderUpdateStatementAsScalarSubquery(
			UpdateStatement statement,
			@Nullable String targetAlias) {
		if ( targetAlias == null ) {
			visitUpdateClause( statement );
			renderSetClauseEmulateScalarSubqueries( statement );
			visitWhereClause( determineWhereClauseRestrictionWithJoinEmulation( statement ) );
		}
		else {
			visitUpdateClause( statement, targetAlias );
			renderSetClauseWithJoinEmulation( statement, targetAlias );
			visitWhereClause( determineWhereClauseRestrictionWithJoinEmulation( statement, targetAlias ) );
		}
	}

	private void renderSetClauseWithJoinEmulation(UpdateStatement statement, String targetAlias) {
		final @Nullable String previousTargetAlias = setAssignmentJoinEmulationTargetAlias;
		try {
			setAssignmentJoinEmulationTargetAlias = targetAlias;
			renderSetClause( statement.getAssignments() );
		}
		finally {
			setAssignmentJoinEmulationTargetAlias = previousTargetAlias;
		}
	}

	@Internal
	private record UpdateRenderingRequestImpl(
			boolean hasNonTrivialFromClause,
			boolean hasReturningColumns,
			MutationSyntaxSupport mutationSyntaxSupport) implements UpdateRenderingRequest {
	}

	@Internal
	private record DeleteRenderingRequestImpl(
			boolean hasNonTrivialFromClause,
			boolean hasReturningColumns,
			MutationSyntaxSupport mutationSyntaxSupport) implements DeleteRenderingRequest {
	}

	private void renderMutationWhereClause(Predicate restriction, MutationKind mutationKind) {
		if ( mutationSyntaxSupport.supports( mutationKind, MutationSyntaxCapability.REQUIRES_WHERE )
				&& !hasWhere( restriction ) ) {
			appendSql( " where true" );
		}
		else {
			visitWhereClause( restriction );
		}
	}

	private void renderSetClauseEmulateScalarSubqueries(UpdateStatement statement) {
		appendSql(" set");

		boolean first = true;
		for ( var assignment : statement.getAssignments() ) {
			if (!first) {
				appendSql(',');
			}
			first = false;
			appendSql(' ');

			final var columnReferences = assignment.getAssignable().getColumnReferences();
			for (int i = 0; i < columnReferences.size(); i++) {
				if (i > 0) {
					appendSql(',');
				}
				columnReferences.get(i).appendColumnForWrite(this, null);
			}

			appendSql("=(");
			createScalarSubquery(statement, assignment).accept(this);
			appendSql(")");
		}
	}

	@Nonnull
	private QuerySpec createScalarSubquery(UpdateStatement statement, Assignment assignment) {
		final var inlineView = new QuerySpec(false);
		final var selectClause = inlineView.getSelectClause();

		final var assignedValue = assignment.getAssignedValue();
		selectClause.addSqlSelection(new SqlSelectionImpl(assignedValue));

		for ( var root : statement.getFromClause().getRoots() ) {
			if ( statement.getTargetTable() == root.getPrimaryTableReference() ) {
				final var dmlTargetTableGroup = new StandardTableGroup(
						true,
						new NavigablePath("dual"),
						null,
						null,
						new NamedTableReference(
								getSessionFactory().getJdbcServices().getDialect()
										.getSingleRowTableSupport().getTableExpression(), "d_"),
						null,
						getSessionFactory()
				);
				inlineView.getFromClause().addRoot(dmlTargetTableGroup);
				dmlTargetTableGroup.getTableReferenceJoins().addAll( root.getTableReferenceJoins() );
				for ( var tableGroupJoin : root.getTableGroupJoins() ) {
					dmlTargetTableGroup.addTableGroupJoin(tableGroupJoin);
				}
				for ( var tableGroupJoin : root.getNestedTableGroupJoins() ) {
					dmlTargetTableGroup.addNestedTableGroupJoin(tableGroupJoin);
				}
			}
			else {
				inlineView.getFromClause().addRoot(root);
			}
		}
		inlineView.applyPredicate(statement.getRestriction());
		return inlineView;
	}

	protected final void visitUpdateClause(UpdateStatement statement) {
		visitUpdateClause( statement, null );
	}

	private void visitUpdateClause(UpdateStatement statement, @Nullable String targetAlias) {
		clauseStack.push( Clause.UPDATE );
		try {
			if ( targetAlias == null ) {
				renderUpdateClause( statement );
			}
			else {
				appendSql( "update " );
				renderStandardDmlTargetTableExpression( statement.getTargetTable() );
				appendSql( ' ' );
				appendSql( targetAlias );
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	@SPI(IMPLEMENT)
	protected void renderUpdateClause(UpdateStatement updateStatement) {
		appendSql( "update " );
		renderDmlTargetTableExpression( updateStatement.getTargetTable() );
	}

	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		renderStandardDmlTargetTableExpression( tableReference );
	}

	private void renderStandardDmlTargetTableExpression(NamedTableReference tableReference) {
		appendSql( tableReference.getTableExpression() );
		registerAffectedTable( tableReference );
	}

	protected static boolean hasNonTrivialFromClause(FromClause fromClause) {
		return fromClause != null && !fromClause.getRoots().isEmpty()
			&& ( fromClause.getRoots().size() > 1 || fromClause.getRoots().get( 0 ).hasRealJoins() );
	}

	@Nonnull
	private Predicate determineWhereClauseRestrictionWithJoinEmulation(AbstractUpdateOrDeleteStatement statement) {
		return determineWhereClauseRestrictionWithJoinEmulation( statement, null );
	}

	@Nonnull
	private Predicate determineWhereClauseRestrictionWithJoinEmulation(
			AbstractUpdateOrDeleteStatement statement,
			String dmlTargetAlias) {
		final var querySpec = new QuerySpec( false );
		querySpec.getSelectClause().addSqlSelection(
				new SqlSelectionImpl( new QueryLiteral<>( 1, getIntegerType() ) )
		);
		querySpec.applyPredicate( statement.getRestriction() );

		if ( dialect.getSubquerySupport().supports( MUTATION_JOIN ) ) {
			for ( var root : statement.getFromClause().getRoots() ) {
				if ( root.getPrimaryTableReference() == statement.getTargetTable() ) {
					final var dmlTargetTableGroup = new StandardTableGroup(
							true,
							new NavigablePath( "dual" ),
							null,
							null,
							new NamedTableReference( getSingleRowTableExpression(), "d_" ),
							null,
							sessionFactory
					);
					querySpec.getFromClause().addRoot( dmlTargetTableGroup );
					dmlTargetTableGroup.getTableReferenceJoins().addAll( root.getTableReferenceJoins() );
					for ( var tableGroupJoin : root.getTableGroupJoins() ) {
						dmlTargetTableGroup.addTableGroupJoin( tableGroupJoin );
					}
					for ( var tableGroupJoin : root.getNestedTableGroupJoins() ) {
						dmlTargetTableGroup.addNestedTableGroupJoin( tableGroupJoin );
					}
				}
				else {
					querySpec.getFromClause().addRoot( root );
				}
			}
		}
		else {
			assert dmlTargetAlias != null;
			final var dmlTargetTableGroup = statement.getFromClause().getRoots().get( 0 );
			assert dmlTargetTableGroup.getPrimaryTableReference() == statement.getTargetTable();
			for ( var root : statement.getFromClause().getRoots() ) {
				querySpec.getFromClause().addRoot( root );
			}
			querySpec.applyPredicate(
					createRowMatchingPredicate(
							statement.getMutationTarget(),
							dmlTargetTableGroup,
							dmlTargetAlias,
							dmlTargetTableGroup.getPrimaryTableReference().getIdentificationVariable()
					)
			);
		}

		return new ExistsPredicate( querySpec, false, getBooleanType() );
	}

	protected final void renderSetClause(List<Assignment> assignments) {
		appendSql( " set" );
		char separator = ' ';
		clauseStack.push( Clause.SET );
		try {
			for ( var assignment : assignments ) {
				appendSql( separator );
				separator = COMMA_SEPARATOR_CHAR;
				visitSetAssignment( assignment );
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	protected final void visitSetAssignment(Assignment assignment) {
		final var assignable = assignment.getAssignable();
		if ( assignable instanceof PathInterpretation<?> pathInterpretation ) {
			final String affectedTableName = pathInterpretation.getAffectedTableName();
			if ( affectedTableName != null ) {
				addAffectedTableName( affectedTableName );
			}
		}
		renderSetAssignment( assignment );
	}

	@SPI(IMPLEMENT)
	protected void renderSetAssignment(@Nonnull Assignment assignment) {
		final var assignable = assignment.getAssignable();
		final var columnReferences = assignable.getColumnReferences();
		final var assignedValue = assignment.getAssignedValue();
		if ( columnReferences.size() == 1 ) {
			renderAssignmentColumn( columnReferences.get( 0 ) );
			appendSql( '=' );
			final var sqlTuple = getSqlTuple( assignedValue );
			if ( sqlTuple != null ) {
				assert sqlTuple.getExpressions().size() == 1;
				renderAssignmentValue( assignable, columnReferences.get( 0 ), sqlTuple.getExpressions().get( 0 ) );
			}
			else {
				renderAssignmentValue( assignable, columnReferences.get( 0 ), assignedValue );
			}
		}
		else if ( assignedValue instanceof SelectStatement ) {
			char separator = OPEN_PARENTHESIS;
			for ( var columnReference : columnReferences ) {
				appendSql( separator );
				renderAssignmentColumn( columnReference );
				separator = COMMA_SEPARATOR_CHAR;
			}
			appendSql( ")=" );
			renderAssignmentValue( assignable, null, assignedValue );
		}
		else if ( assignedValue instanceof SqlTupleContainer sqlTuple ) {
			final var expressions = sqlTuple.getSqlTuple().getExpressions();
			renderAssignmentColumn( columnReferences.get( 0 ) );
			appendSql( '=' );
			renderAssignmentValue( assignable, columnReferences.get( 0 ), expressions.get( 0 ) );
			for ( int i = 1; i < columnReferences.size(); i++ ) {
				appendSql( ',' );
				renderAssignmentColumn( columnReferences.get( i ) );
				appendSql( '=' );
				renderAssignmentValue( assignable, columnReferences.get( i ), expressions.get( i ) );
			}
		}
		else {
			throw new AssertionFailure( "Unrecognized assigned value" );
		}
	}

	@SPI(IMPLEMENT)
	protected void renderAssignmentColumn(ColumnReference column) {
		column.appendColumnForWrite( this, null );
	}

	@Incubating(since = "8.0")
	@SPI(IMPLEMENT)
	protected void renderAssignmentValue(
			Assignable assignable,
			@Nullable ColumnReference columnReference,
			Expression expression) {
		if ( columnReference != null ) {
			renderDirectColumnValue( transformWrite( columnReference, expression ) );
		}
		else if ( hasValueTransformer( assignable.getColumnReferences() ) ) {
			final var tuple = getSqlTuple( expression );
			if ( tuple == null ) {
				throw new UnsupportedOperationException( "A tuple assignment to transformed columns requires individual value expressions" );
			}
			final List<Expression> values = new ArrayList<>();
			for ( int i = 0; i < tuple.getExpressions().size(); i++ ) {
				values.add( transformWrite( assignable.getColumnReferences().get( i ), tuple.getExpressions().get( i ) ) );
			}
			new SqlTuple( values, tuple.getExpressionType() ).accept( this );
		}
		else {
			renderDirectColumnValue( expression );
		}
	}

	protected final void renderSetAssignmentEmulateJoin(Assignment assignment, UpdateStatement statement) {
		final String targetAlias = setAssignmentJoinEmulationTargetAlias;
		if ( targetAlias == null ) {
			throw new IllegalStateException(
					"Correlated set-assignment rendering requires a target-aliased scalar-subquery plan"
			);
		}
		final var columnReferences = assignment.getAssignable().getColumnReferences();
		final Expression valueExpression;
		if ( columnReferences.size() == 1 ) {
			renderAssignmentColumn( columnReferences.get( 0 ) );
			appendSql( '=' );
			final var assignedValue = assignment.getAssignedValue();
			final var sqlTuple = getSqlTuple( assignedValue );
			if ( sqlTuple != null ) {
				assert sqlTuple.getExpressions().size() == 1;
				valueExpression = sqlTuple.getExpressions().get( 0 );
			}
			else {
				valueExpression = assignedValue;
			}
		}
		else {
			char separator = OPEN_PARENTHESIS;
			for ( var columnReference : columnReferences ) {
				appendSql( separator );
				renderAssignmentColumn( columnReference );
				separator = COMMA_SEPARATOR_CHAR;
			}
			appendSql( ")=" );
			valueExpression = assignment.getAssignedValue();
		}

		final var querySpec = new QuerySpec( false, 1 );
		final var dmlTargetTableGroup = statement.getFromClause().getRoots().get( 0 );
		assert dmlTargetTableGroup.getPrimaryTableReference() == statement.getTargetTable();
		for ( var root : statement.getFromClause().getRoots() ) {
			querySpec.getFromClause().addRoot( root );
		}
		querySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( valueExpression ) );
		querySpec.applyPredicate(
				createRowMatchingPredicate(
						statement.getMutationTarget(),
						dmlTargetTableGroup,
						targetAlias,
						dmlTargetTableGroup.getPrimaryTableReference().getIdentificationVariable()
				)
		);
		new SelectStatement( querySpec ).accept( this );
	}

	protected boolean isStruct(JdbcMappingContainer expressionType) {
		if ( expressionType instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			final var embeddableMappingType = embeddableValuedModelPart.getEmbeddableTypeDescriptor();
			final var aggregateMapping = embeddableMappingType.getAggregateMapping();
			return aggregateMapping != null
				&& aggregateMapping.getJdbcMapping().getJdbcType()
						.getDefaultSqlTypeCode() == SqlTypes.STRUCT;
		}
		else if ( expressionType instanceof BasicValuedMapping basicValuedMapping ) {
			return basicValuedMapping.getJdbcMapping().getJdbcType().getDefaultSqlTypeCode() == SqlTypes.STRUCT;
		}
		return false;
	}

	@SPI(USE)
	protected static boolean isLob(JdbcMappingContainer expressionType) {
		return expressionType != null && expressionType.getJdbcTypeCount() == 1 && switch ( expressionType.getSingleJdbcMapping().getJdbcType().getDdlTypeCode() ) {
			case SqlTypes.LONG32NVARCHAR,
					SqlTypes.LONG32VARCHAR,
					SqlTypes.LONGNVARCHAR,
					SqlTypes.LONGVARCHAR,
					SqlTypes.LONG32VARBINARY,
					SqlTypes.LONGVARBINARY,
					SqlTypes.CLOB,
					SqlTypes.NCLOB,
					SqlTypes.BLOB -> true;
			default -> false;
		};
	}

	/// Supplies the strategy which selects insert-conflict rendering plans.
	///
	/// Override this hook when the database's native or emulated conflict syntax
	/// differs from [StandardInsertConflictRenderingSupport#CONSTRAINT_VIOLATION].
	/// The returned support must be non-null and must not retain supplied
	/// requests or translator state.
	@SPI({ IMPLEMENT, SUPPLY })
	protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
		return StandardInsertConflictRenderingSupport.CONSTRAINT_VIOLATION;
	}

	private InsertConflictRenderingPlan determineInsertConflictPlan(InsertSelectStatement statement) {
		final var conflictClause = statement.getConflictClause();
		final var action = conflictClause == null
				? InsertConflictAction.NONE
				: conflictClause.isDoNothing() ? InsertConflictAction.DO_NOTHING : InsertConflictAction.DO_UPDATE;
		final var request = new InsertConflictRenderingRequestImpl(
				action,
				conflictClause == null ? null : conflictClause.getConstraintName(),
				conflictClause != null && !conflictClause.getConstraintColumnNames().isEmpty(),
				conflictClause == null ? null : conflictClause.getPredicate()
		);
		final var support = getInsertConflictRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Insert-conflict rendering support must not be null" );
		}
		final var plan = support.determinePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Insert-conflict rendering plan must not be null" );
		}
		validateInsertConflictPlan( request, plan );
		return plan;
	}

	private static void validateInsertConflictPlan(
			InsertConflictRenderingRequest request,
			InsertConflictRenderingPlan plan) {
		if ( plan instanceof InsertConflictRenderingPlan.None ) {
			if ( request.action() != InsertConflictAction.NONE ) {
				throw new IllegalQueryOperationException( "A None insert-conflict plan cannot discard a conflict clause" );
			}
		}
		else if ( plan instanceof InsertConflictRenderingPlan.ConstraintViolation ) {
			if ( request.action() != InsertConflictAction.DO_NOTHING ) {
				throw new IllegalQueryOperationException(
						"Constraint-violation conflict handling requires a do-nothing action"
				);
			}
			if ( request.hasConstraintColumns() ) {
				throw new IllegalQueryOperationException(
						"Constraint-violation conflict handling does not support constraint column names"
				);
			}
			if ( request.predicate() != null ) {
				throw new IllegalQueryOperationException(
						"Constraint-violation conflict handling does not support a predicate"
				);
			}
		}
		else if ( plan instanceof InsertConflictRenderingPlan.Standard ) {
			if ( request.action() == InsertConflictAction.NONE ) {
				throw new IllegalQueryOperationException( "A standard conflict plan requires a conflict clause" );
			}
		}
		else if ( plan instanceof InsertConflictRenderingPlan.OnDuplicateKey ) {
			if ( request.action() == InsertConflictAction.NONE ) {
				throw new IllegalQueryOperationException( "An on-duplicate-key plan requires a conflict clause" );
			}
			if ( request.constraintName() != null ) {
				throw new IllegalQueryOperationException( "On-duplicate-key conflict handling does not support a constraint name" );
			}
			if ( request.action() == InsertConflictAction.DO_NOTHING && request.predicate() != null ) {
				throw new IllegalQueryOperationException( "A do-nothing conflict action does not support a predicate" );
			}
		}
		else if ( plan instanceof InsertConflictRenderingPlan.Merge ) {
			if ( request.action() == InsertConflictAction.DO_NOTHING ) {
				if ( !request.hasConstraintColumns() ){
					throw new IllegalQueryOperationException(
							"A merge conflict plan requires constraint columns for the do-nothing action" );
				}
			}
			else if ( request.action() != InsertConflictAction.DO_UPDATE ) {
				throw new IllegalQueryOperationException( "A merge conflict plan requires a do-nothing action with constraint columns or do-update action" );
			}
			if ( request.constraintName() != null ) {
				throw new IllegalQueryOperationException( "Merge conflict handling does not support a constraint name" );
			}
		}
	}

	/// Renders the insert body in caller context, after conflict-plan validation
	/// and CTE visitation, inside final returning orchestration. No INSERT scope
	/// surrounds the complete body. Arguments are borrowed; do not retain or
	/// mutate them. Override to replace grammar or call `super` once to decorate
	/// the standard target/source/conflict or MERGE path. Preserve binders and
	/// affected tables; do not append returning output here.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderInsertStatement(
			InsertSelectStatement statement,
			InsertConflictRenderingPlan conflictPlan) {
		if ( conflictPlan instanceof InsertConflictRenderingPlan.Merge merge ) {
			renderInsertStatementAsMerge( statement );
			if ( merge.terminateStatement() ) {
				appendSql( ';' );
			}
			return;
		}

		renderInsertTarget( statement );
		renderInsertOutput( statement );
		renderInsertSource( statement, conflictPlan );
		renderConflictClause( statement, conflictPlan );
	}

	/// Whether this insert is rendered as a call returning its row count.
	@SPI(IMPLEMENT)
	protected boolean usesInsertRowCountParameter(InsertSelectStatement statement) {
		return false;
	}

	/// Render the query of a cursor with generated column names c0, c1, and so on.
	@SPI(USE)
	protected final void renderCursorQuery(QuerySpec query) {
		final int firstBinder = parameterBinders.size();
		final boolean previous = needsSelectAliases;
		try {
			needsSelectAliases = true;
			query.accept( this );
			for ( int i = firstBinder; i < parameterBinders.size(); i++ ) {
				parameterBinders.set( i, parameterBinders.get( i ).withParameterContext( ParameterContext.CURSOR_QUERY ) );
			}
		}
		finally {
			needsSelectAliases = previous;
		}
	}

	/// Stage a row from a cursor rendered using [#renderCursorQuery].
	/// Apply the same target column transformations as an ordinary INSERT SELECT.
	@SPI(USE)
	protected final void renderCursorInsert(InsertSelectStatement statement, String rowVariable) {
		renderInsertTarget( statement );
		appendSql( "values (" );
		renderInsertProjection( statement.getTargetColumns(), rowVariable );
		appendSql( ')' );
	}

	private void renderInsertProjection(List<ColumnReference> columns, String qualifier) {
		for ( int i = 0; i < columns.size(); i++ ) {
			if ( i > 0 ) {
				appendSql( ',' );
			}
			final var column = columns.get( i );
			final var value = new ColumnReference( qualifier, "c" + i, false, null, column.getJdbcMapping() );
			transformWrite( column, value ).accept( this );
		}
	}

	/// Render the optional OUTPUT INTO clause between the target and source.
	@SPI(IMPLEMENT)
	protected void renderInsertOutput(InsertSelectStatement statement) {
		if ( statement.getOutput() != null ) {
			throw new UnsupportedOperationException( "INSERT with OUTPUT INTO is not supported" );
		}
	}

	/// Renders the insert command, target and target columns inside INSERT,
	/// including affected-table registration. Does not render source or returning
	/// output. The statement is borrowed and remains unchanged.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderInsertTarget(InsertSelectStatement statement) {
		withClause( Clause.INSERT, () -> {
			renderInsertCommand();
			renderInsertDestination( statement );
		} );
	}

	/// The target table and column list shared by INSERT and OUTPUT INTO.
	@SPI(USE)
	protected final void renderInsertDestination(InsertSelectStatement statement) {
		renderDmlTargetTableExpression( statement.getTargetTable() );
		renderInsertTargetColumnList( statement.getTargetColumns() );
		appendSql( WHITESPACE );
	}

	private void renderInsertCommand() {
		appendSql( "insert into " );
	}

	private void renderInsertTargetColumnList(List<ColumnReference> targetColumns) {
		char separator = OPEN_PARENTHESIS;
		for ( var targetColumn : targetColumns ) {
			appendSql( separator );
			appendSql( targetColumn.getColumnExpression() );
			separator = COMMA_SEPARATOR_CHAR;
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	protected boolean isIntegerDivisionEmulationRequired(BinaryArithmeticExpression expression) {
		return expression.getOperator() == DIVIDE_PORTABLE
			&& jdbcType( expression.getLeftHandOperand() ).isInteger()
			&& jdbcType( expression.getRightHandOperand() ).isInteger();
	}

	private JdbcType jdbcType(Expression expression) {
		return expression.getExpressionType().getSingleJdbcMapping().getJdbcType();
	}

	/// Renders the source of a borrowed insert under an already validated conflict
	/// plan, preserving source clause/mode scopes and proposed-row aliases.
	/// Does not select plans, render the target or emit returning output.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderInsertSource(
			InsertSelectStatement statement,
			InsertConflictRenderingPlan conflictPlan) {
		if ( hasValueTransformer( statement.getTargetColumns() ) ) {
			renderTransformedInsertSource( statement );
			return;
		}
		if ( statement.getSourceSelectStatement() != null ) {
			if ( conflictPlan instanceof InsertConflictRenderingPlan.OnDuplicateKey onDuplicateKey
					&& onDuplicateKey.valuesRowReferenceStyle() != ValuesRowReferenceStyle.IMPLICIT_EXCLUDED ) {
				renderInsertSelectSourceWithProposedRowAlias( statement );
			}
			else {
				statement.getSourceSelectStatement().accept( this );
			}
		}
		else {
			visitValuesList( statement.getValuesList() );
			if ( conflictPlan instanceof InsertConflictRenderingPlan.OnDuplicateKey onDuplicateKey
					&& onDuplicateKey.valuesRowReferenceStyle() == ValuesRowReferenceStyle.ROW_ALIAS ) {
				renderProposedRowAlias( statement.getTargetColumns() );
			}
		}
	}

	private void renderTransformedInsertSource(InsertSelectStatement statement) {
		final var columns = statement.getTargetColumns();
		if ( statement.getSourceSelectStatement() == null ) {
			final var values = new ArrayList<Values>( statement.getValuesList().size() );
			for ( var row : statement.getValuesList() ) {
				final var expressions = new ArrayList<Expression>( columns.size() );
				for ( int i = 0; i < columns.size(); i++ ) {
					expressions.add( transformWrite( columns.get( i ), row.getExpressions().get( i ) ) );
				}
				values.add( new Values( expressions ) );
			}
			visitValuesList( values );
		}
		else {
			// Apply the write transformation after DISTINCT, grouping, and set operations.
			final var aliases = new ArrayList<String>( columns.size() );
			for ( int i = 0; i < columns.size(); i++ ) {
				aliases.add( "c" + i );
			}
			appendSql( "select " );
			renderInsertProjection( columns, "src_" );
			appendSql( " from " );
			renderQueryPartTableReferenceWithSelectListAliases(
					new QueryPartTableReference(
							new SelectStatement( statement.getSourceSelectStatement() ),
							"src_",
							aliases,
							false,
							sessionFactory
					)
			);
		}
	}

	private static boolean hasValueTransformer(List<ColumnReference> columns) {
		for ( var column : columns ) {
			if ( column.getValueTransformer() != null ) {
				return true;
			}
		}
		return false;
	}

	private static Expression transformWrite(ColumnReference column, Expression value) {
		final var transformer = column.getValueTransformer();
		if ( transformer instanceof OpaqueColumnValueTransformer opaque ) {
			throw new SemanticException( "Cannot assign " + opaque.getValueDescription() + " in bulk DML" );
		}
		return transformer instanceof SqlColumnValueTransformer sql ? sql.write( value ) : value;
	}

	private void renderInsertSelectSourceWithProposedRowAlias(InsertSelectStatement statement) {
		final var targetColumns = statement.getTargetColumns();
		final var columnNames = new ArrayList<String>( targetColumns.size() );
		for ( var targetColumn : targetColumns ) {
			columnNames.add( targetColumn.getColumnExpression() );
		}
		appendSql( "select * from " );
		renderQueryPartTableReferenceWithSelectListAliases(
				new QueryPartTableReference(
						new SelectStatement( statement.getSourceSelectStatement() ),
						"excluded",
						columnNames,
						false,
						sessionFactory
				)
		);
	}

	private void renderProposedRowAlias(List<ColumnReference> targetColumns) {
		appendSql( " as excluded" );
		renderInsertTargetColumnList( targetColumns );
	}

	protected final void renderInsertStatementAsMerge(InsertSelectStatement statement) {
		final var conflictClause = statement.getConflictClause();
		assert conflictClause != null;
		final String constraintName = conflictClause.getConstraintName();
		if ( constraintName != null ) {
			throw new IllegalQueryOperationException( "Dialect does not support constraint name in conflict clause" );
		}

		appendSql( "merge into " );
		withClause( Clause.MERGE, () ->
				renderNamedTableReference( statement.getTargetTable(), LockMode.NONE ) );
		appendSql(" using " );

		final var targetColumnReferences = statement.getTargetColumns();
		final var columnNames = new ArrayList<String>( targetColumnReferences.size() );
		for ( var targetColumnReference : targetColumnReferences ) {
			columnNames.add( targetColumnReference.getColumnExpression() );
		}

		final DerivedTableReference derivedTableReference;
		if ( statement.getSourceSelectStatement() != null ) {
			derivedTableReference = new QueryPartTableReference(
					new SelectStatement( statement.getSourceSelectStatement() ),
					"excluded",
					columnNames,
					false,
					sessionFactory
			);
		}
		else {
			derivedTableReference = new ValuesTableReference(
					statement.getValuesList(),
					"excluded",
					columnNames,
					sessionFactory
			);
		}
		clauseStack.push( Clause.FROM );
		try {
			derivedTableReference.accept( this );
			appendSql( " on (" );

			String separator = "";
			for ( String constraintColumnName : conflictClause.getConstraintColumnNames() ) {
				appendSql( separator );
				appendSql( statement.getTargetTable().getIdentificationVariable() );
				appendSql( '.' );
				appendSql( constraintColumnName );
				appendSql( "=excluded." );
				appendSql( constraintColumnName );
				separator = " and ";
			}
			appendSql( ')' );

			final var assignments = conflictClause.getAssignments();
			if ( !assignments.isEmpty() ) {
				appendSql( " when matched" );
				renderMergeUpdateClause( assignments, conflictClause.getPredicate() );
			}

			appendSql( " when not matched then insert " );
			char separatorChar = OPEN_PARENTHESIS;
			for ( var targetColumnReference : targetColumnReferences ) {
				appendSql( separatorChar );
				appendSql( targetColumnReference.getColumnExpression() );
				separatorChar = COMMA_SEPARATOR_CHAR;
			}
		}
		finally {
			clauseStack.pop();
		}

		clauseStack.push( Clause.VALUES );
		try {
			appendSql( ") values " );
			char separatorChar = OPEN_PARENTHESIS;
			for ( var targetColumnReference : targetColumnReferences ) {
				appendSql( separatorChar );
				appendSql( "excluded." );
				appendSql( targetColumnReference.getColumnExpression() );
				separatorChar = COMMA_SEPARATOR_CHAR;
			}
		}
		finally {
			clauseStack.pop();
		}

		appendSql( ')' );

	}

	protected final void renderUpdateStatementAsMerge(UpdateStatement statement) {
		appendSql( "merge into " );
		clauseStack.push( Clause.MERGE );
		appendSql( statement.getTargetTable().getTableExpression() );
		registerAffectedTable( statement.getTargetTable() );
		appendSql( " as t" );
		clauseStack.pop();

		final var inlineView = updateSourceAsSubquery( statement, false );
		appendSql( " using " );
		clauseStack.push( Clause.FROM );
		visitQueryPartTableReference( inlineView );
		clauseStack.pop();
		appendSql( " on " );
		final var dmlTargetTableGroup = statement.getFromClause().getRoots().get( 0 );
		assert dmlTargetTableGroup.getPrimaryTableReference() == statement.getTargetTable();
		final var entityMappingType = dmlTargetTableGroup.getModelPart().asEntityMappingType();
		final var rowIdMapping = entityMappingType == null ? null : entityMappingType.getRowIdMapping();
		final String rowIdExpression = dialect.getRowIdSupport().resolveExpression( null );
		if ( rowIdMapping != null ) {
			appendSql( "t." );
			appendSql( rowIdMapping.getSelectionExpression() );
			appendSql( "=s.c" );
			appendSql( inlineView.getColumnNames().size() - 1 );
		}
		else if ( rowIdExpression == null ) {
			createRowMatchingPredicate( statement.getMutationTarget(), dmlTargetTableGroup, "t", "s" ).accept( this );
		}
		else {
			appendSql( "t." );
			appendSql( rowIdExpression );
			appendSql( "=s.c" );
			appendSql( inlineView.getColumnNames().size() - 1 );
		}
		appendSql( " when matched then update set" );
		char separator = ' ';
		int column = 0;
		for ( var assignment : statement.getAssignments() ) {
			final var columnReferences = assignment.getAssignable().getColumnReferences();
			for ( int j = 0; j < columnReferences.size(); j++ ) {
				appendSql( separator );
				columnReferences.get( j ).appendColumnForWrite( this, "t" );
				appendSql( "=s.c" );
				appendSql( column++ );
				separator = ',';
			}
		}

	}

	private QueryPartTableReference updateSourceAsSubquery(UpdateStatement statement, boolean correlated) {
		final var inlineView = new QuerySpec( !correlated );
		final var selectClause = inlineView.getSelectClause();
		final var assignments = statement.getAssignments();
		final var columnNames = new ArrayList<String>( assignments.size() );
		for ( var assignment : assignments ) {
			final var columnReferences = assignment.getAssignable().getColumnReferences();
			final var assignedValue = assignment.getAssignedValue();
			if ( columnReferences.size() == 1 ) {
				selectClause.addSqlSelection( new SqlSelectionImpl( transformWrite( columnReferences.get( 0 ), assignedValue ) ) );
				columnNames.add( "c" + columnNames.size() );
			}
			else if ( assignedValue instanceof SqlTuple sqlTuple ) {
				final var expressions = sqlTuple.getExpressions();
				for ( int i = 0; i < columnReferences.size(); i++ ) {
					selectClause.addSqlSelection( new SqlSelectionImpl( transformWrite( columnReferences.get( i ), expressions.get( i ) ) ) );
					columnNames.add( "c" + columnNames.size() );
				}
			}
			else {
				throw new IllegalQueryOperationException( "Unsupported tuple assignment in update query with joins." );
			}
		}
		if ( !correlated ) {
			final var dmlTargetTableGroup = statement.getFromClause().getRoots().get( 0 );
			assert dmlTargetTableGroup.getPrimaryTableReference() == statement.getTargetTable();
			final var entityMappingType = dmlTargetTableGroup.getModelPart().asEntityMappingType();
			final var rowIdMapping =
					entityMappingType == null ? null : entityMappingType.getRowIdMapping();
			final String rowIdExpression = dialect.getRowIdSupport().resolveExpression( null );
			if ( rowIdMapping != null ) {
				selectClause.addSqlSelection( new SqlSelectionImpl(
						new ColumnReference( statement.getTargetTable(), rowIdMapping )
				) );
				columnNames.add( "c" + columnNames.size() );
			}
			else if ( rowIdExpression == null ) {
				final var identifierTableMapping = statement.getMutationTarget().getIdentifierTableMapping();
				identifierTableMapping.getKeyDetails().forEachSelectable( 0,
						(selectionIndex, selectableMapping) -> {
							selectClause.addSqlSelection( new SqlSelectionImpl(
									new ColumnReference( statement.getTargetTable(), selectableMapping )
							) );
							columnNames.add( selectableMapping.getSelectionExpression() );
						}
				);
			}
			else {
				selectClause.addSqlSelection( new SqlSelectionImpl(
						new ColumnReference(
								statement.getTargetTable(),
								rowIdExpression,
								sessionFactory.getTypeConfiguration().getBasicTypeRegistry()
										.resolve( Object.class, dialect.getRowIdSupport().sqlTypeCode() )
						)
				) );
				columnNames.add( "c" + columnNames.size() );
			}
		}

		if ( correlated ) {
			for ( var root : statement.getFromClause().getRoots() ) {
				if ( statement.getTargetTable() == root.getPrimaryTableReference() ) {
					final var dmlTargetTableGroup = new StandardTableGroup(
							true,
							new NavigablePath( "dual" ),
							null,
							null,
							new NamedTableReference( getSingleRowTableExpression(), "d_" ),
							null,
							sessionFactory
					);
					inlineView.getFromClause().addRoot( dmlTargetTableGroup );
					dmlTargetTableGroup.getTableReferenceJoins().addAll( root.getTableReferenceJoins() );
					for ( var tableGroupJoin : root.getTableGroupJoins() ) {
						dmlTargetTableGroup.addTableGroupJoin( tableGroupJoin );
					}
					for ( var tableGroupJoin : root.getNestedTableGroupJoins() ) {
						dmlTargetTableGroup.addNestedTableGroupJoin( tableGroupJoin );
					}
				}
				else {
					inlineView.getFromClause().addRoot( root );
				}
			}
		}
		else {
			for ( var root : statement.getFromClause().getRoots() ) {
				inlineView.getFromClause().addRoot( root );
			}
		}
		inlineView.applyPredicate( statement.getRestriction() );

		return new QueryPartTableReference(
				new SelectStatement( inlineView ),
				"s",
				columnNames,
				false,
				getSessionFactory()
		);
	}

	protected final void renderUpdateStatementAsInlineView(UpdateStatement statement) {
		appendSql( "update " );
		final var clauseStack = getClauseStack();
		try {
			clauseStack.push( Clause.UPDATE );
			final var inlineView = updateSourceAsInlineView( statement );
			visitQueryPartTableReference( inlineView );
			appendSql( " set" );
			char separator = ' ';
			for ( int i = 0; i < inlineView.getColumnNames().size(); i += 2 ) {
				appendSql( separator );
				appendSql( "t.c" );
				appendSql( i );
				appendSql( "=t.c" );
				appendSql( i + 1 );
				separator = ',';
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	protected final void renderUpdateStatementAsTupleSet(UpdateStatement statement) {
		visitUpdateClause( statement );
		appendSql( " set " );
		char separator = '(';
		try {
			clauseStack.push( Clause.SET );
			for ( var assignment : statement.getAssignments() ) {
				final var columnReferences = assignment.getAssignable().getColumnReferences();
				for ( var columnReference : columnReferences ) {
					appendSql( separator );
					separator = COMMA_SEPARATOR_CHAR;
					columnReference.appendColumnForWrite( this, null );
				}
			}
			appendSql( ")=" );
			updateSourceAsSubquery( statement, true ).getStatement().accept( this );
		}
		finally {
			clauseStack.pop();
		}

		visitWhereClause( determineWhereClauseRestrictionWithJoinEmulation( statement ) );
	}

	private QueryPartTableReference updateSourceAsInlineView(UpdateStatement statement) {
		final var inlineView = new QuerySpec( true );
		final var selectClause = inlineView.getSelectClause();
		final var assignments = statement.getAssignments();
		final var columnNames = new ArrayList<String>( assignments.size() );
		for ( var assignment : assignments ) {
			final var columnReferences = assignment.getAssignable().getColumnReferences();
			final var assignedValue = assignment.getAssignedValue();
			// The view projects the stored value of the target column, and the
			// transformed value assigned to it
			if ( columnReferences.size() == 1 ) {
				final var columnReference = columnReferences.get( 0 );
				selectClause.addSqlSelection( new SqlSelectionImpl( columnReference.withoutValueTransformer() ) );
				selectClause.addSqlSelection( new SqlSelectionImpl( transformWrite( columnReference, assignedValue ) ) );
				columnNames.add( "c" + columnNames.size() );
				columnNames.add( "c" + columnNames.size() );
			}
			else if ( assignedValue instanceof SqlTuple tuple ) {
				final var expressions = tuple.getExpressions();
				for ( int i = 0; i < columnReferences.size(); i++ ) {
					final var columnReference = columnReferences.get( i );
					selectClause.addSqlSelection( new SqlSelectionImpl( columnReference.withoutValueTransformer() ) );
					selectClause.addSqlSelection( new SqlSelectionImpl( transformWrite( columnReference, expressions.get( i ) ) ) );
					columnNames.add( "c" + columnNames.size() );
					columnNames.add( "c" + columnNames.size() );
				}
			}
			else {
				throw new IllegalQueryOperationException( "Unsupported tuple assignment in update query with joins." );
			}
		}
		for ( var root : statement.getFromClause().getRoots() ) {
			inlineView.getFromClause().addRoot( root );
		}
		inlineView.applyPredicate( statement.getRestriction() );

		return new QueryPartTableReference(
				new SelectStatement( inlineView ),
				"t",
				columnNames,
				false,
				getSessionFactory()
		);
	}

	@SPI(IMPLEMENT)
	protected void renderMergeUpdateClause(List<Assignment> assignments, Predicate wherePredicate) {
		if ( wherePredicate != null ) {
			appendSql( " and " );
			withClause( Clause.WHERE, () -> wherePredicate.accept( this ) );
		}
		appendSql( " then update" );
		renderSetClause( assignments );
	}

	protected final void visitValuesList(List<Values> valuesList) {
		if ( dialect.getValuesListSupport().supportsInsert( valuesList.size() ) ) {
			// The elements of the values clause of an insert statement are direct column values
			renderValuesListStandard( valuesList, true );
		}
		else if ( !supportsUnionInInsertTopLevelSelect() ) {
			appendSql( "select * from (" );
			renderValuesListAsSelectUnion( valuesList );
			appendSql( ')' );
		}
		else {
			renderValuesListAsSelectUnion( valuesList );
		}
	}

	/// Does the given query lock a root which it reads from a derived table whose
	/// rows a locking clause can't lock?
	private boolean locksRootOfUnlockableDerivedTable(@Nonnull QuerySpec querySpec) {
		final var rootPathsForLocking = querySpec.getRootPathsForLocking();
		if ( rootPathsForLocking != null ) {
			final var lockingMetadata = dialect.getLockingSupport().getMetadata();
			for ( var root : querySpec.getFromClause().getRoots() ) {
				if ( root instanceof QueryPartTableGroup derivedTable
						&& rootPathsForLocking.contains( root.getNavigablePath() ) ) {
					final var queryPart = derivedTable.getPrimaryTableReference().getQueryPart();
					if ( numbersRows( queryPart )
							|| queryPart.hasOffsetOrFetchClause() && !lockingMetadata.canLockRowsOfLimitedDerivedTable() ) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean numbersRows(@Nonnull QueryPart queryPart) {
		if ( queryPart instanceof QuerySpec querySpec ) {
			for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
				if ( selection.getExpression() instanceof Over<?> ) {
					return true;
				}
			}
		}
		return false;
	}

	@Incubating(since = "8.0")
	@SPI(IMPLEMENT)
	protected boolean supportsUnionInInsertTopLevelSelect() {
		// Most databases do
		return true;
	}

	protected final void renderValuesListStandard(List<Values> valuesList) {
		renderValuesListStandard( valuesList, false );
	}

	private void renderValuesListStandard(List<Values> valuesList, boolean directColumnValues) {
		appendSql("values");
		final var clauseStack = getClauseStack();
		try {
			clauseStack.push( Clause.VALUES );
			for ( int i = 0; i < valuesList.size(); i++ ) {
				if ( i != 0 ) {
					appendSql( COMMA_SEPARATOR_CHAR );
				}
				appendSql( " (" );
				final var expressions = valuesList.get( i ).getExpressions();
				for ( int j = 0; j < expressions.size(); j++ ) {
					if ( j != 0 ) {
						appendSql( COMMA_SEPARATOR_CHAR );
					}
					if ( directColumnValues ) {
						renderDirectColumnValue( expressions.get( j ) );
					}
					else {
						expressions.get( j ).accept( this );
					}
				}
				appendSql( ')' );
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	protected final void renderValuesListAsSelectUnion(List<Values> valuesList) {
		String separator = "";
		final var clauseStack = getClauseStack();
		try {
			clauseStack.push( Clause.VALUES );
			for ( int i = 0; i < valuesList.size(); i++ ) {
				appendSql( separator );
				renderExpressionsAsSubquery( valuesList.get( i ).getExpressions() );
				separator = " union all ";
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	protected final LockingClauseStrategy getLockingClauseStrategy() {
		return lockingClauseStrategy;
	}

	/// Whether a pessimistic lock was requested for this translation.
	protected final boolean needsLocking() {
		return lockOptions != null && lockOptions.getLockMode().isPessimistic();
	}

	/// Whether locking for the current locking target is rendered in the SQL:
	/// a pessimistic lock was requested and the decision recorded for the
	/// target is [LockStrategy#CLAUSE]. Answers `false` until that target has
	/// been rendered.
	protected final boolean isLockingRendered() {
		return needsLocking() && lockingDecision == LockStrategy.CLAUSE;
	}

	/// The decision for the locking target, resolved at most once per target.
	/// Rendering and plan finalization both read it, so they cannot disagree
	/// about whether locking is rendered, applied by follow-on locking or
	/// skipped.
	private LockStrategy resolveLockingDecision() {
		if ( lockingDecision == null ) {
			lockingDecision = determineLockingStrategy( lockingTarget, lockOptions.getFollowOnStrategy() );
		}
		return lockingDecision;
	}

	/// Whether the locking clause should be rendered for the given query spec,
	/// which is the locking target. Return `false` when the translator renders
	/// locking for it some other way, or not at all.
	protected boolean shouldRenderForUpdateClause(QuerySpec querySpec) {
		return true;
	}

	private void renderMutationLockingHint(@Nullable QueryPart source) {
		if ( source instanceof QuerySpec query && query.getMutationLock() != null ) {
			appendSql( dialect.getLockingSupport().getMutationLockingHint( query.getMutationLock().kind() ) );
		}
	}

	private void renderMutationLock(QuerySpec.MutationLock lock) {
		final var target = lock.target();
		final List<LockingClauseRequest.Target> targets = new ArrayList<>();
		if ( !lock.columns().isEmpty() ) {
			for ( var column : lock.columns() ) {
				targets.add( new LockingClauseRequest.ColumnTarget( column.getQualifier(), column.getColumnExpression() ) );
			}
		}
		else {
			final var primary = target.getPrimaryTableReference();
			targets.add( new LockingClauseRequest.TableTarget( primary.getIdentificationVariable() ) );
			for ( var join : target.getTableReferenceJoins() ) {
				if ( join.getJoinType() == SqlAstJoinType.INNER ) {
					final var table = join.getJoinedTableReference();
					targets.add( new LockingClauseRequest.TableTarget( table.getIdentificationVariable() ) );
				}
			}
		}
		final var renderer = dialect.getLockingSupport().getMutationLockingClauseRenderer( lock.kind() );
		appendSql( renderer.render( new LockingClauseRequest( PessimisticLockKind.UPDATE, Timeouts.WAIT_FOREVER, targets ) ) );
	}

	protected final void renderForUpdateClause(QuerySpec querySpec) {
		final var mutationLock = querySpec.getMutationLock();
		if ( mutationLock != null ) {
			renderMutationLock( mutationLock );
			return;
		}
		if ( querySpec != lockingTarget ) {
			// this check is intended to help with Oracle, though
			// really any dialect translator could leverage this
			return;
		}
		if ( !shouldRenderForUpdateClause( querySpec ) || !needsLocking() ) {
			return;
		}
		if ( lockingClauseStrategy == null ) {
			// the target was not rendered through the standard path, e.g. a translator
			// rendered a wrapper in its place; nothing was registered for locking
			lockingClauseStrategy = dialect.getLockingClauseStrategy( querySpec, lockOptions );
		}
		switch ( resolveLockingDecision() ) {
			case CLAUSE -> lockingClauseStrategy.render( this );
			case FOLLOW_ON -> {
				if ( !querySpec.isRoot()
						&& !( getSqlAst() instanceof SelectStatement select
								&& select.getQueryPart().isRoot()
								&& select.getQueryPart().getFirstQuerySpec() == querySpec ) ) {
					throw new UnsupportedOperationException( "Follow-on locking for subqueries is not supported" );
				}
			}
			case NONE -> {
				// nothing to do
			}
		}
	}

	protected final LockMode getEffectiveLockMode() {
		return queryPartStack.getCurrent() == null || lockOptions == null
				? LockMode.NONE
				: lockOptions.getLockMode();
	}

	/// @deprecated Ignores argument. Use [#getEffectiveLockMode()].
	@Deprecated(since = "8.0", forRemoval = true)
	protected final LockMode getEffectiveLockMode(String alias) {
		return getEffectiveLockMode();
	}

	/// @deprecated Ignores both arguments. Use [#getEffectiveLockMode()].
	@Deprecated(since = "8.0", forRemoval = true)
	protected final LockMode getEffectiveLockMode(String alias, boolean isRoot) {
		return getEffectiveLockMode();
	}

	protected final int getEffectiveLockTimeout(LockMode lockMode) {
		return getLockOptions() == null
				? Timeouts.WAIT_FOREVER_MILLI
				: switch ( lockMode ) {
					case UPGRADE_NOWAIT, PESSIMISTIC_FORCE_INCREMENT -> Timeouts.NO_WAIT_MILLI;
					case UPGRADE_SKIPLOCKED -> Timeouts.SKIP_LOCKED_MILLI;
					default -> getLockOptions().getTimeout().milliseconds();
				};
	}

	protected boolean hasAggregateFunctions(QuerySpec querySpec) {
		return AggregateFunctionChecker.hasAggregateFunctions( querySpec );
	}

	/// Selects how the lock requested for the locking target is applied: by a
	/// rendered locking clause, by follow-on locking, or not at all.
	///
	/// Invoked once each time a query spec becomes the locking target, and its
	/// answer is recorded for both rendering and plan finalization. For a target
	/// rendered through the standard path that is after the target's clauses
	/// are rendered and while it is still the current query part, so the
	/// FROM clause has been traversed and the enclosing query parts can be
	/// inspected. A target which is never rendered that way is asked about
	/// outside any query part.
	///
	/// Emits no SQL. May throw for a combination the requested follow-on
	/// setting disallows.
	protected LockStrategy determineLockingStrategy(
			QuerySpec querySpec,
			Locking.FollowOn followOnStrategy) {
		if ( followOnStrategy == Locking.FollowOn.FORCE ) {
			return LockStrategy.FOLLOW_ON;
		}
		// A locking clause cannot be combined with a set operation. This uses the
		// follow-on setting as requested: every branch of a set operation is
		// non-root, so it must precede the replacement below.
		else if ( isWithinQueryGroup() ) {
			if ( followOnStrategy == Locking.FollowOn.DISALLOW ) {
				throw new IllegalQueryOperationException( "Locking with set operators is not supported" );
			}
			return followOnStrategy == Locking.FollowOn.IGNORE
					? LockStrategy.NONE
					: LockStrategy.FOLLOW_ON;
		}
		else {
			if ( !querySpec.isRoot() ) {
				followOnStrategy = Locking.FollowOn.ALLOW;
			}

			var strategy = LockStrategy.CLAUSE;

			if ( !querySpec.getGroupByClauseExpressions().isEmpty() ) {
				switch ( followOnStrategy ) {
					case DISALLOW ->
							throw new IllegalQueryOperationException( "Locking with GROUP BY is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			if ( querySpec.getHavingClauseRestrictions() != null ) {
				switch ( followOnStrategy ) {
					case DISALLOW ->
							throw new IllegalQueryOperationException( "Locking with HAVING is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			if ( querySpec.getSelectClause().isDistinct() ) {
				switch ( followOnStrategy ) {
					case DISALLOW ->
							throw new IllegalQueryOperationException( "Locking with DISTINCT is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			final var lockingMetadata = dialect.getLockingSupport().getMetadata();
			if ( lockingClauseStrategy != null
					&& lockingClauseStrategy.containsJoins()
					&& !lockingMetadata.supportsInnerJoins() ) {
				switch ( followOnStrategy ) {
					case DISALLOW -> throw new IllegalQueryOperationException( "Locking with joins is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			final var outerJoinLocking = lockingMetadata.getOuterJoinLockingType();
			if ( lockingClauseStrategy != null
					&& lockingClauseStrategy.containsOuterJoins()
					&& ( outerJoinLocking == OuterJoinLockingType.UNSUPPORTED
						|| outerJoinLocking == OuterJoinLockingType.NON_NULL_TARGETS && !canLockNonNullTargets( querySpec ) ) ) {
				switch ( followOnStrategy ) {
					case DISALLOW -> throw new IllegalQueryOperationException(
							"Locking with OUTER joins is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			if ( hasAggregateFunctions( querySpec ) ) {
				switch ( followOnStrategy ) {
					case DISALLOW -> throw new IllegalQueryOperationException(
							"Locking with aggregate functions is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			if ( locksRootOfUnlockableDerivedTable( querySpec ) ) {
				switch ( followOnStrategy ) {
					case DISALLOW -> throw new IllegalQueryOperationException(
							"Locking the rows of a derived table which limits or numbers its rows is not supported" );
					case IGNORE -> {
						return LockStrategy.NONE;
					}
					default -> strategy = LockStrategy.FOLLOW_ON;
				}
			}

			return strategy;

		}
	}

	/// Clause rendering happens with an active statement stack, while plan
	/// finalization happens after it is popped. Retain one translation's decision
	/// so both phases assign the same owner to lock acquisition.
	private boolean canLockNonNullTargets(QuerySpec querySpec) {
		if ( querySpec != lockingTarget ) {
			return false;
		}
		if ( nonNullTargetsEligible == null ) {
			final var metadata = dialect.getLockingSupport().getMetadata();
			nonNullTargetsEligible = lockOptions != null
					&& getTranslationRequest().statement() instanceof SelectStatement statement
					&& NonNullLockTargetChecker.canApply(
							querySpec, statement,
							lockingClauseStrategy.getPathsToLock(),
							lockOptions.getLockScope(),
							lockOptions.getLockMode() == LockMode.PESSIMISTIC_READ
									? metadata.getReadRowLockStrategy()
									: metadata.getWriteRowLockStrategy(),
							hasLimit() );
		}
		return nonNullTargetsEligible;
	}

	/// Renders conflict grammar for a borrowed statement and validated plan,
	/// preserving CONFLICT, SET and predicate scopes. Does not reselect the plan
	/// or emit returning output. Neither argument may be retained or mutated.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderConflictClause(
			InsertSelectStatement statement,
			InsertConflictRenderingPlan conflictPlan) {
		if ( conflictPlan instanceof InsertConflictRenderingPlan.None
				|| conflictPlan instanceof InsertConflictRenderingPlan.ConstraintViolation ) {
			return;
		}
		final var conflictClause = statement.getConflictClause();
		assert conflictClause != null;
		if ( conflictPlan instanceof InsertConflictRenderingPlan.Standard ) {
			renderStandardConflictClause( conflictClause );
		}
		else if ( conflictPlan instanceof InsertConflictRenderingPlan.OnDuplicateKey onDuplicateKey ) {
			renderOnDuplicateKeyConflictClause( statement, conflictClause, onDuplicateKey );
		}
		else {
			throw new IllegalStateException( "Unsupported insert-conflict rendering plan: " + conflictPlan );
		}
	}

	protected final void renderStandardConflictClause(ConflictClause conflictClause) {
		clauseStack.push( Clause.CONFLICT );
		try {
			appendSql( " on conflict" );
			final String constraintName = conflictClause.getConstraintName();
			if ( constraintName != null ) {
				appendSql( " on constraint " );
				appendSql( constraintName );
			}
			else if ( !conflictClause.getConstraintColumnNames().isEmpty() ) {
				char separator = '(';
				for ( String columnName : conflictClause.getConstraintColumnNames() ) {
					appendSql( separator );
					appendSql( columnName );
					separator = ',';
				}
				appendSql( ')' );
			}
			final var assignments = conflictClause.getAssignments();
			if ( assignments.isEmpty() ) {
				appendSql( " do nothing" );
			}
			else {
				appendSql( " do update" );
				renderSetClause( assignments );

				final var predicate = conflictClause.getPredicate();
				if ( predicate != null ) {
					clauseStack.push( Clause.WHERE );
					try {
						appendSql( " where " );
						predicate.accept( this );
					}
					finally {
						clauseStack.pop();
					}
				}
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	protected final void renderOnDuplicateKeyConflictClause(
			@Nonnull InsertSelectStatement statement,
			@Nonnull ConflictClause conflictClause,
			@Nonnull InsertConflictRenderingPlan.OnDuplicateKey plan) {
		final var previousStyle = currentValuesRowReferenceStyle;
		currentValuesRowReferenceStyle = plan.valuesRowReferenceStyle();
		clauseStack.push( Clause.CONFLICT );
		try {
			appendSql( " on duplicate key update" );
			final var assignments = conflictClause.getAssignments();
			if ( assignments.isEmpty() ) {
				clauseStack.push( Clause.SET );
				try {
					if ( plan.doNothingSyntax() == DoNothingSyntax.NOTHING_KEYWORD ) {
						appendSql( " nothing " );
					}
					else {
						final var columnReference = statement.getTargetColumns().get( 0 );
						appendSql( ' ' );
						appendSql( columnReference.getColumnExpression() );
						appendSql( '=' );
						visitColumnReference( columnReference );
					}
				}
				finally {
					clauseStack.pop();
				}
			}
			else {
				renderPredicatedSetAssignments( assignments, conflictClause.getPredicate() );
			}
		}
		finally {
			clauseStack.pop();
			currentValuesRowReferenceStyle = previousStyle;
		}
	}

	private void renderPredicatedSetAssignments(@Nonnull List<Assignment> assignments, @Nullable Predicate predicate) {
		char separator = ' ';
		try {
			clauseStack.push( Clause.SET );
			for ( var assignment : assignments ) {
				appendSql( separator );
				separator = COMMA_SEPARATOR_CHAR;
				if ( predicate == null ) {
					visitSetAssignment( assignment );
				}
				else {
					final var assignable = assignment.getAssignable();
					final var assignedValue = assignment.getAssignedValue();
					final var expressionType =
							(MappingModelExpressible<?>)
									assignedValue.getExpressionType();
					visitSetAssignment( new Assignment( assignable,
							tupleExpression( predicate, assignable, expressionType, assignedValue ) ) );
				}
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	@Nonnull
	private static Expression tupleExpression(
			@Nonnull Predicate predicate,
			@Nonnull Assignable assignable,
			MappingModelExpressible<?> expressionType,
			Expression assignedValue
	) {
		if ( assignable.getColumnReferences().size() == 1 ) {
			return new CaseSearchedExpression(
					expressionType,
					List.of( new CaseSearchedExpression.WhenFragment( predicate, assignedValue ) ),
					assignable.getColumnReferences().get( 0 )
			);
		}
		else if ( assignedValue instanceof SqlTupleContainer sqlTuple ) {
			final var expressions = sqlTuple.getSqlTuple().getExpressions();
			final var tupleExpressions = new ArrayList<Expression>( expressions.size() );
			for ( int i = 0; i < expressions.size(); i++ ) {
				tupleExpressions.add(
						new CaseSearchedExpression(
								(MappingModelExpressible<?>) expressions.get( i ).getExpressionType(),
								List.of( new CaseSearchedExpression.WhenFragment(
										predicate,
										expressions.get( i )
								) ),
								assignable.getColumnReferences().get( i )
						)
				);
			}
			return new SqlTuple( tupleExpressions, expressionType );
		}
		else {
			throw new AssertionFailure( "Unrecognized tuple expression" );
		}
	}

	/// Supplies the strategy which selects how mutations return generated column
	/// values.
	///
	/// Override this hook to select a trailing clause or data-change-table plan;
	/// leave column traversal and SQL emission to the translator. The returned
	/// support must be non-null and must not retain supplied requests.
	@SPI({ IMPLEMENT, SUPPLY })
	protected ReturningRenderingSupport getReturningRenderingSupport() {
		return StandardReturningRenderingSupport.STANDARD;
	}

	protected final void renderReturningMutation(
			MutationKind mutationKind,
			ReturningMutationSource source,
			List<ColumnReference> returningColumns,
			Runnable mutationRenderer) {
		final List<ColumnReference> immutableReturningColumns = returningColumns == null
				? List.of()
				: List.copyOf( returningColumns );
		final var request = new ReturningRenderingRequestImpl(
				mutationKind,
				source,
				immutableReturningColumns
		);
		final var support = getReturningRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Returning rendering support must not be null" );
		}
		final var plan = support.determinePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Returning rendering plan must not be null" );
		}
		if ( plan instanceof ReturningRenderingPlan.None ) {
			if ( !immutableReturningColumns.isEmpty() ) {
				throw new UnsupportedOperationException(
						"Returning columns are not supported for " + source + " " + mutationKind + " mutations"
				);
			}
			mutationRenderer.run();
		}
		else if ( plan instanceof ReturningRenderingPlan.Clause ) {
			if ( immutableReturningColumns.isEmpty() ) {
				throw new IllegalStateException( "A returning clause requires at least one returning column" );
			}
			mutationRenderer.run();
			renderReturningClause( immutableReturningColumns );
		}
		else if ( plan instanceof ReturningRenderingPlan.ChangeTable changeTable ) {
			if ( immutableReturningColumns.isEmpty() ) {
				throw new IllegalStateException( "A change-table wrapper requires at least one returning column" );
			}
			renderChangeTablePrefix( changeTable.kind(), immutableReturningColumns );
			mutationRenderer.run();
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			throw new IllegalStateException( "Unsupported returning rendering plan: " + plan );
		}
	}

	/// Renders the complete trailing returning clause, including leading space
	/// and keyword, after the mutation body has unwound its scopes. Invoked once
	/// only for a Clause plan; no synthetic clause scope is established.
	/// The nonempty ordered list is unmodifiable and its columns are borrowed.
	/// Override grammar or call `super` once; preserve requested result order.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderReturningClause(List<ColumnReference> returningColumns) {
		appendSql( " returning " );
		renderReturningColumnList( returningColumns );
	}

	private void renderChangeTablePrefix(
			ChangeTableKind kind,
			List<ColumnReference> returningColumns) {
		appendSql( "select " );
		renderReturningColumnList( returningColumns );
		appendSql( " from " );
		appendSql( kind.name().toLowerCase( Locale.ROOT ) );
		appendSql( " table (" );
	}

	/// Renders borrowed returning columns as unqualified expressions in supplied
	/// order, comma-separated, without keyword, whitespace prefix or parentheses.
	/// Empty input emits nothing. Does not establish scope or select a plan.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderReturningColumnList(List<ColumnReference> returningColumns) {
		String separator = "";
		for ( var returningColumn : returningColumns ) {
			appendSql( separator );
			appendSql( returningColumn.getColumnExpression() );
			separator = COMMA_SEPARATOR;
		}
	}

	@Internal
	private record InsertConflictRenderingRequestImpl(
			InsertConflictAction action,
			String constraintName,
			boolean hasConstraintColumns,
			Predicate predicate) implements InsertConflictRenderingRequest {
	}

	@Internal
	private record ReturningRenderingRequestImpl(
			MutationKind mutationKind,
			ReturningMutationSource source,
			List<ColumnReference> returningColumns) implements ReturningRenderingRequest {
	}

	public final void visitCteContainer(CteContainer cteContainer) {
		withParameterRenderingMode(
				getCteParameterRenderingMode(),
				() -> renderCteContainer( cteContainer )
		);
	}

	/**
	 * The parameter rendering mode to use while rendering a CTE container.
	 */
	protected SqlAstNodeRenderingMode getCteParameterRenderingMode() {
		return getParameterRenderingMode();
	}

	private void renderCteContainer(CteContainer cteContainer) {
		final var originalCteStatements = cteContainer.getCteStatements().values();
		final Collection<CteStatement> cteStatements;
		// If CTE inlining is needed, collect all recursive CTEs, since these can't be inlined
		if ( needsCteInlining() && !originalCteStatements.isEmpty() ) {
			cteStatements = new ArrayList<>( originalCteStatements.size() );
			for ( var cteStatement : originalCteStatements ) {
				if ( (getCteSupport().supportsWithClause() || cteStatement.isRecursive())
						&& !cteStatement.isInlinable() ) {
					cteStatements.add( cteStatement );
				}
			}
		}
		else {
			cteStatements = originalCteStatements;
		}
		final var cteObjects = cteContainer.getCteObjects().values();
		if ( cteStatements.isEmpty() && cteObjects.isEmpty() ) {
			return;
		}
		if ( !getCteSupport().supportsWithClause() ) {
			if ( isRecursive( cteStatements ) && cteObjects.isEmpty() ) {
				throw new UnsupportedOperationException( "Can't emulate recursive CTEs!" );
			}
			// This should be unreachable, because #needsCteInlining() must return true if the CTE profile reports no WITH-clause support,
			// and hence the cteStatements should either contain a recursive CTE or be empty
			throw new IllegalStateException( "Non-recursive CTEs found that need inlining, but were collected: " + cteStatements );
		}
		final boolean renderRecursiveKeyword = getCteSupport().requiresRecursiveKeyword() && isRecursive( cteStatements );
		if ( renderRecursiveKeyword && !getCteSupport().supports( CteSupport.RecursiveFeature.RECURSIVE ) ) {
			throw new UnsupportedOperationException( "Can't emulate recursive CTEs!" );
		}
		// Here we compute if the CTEs should be pushed to the top level WITH clause
		final boolean isTopLevel = clauseStack.isEmpty();
		final boolean pushToTopLevel;
		if ( isTopLevel ) {
			pushToTopLevel = false;
		}
		else {
			pushToTopLevel = !getCteSupport().supportsNestedWithClause()
					|| !getCteSupport().supportsWithClauseInSubquery() && isInSubquery();
		}
		final boolean inNestedWithClause = clauseStack.findCurrentFirst( AbstractSqlAstTranslator::matchWithClause ) != null;
		clauseStack.push( Clause.WITH );
		if ( !pushToTopLevel ) {
			appendSql( "with " );

			withClauseRecursiveIndex = sqlBuffer.length();
			if ( renderRecursiveKeyword ) {
				appendSql( "recursive " );
			}
		}
		// The following lines are a bit complicated because they alter the sqlBuffer contents instead of just appending.
		// Like SQL, we support nested CTEs i.e. `with a as (with b as (...) select ..) select ...` and CTEs in subqueries.
		// Some DBs don't support this though, but to detect the usage of nested CTEs or in subqueries,
		// we'd have to *always* traverse the AST an additional time to collect them for the top-level statement.
		// It's also tricky to pre-collect the CTEs because the processing context stacks would be different.
		// To avoid these two issues, the following code will insert CTEs into the sqlBuffer at the appropriate location.
		// To do that, we remember the end-index of the last recently rendered CTE in the sqlBuffer, the `topLevelWithClauseIndex`
		// Nested CTEs need to be rendered before the current CTE. CTEs in subqueries get append to the top level.
		String mainSeparator = "";
		if ( isTopLevel ) {
			topLevelWithClauseIndex = sqlBuffer.length();
			for ( var cte : cteObjects ) {
				visitCteObject( cte );
				topLevelWithClauseIndex = sqlBuffer.length();
			}
			for ( var cte : cteStatements ) {
				appendSql( mainSeparator );
				visitCteStatement( cte );
				mainSeparator = COMMA_SEPARATOR;
				topLevelWithClauseIndex = sqlBuffer.length();
			}
			appendSql( WHITESPACE );
		}
		else if ( pushToTopLevel ) {
			// We need to push the CTEs of this level to the top level WITH clause
			// and to do that we must first ensure that the top level WITH clause is even setup correctly
			if ( topLevelWithClauseIndex == 0 ) {
				// When we get here, there is no top level WITH clause yet, so we must insert that
				// The recursive keyword must be at index 5, which is the length of "with "
				withClauseRecursiveIndex = 5;
				if ( renderRecursiveKeyword ) {
					sqlBuffer.insert( 0, "with recursive " );
					// The next CTE must be inserted at index 15, which is the length of "with recursive "
					topLevelWithClauseIndex = 15;
				}
				else {
					sqlBuffer.insert( 0, "with " );
					// The next CTE must be inserted at index 5, which is the length of "with "
					topLevelWithClauseIndex = 5;
				}
			}
			else if ( renderRecursiveKeyword ) {
				// When we get here, we know that there is a top level WITH clause,
				// and that at least one of the CTEs that need to be pushed to the top level needs the recursive keyword,
				final String recursiveKeyword = "recursive ";
				if ( !sqlBuffer.substring( withClauseRecursiveIndex, recursiveKeyword.length() ).equals( recursiveKeyword ) ) {
					// If the buffer doesn't contain the keyword at the expected index, we have to add it
					sqlBuffer.insert( withClauseRecursiveIndex, recursiveKeyword );
					// and also adjust the index at which CTEs have to be inserted
					topLevelWithClauseIndex += recursiveKeyword.length();
				}
			}
			// At this point, we have to insert CTEs at topLevelWithClauseIndex,
			// but constantly inserting would lead to many buffer copies,
			// so instead we cut out the suffix, render via append as usual and re-add the suffix in the end
			final String temporaryRest = sqlBuffer.substring( topLevelWithClauseIndex );
			sqlBuffer.setLength( topLevelWithClauseIndex );
			if ( sqlBuffer.charAt( topLevelWithClauseIndex - 1 ) == ')' ) {
				// This is the case when there is an existing CTE, so we need a comma for the CTE that are about to render
				mainSeparator = COMMA_SEPARATOR;
			}
			for ( var cte : cteObjects ) {
				visitCteObject( cte );
				topLevelWithClauseIndex = sqlBuffer.length();
			}
			for ( var cte : cteStatements ) {
				appendSql( mainSeparator );
				visitCteStatement( cte );
				mainSeparator = COMMA_SEPARATOR;
				// Make that the topLevelWithClauseIndex is up-to-date
				topLevelWithClauseIndex = sqlBuffer.length();
			}
			if ( inNestedWithClause ) {
				// If this is a nested CTE, we need a comma at the end because the parent CTE will append further
				appendSql( mainSeparator );
			}
			sqlBuffer.append( temporaryRest );
		}
		else {
			for ( var cte : cteObjects ) {
				visitCteObject( cte );
			}
			for ( var cte : cteStatements ) {
				appendSql( mainSeparator );
				visitCteStatement( cte );
				mainSeparator = COMMA_SEPARATOR;
			}
			appendSql( WHITESPACE );
		}
		clauseStack.pop();
	}

	private void visitCteStatement(CteStatement cte) {
		appendSql( cte.getCteTable().getTableExpression() );
		// A data-modifying CTE without RETURNING has no column list.
		if ( getCteSupport().supportsCteHeaderColumnList() && !cte.getCteTable().getCteColumns().isEmpty() ) {
			appendSql( " (" );
			renderCteColumns( cte );
			appendSql( ")" );
		}
		appendSql( " as " );
		if ( cte.getMaterialization() != CteMaterialization.UNDEFINED ) {
			renderMaterializationHint( cte.getMaterialization() );
		}
		final boolean needsParenthesis = !( cte.getCteDefinition() instanceof SelectStatement )
				|| ( (SelectStatement) cte.getCteDefinition() ).getQueryPart().isRoot();
		if ( needsParenthesis ) {
			appendSql( OPEN_PARENTHESIS );
		}
		visitCteDefinition( cte );
		if ( needsParenthesis ) {
			appendSql( CLOSE_PARENTHESIS );
		}
		renderSearchClause( cte );
		renderCycleClause( cte );
	}

	private void visitCteObject(CteObject cteObject) {
		if ( cteObject instanceof SelfRenderingCteObject selfRenderingCteObject ) {
			selfRenderingCteObject.render( this, this, sessionFactory );
		}
		else {
			throw new IllegalArgumentException( "Can't render CTE object " + cteObject.getName() + ": " + cteObject );
		}
	}

	private boolean isRecursive(Collection<CteStatement> cteStatements) {
		for ( var cteStatement : cteStatements ) {
			if ( cteStatement.isRecursive() ) {
				return true;
			}
		}
		return false;
	}

	private List<String> determineCteColumnNames(CteStatement cte) {
		final var columnNames = new ArrayList<String>();
		if ( cte.getCteTable().getCteColumns() == null ) {
			cte.getCteTable().getTableGroupProducer().visitSubParts(
					modelPart -> modelPart.forEachSelectable(
							0,
							(index, mapping) -> columnNames.add( mapping.getSelectionExpression() )
					),
					null
			);
		}
		else {
			for ( var cteColumn : cte.getCteTable().getCteColumns() ) {
				columnNames.add( cteColumn.getColumnExpression() );
			}
		}
		if ( cte.isRecursive() ) {
			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.SEARCH ) && cte.getSearchColumn() != null ) {
				if ( cte.getSearchClauseKind() == CteSearchClauseKind.BREADTH_FIRST ) {
					columnNames.add( determineDepthColumnName( cte ) );
				}
				columnNames.add( cte.getSearchColumn().getColumnExpression() );
			}
			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) && cte.getCycleMarkColumn() != null ) {
				columnNames.add( cte.getCycleMarkColumn().getColumnExpression() );
			}
			if ( (cte.getCycleMarkColumn() != null && !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ))
				|| (cte.getCyclePathColumn() != null && !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE_USING )) ) {
				columnNames.add( determineCyclePathColumnName( cte ) );
			}
		}
		return columnNames;
	}

	private void renderCteColumns(CteStatement cte) {
		final var columnNames = determineCteColumnNames( cte );
		boolean first = true;
		for ( String columnName : columnNames ) {
			if ( first ) {
				first = false;
			}
			else {
				appendSql( COMMA_SEPARATOR );
			}
			appendSql( columnName );
		}
	}

	private String determineDepthColumnName(CteStatement cte) {
		String baseName = "depth";
		OUTER: for ( int tries = 0; tries < 5; tries++ ) {
			final String name = tries == 0 ? baseName : (baseName + "_" + tries);
			for ( var cteColumn : cte.getCteTable().getCteColumns() ) {
				if ( name.equals( cteColumn.getColumnExpression() ) ) {
					continue OUTER;
				}
			}
			if ( cte.getSearchColumn() != null && name.equals( cte.getSearchColumn().getColumnExpression() ) ) {
				continue;
			}
			if ( cte.getCycleMarkColumn() != null && name.equals( cte.getCycleMarkColumn().getColumnExpression() ) ) {
				continue;
			}
			if ( cte.getCyclePathColumn() != null && name.equals( cte.getCyclePathColumn().getColumnExpression() ) ) {
				continue;
			}

			return name;
		}
		throw new IllegalStateException( "Could not determine a depth column name after 5 tries!" );
	}

	protected String determineCyclePathColumnName(CteStatement cte) {
		final var cyclePathColumn = cte.getCyclePathColumn();
		if ( cyclePathColumn != null ) {
			return cyclePathColumn.getColumnExpression();
		}
		String baseName = "path";
		OUTER: for ( int tries = 0; tries < 5; tries++ ) {
			final String name = tries == 0 ? baseName : (baseName + "_" + tries);
			for ( var cteColumn : cte.getCteTable().getCteColumns() ) {
				if ( name.equals( cteColumn.getColumnExpression() ) ) {
					continue OUTER;
				}
			}
			if ( cte.getSearchColumn() != null
					&& name.equals( cte.getSearchColumn().getColumnExpression() ) ) {
				continue;
			}
			if ( cte.getCycleMarkColumn() != null
					&& name.equals( cte.getCycleMarkColumn().getColumnExpression() ) ) {
				continue;
			}

			return name;
		}
		throw new IllegalStateException( "Could not determine a path column name after 5 tries!" );
	}

	protected boolean isInRecursiveQueryPart() {
		return currentCteStatement != null
			&& currentCteStatement.isRecursive()
			&& ( (QueryGroup) ( (SelectStatement) currentCteStatement.getCteDefinition() ).getQueryPart() )
					.getQueryParts().get( 1 ) == getCurrentQueryPart();
	}

	protected boolean isInSubquery() {
		return statementStack.depth() > 1
			&& statementStack.getCurrent() instanceof SelectStatement selectStatement
			&& !selectStatement.getQueryPart().isRoot();
	}

	private void visitCteDefinition(CteStatement cte) {
		final var oldCteStatement = currentCteStatement;
		currentCteStatement = cte;
		final var oldCteSelectHintPending = cteSelectHintPending;
		cteSelectHintPending = cte;
		final var oldLimit = limit;
		limit = null;
		final boolean oldNeedsSelectAliases = needsSelectAliases;
		final var oldColumnAliases = columnAliases;
		if ( !getCteSupport().supportsCteHeaderColumnList() ) {
			needsSelectAliases = true;
			columnAliases = determineCteColumnNames( cte );
		}
		try {
			cte.getCteDefinition().accept( this );
		}
		finally {
			currentCteStatement = oldCteStatement;
			cteSelectHintPending = oldCteSelectHintPending;
			limit = oldLimit;
			needsSelectAliases = oldNeedsSelectAliases;
			columnAliases = oldColumnAliases;
		}
	}

	/**
	 * Whether CTEs should be inlined rather than rendered as CTEs.
	 */
	protected boolean needsCteInlining() {
		return !getCteSupport().supportsWithClause()
			|| !getCteSupport().supportsWithClauseInSubquery() && isInSubquery();
	}

	/**
	 * Whether CTEs should be inlined rather than rendered as CTEs.
	 */
	protected boolean shouldInlineCte(TableGroup tableGroup) {
		if ( tableGroup instanceof CteTableGroup ) {
			if (!getCteSupport().supportsWithClause()) {
				return true;
			}
			if ( !getCteSupport().supportsWithClauseInSubquery() && isInSubquery() ) {
				final String cteName = tableGroup.getPrimaryTableReference().getTableId();
				final var cteOwner = statementStack.findCurrentFirstWithParameter( cteName, AbstractSqlAstTranslator::matchCteContainerByStatement );
				// If the CTE is owned by the root statement, it will be rendered as CTE, so we can refer to it
				return cteOwner != statementStack.getRoot() && !cteOwner.getCteStatement( cteName ).isRecursive();
			}
		}
		return false;
	}

	private boolean supportsRecursiveClauseArrayAndRowEmulation() {
		return getCteSupport().supportsRecursiveClauseArrayAndRowEmulation()
			&& ( dialect.getRowValueSupport().supports( ROW_CONSTRUCTOR ) || currentCteStatement.getSearchClauseKind() == CteSearchClauseKind.DEPTH_FIRST
				&& currentCteStatement.getSearchBySpecifications().size() == 1 )
				&& dialect.getArraySupport().supports( ArraySupport.Capability.ARRAY_CONSTRUCTOR );
	}

	protected void renderMaterializationHint(CteMaterialization materialization) {
		// No-op by default
	}

	protected void renderSearchClause(CteStatement cte) {
		if ( getCteSupport().supports( CteSupport.RecursiveFeature.SEARCH ) ) {
			renderStandardSearchClause( cte );
		}
	}

	protected final void renderStandardSearchClause(CteStatement cte) {
		String separator;
		if ( cte.getSearchClauseKind() != null ) {
			appendSql( " search " );
			if ( cte.getSearchClauseKind() == CteSearchClauseKind.DEPTH_FIRST ) {
				appendSql( " depth " );
			}
			else {
				appendSql( " breadth " );
			}
			appendSql( " first by " );
			separator = "";
			for ( var searchBySpecification : cte.getSearchBySpecifications() ) {
				appendSql( separator );
				appendSql( searchBySpecification.getCteColumn().getColumnExpression() );
				final var sortOrder = searchBySpecification.getSortOrder();
				if ( sortOrder != null ) {
					var nullPrecedence = searchBySpecification.getNullPrecedence();
					if ( nullPrecedence == null || nullPrecedence == Nulls.NONE ) {
						nullPrecedence = sessionFactory.getSessionFactoryOptions().getDefaultNullPrecedence();
					}
					final boolean renderNullPrecedence = !isDefaultOrdering(
							nullPrecedence,
							sortOrder,
							dialect.getNullOrderingSupport().getDefaultOrdering()
					);
					if ( sortOrder == SortDirection.DESCENDING ) {
						appendSql( " desc" );
					}
					else if ( renderNullPrecedence ) {
						appendSql( " asc" );
					}
					if ( renderNullPrecedence ) {
						if ( searchBySpecification.getNullPrecedence() == Nulls.FIRST ) {
							appendSql( " nulls first" );
						}
						else {
							appendSql( " nulls last" );
						}
					}
				}
				separator = COMMA_SEPARATOR;
			}
			appendSql( " set " );
			appendSql( cte.getSearchColumn().getColumnExpression() );
		}
	}

	protected void renderCycleClause(CteStatement cte) {
		if ( getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) ) {
			renderStandardCycleClause( cte );
		}
	}

	protected final void renderStandardCycleClause(CteStatement cte) {
		String separator;
		if ( cte.getCycleMarkColumn() != null ) {
			appendSql( " cycle " );
			separator = "";
			for ( var cycleColumn : cte.getCycleColumns() ) {
				appendSql( separator );
				appendSql( cycleColumn.getColumnExpression() );
				separator = COMMA_SEPARATOR;
			}
			appendSql( " set " );
			appendSql( cte.getCycleMarkColumn().getColumnExpression() );
			appendSql( " to " );
			cte.getCycleValue().accept( this );
			appendSql( " default " );
			cte.getNoCycleValue().accept( this );
			if ( getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE_USING ) ) {
				renderCycleUsingClause( cte );
			}
		}
	}

	/**
	 * Render the optional path column of a standard CTE cycle clause.
	 */
	protected void renderCycleUsingClause(CteStatement cte) {
		if ( cte.getCyclePathColumn() != null ) {
			appendSql( " using " );
			appendSql( cte.getCyclePathColumn().getColumnExpression() );
		}
	}

	protected void renderRecursiveCteVirtualSelections(SelectClause selectClause) {
		if ( currentCteStatement != null && currentCteStatement.isRecursive() ) {
			if ( currentCteStatement.getSearchColumn() != null && !getCteSupport().supports( CteSupport.RecursiveFeature.SEARCH ) ) {
				appendSql( COMMA_SEPARATOR );
				if ( supportsRecursiveClauseArrayAndRowEmulation() ) {
					emulateSearchClauseOrderWithRowAndArray( selectClause );
				}
				else {
					emulateSearchClauseOrderWithString( selectClause );
				}
			}
			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) || currentCteStatement.getCyclePathColumn() != null && !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE_USING ) ) {
				if ( currentCteStatement.getCycleMarkColumn() != null ) {
					appendSql( COMMA_SEPARATOR );
					if ( supportsRecursiveClauseArrayAndRowEmulation() ) {
						emulateCycleClauseWithRowAndArray( selectClause );
					}
					else {
						emulateCycleClauseWithString( selectClause );
					}
					if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) && isInRecursiveQueryPart() ) {
						final var cycleColumnReference = new ColumnReference(
								findTableReferenceByTableId( currentCteStatement.getCteTable().getTableExpression() ),
								currentCteStatement.getCycleMarkColumn().getColumnExpression(),
								false,
								null,
								currentCteStatement.getCycleMarkColumn().getJdbcMapping()
						);
						if ( currentCteStatement.getCycleValue().getJdbcMapping() == getBooleanType()
								&& currentCteStatement.getCycleValue().getLiteralValue() == Boolean.TRUE
								&& currentCteStatement.getNoCycleValue().getLiteralValue() == Boolean.FALSE ) {
							addAdditionalWherePredicate(
									new BooleanExpressionPredicate(
											cycleColumnReference,
											true,
											cycleColumnReference.getExpressionType()
									)
							);
						}
						else {
							addAdditionalWherePredicate(
									new ComparisonPredicate(
											cycleColumnReference,
											ComparisonOperator.EQUAL,
											currentCteStatement.getNoCycleValue()
									)
							);
						}
					}
				}
			}
		}
	}

	protected void emulateSearchClauseOrderWithRowAndArray(SelectClause selectClause) {
		final var integerType = getIntegerType();

		if ( isInRecursiveQueryPart() ) {
			final var recursiveTableReference = findTableReferenceByTableId(
					currentCteStatement.getCteTable().getTableExpression()
			);
			if ( currentCteStatement.getSearchClauseKind() == CteSearchClauseKind.BREADTH_FIRST ) {
				final String depthColumnName = determineDepthColumnName( currentCteStatement );
				final var depthColumnReference = new ColumnReference(
						recursiveTableReference,
						depthColumnName,
						false,
						null,
						integerType
				);
				visitColumnReference( depthColumnReference );
				appendSql( "+1" );
				appendSql( COMMA_SEPARATOR );
				appendSql( "row(" );
				visitColumnReference( depthColumnReference );

				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
					appendSql( COMMA_SEPARATOR );
					sqlSelection.accept( this );
				}
				appendSql( ')' );
			}
			else {
				visitColumnReference(
						new ColumnReference(
								recursiveTableReference,
								currentCteStatement.getSearchColumn().getColumnExpression(),
								false,
								null,
								currentCteStatement.getSearchColumn().getJdbcMapping()
						)
				);
				appendSql( "||" );
				appendSql( "array[" );
				if ( currentCteStatement.getSearchBySpecifications().size() > 1 ) {
					appendSql( "row(" );
				}
				String separator = NO_SEPARATOR;
				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
					appendSql( separator );
					sqlSelection.accept( this );
					separator = COMMA_SEPARATOR;
				}
				if ( currentCteStatement.getSearchBySpecifications().size() > 1 ) {
					appendSql( CLOSE_PARENTHESIS );
				}
				appendSql( ']' );
			}
		}
		else {
			if ( currentCteStatement.getSearchClauseKind() == CteSearchClauseKind.BREADTH_FIRST ) {
				appendSql( '1' );
				appendSql( COMMA_SEPARATOR );
				appendSql( "row(0" );

				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
					appendSql( COMMA_SEPARATOR );
					sqlSelection.accept( this );
				}
				appendSql( ')' );
			}
			else {
				appendSql( "array[" );
				if ( currentCteStatement.getSearchBySpecifications().size() > 1 ) {
					appendSql( "row(" );
				}
				String separator = NO_SEPARATOR;
				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
					appendSql( separator );
					sqlSelection.accept( this );
					separator = COMMA_SEPARATOR;
				}
				if ( currentCteStatement.getSearchBySpecifications().size() > 1 ) {
					appendSql( CLOSE_PARENTHESIS );
				}
				appendSql( ']' );
			}
		}
	}

	/**
	 * The following emulation is not 100% perfect, because it will serialize search clause attributes to a string,
	 * which might have a different sort order than the attributes in their original data types,
	 * but we try our best to avoid issues with that by formatting data in a certain format.
	 * To support multiple search clause attributes, we also depend on the fact that regular data columns
	 * will not contain the NULL character represented by '\0', which is used as separator for column values.
	 *
	 * We serialize attributes to a string by concatenating them with each other, separated by '\0'.
	 * The mappings are implemented in {@link #wrapRowComponentAsOrderPreservingConcatArgument(Expression)}.
	 */
	private void emulateSearchClauseOrderWithString(SelectClause selectClause) {
		final var concat = findSelfRenderingFunction( "concat", 2 );
		final var coalesce = findSelfRenderingFunction( "coalesce", 2 );
		final var stringType = getStringType();
		final var integerType = getIntegerType();
		// Shift by 1 bit instead of multiplying by 2
		final var arguments = new ArrayList<SqlAstNode>( currentCteStatement.getSearchBySpecifications().size() << 1 );
		final var nullSeparator = createNullSeparator();

		if ( isInRecursiveQueryPart() ) {
			final var recursiveTableReference = findTableReferenceByTableId(
					currentCteStatement.getCteTable().getTableExpression()
			);
			if ( currentCteStatement.getSearchClauseKind() == CteSearchClauseKind.BREADTH_FIRST ) {
				final String depthColumnName = determineDepthColumnName( currentCteStatement );
				final var depthColumnReference = new ColumnReference(
						recursiveTableReference,
						depthColumnName,
						false,
						null,
						integerType
				);
				visitColumnReference( depthColumnReference );
				appendSql( "+1" );
				appendSql( COMMA_SEPARATOR );

				arguments.add( lpad( castToString( depthColumnReference ), 10, "0" ) );
				arguments.add( nullSeparator );
				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var selectionExpression = selectClause.getSqlSelections().get( selectionIndex )
							.getExpression();
					arguments.add(
							new SelfRenderingFunctionSqlAstExpression<>(
									"coalesce",
									coalesce,
									List.of(
											wrapRowComponentAsOrderPreservingConcatArgument( selectionExpression ),
											nullSeparator
									),
									stringType,
									stringType
							)
					);
					arguments.add( nullSeparator );
				}
				concat.render( this, arguments, stringType, this );
			}
			else {
				arguments.add(
						new ColumnReference(
								recursiveTableReference,
								currentCteStatement.getSearchColumn().getColumnExpression(),
								false,
								null,
								currentCteStatement.getSearchColumn().getJdbcMapping()
						)
				);
				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var selectionExpression = selectClause.getSqlSelections().get( selectionIndex )
							.getExpression();
					arguments.add(
							new SelfRenderingFunctionSqlAstExpression<>(
									"coalesce",
									coalesce,
									List.of(
											wrapRowComponentAsOrderPreservingConcatArgument( selectionExpression ),
											nullSeparator
									),
									stringType,
									stringType
							)
					);
					arguments.add( nullSeparator );
				}
				arguments.add( nullSeparator );
				concat.render( this, arguments, stringType, this );
			}
		}
		else {
			int columnSizeEstimate = 0;
			if ( currentCteStatement.getSearchClauseKind() == CteSearchClauseKind.BREADTH_FIRST ) {
				appendSql( '1' );
				appendSql( COMMA_SEPARATOR );

				arguments.add( new QueryLiteral<>( StringHelper.repeat( '0', 10 ), stringType ) );
				arguments.add( nullSeparator );
				columnSizeEstimate += 11;
				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var selectionExpression = selectClause.getSqlSelections().get( selectionIndex )
							.getExpression();
					arguments.add(
							new SelfRenderingFunctionSqlAstExpression<>(
									"coalesce",
									coalesce,
									List.of(
											wrapRowComponentAsOrderPreservingConcatArgument( selectionExpression ),
											nullSeparator
									),
									stringType,
									stringType
							)
					);
					arguments.add( nullSeparator );
					columnSizeEstimate += wrapRowComponentAsOrderPreservingConcatArgumentSizeEstimate( selectionExpression ) + 1;
				}
				renderRecursivePath(
						new SelfRenderingFunctionSqlAstExpression<>(
								"concat",
								concat,
								arguments,
								stringType,
								stringType
						),
						columnSizeEstimate
				);
			}
			else {
				for ( var searchBySpecification : currentCteStatement.getSearchBySpecifications() ) {
					if ( searchBySpecification.getSortOrder() == SortDirection.DESCENDING ) {
						throw new IllegalArgumentException( "Can't emulate search clause for descending search specifications" );
					}
					if ( searchBySpecification.getNullPrecedence() != Nulls.NONE ) {
						throw new IllegalArgumentException( "Can't emulate search clause for search specifications with explicit null precedence" );
					}
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( searchBySpecification.getCteColumn() );
					final var selectionExpression = selectClause.getSqlSelections().get( selectionIndex )
							.getExpression();
					arguments.add(
							new SelfRenderingFunctionSqlAstExpression<>(
									"coalesce",
									coalesce,
									List.of(
											wrapRowComponentAsEqualityPreservingConcatArgument( selectionExpression ),
											nullSeparator
									),
									stringType,
									stringType
							)
					);
					arguments.add( nullSeparator );
					columnSizeEstimate += wrapRowComponentAsOrderPreservingConcatArgumentSizeEstimate( selectionExpression ) + 1;
				}
				arguments.add( nullSeparator );
				columnSizeEstimate += 1;
				renderRecursivePath(
						new SelfRenderingFunctionSqlAstExpression<>(
								"concat",
								concat,
								arguments,
								stringType,
								stringType
						),
						columnSizeEstimate * MAX_RECURSION_DEPTH_ESTIMATE
				);
			}
		}
	}

	/**
	 * Renders the recursive path, possibly wrapping a cast expression around it,
	 * to make sure a type with proper size is chosen.
	 */
	protected void renderRecursivePath(Expression recursivePath, int sizeEstimate) {
		recursivePath.accept( this );
	}

	protected void emulateCycleClauseWithRowAndArray(SelectClause selectClause) {
		if ( isInRecursiveQueryPart() ) {
			final var recursiveTableReference = findTableReferenceByTableId(
					currentCteStatement.getCteTable().getTableExpression()
			);
			final String cyclePathColumnName = determineCyclePathColumnName( currentCteStatement );
			final var cyclePathColumnReference = new ColumnReference(
					recursiveTableReference,
					cyclePathColumnName,
					false,
					null,
					getStringType()
			);

			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) ) {
				// Cycle mark
				appendSql( "case when " );
				final String arrayContainsFunction = getArrayContainsFunction();
				if ( arrayContainsFunction != null ) {
					appendSql( arrayContainsFunction );
					appendSql( OPEN_PARENTHESIS );
					visitColumnReference( cyclePathColumnReference );
					appendSql( COMMA_SEPARATOR );
				}
				if ( currentCteStatement.getCycleColumns().size() > 1 ) {
					appendSql( "row(" );
					String separator = NO_SEPARATOR;
					for ( var cycleColumn : currentCteStatement.getCycleColumns() ) {
						final int selectionIndex = currentCteStatement.getCteTable()
								.getCteColumns()
								.indexOf( cycleColumn );
						final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
						appendSql( separator );
						sqlSelection.accept( this );
						separator = COMMA_SEPARATOR;
					}
					appendSql( ')' );
				}
				else {
					final int selectionIndex = currentCteStatement.getCteTable()
							.getCteColumns()
							.indexOf( currentCteStatement.getCycleColumns().get( 0 ) );
					final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
					sqlSelection.accept( this );
				}
				if ( arrayContainsFunction == null ) {
					appendSql( "=any(" );
					visitColumnReference( cyclePathColumnReference );
				}
				appendSql( CLOSE_PARENTHESIS );

				appendSql( " then " );
				currentCteStatement.getCycleValue().accept( this );
				appendSql( " else " );
				currentCteStatement.getNoCycleValue().accept( this );
				appendSql( " end" );
				appendSql( COMMA_SEPARATOR );
			}

			// Cycle path
			visitColumnReference( cyclePathColumnReference );
			appendSql( "||array[" );
			if ( currentCteStatement.getCycleColumns().size() > 1 ) {
				appendSql( "row(" );
			}
			String separator = NO_SEPARATOR;
			for ( var cycleColumn : currentCteStatement.getCycleColumns() ) {
				final int selectionIndex = currentCteStatement.getCteTable()
						.getCteColumns()
						.indexOf( cycleColumn );
				final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
				appendSql( separator );
				sqlSelection.accept( this );
				separator = COMMA_SEPARATOR;
			}
			if ( currentCteStatement.getCycleColumns().size() > 1 ) {
				appendSql( CLOSE_PARENTHESIS );
			}
			appendSql( ']' );
		}
		else {
			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) ) {
				// Cycle mark
				currentCteStatement.getNoCycleValue().accept( this );
				appendSql( COMMA_SEPARATOR );
			}

			// Cycle path
			appendSql( "array[" );
			if ( currentCteStatement.getCycleColumns().size() > 1 ) {
				appendSql( "row(" );
			}
			String separator = NO_SEPARATOR;
			for ( var cycleColumn : currentCteStatement.getCycleColumns() ) {
				final int selectionIndex = currentCteStatement.getCteTable()
						.getCteColumns()
						.indexOf( cycleColumn );
				final var sqlSelection = selectClause.getSqlSelections().get( selectionIndex );
				appendSql( separator );
				sqlSelection.accept( this );
				separator = COMMA_SEPARATOR;
			}
			if ( currentCteStatement.getCycleColumns().size() > 1 ) {
				appendSql( CLOSE_PARENTHESIS );
			}
			appendSql( ']' );
		}
	}

	/**
	 * Returns the name of the <code>array_contains(array, element)</code> function,
	 * which is used for emulating the cycle clause.
	 */
	protected String getArrayContainsFunction() {
		return null;
	}

	private Expression createNullSeparator() {
		final var chr = findSelfRenderingFunction( "chr", 1 );
		final var stringType = getStringType();
		return new SelfRenderingFunctionSqlAstExpression<>(
				"chr",
				chr,
				List.of( new QueryLiteral<>( 0, getIntegerType() ) ),
				stringType,
				stringType
		);
	}

	/**
	 * The following emulation is not 100% perfect, because it will serialize cycle clause attributes to a string,
	 * which might have a different equality rules than the attributes in the original data types,
	 * but we try our best to avoid issues with that by formatting data in a certain format.
	 * To support multiple cycle clause attributes, we also depend on the fact that regular data columns
	 * will not contain the NULL character represented by '\0', which is used as separator for column values.
	 *
	 * We serialize attributes to a string by concatenating them with each other, separated by '\0'.
	 * The mappings are implemented in {@link #wrapRowComponentAsEqualityPreservingConcatArgument(Expression)}.
	 */
	private void emulateCycleClauseWithString(SelectClause selectClause) {
		final var concat = findSelfRenderingFunction( "concat", 2 );
		final var coalesce = findSelfRenderingFunction( "coalesce", 2 );
		final var stringType = getStringType();
		// Shift by 2 bit instead of multiplying by 4
		final var arguments = new ArrayList<SqlAstNode>( currentCteStatement.getCycleColumns().size() << 2 );
		final var nullSeparator = createNullSeparator();

		if ( isInRecursiveQueryPart() ) {
			final var recursiveTableReference = findTableReferenceByTableId(
					currentCteStatement.getCteTable().getTableExpression()
			);
			final String cyclePathColumnName = determineCyclePathColumnName( currentCteStatement );
			final var cyclePathColumnReference = new ColumnReference(
					recursiveTableReference,
					cyclePathColumnName,
					false,
					null,
					stringType
			);
			for ( var cycleColumn : currentCteStatement.getCycleColumns() ) {
				final int selectionIndex = currentCteStatement.getCteTable()
						.getCteColumns()
						.indexOf( cycleColumn );
				final var selectionExpression = selectClause.getSqlSelections().get( selectionIndex )
						.getExpression();
				arguments.add( nullSeparator );
				arguments.add(
						new SelfRenderingFunctionSqlAstExpression<>(
								"coalesce",
								coalesce,
								List.of(
										wrapRowComponentAsEqualityPreservingConcatArgument( selectionExpression ),
										nullSeparator
								),
								stringType,
								stringType
						)
				);
				arguments.add( nullSeparator );
			}
			arguments.add( nullSeparator );

			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) ) {
				// Cycle mark
				appendSql( "case when " );
				renderStringContainsExactlyPredicate(
						cyclePathColumnReference,
						new SelfRenderingFunctionSqlAstExpression<>(
								"concat",
								concat,
								arguments,
								stringType,
								stringType
						)
				);
				appendSql( " then " );
				currentCteStatement.getCycleValue().accept( this );
				appendSql( " else " );
				currentCteStatement.getNoCycleValue().accept( this );
				appendSql( " end" );
				appendSql( COMMA_SEPARATOR );
			}

			// Add the previous path
			arguments.add( 0, cyclePathColumnReference );
			// Cycle path
			concat.render( this, arguments, stringType, this );
		}
		else {
			if ( !getCteSupport().supports( CteSupport.RecursiveFeature.CYCLE ) ) {
				// Cycle mark
				currentCteStatement.getNoCycleValue().accept( this );
				appendSql( COMMA_SEPARATOR );
			}

			// Cycle path
			int columnSizeEstimate = 1;
			for ( var cycleColumn : currentCteStatement.getCycleColumns() ) {
				final int selectionIndex = currentCteStatement.getCteTable()
						.getCteColumns()
						.indexOf( cycleColumn );
				final var selectionExpression = selectClause.getSqlSelections().get( selectionIndex )
						.getExpression();
				arguments.add( nullSeparator );
				arguments.add(
						new SelfRenderingFunctionSqlAstExpression<>(
								"coalesce",
								coalesce,
								List.of(
										wrapRowComponentAsEqualityPreservingConcatArgument( selectionExpression ),
										nullSeparator
								),
								stringType,
								stringType
						)
				);
				arguments.add( nullSeparator );
				columnSizeEstimate += wrapRowComponentAsEqualityPreservingConcatArgumentSizeEstimate( selectionExpression ) + 1;
			}
			arguments.add( nullSeparator );
			renderRecursivePath(
					new SelfRenderingFunctionSqlAstExpression<>(
							"concat",
							concat,
							arguments,
							stringType,
							stringType
					),
					columnSizeEstimate * MAX_RECURSION_DEPTH_ESTIMATE
			);
		}
	}

	protected void renderStringContainsExactlyPredicate(Expression haystack, Expression needle) {
		final var position = findSelfRenderingFunction( "position", 2 );
		final var stringType = getStringType();
		new SelfRenderingFunctionSqlAstExpression<>(
				"position",
				position,
				List.of( needle, haystack ),
				stringType,
				stringType
		).accept( this );
		append( ">0" );
	}

	/**
	 * Wraps the given expression so that it produces a string, which should have the same ordering as the original value.
	 * Here are the mappings for various data types:
	 * - Boolean types are casted to strings, which will produce `true`/`false` which is ordered correctly
	 * - Integral types are left padded by 0 to lengths 19, as that is the maximum number of digits in a 64 bit number
	 * - Numeric/Decimal types are left padded by 0 to the length of `precision`, and if that isn't available will fail
	 *
	 * Encounters of data types other than character types will result in an exception to be thrown.
	 * This is because the translation from the types to strings is not guaranteed to result in the same ordering.
	 */
	private SqlAstNode wrapRowComponentAsOrderPreservingConcatArgument(Expression expression) {
		final var jdbcMapping = expression.getExpressionType().getSingleJdbcMapping();
		return switch ( jdbcMapping.getCastType() ) {
			case STRING -> expression;
			case BOOLEAN, INTEGER_BOOLEAN, TF_BOOLEAN, YN_BOOLEAN -> castToString( expression );
			case INTEGER, LONG -> castNumberToString( expression, 19, 0 );
			case FIXED -> {
				if ( expression.getExpressionType() instanceof SqlTypedMapping sqlTypedMapping ) {
					if ( sqlTypedMapping.getPrecision() != null && sqlTypedMapping.getScale() != null ) {
						yield castNumberToString(
								expression,
								sqlTypedMapping.getPrecision(),
								sqlTypedMapping.getScale()
						);
					}
				}
				throw new IllegalArgumentException(
						String.format(
								"Can't emulate order preserving row constructor through string concatenation for numeric expression [%s] without precision or scale",
								expression
						)
				);
			}
			default -> throw new IllegalArgumentException(
					String.format(
							"Can't emulate order preserving row constructor through string concatenation for expression [%s] which is of type [%s]",
							expression,
							jdbcMapping.getCastType()
					)
			);
		};
	}

	private int wrapRowComponentAsOrderPreservingConcatArgumentSizeEstimate(Expression expression) {
		final var jdbcMapping = expression.getExpressionType().getSingleJdbcMapping();
		switch ( jdbcMapping.getCastType() ) {
			case STRING:
				if ( expression.getExpressionType() instanceof SqlTypedMapping sqlTypedMapping ) {
					final Long length = sqlTypedMapping.getLength();
					if ( length != null ) {
						return length.intValue();
					}
				}
				return Short.MAX_VALUE;
			case BOOLEAN:
			case INTEGER_BOOLEAN:
			case TF_BOOLEAN:
			case YN_BOOLEAN:
				return 5;
			case INTEGER:
			case LONG:
				return 20;
			case FIXED:
				if ( expression.getExpressionType() instanceof SqlTypedMapping sqlTypedMapping ) {
					if ( sqlTypedMapping.getPrecision() != null && sqlTypedMapping.getScale() != null ) {
						return sqlTypedMapping.getPrecision() + sqlTypedMapping.getScale() + 2;
					}
				}
				//TODO: case should not fall through here!
		}
		return 1;
	}

	/**
	 * Wraps the given expression so that it produces a string, but preserves equality with respect to what the original value was.
	 *
	 * The following data types are supported and simply concatenated, with optional casting:
	 * - String types
	 * - Boolean types
	 * - Integral types
	 * - Numeric/Decimal types
	 * - Temporal types
	 *
	 * Encounters of other data types will result in an exception to be thrown.
	 * This is because the translation from the types to strings is not guaranteed to preserve equality.
	 */
	private SqlAstNode wrapRowComponentAsEqualityPreservingConcatArgument(Expression expression) {
		final var jdbcMapping = expression.getExpressionType().getSingleJdbcMapping();
		switch ( jdbcMapping.getCastType() ) {
			case STRING:
				return expression;
			case BOOLEAN:
			case INTEGER_BOOLEAN:
			case TF_BOOLEAN:
			case YN_BOOLEAN:
			case INTEGER:
			case LONG:
			case FIXED:
			case DATE:
			case TIME:
			case TIMESTAMP:
			case OFFSET_TIMESTAMP:
			case ZONE_TIMESTAMP:
				if ( dialect.getExpressionCoercionSupport().requires(
						ExpressionCoercionSupport.Requirement.CAST_NON_STRING_CONCATENATION_ARGUMENTS
				) ) {
					return castToString( expression );
				}
				// Should we maybe always cast instead? Not sure what is faster/better...
				final var stringType = getStringType();
				return new SelfRenderingFunctionSqlAstExpression<>(
						"concat",
						findSelfRenderingFunction( "concat", 2 ),
						List.of(
								expression,
								new QueryLiteral<>( "", stringType )
						),
						stringType,
						stringType
				);
		}
		throw new IllegalArgumentException(
				String.format(
						"Can't emulate equality preserving row constructor through string concatenation for expression [%s] which is of type [%s]",
						expression,
						jdbcMapping.getCastType()
				)
		);
	}

	private int wrapRowComponentAsEqualityPreservingConcatArgumentSizeEstimate(Expression expression) {
		final var jdbcMapping = expression.getExpressionType().getSingleJdbcMapping();
		switch ( jdbcMapping.getCastType() ) {
			case STRING:
				if ( expression.getExpressionType() instanceof SqlTypedMapping sqlTypedMapping ) {
					final Long length = sqlTypedMapping.getLength();
					if ( length != null ) {
						return length.intValue();
					}
				}
				return Short.MAX_VALUE;
			case BOOLEAN:
			case INTEGER_BOOLEAN:
			case TF_BOOLEAN:
			case YN_BOOLEAN:
				return 5;
			case INTEGER:
			case LONG:
				return 20;
			case FIXED:
				if ( expression.getExpressionType() instanceof SqlTypedMapping sqlTypedMapping ) {
					final Integer precision = sqlTypedMapping.getPrecision();
					final Integer scale = sqlTypedMapping.getScale();
					if ( precision != null && scale != null ) {
						return precision + scale + 2;
					}
				}
				//TODO: case should not fall through here!
			case DATE:
				return DATE_CHAR_SIZE_ESTIMATE;
			case TIME:
				return TIME_CHAR_SIZE_ESTIMATE;
			case TIMESTAMP:
				return TIMESTAMP_CHAR_SIZE_ESTIMATE;
			case OFFSET_TIMESTAMP:
			case ZONE_TIMESTAMP:
				return OFFSET_TIMESTAMP_CHAR_SIZE_ESTIMATE;
		}
		return 1;
	}

	private Expression abs(Expression expression) {
		return new SelfRenderingFunctionSqlAstExpression<>(
				"abs",
				findSelfRenderingFunction( "abs", 2 ),
				List.of( expression ),
				(ReturnableType<?>) expression.getExpressionType(),
				expression.getExpressionType()
		);
	}

	private Expression lpad(Expression expression, int stringLength, String padString) {
		final var stringType = getStringType();
		final var lpad = findSelfRenderingFunction( "lpad", 3 );
		return new SelfRenderingFunctionSqlAstExpression<>(
				"lpad",
				lpad,
				List.of( expression,
						new QueryLiteral<>( stringLength, getIntegerType() ),
						new QueryLiteral<>( padString, stringType ) ),
				stringType,
				stringType
		);
	}

	private FunctionRenderer findSelfRenderingFunction(String functionName, int argumentCount) {
		final var functionDescriptor =
				sessionFactory.getQueryEngine().getSqmFunctionRegistry()
						.findFunctionDescriptor( functionName );
		final var sqmFunctionDescriptor =
				functionDescriptor instanceof MultipatternSqmFunctionDescriptor multiPatternFunction
						? multiPatternFunction.getFunction( argumentCount )
						: functionDescriptor;
		return (FunctionRenderer) sqmFunctionDescriptor;
	}

	/**
	 * Casts a number expression to a string with the given precision and scale.
	 */
	protected Expression castNumberToString(Expression expression, int precision, int scale) {
		final var stringType = getStringType();
		final var concat = findSelfRenderingFunction( "concat", 2 );

		final var signExpression = new CaseSearchedExpression( stringType );
		signExpression.when(
				new ComparisonPredicate(
						expression,
						ComparisonOperator.LESS_THAN,
						new QueryLiteral<>( 0, getIntegerType() )
				),
				new QueryLiteral<>( "-", stringType )
		);
		signExpression.otherwise( new QueryLiteral<>( "-", stringType )  );
		final int stringLength = precision + ( scale > 0 ? ( scale + 1 ) : 0 );
		return new SelfRenderingFunctionSqlAstExpression<>(
				"concat",
				concat,
				List.of(
						signExpression,
						lpad( castToString( abs( expression ) ), stringLength, "0" )
				),
				stringType,
				stringType
		);
	}

	private Expression castToString(SqlAstNode node) {
		final var stringType = getStringType();
		return new SelfRenderingFunctionSqlAstExpression<>(
				"cast",
				castFunction(),
				List.of( node, new CastTarget( stringType ) ),
				stringType,
				stringType
		);
	}

	private TableReference findTableReferenceByTableId(String tableExpression) {
		final var currentQuerySpec = (QuerySpec) getCurrentQueryPart();
		return currentQuerySpec.getFromClause().queryTableReferences(
				tableReference -> {
					if ( tableExpression.equals( tableReference.getTableId() ) ) {
						return tableReference;
					}
					return null;
				}
		);
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// QuerySpec

	@Override
	public final void visitQueryGroup(QueryGroup queryGroup) {
		if ( !dialect.getSetOperationSupport().supports( queryGroup.getSetOperator() ) ) {
			throw new UnsupportedOperationException(
					"Set operator " + queryGroup.getSetOperator() + " is not supported by "
							+ dialect.getClass().getName()
			);
		}
		consumeLateralJoinPredicate();
		if ( queryGroup.isOrderByInherited() && queryGroup.hasSortSpecifications() ) {
			renderQueryGroupWithInheritedOrder( queryGroup );
		}
		else {
			renderQueryGroup( queryGroup );
		}
	}

	/**
	 * An inherited sort expression need not be selected by the wrapped query.
	 * Expose it in the derived table, but keep it out of the outer select list,
	 * especially when this query is used as a scalar or an IN subquery.
	 */
	private void renderQueryGroupWithInheritedOrder(QueryGroup queryGroup) {
		assert queryGroup.getQueryParts().size() == 1;
		final var nestedQuery = copyForInheritedOrder( queryGroup.getQueryParts().get( 0 ), true );
		final var selections = nestedQuery.getFirstQuerySpec().getSelectClause().getSqlSelections();
		final int selectionCount = selections.size();
		final var alias = "grp_" + queryGroupAliasCounter++ + '_';
		final var wrapper = new QuerySpec( queryGroup.isRoot(), 1 );
		for ( int i = 0; i < selectionCount; i++ ) {
			final var selection = selections.get( i );
			wrapper.getSelectClause().addSqlSelection( new SqlSelectionImpl(
					selection.getJdbcResultSetIndex(),
					selection.getValuesArrayPosition(),
					new ColumnReference(
							alias,
							"c" + i,
							false,
							null,
							selection.getExpressionType().getSingleJdbcMapping()
					),
					selection.isVirtual()
			) );
		}
		for ( var sort : queryGroup.getSortSpecifications() ) {
			final var expression = sort.getSortExpression();
			final var tuple = getSqlTuple( expression );
			if ( tuple == null ) {
				addInheritedSort( wrapper, selections, alias, sort, expression );
			}
			else {
				for ( var element : tuple.getExpressions() ) {
					addInheritedSort( wrapper, selections, alias, sort, element );
				}
			}
		}
		final List<String> columnNames = new ArrayList<>( selections.size() );
		for ( int i = 0; i < selections.size(); i++ ) {
			columnNames.add( "c" + i );
		}
		wrapper.getFromClause().addRoot( new QueryPartTableGroup(
				null,
				null,
				new SelectStatement( nestedQuery ),
				alias,
				columnNames,
				false,
				true,
				sessionFactory
		) );
		wrapper.setOffsetClauseExpression( queryGroup.getOffsetClauseExpression() );
		wrapper.setFetchClauseExpression( queryGroup.getFetchClauseExpression(), queryGroup.getFetchClauseType() );
		wrapper.accept( this );
	}

	private static QueryPart copyForInheritedOrder(QueryPart queryPart, boolean derivedTable) {
		final QueryPart copy;
		if ( queryPart instanceof QueryGroup group ) {
			final var groupCopy = new QueryGroup(
					group.isRoot(),
					group.getSetOperator(),
					group.getQueryParts().stream().map( part -> copyForInheritedOrder( part, false ) ).toList()
			);
			groupCopy.setOrderByInherited( group.isOrderByInherited() );
			copy = groupCopy;
		}
		else {
			final var spec = (QuerySpec) queryPart;
			final var specCopy = new QuerySpec( spec.isRoot(), spec.getFromClause().getRoots().size() );
			spec.getFromClause().getRoots().forEach( specCopy.getFromClause()::addRoot );
			spec.getSelectClause().getSqlSelections().forEach( specCopy.getSelectClause()::addSqlSelection );
			specCopy.getSelectClause().makeDistinct( spec.getSelectClause().isDistinct() );
			specCopy.applyPredicate( spec.getWhereClauseRestrictions() );
			specCopy.setGroupByClauseExpressions( spec.getGroupByClauseExpressions() );
			specCopy.setHavingClauseRestrictions( spec.getHavingClauseRestrictions() );
			specCopy.applyLockingOf( spec );
			copy = specCopy;
		}
		if ( !derivedTable || queryPart.hasOffsetOrFetchClause() ) {
			// not every database accepts an 'order by' in a derived table with no limit
			queryPart.visitSortSpecifications( copy::addSortSpecification );
		}
		copy.setOffsetClauseExpression( queryPart.getOffsetClauseExpression() );
		copy.setFetchClauseExpression( queryPart.getFetchClauseExpression(), queryPart.getFetchClauseType() );
		return copy;
	}

	private static void addInheritedSort(
			QuerySpec wrapper,
			List<SqlSelection> selections,
			String alias,
			SortSpecification sort,
			Expression expression
	) {
		int position;
		if ( expression instanceof SqlSelectionExpression selectionExpression ) {
			// a reference to a select item of the wrapped query
			position = selectionExpression.getSelection().getValuesArrayPosition();
		}
		else {
			position = 0;
			while ( position < selections.size()
					&& !selections.get( position ).getExpression().equals( expression ) ) {
				position++;
			}
			if ( position == selections.size() ) {
				selections.add( new SqlSelectionImpl( position, expression ) );
			}
		}
		wrapper.addSortSpecification( new SortSpecification(
				new ColumnReference(
						alias,
						"c" + position,
						false,
						null,
						selections.get( position ).getExpressionType().getSingleJdbcMapping()
				),
				sort.getSortOrder(),
				sort.getNullPrecedence(),
				sort.isIgnoreCase()
		) );
	}

	/// Render a query group.
	///
	/// This is called in the caller's context: `queryGroup` is not yet the
	/// current query part. The set operator has been validated and any pending
	/// lateral join predicate has been consumed. An override may render a
	/// wrapper and delegate to [#renderStandardQueryGroup(QueryGroup)] or to
	/// [#renderQueryGroupWithoutOrderByAndOffsetFetch(QueryGroup)].
	///
	/// The default renders the standard form.
	protected void renderQueryGroup(QueryGroup queryGroup) {
		renderStandardQueryGroup( queryGroup );
	}

	/// Render the standard form of a query group, including its order-by and
	/// offset/fetch clauses. Does not call [#renderQueryGroup(QueryGroup)].
	protected final void renderStandardQueryGroup(QueryGroup queryGroup) {
		final var paginationRequest = createPaginationRenderingRequest( queryGroup );
		final var paginationPlan = determinePaginationRenderingPlan( paginationRequest );
		if ( paginationPlan instanceof PaginationRenderingPlan.Window window
				&& !paginationRequest.isRowNumberingCurrentQueryPart()
				&& ( paginationRequest.hasOffset() || paginationRequest.hasFetch() ) ) {
			emulateFetchOffsetWithWindowFunctions( queryGroup, window.emulateFetchClause() );
		}
		else {
			doRenderQueryGroup( queryGroup, true );
		}
	}

	/**
	 * Render a query group without its order-by and offset/fetch clauses.  This
	 * supports dialect grammars which render those clauses on an outer wrapper.
	 */
	protected final void renderQueryGroupWithoutOrderByAndOffsetFetch(QueryGroup queryGroup) {
		doRenderQueryGroup( queryGroup, false );
	}

	private void doRenderQueryGroup(QueryGroup queryGroup, boolean renderOrderByAndOffsetFetchClause) {
		final var queryPartForRowNumbering = this.queryPartForRowNumbering;
		final int queryPartForRowNumberingClauseDepth = this.queryPartForRowNumberingClauseDepth;
		final boolean needsSelectAliases = this.needsSelectAliases;
		// the query group is pushed part-way through the nested rendering below
		final int queryPartStackDepth = queryPartStack.depth();
		try {
			// See the field documentation of queryPartForRowNumbering etc. for an explanation about this
			final var currentQueryPart = queryPartStack.getCurrent();
			if ( currentQueryPart != null && queryPartForRowNumberingClauseDepth != clauseStack.depth() ) {
				this.queryPartForRowNumbering = null;
				this.queryPartForRowNumberingClauseDepth = -1;
				// If explicit column aliases were defined we should still use them when rendering the select clause
				this.needsSelectAliases = columnAliases != null;
			}
			else if ( currentQueryPart != null
					&& queryPartForRowNumbering instanceof QueryGroup
					&& queryPartForRowNumbering != queryGroup ) {
				// This query group is a part of the query group being row numbered, as a query spec
				// can be. The row numbering applies to the enclosing group only, so this group
				// renders its own order by and offset/fetch clauses. The select aliases stay as they
				// are, because the enclosing group's row numbering refers to them.
				this.queryPartForRowNumbering = null;
				this.queryPartForRowNumberingClauseDepth = -1;
			}
			doRenderQueryGroup(
					queryGroup,
					queryPartForRowNumbering,
					currentQueryPart,
					renderOrderByAndOffsetFetchClause
			);
		}
		finally {
			// only leave the query group if rendering got far enough to enter it
			if ( queryPartStack.depth() > queryPartStackDepth ) {
				queryPartStack.pop();
			}
			this.queryPartForRowNumbering = queryPartForRowNumbering;
			this.queryPartForRowNumberingClauseDepth = queryPartForRowNumberingClauseDepth;
			this.needsSelectAliases = needsSelectAliases;
		}
	}

	private void doRenderQueryGroup(
			QueryGroup queryGroup,
			QueryPart queryPartForRowNumbering,
			QueryPart currentQueryPart,
			boolean renderOrderByAndOffsetFetchClause) {
		final boolean needsRowNumberingWrapper =
				needsRowNumbering( queryGroup, queryPartForRowNumbering );
		final boolean needsQueryGroupWrapper =
				nonsimpleQueryGrouping( currentQueryPart );
		final boolean needsParenthesis =
				needsParenthesesAroundQueryGroup(
						queryGroup,
						currentQueryPart,
						needsRowNumberingWrapper,
						needsQueryGroupWrapper
				);
		if ( needsParenthesis ) {
			appendSql( OPEN_PARENTHESIS );
		}
		// A pagination prefix like TOP is rendered on the wrapper, so the order by
		// must be rendered on the wrapper as well
		final PaginationRenderingPlan paginationPrefixPlan =
				renderOrderByAndOffsetFetchClause && !needsRowNumberingWrapper
						? determinePaginationPrefixPlan( queryGroup )
						: null;
		final String queryGroupAlias =
				wrapQueryPartsIfNecessary(
						queryGroup,
						queryPartForRowNumbering,
						needsRowNumberingWrapper,
						needsQueryGroupWrapper,
						paginationPrefixPlan
				);
		queryPartStack.push( queryGroup );
		renderQueryParts( queryGroup );

		final boolean renderOrderByInsideWrapper = renderOrderByAndOffsetFetchClause
				&& ( needsRowNumberingWrapper || needsQueryGroupWrapper )
				&& paginationPrefixPlan == null;
		if ( renderOrderByInsideWrapper ) {
			renderOrderBy( queryGroup.getSortSpecifications() );
			visitOffsetFetchClause( queryGroup );
		}
		if ( queryGroupAlias != null ) {
			appendSql( CLOSE_PARENTHESIS );
			appendSql( WHITESPACE );
			appendSql( queryGroupAlias );
			if ( additionalWherePredicate != null && !additionalWherePredicate.isEmpty() ) {
				visitWhereClause( null );
			}
		}
		if ( renderOrderByAndOffsetFetchClause && !renderOrderByInsideWrapper ) {
			renderOrderBy( queryGroup.getSortSpecifications() );
			visitOffsetFetchClause( queryGroup );
		}
		if ( needsParenthesis ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	private boolean nonsimpleQueryGrouping(QueryPart currentQueryPart) {
		return currentQueryPart instanceof QueryGroup queryGroup
			&& ( !dialect.getSetOperationSupport().supports( SIMPLE_QUERY_GROUPING )
				|| isSingleQueryPartGroup( queryGroup ) );
	}

	/// A query group with just one query part applies its own order-by and
	/// offset/fetch clauses to the result of that query part. Not every
	/// database applies them correctly when they follow a parenthesized
	/// query, so the query part is rendered as a derived table.
	private static boolean isSingleQueryPartGroup(QueryGroup queryGroup) {
		return queryGroup.getQueryParts().size() == 1;
	}

	private boolean needsRowNumbering(QueryGroup queryGroup, QueryPart queryPartForRowNumbering) {
		// If we are row numbering the current query group, this means that we can't render the
		// order by and offset fetch clause, so we must do row counting on the query group level
		return queryPartForRowNumbering == queryGroup
			|| additionalWherePredicate != null && !additionalWherePredicate.isEmpty();
	}

	private String wrapQueryPartsIfNecessary(
			QueryGroup queryGroup,
			QueryPart queryPartForRowNumbering,
			boolean needsRowNumberingWrapper,
			boolean needsQueryGroupWrapper,
			@Nullable PaginationRenderingPlan paginationPrefixPlan) {
		if ( needsRowNumberingWrapper ) {
			this.needsSelectAliases = true;
			final String queryGroupAlias = "grp_" + queryGroupAliasCounter + '_';
			queryGroupAliasCounter++;
			appendSql( "select " );
			appendSql( queryGroupAlias );
			appendSql( ".* " );
			final var firstSelectClause = queryGroup.getFirstQuerySpec().getSelectClause();
			final int sqlSelectionsSize = firstSelectClause.getSqlSelections().size();
			// We need this synthetic select clause to properly render the ORDER BY within the OVER clause
			// of the row numbering functions
			final var syntheticSelectClause = new SelectClause( sqlSelectionsSize );
			for ( int i = 0; i < sqlSelectionsSize; i++ ) {
				syntheticSelectClause.addSqlSelection(
						new SqlSelectionImpl(
								i,
								new ColumnReference(
										queryGroupAlias,
										"c" + i,
										false,
										null,
										getIntegerType()
								)
						)
				);
			}
			renderRowNumberingSelectItems( syntheticSelectClause, queryPartForRowNumbering );
			appendSql( " from " );
			appendSql( OPEN_PARENTHESIS );
			return queryGroupAlias;
		}
		else if ( needsQueryGroupWrapper || paginationPrefixPlan != null ) {
			// Query group nested inside a query group, or one whose pagination
			// is rendered as a prefix of the select list of a wrapper
			this.needsSelectAliases = true;
			final String queryGroupAlias = "grp_" + queryGroupAliasCounter + '_';
			queryGroupAliasCounter++;
			appendSql( "select " );
			if ( paginationPrefixPlan != null ) {
				renderPaginationPrefix( queryGroup, paginationPrefixPlan );
			}
			appendSql( queryGroupAlias );
			appendSql( ".* from " );
			appendSql( OPEN_PARENTHESIS );
			return queryGroupAlias;
		}
		else {
			return null;
		}
	}

	/// The plan of the pagination of the given query group, if it orders or
	/// paginates its rows, and its pagination is rendered as a prefix of the
	/// select list.
	private @Nullable PaginationRenderingPlan determinePaginationPrefixPlan(QueryGroup queryGroup) {
		if ( queryGroup.hasSortSpecifications() || hasLimit( queryGroup ) || hasOffset( queryGroup ) ) {
			final PaginationRenderingPlan plan = determinePaginationRenderingPlan( queryGroup );
			if ( plan instanceof PaginationRenderingPlan.Top
					|| plan instanceof PaginationRenderingPlan.TopStartAt
					|| plan instanceof PaginationRenderingPlan.FirstSkip
					|| plan instanceof PaginationRenderingPlan.SkipFirst
					|| plan instanceof PaginationRenderingPlan.First
					|| plan instanceof PaginationRenderingPlan.RowsTo ) {
				return plan;
			}
		}
		return null;
	}

	private void renderPaginationPrefix(QueryGroup queryGroup, PaginationRenderingPlan plan) {
		if ( plan instanceof PaginationRenderingPlan.Top top ) {
			renderTopClause( queryGroup, top.addOffset(), top.parenthesize() );
		}
		else if ( plan instanceof PaginationRenderingPlan.TopStartAt ) {
			renderTopStartAtClause( queryGroup );
		}
		else if ( plan instanceof PaginationRenderingPlan.FirstSkip ) {
			renderFirstSkipClause( queryGroup );
		}
		else if ( plan instanceof PaginationRenderingPlan.SkipFirst ) {
			renderSkipFirstClause( queryGroup );
		}
		else if ( plan instanceof PaginationRenderingPlan.First ) {
			renderFirstClause( queryGroup );
		}
		else if ( plan instanceof PaginationRenderingPlan.RowsTo ) {
			renderRowsToClause( queryGroup );
		}
	}

	private void renderQueryParts(QueryGroup queryGroup) {
		final var queryParts = queryGroup.getQueryParts();
		final String setOperatorString = ' ' + dialect.getSetOperatorSqlString( queryGroup.getSetOperator() ) + ' ';
		String separator = "";
		for ( int i = 0; i < queryParts.size(); i++ ) {
			appendSql( separator );
			queryParts.get( i ).accept( this );
			separator = setOperatorString;
		}
	}

	private boolean needsParenthesesAroundQueryGroup(
			QueryGroup queryGroup, QueryPart currentQueryPart,
			boolean needsRowNumberingWrapper, boolean needsQueryGroupWrapper) {
		return currentQueryPart instanceof QueryGroup
				// When this is query group within a query group, we can only do simple grouping
				// if that is supported, and we don't already add a query group wrapper
				? !needsRowNumberingWrapper && !needsQueryGroupWrapper
				: queryGroup.hasOffsetOrFetchClause() && !queryGroup.isRoot();
	}

	@Override
	public final void visitQuerySpec(QuerySpec querySpec) {
		renderQuerySpec( querySpec );
	}

	/// Render a query spec.
	///
	/// This is called in the caller's context: `querySpec` is not yet the current
	/// query part, and no clause of it has been entered. An override may render
	/// a wrapper around the query spec, render a replacement for it, or delegate
	/// to [#renderStandardQuerySpec(QuerySpec)] for the query spec itself or for a
	/// synthetic one, any number of times.
	///
	/// The default renders the standard form.
	protected void renderQuerySpec(QuerySpec querySpec) {
		renderStandardQuerySpec( querySpec );
	}

	/// Render the standard form of a query spec: makes it the current query
	/// part, selects any window-function pagination emulation, renders its
	/// clauses through [#renderQueryClauses(QuerySpec)] and then its locking
	/// clause. Does not call [#renderQuerySpec(QuerySpec)].
	protected final void renderStandardQuerySpec(QuerySpec querySpec) {
		final var paginationRequest = createPaginationRenderingRequest( querySpec );
		final var paginationPlan = determinePaginationRenderingPlan( paginationRequest );
		if ( paginationPlan instanceof PaginationRenderingPlan.Window window
				&& !paginationRequest.isRowNumberingCurrentQueryPart()
				&& ( paginationRequest.hasOffset() || paginationRequest.hasFetch() ) ) {
			emulateFetchOffsetWithWindowFunctions( querySpec, window.emulateFetchClause() );
			return;
		}

		// Only the locking target contributes lock targets: a query spec visited
		// before it, such as a CTE definition, must not create the strategy.
		if ( querySpec == lockingTarget && lockingClauseStrategy == null && lockOptions != null ) {
			lockingClauseStrategy = dialect.getLockingClauseStrategy( querySpec, lockOptions );
		}

		final var queryPartForRowNumbering = this.queryPartForRowNumbering;
		final int queryPartForRowNumberingClauseDepth = this.queryPartForRowNumberingClauseDepth;
		final boolean needsSelectAliases = this.needsSelectAliases;
		final var additionalWherePredicate = this.additionalWherePredicate;
		final var previousTransformedColumnsQuery = transformedColumnsQuery;
		final boolean additionalWherePredicateClosed = this.additionalWherePredicateClosed;
		try {
			this.additionalWherePredicate = null;
			this.additionalWherePredicateClosed = false;
			// See the field documentation of queryPartForRowNumbering etc. for an explanation about this
			// In addition, we also reset the row numbering if the currently row numbered query part is a query group
			// which means this query spec is a part of that query group.
			// We want the row numbering to happen on the query group level, not on the query spec level, so we reset
			final var currentQueryPart = queryPartStack.getCurrent();
			if ( currentQueryPart != null
					&& ( queryPartForRowNumbering instanceof QueryGroup
							|| queryPartForRowNumberingClauseDepth != clauseStack.depth() ) ) {
				this.queryPartForRowNumbering = null;
				this.queryPartForRowNumberingClauseDepth = -1;
			}
			final String queryGroupAlias = wrapQueryPartsIfNecessary(
					querySpec,
					currentQueryPart,
					queryPartForRowNumbering
			);
			queryPartStack.push( querySpec );
			final var query = TransformedColumnsQuery.create( querySpec,
					"tc_" + transformedColumnsQueryCounter + '_', previousTransformedColumnsQuery, sessionFactory );
			if ( query != null ) {
				transformedColumnsQueryCounter++;
				prepareTransformedColumnsSource( query.getSource(), querySpec );
				transformedColumnsQuery = query;
			}
			if ( queryGroupAlias != null ) {
				appendSql( OPEN_PARENTHESIS );
			}

			renderQueryClauses( querySpec );

			if ( querySpec == lockingTarget && needsLocking() ) {
				// Resolved here, with the target still the current query part and its
				// FROM clause traversed, whether or not this translator renders a clause.
				resolveLockingDecision();
			}
			renderForUpdateClause( querySpec );

			if ( queryGroupAlias != null ) {
				appendSql( CLOSE_PARENTHESIS );
				appendSql( queryGroupAlias );
			}
		}
		finally {
			this.queryPartStack.pop();
			this.queryPartForRowNumbering = queryPartForRowNumbering;
			this.queryPartForRowNumberingClauseDepth = queryPartForRowNumberingClauseDepth;
			this.needsSelectAliases = needsSelectAliases;
			this.additionalWherePredicate = additionalWherePredicate;
			this.transformedColumnsQuery = previousTransformedColumnsQuery;
			this.additionalWherePredicateClosed = additionalWherePredicateClosed;
		}
	}

	private String wrapQueryPartsIfNecessary(
			QuerySpec querySpec, QueryPart currentQueryPart, QueryPart queryPartForRowNumbering) {
		// We always need query wrapping if we are in a query group and if this query
		// spec has a fetch or order by clause, because of order by precedence in SQL
		if ( currentQueryPart instanceof QueryGroup
				&& ( querySpec.hasOffsetOrFetchClause() || querySpec.hasSortSpecifications() ) ) {
			// If the parent is a query group with a fetch clause, we must use a select wrapper
			// Or, if the database does not support simple query grouping, we must use a select wrapper
			if ( ( !dialect.getSetOperationSupport().supports( SIMPLE_QUERY_GROUPING )
					|| currentQueryPart.hasOffsetOrFetchClause()
					|| isSingleQueryPartGroup( (QueryGroup) currentQueryPart ) )
					// We can skip it though if this query spec is being row numbered,
					// because then we already have a wrapper
					&& queryPartForRowNumbering != querySpec ) {
				final String queryGroupAlias = " grp_" + queryGroupAliasCounter + '_';
				queryGroupAliasCounter++;
				appendSql( "select" );
				appendSql( queryGroupAlias );
				appendSql( ".* from " );
				// We need to assign aliases when we render a query spec as subquery to avoid clashing aliases
				this.needsSelectAliases = true;
				return queryGroupAlias;
			}
			else if ( !dialect.getSetOperationSupport().supports( DUPLICATE_SELECT_ITEMS ) ) {
				this.needsSelectAliases = this.needsSelectAliases || hasDuplicateSelectItems( querySpec );
				return "";
			}
			else {
				return "";
			}
		}
		else {
			return null;
		}
	}

	protected void renderQueryClauses(QuerySpec querySpec) {
		visitSelectClause( querySpec.getSelectClause() );
		renderFromWhereGroupBy( querySpec, getGroupBySelectItemReferenceStrategy() );
		visitHavingClause( querySpec );
		renderOrderBy( querySpec.getSortSpecifications() );
		visitOffsetFetchClause( querySpec );
	}

	protected void renderFromWhereGroupBy(QuerySpec querySpec, SelectItemReferenceStrategy referenceStrategy) {
		visitFromClause( querySpec.getFromClause() );
		visitWhereClause( querySpec.getWhereClauseRestrictions() );
		visitGroupByClause( querySpec, referenceStrategy );
	}

	/// Select how this translator refers to select items in a `group by` clause.
	///
	/// Return one non-null stable choice without mutating the request or renderer
	/// state. Override this focused hook instead of replacing group-by traversal.
	///
	/// @return the select-item reference strategy
	/// @see SelectItemReferenceStrategy
	/// @since 8.0
	@SPI({ IMPLEMENT, SUPPLY })
	protected SelectItemReferenceStrategy getGroupBySelectItemReferenceStrategy() {
		return SelectItemReferenceStrategy.EXPRESSION;
	}

	/// Prepares the derived table which reads the
	/// [transformed columns][ColumnReference#getValueTransformer] of the given
	/// query before grouping or duplicate elimination.
	///
	/// @param source the query of the derived table
	/// @param querySpec the query which reads the derived table
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	protected void prepareTransformedColumnsSource(QuerySpec source, QuerySpec querySpec) {
	}

	private boolean hasDuplicateSelectItems(QuerySpec querySpec) {
		final var sqlSelections = querySpec.getSelectClause().getSqlSelections();
		final var map = new IdentityHashMap<Expression, Boolean>( sqlSelections.size() );
		for ( int i = 0; i < sqlSelections.size(); i++ ) {
			if ( map.put( sqlSelections.get( i ).getExpression(), Boolean.TRUE ) != null ) {
				return true;
			}
		}
		return false;
	}

	protected final void visitWhereClause(Predicate whereClauseRestrictions) {
		if ( transformedColumnsQuery != null && transformedColumnsQuery.getQuerySpec() == queryPartStack.getCurrent() ) {
			// The original restrictions are evaluated inside the projection of transformed columns.
			return;
		}
		final var restrictions = nonemptyPredicate( whereClauseRestrictions );
		final var additionalRestrictions = nonemptyPredicate( additionalWherePredicate );
		additionalWherePredicate = null;
		if ( restrictions == null && additionalRestrictions == null ) {
			return;
		}
		final boolean wasClosed = additionalWherePredicateClosed;
		additionalWherePredicateClosed = true;
		try {
			withClause( Clause.WHERE, () -> renderWhereClause( restrictions, additionalRestrictions ) );
		}
		finally {
			additionalWherePredicateClosed = wasClosed;
		}
	}

	private static Predicate nonemptyPredicate(Predicate predicate) {
		return predicate == null || predicate.isEmpty() ? null : predicate;
	}

	/// Renders the complete WHERE clause, including leading space and keyword,
	/// inside WHERE with caller statement/query-part and parameter mode intact.
	/// At least one argument is non-null; absent or empty restrictions are null.
	/// Both trees are borrowed and may be the same object: do not retain, mutate
	/// or deduplicate them. In particular, do not use
	/// [Predicate#combinePredicates(Predicate, Predicate)], which can mutate the
	/// first argument. Render each argument's role once, preserving grouping and
	/// binder order. The additional value is detached before this call; additions
	/// to this collector are rejected while rendering, but nested query specs
	/// have independent collectors. Override grammar or call `super` once.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderWhereClause(Predicate restrictions, Predicate additionalRestrictions) {
		appendSql( " where " );
		if ( restrictions != null && additionalRestrictions != null ) {
			appendSql( OPEN_PARENTHESIS );
			restrictions.accept( this );
			appendSql( ") and (" );
			additionalRestrictions.accept( this );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			( restrictions == null ? additionalRestrictions : restrictions ).accept( this );
		}
	}

	/// Inspects explicit and pending restrictions without consuming them.
	///
	/// @since 8.0
	@SPI(USE)
	protected final boolean hasWhere(Predicate whereClauseRestrictions) {
		return nonemptyPredicate( whereClauseRestrictions ) != null
				|| nonemptyPredicate( additionalWherePredicate ) != null;
	}

	protected Expression resolveAliasedExpression(Expression expression) {
		// This can happen when using window functions for emulating the offset/fetch clause of a query group
		// But in that case we always use a SqlSelectionExpression anyway, so this is fine as it doesn't need resolving
		if ( queryPartStack.getCurrent() == null ) {
			return ( (SqlSelectionExpression) expression ).getSelection().getExpression();
		}
		return resolveAliasedExpression(
				queryPartStack.getCurrent().getFirstQuerySpec().getSelectClause().getSqlSelections(),
				expression
		);
	}

	protected Expression resolveAliasedExpression(List<SqlSelection> sqlSelections, Expression expression) {
		if ( expression instanceof Literal literal ) {
			return literal.getLiteralValue() instanceof Integer integer
					? sqlSelections.get( integer ).getExpression()
					: expression;
		}
		else if ( expression instanceof SqlSelectionExpression selectionExpression ) {
			return selectionExpression.getSelection().getExpression();
		}
		else if ( expression instanceof PathInterpretation<?> pathInterpretation
					&& pathInterpretation.getSqlExpression() instanceof SqlSelectionExpression selectionExpression ) {
			return selectionExpression.getSelection().getExpression();
		}
		else {
			return expression;
		}
	}

	protected Expression resolveExpressionToAlias(Expression expression) {
		final int index;
		if ( expression instanceof SqlSelectionExpression selectionExpression ) {
			index = selectionExpression.getSelection().getValuesArrayPosition();
		}
		else if ( expression instanceof PathInterpretation<?> pathInterpretation
					&& pathInterpretation.getSqlExpression() instanceof SqlSelectionExpression selectionExpression ) {
			index = selectionExpression.getSelection().getValuesArrayPosition();
		}
		else {
			return expression;
		}
		return new ColumnReference(
				(String) null,
				"c" + index,
				false,
				null,
				expression.getExpressionType().getSingleJdbcMapping()
		);
	}

	protected final void visitGroupByClause(QuerySpec querySpec, SelectItemReferenceStrategy referenceStrategy) {
		visitGroupByClause( querySpec.getGroupByClauseExpressions(), referenceStrategy );
	}

	protected final void visitGroupByClause(List<Expression> partitionExpressions, SelectItemReferenceStrategy referenceStrategy) {
		if ( !partitionExpressions.isEmpty() ) {
			try {
				clauseStack.push( Clause.GROUP );
				appendSql( " group by " );
				visitPartitionExpressions( partitionExpressions, referenceStrategy );
			}
			finally {
				clauseStack.pop();
			}
		}
	}

	protected final void visitPartitionByClause(List<Expression> partitionExpressions) {
		if ( !partitionExpressions.isEmpty() ) {
			if ( !getDialect().getWindowFunctionSupport()
					.supports( WindowFunctionSupport.Feature.PARTITION_BY ) ) {
				throw new UnsupportedOperationException( "Window PARTITION BY is not supported by this Dialect" );
			}
			try {
				clauseStack.push( Clause.PARTITION );
				appendSql( "partition by " );
				visitPartitionExpressions( partitionExpressions, SelectItemReferenceStrategy.EXPRESSION );
			}
			finally {
				clauseStack.pop();
			}
		}
	}

	protected final void visitPartitionExpressions(
			List<Expression> partitionExpressions,
			SelectItemReferenceStrategy referenceStrategy) {
		final Function<Expression, Expression> resolveAliasExpression = switch ( referenceStrategy ) {
			case POSITION -> Function.identity();
			case ALIAS -> this::resolveExpressionToAlias;
			case EXPRESSION -> this::resolveAliasedExpression;
		};
		visitPartitionExpressions( partitionExpressions, resolveAliasExpression,
				referenceStrategy == SelectItemReferenceStrategy.EXPRESSION );
	}

	protected final void visitPartitionExpressions(
			List<Expression> partitionExpressions,
			Function<Expression, Expression> resolveAliasExpression,
			boolean inlineParametersOfAliasedExpressions) {
		String separator = "";
		for ( var partitionExpression : partitionExpressions ) {
			final var sqlTuple = getSqlTuple( partitionExpression );
			if ( sqlTuple != null ) {
				for ( var e : sqlTuple.getExpressions() ) {
					appendSql( separator );
					final var resolved = resolveAliasExpression.apply( e );
					renderPartitionItem( resolved, inlineParametersOfAliasedExpressions && resolved != e );
					separator = COMMA_SEPARATOR;
				}
			}
			else {
				appendSql( separator );
				final var resolved = resolveAliasExpression.apply( partitionExpression );
				renderPartitionItem(
						resolved,
						inlineParametersOfAliasedExpressions && resolved != partitionExpression
				);
			}
			separator = COMMA_SEPARATOR;
		}
	}

	private void renderPartitionItem(Expression expression, boolean inlineParameters) {
		if ( inlineParameters ) {
			final var original = parameterRenderingMode;
			try {
				parameterRenderingMode = SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS;
				renderPartitionItem( expression );
			}
			finally {
				parameterRenderingMode = original;
			}
		}
		else {
			renderPartitionItem( expression );
		}
	}

	protected void renderPartitionItem(Expression expression) {
		if ( expression instanceof Literal ) {
			appendSql( "()" );
		}
		else if ( expression instanceof Summarization summarization ) {
			appendSql( summarization.getKind().sqlText() );
			appendSql( OPEN_PARENTHESIS );
			renderCommaSeparated( summarization.getGroupings() );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			expression.accept( this );
		}
	}

	protected final void visitHavingClause(QuerySpec querySpec) {
		final var havingClauseRestrictions = querySpec.getHavingClauseRestrictions();
		if ( havingClauseRestrictions != null && !havingClauseRestrictions.isEmpty() ) {
			appendSql( " having " );

			clauseStack.push( Clause.HAVING );
			try {
				havingClauseRestrictions.accept( this );
			}
			finally {
				clauseStack.pop();
			}
		}
	}

	protected void renderOrderBy(List<SortSpecification> sortSpecifications) {
		// If we have a query part for row numbering, there is no need to render the order by clause
		// as that is part of the row numbering window function already, by which we then order by in the outer query
		if ( queryPartForRowNumbering == null ) {
			renderOrderByClause( sortSpecifications );
		}
	}

	/**
	 * Render a standard order-by clause, including its leading whitespace.
	 */
	protected final void renderOrderByClause(List<SortSpecification> sortSpecifications) {
		doRenderOrderBy( true, sortSpecifications );
	}

	/**
	 * Sort by each column just once, since some databases reject an order by
	 * clause which repeats a column, and since sorting again by a column never
	 * changes the order.
	 */
	private List<SortSpecification> distinctSortSpecifications(List<SortSpecification> sortSpecifications) {
		if ( sortSpecifications.size() == 1 && getSqlTuple( sortSpecifications.get( 0 ).getSortExpression() ) == null ) {
			return sortSpecifications;
		}
		final List<SortSpecification> distinct = new ArrayList<>( sortSpecifications.size() );
		for ( var sortSpecification : sortSpecifications ) {
			final var sqlTuple = getSqlTuple( sortSpecification.getSortExpression() );
			if ( sqlTuple == null ) {
				addUnlessSorted( distinct, sortSpecification );
			}
			else {
				for ( var expression : sqlTuple.getExpressions() ) {
					addUnlessSorted( distinct, sortSpecification.withSortExpression( expression ) );
				}
			}
		}
		return distinct;
	}

	private static void addUnlessSorted(List<SortSpecification> sortSpecifications, SortSpecification added) {
		for ( var sortSpecification : sortSpecifications ) {
			if ( sortSpecification.isIgnoreCase() == added.isIgnoreCase()
					&& isSameSortExpression( sortSpecification.getSortExpression(), added.getSortExpression() ) ) {
				return;
			}
		}
		sortSpecifications.add( added );
	}

	private static boolean isSameSortExpression(Expression first, Expression second) {
		if ( first == second ) {
			return true;
		}
		final var lhs = first instanceof PathInterpretation<?> path ? path.getSqlExpression() : first;
		final var rhs = second instanceof PathInterpretation<?> path ? path.getSqlExpression() : second;
		if ( lhs instanceof SqlSelectionExpression left && rhs instanceof SqlSelectionExpression right
				&& left.getSelection().getValuesArrayPosition() == right.getSelection().getValuesArrayPosition() ) {
			return true;
		}
		final var column = lhs.getColumnReference();
		return column != null && column.equals( rhs.getColumnReference() );
	}

	@Internal
	private void doRenderOrderBy(boolean addWhitespace, List<SortSpecification> sortSpecifications) {
		if ( sortSpecifications != null && !sortSpecifications.isEmpty() ) {
			if ( addWhitespace ) {
				appendSql( WHITESPACE );
			}
			appendSql( "order by " );

			clauseStack.push( Clause.ORDER );
			try {
				String separator = NO_SEPARATOR;
				for ( var sortSpecification : distinctSortSpecifications( sortSpecifications ) ) {
					appendSql( separator );
					visitSortSpecification( sortSpecification );
					separator = COMMA_SEPARATOR;
				}
			}
			finally {
				clauseStack.pop();
			}
		}
		else if ( clauseStack.getCurrent() == Clause.OVER ) {
			final int sqlLength = sqlBuffer.length();
			if ( addWhitespace ) {
				appendSql( WHITESPACE );
			}
			renderEmptyOrderBy();
			if ( sqlBuffer.length() == sqlLength + ( addWhitespace ? 1 : 0 ) ) {
				sqlBuffer.setLength( sqlLength );
			}
		}
	}

	/**
	 * Render the ordering required by a window with no sort specifications.
	 * The default implementation renders nothing.
	 */
	protected void renderEmptyOrderBy() {
	}

	protected void emulateSelectTupleComparison(
			List<SqlSelection> lhsSelections,
			List<? extends SqlAstNode> rhsExpressions,
			ComparisonOperator operator,
			boolean indexOptimized) {
		final List<? extends SqlAstNode> lhsExpressions;
		if ( lhsSelections.size() == rhsExpressions.size() ) {
			lhsExpressions = lhsSelections;
		}
		else if ( lhsSelections.size() == 1 ) {
			lhsExpressions = getSqlTuple( lhsSelections.get( 0 ).getExpression() ).getExpressions();
		}
		else {
			final var list = new ArrayList<Expression>( rhsExpressions.size() );
			for ( var lhsSelection : lhsSelections ) {
				list.addAll( getSqlTuple( lhsSelection.getExpression() ).getExpressions() );
			}
			lhsExpressions = list;
		}
		emulateTupleComparison( lhsExpressions, rhsExpressions, operator, indexOptimized );
	}

	/**
	 * A tuple comparison like <code>(a, b) &gt; (1, 2)</code> can be emulated through it logical definition: <code>a &gt; 1 or a = 1 and b &gt; 2</code>.
	 * The normal tuple comparison emulation is not very index friendly though because of the top level OR predicate.
	 * Index optimized emulation of tuple comparisons puts an AND predicate on the top level.
	 * The effect of that is, that the database can do an index seek to efficiently find a superset of matching rows.
	 * Generally, it is sufficient to just add a broader predicate like for <code>(a, b) &gt; (1, 2)</code> we add <code>a &gt;= 1 and (..)</code>.
	 * But we can further optimize this if we just remove the non-matching parts from this too broad predicate.
	 * For <code>(a, b, c) &gt; (1, 2, 3)</code> we use the broad predicate <code>a &gt;= 1</code> and then want to remove rows where <code>a = 1 and (b, c) &lt;= (2, 3)</code>
	 */
	protected void emulateTupleComparison(
			final List<? extends SqlAstNode> lhsExpressions,
			final List<? extends SqlAstNode> rhsExpressions,
			ComparisonOperator operator,
			boolean indexOptimized) {
		final boolean isCurrentWhereClause = clauseStack.getCurrent() == Clause.WHERE;
		if ( isCurrentWhereClause ) {
			appendSql( OPEN_PARENTHESIS );
		}

		final int size = lhsExpressions.size();
		assert size == rhsExpressions.size();
		switch ( operator ) {
			case DISTINCT_FROM:
				appendSql( "not " );
			case NOT_DISTINCT_FROM: {
				if ( dialect.getSetOperationSupport().supports( SetOperator.INTERSECT ) ) {
					appendSql( "exists (select " );
					renderCommaSeparatedSelectExpression( lhsExpressions );
					appendSql( getSelectOnlyFromClause() );
					appendSql( " " );
					appendSql( getDialect().getSetOperatorSqlString( SetOperator.INTERSECT ) );
					appendSql( " select " );
					renderCommaSeparatedSelectExpression( rhsExpressions );
					appendSql( getSelectOnlyFromClause() );
					appendSql( CLOSE_PARENTHESIS );
				}
				else {
					appendSql( "exists (select 1 from " );
					appendSql( getSingleRowTableExpression() );
					if ( getDialect().getSingleRowTableSupport().canBeAliased() ) {
						appendSql( " d_" );
						if ( getDialect().getSingleRowTableSupport().needsColumnAlias() ) {
							appendSql( "(c0)" );
						}
					}
					appendSql( " where (" );
					String separator = NO_SEPARATOR;
					for ( int i = 0; i < size; i++ ) {
						appendSql( separator );
						lhsExpressions.get( i ).accept( this );
						appendSql( '=' );
						rhsExpressions.get( i ).accept( this );
						appendSql( " or " );
						lhsExpressions.get( i ).accept( this );
						appendSql( " is null and " );
						rhsExpressions.get( i ).accept( this );
						appendSql( " is null" );
						separator = ") and (";
					}
					appendSql( "))" );
				}
				break;
			}
			case EQUAL: {
				final String operatorText = operator.sqlText();
				String separator = NO_SEPARATOR;
				for ( int i = 0; i < size; i++ ) {
					appendSql( separator );
					lhsExpressions.get( i ).accept( this );
					appendSql( operatorText );
					rhsExpressions.get( i ).accept( this );
					separator = " and ";
				}
				break;
			}
			case NOT_EQUAL: {
				final String operatorText = operator.sqlText();
				String separator = NO_SEPARATOR;
				for ( int i = 0; i < size; i++ ) {
					appendSql( separator );
					lhsExpressions.get( i ).accept( this );
					appendSql( operatorText );
					rhsExpressions.get( i ).accept( this );
					separator = " or ";
				}
				break;
			}
			case LESS_THAN_OR_EQUAL:
				// Optimized (a, b) <= (1, 2) as: a <= 1 and not (a = 1 and b > 2)
				// Normal    (a, b) <= (1, 2) as: a <  1 or a = 1 and (b <= 2)
			case GREATER_THAN_OR_EQUAL:
				// Optimized (a, b) >= (1, 2) as: a >= 1 and not (a = 1 and b < 2)
				// Normal    (a, b) >= (1, 2) as: a >  1 or a = 1 and (b >= 2)
			case LESS_THAN:
				// Optimized (a, b) <  (1, 2) as: a <= 1 and not (a = 1 and b >= 2)
				// Normal    (a, b) <  (1, 2) as: a <  1 or a = 1 and (b < 2)
			case GREATER_THAN: {
				// Optimized (a, b) >  (1, 2) as: a >= 1 and not (a = 1 and b <= 2)
				// Normal    (a, b) >  (1, 2) as: a >  1 or a = 1 and (b > 2)
				if ( indexOptimized ) {
					lhsExpressions.get( 0 ).accept( this );
					appendSql( operator.broader().sqlText() );
					rhsExpressions.get( 0 ).accept( this );
					appendSql( " and not " );
					final String negatedOperatorText = operator.negated().sqlText();
					emulateTupleComparisonSimple(
							lhsExpressions,
							rhsExpressions,
							negatedOperatorText,
							negatedOperatorText,
							true
					);
				}
				else {
					emulateTupleComparisonSimple(
							lhsExpressions,
							rhsExpressions,
							operator.sharper().sqlText(),
							operator.sqlText(),
							false
					);
				}
				break;
			}
		}

		if ( isCurrentWhereClause ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected void renderExpressionsAsSubquery(final List<? extends Expression> expressions) {
		withClause( Clause.SELECT, () -> {
			appendSql( "select " );

			renderCommaSeparatedSelectExpression( expressions );
			appendSql( getSelectOnlyFromClause() );
		} );
	}

	private void emulateTupleComparisonSimple(
			final List<? extends SqlAstNode> lhsExpressions,
			final List<? extends SqlAstNode> rhsExpressions,
			final String operatorText,
			final String finalOperatorText,
			final boolean optimized) {
		// Render (a, b) OP (1, 2) as: (a OP 1 or a = 1 and b FINAL_OP 2)

		final int size = lhsExpressions.size();
		final int lastIndex = size - 1;

		appendSql( OPEN_PARENTHESIS );
		String separator = NO_SEPARATOR;

		int i;
		if ( optimized ) {
			i = 1;
		}
		else {
			lhsExpressions.get( 0 ).accept( this );
			appendSql( operatorText );
			rhsExpressions.get( 0 ).accept( this );
			separator = " or ";
			i = 1;
		}

		for ( ; i < lastIndex; i++ ) {
			// Render the equals parts
			appendSql( separator );
			lhsExpressions.get( i - 1 ).accept( this );
			appendSql( '=' );
			rhsExpressions.get( i - 1 ).accept( this );

			// Render the actual operator part for the current component
			appendSql( " and (" );
			lhsExpressions.get( i ).accept( this );
			appendSql( operatorText );
			rhsExpressions.get( i ).accept( this );
			separator = " or ";
		}

		// Render the equals parts
		appendSql( separator );
		lhsExpressions.get( lastIndex - 1 ).accept( this );
		appendSql( '=' );
		rhsExpressions.get( lastIndex - 1 ).accept( this );

		// Render the actual operator part for the current component
		appendSql( " and " );
		lhsExpressions.get( lastIndex ).accept( this );
		appendSql( finalOperatorText );
		rhsExpressions.get( lastIndex ).accept( this );

		// Close all opened parenthesis
		for ( i = optimized ? 1 : 0; i < lastIndex + 1; i++ ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected void renderSelectSimpleComparison(final List<SqlSelection> lhsExpressions, Expression expression, ComparisonOperator operator) {
		renderComparison( lhsExpressions.get( 0 ).getExpression(), operator, expression );
	}

	protected void renderSelectTupleComparison(final List<SqlSelection> lhsExpressions, SqlTuple tuple, ComparisonOperator operator) {
		renderTupleComparisonStandard( lhsExpressions, tuple, operator );
	}

	protected void renderTupleComparisonStandard(
			final List<SqlSelection> lhsExpressions,
			SqlTuple tuple,
			ComparisonOperator operator) {
		appendSql( OPEN_PARENTHESIS );
		String separator = NO_SEPARATOR;
		for ( var lhsExpression : lhsExpressions ) {
			appendSql( separator );
			lhsExpression.getExpression().accept( this );
			separator = COMMA_SEPARATOR;
		}
		appendSql( CLOSE_PARENTHESIS );
		appendSql( operator.sqlText() );
		tuple.accept( this );
	}

	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		if ( ( operator == ComparisonOperator.DISTINCT_FROM
				|| operator == ComparisonOperator.NOT_DISTINCT_FROM )
				&& !dialect.getPredicateSupport().supports( DISTINCT_FROM ) ) {
			renderComparisonEmulateCase( lhs, operator, rhs );
		}
		else {
			renderComparisonStandard( lhs, operator, rhs );
		}
	}

	protected void renderComparisonStandard(Expression lhs, ComparisonOperator operator, Expression rhs) {
		lhs.accept( this );
		appendSql( operator.sqlText() );
		rhs.accept( this );
	}

	protected void renderComparisonDistinctOperator(Expression lhs, ComparisonOperator operator, Expression rhs) {
		final boolean notWrapper;
		final String operatorText;
		switch ( operator ) {
			case DISTINCT_FROM:
				notWrapper = true;
				operatorText = "<=>";
				break;
			case NOT_DISTINCT_FROM:
				notWrapper = false;
				operatorText = "<=>";
				break;
			default:
				notWrapper = false;
				operatorText = operator.sqlText();
				break;
		}
		if ( notWrapper ) {
			appendSql( "not(" );
		}
		lhs.accept( this );
		appendSql( operatorText );
		rhs.accept( this );
		if ( notWrapper ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected void renderComparisonEmulateDecode(Expression lhs, ComparisonOperator operator, Expression rhs) {
		renderComparisonEmulateDecode( lhs, operator, rhs, SqlAstNodeRenderingMode.DEFAULT );
	}

	protected void renderComparisonEmulateDecode(
			Expression lhs,
			ComparisonOperator operator,
			Expression rhs,
			SqlAstNodeRenderingMode firstArgRenderingMode) {
		switch ( operator ) {
			case DISTINCT_FROM:
				appendSql( "decode(" );
				render( lhs, firstArgRenderingMode );
				appendSql( ',' );
				rhs.accept( this );
				appendSql( ",0,1)=1" );
				break;
			case NOT_DISTINCT_FROM:
				appendSql( "decode(" );
				render( lhs, firstArgRenderingMode );
				appendSql( ',' );
				rhs.accept( this );
				appendSql( ",0,1)=0" );
				break;
			default:
				lhs.accept( this );
				appendSql( operator.sqlText() );
				rhs.accept( this );
				break;
		}
	}

	protected void renderComparisonEmulateCase(Expression lhs, ComparisonOperator operator, Expression rhs) {
		switch ( operator ) {
			case DISTINCT_FROM:
				appendSql( "case when " );
				lhs.accept( this );
				appendSql( '=' );
				rhs.accept( this );
				appendSql( " or " );
				lhs.accept( this );
				appendSql( " is null and " );
				rhs.accept( this );
				appendSql( " is null then 0 else 1 end=1" );
				break;
			case NOT_DISTINCT_FROM:
				appendSql( "case when " );
				lhs.accept( this );
				appendSql( '=' );
				rhs.accept( this );
				appendSql( " or " );
				lhs.accept( this );
				appendSql( " is null and " );
				rhs.accept( this );
				appendSql( " is null then 0 else 1 end=0" );
				break;
			default:
				lhs.accept( this );
				appendSql( operator.sqlText() );
				rhs.accept( this );
				break;
		}
	}

	protected void renderComparisonEmulateIntersect(Expression lhs, ComparisonOperator operator, Expression rhs) {
		if ( ( operator == ComparisonOperator.DISTINCT_FROM || operator == ComparisonOperator.NOT_DISTINCT_FROM )
				&& !dialect.getSetOperationSupport().supports( SetOperator.INTERSECT ) ) {
			renderComparisonEmulateCase( lhs, operator, rhs );
			return;
		}
		switch ( operator ) {
			case DISTINCT_FROM:
				appendSql( "not " );
			case NOT_DISTINCT_FROM: {
				appendSql( "exists (select " );
				withClause( Clause.SELECT, () -> {
					renderSqlSelectExpression( lhs );
					appendSql( getSelectOnlyFromClause() );
					appendSql( " " );
					appendSql( dialect.getSetOperatorSqlString( SetOperator.INTERSECT ) );
					appendSql( " select " );
					renderSqlSelectExpression( rhs );
					appendSql( getSelectOnlyFromClause() );
				} );
				appendSql( CLOSE_PARENTHESIS );
				return;
			}
		}
		lhs.accept( this );
		appendSql( operator.sqlText() );
		rhs.accept( this );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// ORDER BY clause

	@Override
	public final void visitSortSpecification(SortSpecification sortSpecification) {
		final var sortExpression = sortSpecification.getSortExpression();
		final var transformer = opaqueTransformer( sortExpression );
		if ( transformer != null ) {
			throw new SemanticException( "Cannot order by " + transformer.getValueDescription() );
		}
		final var nullPrecedence = sortSpecification.getNullPrecedence();
		final var sortOrder = sortSpecification.getSortOrder();
		final boolean ignoreCase = sortSpecification.isIgnoreCase();
		final var sqlTuple = getSqlTuple( sortExpression );
		if ( sqlTuple != null ) {
			String separator = NO_SEPARATOR;
			for ( var expression : sqlTuple.getExpressions() ) {
				appendSql( separator );
				renderSortSpecification( expression, sortOrder, nullPrecedence, ignoreCase );
				separator = COMMA_SEPARATOR;
			}
		}
		else {
			renderSortSpecification( sortExpression, sortOrder, nullPrecedence, ignoreCase );
		}
	}

	protected void renderSortSpecification(
			Expression sortExpression,
			SortDirection sortOrder,
			Nulls nullPrecedence,
			boolean ignoreCase) {
		if ( nullPrecedence == null || nullPrecedence == Nulls.NONE ) {
			nullPrecedence = sessionFactory.getSessionFactoryOptions().getDefaultNullPrecedence();
		}
		final var nullOrderingSupport = dialect.getNullOrderingSupport();
		final boolean renderNullPrecedence =
				!isDefaultOrdering( nullPrecedence, sortOrder, nullOrderingSupport.getDefaultOrdering() );
		final boolean supportsNullPrecedence = renderNullPrecedence && nullOrderingSupport.supports( NULLS_FIRST_LAST );
		if ( renderNullPrecedence && !supportsNullPrecedence ) {
			emulateSortSpecificationNullPrecedence( sortExpression, nullPrecedence );
		}

		renderSortExpression( sortExpression, ignoreCase );

		if ( sortOrder == SortDirection.DESCENDING ) {
			appendSql( " desc" );
		}
		else if ( sortOrder == SortDirection.ASCENDING && renderNullPrecedence && supportsNullPrecedence ) {
			appendSql( " asc" );
		}

		if ( renderNullPrecedence && supportsNullPrecedence ) {
			appendSql( " nulls " );
			appendSql( nullPrecedence == Nulls.LAST ? "last" : "first" );
		}
	}

	protected void renderSortExpression(Expression sortExpression, boolean ignoreCase) {
		if ( ignoreCase ) {
			appendSql( dialect.getLowercaseFunction() );
			appendSql( OPEN_PARENTHESIS );
		}

		if ( inOverOrWithinGroupClause() || ignoreCase ) {
			resolveAliasedExpression( sortExpression ).accept( this );
		}
		else {
			sortExpression.accept( this );
		}

		if ( ignoreCase ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected void emulateSortSpecificationNullPrecedence(Expression sortExpression, Nulls nullPrecedence) {
		// TODO: generate "virtual" select items and use them here positionally
		appendSql( "case when (" );
		resolveAliasedExpression( sortExpression ).accept( this );
		appendSql( ") is null then " );
		if ( nullPrecedence == Nulls.FIRST ) {
			appendSql( "0 else 1" );
		}
		else {
			appendSql( "1 else 0" );
		}
		appendSql( " end" );
		appendSql( COMMA_SEPARATOR_CHAR );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// LIMIT/OFFSET/FETCH clause

	/// Supplies the strategy which selects SQL AST pagination plans.
	///
	/// This hook controls pagination represented in the SQL AST. It is distinct
	/// from [org.hibernate.dialect.pagination.spi.LimitHandler], which rewrites
	/// already-rendered SQL for execution-time query limits. The returned support
	/// must be non-null and must not retain supplied requests.
	@SPI({ IMPLEMENT, SUPPLY })
	protected PaginationRenderingSupport getPaginationRenderingSupport() {
		return StandardPaginationRenderingSupport.OFFSET_FETCH;
	}

	protected final PaginationRenderingPlan determinePaginationRenderingPlan(QueryPart queryPart) {
		return determinePaginationRenderingPlan( createPaginationRenderingRequest( queryPart ) );
	}

	private PaginationRenderingPlan determinePaginationRenderingPlan(PaginationRenderingRequest request) {
		final var support = getPaginationRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Pagination rendering support must not be null" );
		}
		final var plan = support.determinePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Pagination rendering plan must not be null" );
		}
		return plan;
	}

	private PaginationRenderingRequest createPaginationRenderingRequest(QueryPart queryPart) {
		final boolean usesQueryOptionsLimit = queryPart.isRoot() && hasLimit();
		final boolean hasOffset;
		final boolean hasFetch;
		final FetchClauseType fetchClauseType;
		if ( usesQueryOptionsLimit ) {
			final var limit = getLimit();
			hasOffset = limit.getFirstRow() != null;
			hasFetch = limit.getMaxRows() != null;
			fetchClauseType = FetchClauseType.ROWS_ONLY;
		}
		else {
			hasOffset = queryPart.getOffsetClauseExpression() != null;
			hasFetch = queryPart.getFetchClauseExpression() != null;
			fetchClauseType = queryPart.getFetchClauseType();
		}
		final var currentQueryPart = queryPartStack.getCurrent();
		final boolean nestedInQueryGroup = currentQueryPart == queryPart
				? queryPartStack.depth() > 1 && queryPartStack.peek( 1 ) instanceof QueryGroup
				: currentQueryPart instanceof QueryGroup;
		return new PaginationRequest(
				queryPart,
				usesQueryOptionsLimit,
				hasOffset,
				hasFetch,
				fetchClauseType,
				queryPartForRowNumbering == queryPart,
				nestedInQueryGroup
		);
	}

	@Internal
	private record PaginationRequest(
			QueryPart queryPart,
			boolean usesQueryOptionsLimit,
			boolean hasOffset,
			boolean hasFetch,
			FetchClauseType fetchClauseType,
			boolean isRowNumberingCurrentQueryPart,
			boolean isNestedInQueryGroup) implements PaginationRenderingRequest {
	}

	@Override
	public final void visitOffsetFetchClause(QueryPart queryPart) {
		final var request = createPaginationRenderingRequest( queryPart );
		validatePagination( request );
		if ( request.isRowNumberingCurrentQueryPart() ) {
			return;
		}
		final var plan = determinePaginationRenderingPlan( request );
		if ( plan instanceof PaginationRenderingPlan.OffsetFetch offsetFetch ) {
			renderOffsetFetchClause( queryPart, offsetFetch );
		}
		else if ( plan instanceof PaginationRenderingPlan.ZeroOffset ) {
			appendSql( " offset 0 rows" );
		}
		else if ( plan instanceof PaginationRenderingPlan.LimitOffset ) {
			renderLimitOffsetClause( queryPart );
		}
		else if ( plan instanceof PaginationRenderingPlan.CombinedLimit ) {
			renderCombinedLimitClause( queryPart );
		}
		else if ( plan instanceof PaginationRenderingPlan.FetchPlusOffset ) {
			renderFetchPlusOffsetClause( queryPart );
		}
	}

	private void validatePagination(PaginationRenderingRequest request) {
		final var support = getPaginationRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Pagination rendering support must not be null" );
		}
		support.validate( request );
	}

	private void renderOffsetFetchClause(QueryPart queryPart, PaginationRenderingPlan.OffsetFetch plan) {
		if ( plan.requireOrdering() && !queryPart.hasSortSpecifications() ) {
			appendSql( ' ' );
			renderEmptyOrderBy();
		}
		if ( plan.renderZeroOffsetIfAbsent() ) {
			final boolean usesQueryOptionsLimit = queryPart.isRoot() && hasLimit();
			final var offsetExpression = usesQueryOptionsLimit
					? getOffsetParameter()
					: queryPart.getOffsetClauseExpression();
			if ( offsetExpression == null ) {
				appendSql( " offset 0 rows" );
				final var fetchExpression = usesQueryOptionsLimit
						? getLimitParameter()
						: queryPart.getFetchClauseExpression();
				if ( fetchExpression != null ) {
					renderFetch(
							fetchExpression,
							null,
							usesQueryOptionsLimit ? FetchClauseType.ROWS_ONLY : queryPart.getFetchClauseType()
					);
				}
				return;
			}
		}
		renderOffsetFetchClause( queryPart, plan.renderOffsetRowsKeyword() );
	}

	private void renderFetchPlusOffsetClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderFetch( getLimitParameter(), getOffsetParameter(), FetchClauseType.ROWS_ONLY );
		}
		else if ( queryPart.getFetchClauseExpression() != null ) {
			renderFetch(
					queryPart.getFetchClauseExpression(),
					queryPart.getOffsetClauseExpression(),
					queryPart.getFetchClauseType()
			);
		}
	}

	protected void renderOffsetFetchClause(QueryPart queryPart, boolean renderOffsetRowsKeyword) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderOffsetFetchClause(
					getOffsetParameter(),
					getLimitParameter(),
					FetchClauseType.ROWS_ONLY,
					renderOffsetRowsKeyword
			);
		}
		else {
			renderOffsetFetchClause(
					queryPart.getOffsetClauseExpression(),
					queryPart.getFetchClauseExpression(),
					queryPart.getFetchClauseType(),
					renderOffsetRowsKeyword
			);
		}
	}

	protected void renderOffsetFetchClause(
			Expression offsetExpression,
			Expression fetchExpression,
			FetchClauseType fetchClauseType,
			boolean renderOffsetRowsKeyword) {
		if ( offsetExpression != null ) {
			renderOffset( offsetExpression, renderOffsetRowsKeyword );
		}

		if ( fetchExpression != null ) {
			renderFetch( fetchExpression, null, fetchClauseType );
		}
	}

	protected void renderOffset(Expression offsetExpression, boolean renderOffsetRowsKeyword) {
		appendSql( " offset " );
		withClause( Clause.OFFSET, () -> {
			renderOffsetExpression( offsetExpression );
		} );
		if ( renderOffsetRowsKeyword ) {
			appendSql( " rows" );
		}
	}

	protected void renderFetch(
			Expression fetchExpression,
			Expression offsetExpressionToAdd,
			FetchClauseType fetchClauseType) {
		appendSql( " fetch first " );
		withClause( Clause.FETCH, () -> {
			if ( offsetExpressionToAdd == null ) {
				renderFetchExpression( fetchExpression );
			}
			else {
				renderFetchPlusOffsetExpression( fetchExpression, offsetExpressionToAdd, 0 );
			}
		} );
		switch ( fetchClauseType ) {
			case ROWS_ONLY:
				appendSql( " rows only" );
				break;
			case ROWS_WITH_TIES:
				appendSql( " rows with ties" );
				break;
			case PERCENT_ONLY:
				appendSql( " percent rows only" );
				break;
			case PERCENT_WITH_TIES:
				appendSql( " percent rows with ties" );
				break;
		}
	}

	protected void renderOffsetExpression(Expression offsetExpression) {
		offsetExpression.accept( this );
	}

	protected void renderFetchExpression(Expression fetchExpression) {
		fetchExpression.accept( this );
	}

	protected void renderTopClause(QueryPart queryPart, boolean addOffset, boolean needsParenthesis) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderTopClause(
					getOffsetParameter(),
					getLimitParameter(),
					FetchClauseType.ROWS_ONLY,
					addOffset,
					needsParenthesis
			);
		}
		else {
			renderTopClause(
					queryPart.getOffsetClauseExpression(),
					queryPart.getFetchClauseExpression(),
					queryPart.getFetchClauseType(),
					addOffset,
					needsParenthesis
			);
		}
	}

	protected void renderTopClause(
			Expression offsetExpression,
			Expression fetchExpression,
			FetchClauseType fetchClauseType,
			boolean addOffset,
			boolean needsParenthesis) {
		if ( fetchExpression != null ) {
			appendSql( "top " );
			if ( needsParenthesis ) {
				appendSql( OPEN_PARENTHESIS );
			}
			final var clauseStack = getClauseStack();
			withClause( Clause.FETCH, () -> {
				if ( addOffset && offsetExpression != null ) {
					renderFetchPlusOffsetExpression( fetchExpression, offsetExpression, 0 );
				}
				else {
					renderFetchExpression( fetchExpression );
				}
			} );
			if ( needsParenthesis ) {
				appendSql( CLOSE_PARENTHESIS );
			}
			appendSql( WHITESPACE );
			switch ( fetchClauseType ) {
				case ROWS_WITH_TIES:
					appendSql( "with ties " );
					break;
				case PERCENT_ONLY:
					appendSql( "percent " );
					break;
				case PERCENT_WITH_TIES:
					appendSql( "percent with ties " );
					break;
			}
		}
	}

	protected void renderTopStartAtClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderTopStartAtClause( getOffsetParameter(), getLimitParameter(), FetchClauseType.ROWS_ONLY );
		}
		else {
			renderTopStartAtClause(
					queryPart.getOffsetClauseExpression(),
					queryPart.getFetchClauseExpression(),
					queryPart.getFetchClauseType()
			);
		}
	}

	protected void renderTopStartAtClause(
			Expression offsetExpression,
			Expression fetchExpression,
			FetchClauseType fetchClauseType) {
		if ( fetchExpression != null ) {
			appendSql( "top " );
			final var clauseStack = getClauseStack();
			withClause( Clause.FETCH, () -> {
				renderFetchExpression( fetchExpression );
			} );
			if ( offsetExpression != null ) {
				withClause( Clause.OFFSET, () -> {
					appendSql( " start at " );
					renderOffsetExpression( offsetExpression );
				} );
			}
			appendSql( WHITESPACE );
			switch ( fetchClauseType ) {
				case ROWS_WITH_TIES:
					appendSql( "with ties " );
					break;
				case PERCENT_ONLY:
					appendSql( "percent " );
					break;
				case PERCENT_WITH_TIES:
					appendSql( "percent with ties " );
					break;
			}
		}
	}

	protected void renderFetchPlusOffsetExpression(
			Expression fetchClauseExpression,
			Expression offsetClauseExpression,
			int offset) {
		renderFetchExpression( fetchClauseExpression );
		appendSql( '+' );
		renderOffsetExpression( offsetClauseExpression );
		if ( offset != 0 ) {
			appendSql( '+' );
			appendSql( offset );
		}
	}

	protected void renderFetchPlusOffsetExpressionAsLiteral(
			Expression fetchClauseExpression,
			Expression offsetClauseExpression,
			int offset) {
		final Number offsetCount = interpretExpression( offsetClauseExpression, jdbcParameterBindings );
		final Number fetchCount = interpretExpression( fetchClauseExpression, jdbcParameterBindings );
		appendSql( fetchCount.intValue() + offsetCount.intValue() + offset );
	}

	protected void renderFetchPlusOffsetExpressionAsSingleParameter(
			Expression fetchClauseExpression,
			Expression offsetClauseExpression,
			int offset) {
		if ( fetchClauseExpression instanceof Literal fetchLiteral ) {
			final Number fetchCount = (Number) fetchLiteral.getLiteralValue();
			if ( offsetClauseExpression instanceof Literal offsetLiteral ) {
				final Number offsetCount = (Number) offsetLiteral.getLiteralValue();
				appendSql( fetchCount.intValue() + offsetCount.intValue() + offset );
			}
			else {
				final var offsetParameter = (JdbcParameter) offsetClauseExpression;
				final int offsetValue = offset + fetchCount.intValue();
				final int parameterPosition = addParameterBinder(
						offsetParameter,
						(statement, startPosition, jdbcParameterBindings, executionContext) -> {
							final var binding = jdbcParameterBindings.getBinding( offsetParameter );
							if ( binding == null ) {
								throw new ExecutionException( "JDBC parameter value not bound - " + offsetParameter );
							}
							final Number bindValue = (Number) binding.getBindValue();
							//noinspection unchecked
							offsetParameter.getExpressionType().getSingleJdbcMapping().getJdbcValueBinder().bind(
									statement,
									bindValue.intValue() + offsetValue,
									startPosition,
									executionContext.getSession()
							);
						}
				);
				renderParameterAsParameter( parameterPosition, offsetParameter );
			}
		}
		else {
			final var offsetParameter = (JdbcParameter) offsetClauseExpression;
			final var fetchParameter = (JdbcParameter) fetchClauseExpression;
			final var fetchBinder = new FetchPlusOffsetParameterBinder(
					offsetParameter,
					fetchParameter,
					offset
			);
			final int parameterPosition = addParameterBinder( fetchParameter, fetchBinder );
			renderParameterAsParameter( parameterPosition, fetchParameter );
		}
	}

	private static class FetchPlusOffsetParameterBinder implements JdbcParameterBinder {

		private final JdbcParameter offsetParameter;
		private final JdbcParameter fetchParameter;
		private final int staticOffset;

		public FetchPlusOffsetParameterBinder(
				JdbcParameter offsetParameter,
				JdbcParameter fetchParameter,
				int staticOffset) {
			this.offsetParameter = offsetParameter;
			this.fetchParameter = fetchParameter;
			this.staticOffset = staticOffset;
		}

		@Override
		public void bindParameterValue(
				PreparedStatement statement,
				int startPosition,
				JdbcParameterBindings jdbcParameterBindings,
				ExecutionContext executionContext) throws SQLException {
			final Number bindValue;
			if ( fetchParameter instanceof LimitJdbcParameter ) {
				bindValue = executionContext.getQueryOptions().getEffectiveLimit().getMaxRows();
			}
			else {
				final var binding = jdbcParameterBindings.getBinding( fetchParameter );
				if ( binding == null ) {
					throw new ExecutionException( "JDBC parameter value not bound - " + fetchParameter );
				}
				bindValue = (Number) binding.getBindValue();
			}
			final int offsetValue;
			if ( offsetParameter instanceof OffsetJdbcParameter ) {
				offsetValue = executionContext.getQueryOptions().getEffectiveLimit().getFirstRow();
			}
			else {
				final var binding = jdbcParameterBindings.getBinding( offsetParameter );
				if ( binding == null ) {
					throw new ExecutionException( "JDBC parameter value not bound - " + offsetParameter );
				}
				offsetValue = ((Number) binding.getBindValue()).intValue();
			}
			//noinspection unchecked
			fetchParameter.getExpressionType().getSingleJdbcMapping().getJdbcValueBinder().bind(
					statement,
					bindValue.intValue() + offsetValue + staticOffset,
					startPosition,
					executionContext.getSession()
			);
		}
	}

	protected void renderFirstSkipClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderFirstSkipClause( getOffsetParameter(), getLimitParameter() );
		}
		else {
			assertRowsOnlyFetchClauseType( queryPart );
			renderFirstSkipClause( queryPart.getOffsetClauseExpression(), queryPart.getFetchClauseExpression() );
		}
	}

	protected void renderFirstSkipClause(Expression offsetExpression, Expression fetchExpression) {
		final var clauseStack = getClauseStack();
		if ( fetchExpression != null ) {
			appendSql( "first " );
			withClause( Clause.FETCH, () -> {
				renderFetchExpression( fetchExpression );
			} );
			appendSql( WHITESPACE );
		}
		if ( offsetExpression != null ) {
			appendSql( "skip " );
			withClause( Clause.OFFSET, () -> {
				renderOffsetExpression( offsetExpression );
			} );
			appendSql( WHITESPACE );
		}
	}

	protected void renderSkipFirstClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderSkipFirstClause( getOffsetParameter(), getLimitParameter() );
		}
		else {
			assertRowsOnlyFetchClauseType( queryPart );
			renderSkipFirstClause( queryPart.getOffsetClauseExpression(), queryPart.getFetchClauseExpression() );
		}
	}

	protected void renderSkipFirstClause(Expression offsetExpression, Expression fetchExpression) {
		final var clauseStack = getClauseStack();
		if ( offsetExpression != null ) {
			appendSql( "skip " );
			withClause( Clause.OFFSET, () -> {
				renderOffsetExpression( offsetExpression );
			} );
			appendSql( WHITESPACE );
		}
		if ( fetchExpression != null ) {
			appendSql( "first " );
			withClause( Clause.FETCH, () -> {
				renderFetchExpression( fetchExpression );
			} );
			appendSql( WHITESPACE );
		}
	}

	protected void renderFirstClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderFirstClause( getOffsetParameter(), getLimitParameter() );
		}
		else {
			assertRowsOnlyFetchClauseType( queryPart );
			renderFirstClause( queryPart.getOffsetClauseExpression(), queryPart.getFetchClauseExpression() );
		}
	}

	protected void renderFirstClause(Expression offsetExpression, Expression fetchExpression) {
		final var clauseStack = getClauseStack();
		if ( fetchExpression != null ) {
			appendSql( "first " );
			withClause( Clause.FETCH, () -> {
				renderFetchPlusOffsetExpression( fetchExpression, offsetExpression, 0 );
			} );
			appendSql( WHITESPACE );
		}
	}

	protected void renderRowsToClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderRowsToClause( getOffsetParameter(), getLimitParameter() );
		}
		else {
			assertRowsOnlyFetchClauseType( queryPart );
			renderRowsToClause( queryPart.getOffsetClauseExpression(), queryPart.getFetchClauseExpression() );
		}
	}

	protected void renderRowsToClause(Expression offsetExpression, Expression fetchExpression) {
		if ( offsetExpression == null && fetchExpression != null ) {
			appendSql( "first " );
			withClause( Clause.FETCH, () -> {
				renderFetchExpression( fetchExpression );
			} );
		}
		else if ( offsetExpression != null ) {
			appendSql( "rows " );
			withClause( Clause.OFFSET, () -> {
				renderOffsetExpression( offsetExpression );
			} );
			appendSql( " to " );
			withClause( Clause.FETCH, () -> {
				if ( fetchExpression == null ) {
					appendSql( Integer.MAX_VALUE );
				}
				else {
					renderFetchPlusOffsetExpressionAsSingleParameter( fetchExpression, offsetExpression, -1 );
				}
			} );
		}
		appendSql( WHITESPACE );
	}

	protected void renderCombinedLimitClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderCombinedLimitClause( getOffsetParameter(), getLimitParameter() );
		}
		else {
			assertRowsOnlyFetchClauseType( queryPart );
			renderCombinedLimitClause( queryPart.getOffsetClauseExpression(), queryPart.getFetchClauseExpression() );
		}
	}

	protected void renderCombinedLimitClause(Expression offsetExpression, Expression fetchExpression) {
		if ( offsetExpression != null ) {
			final var clauseStack = getClauseStack();
			appendSql( " limit " );
			withClause( Clause.OFFSET, () -> {
				renderOffsetExpression( offsetExpression );
			} );
			appendSql( COMMA_SEPARATOR_CHAR );
			if ( fetchExpression != null ) {
				withClause( Clause.FETCH, () -> {
					renderFetchExpression( fetchExpression );
				} );
			}
			else {
				appendSql( Integer.MAX_VALUE );
			}
		}
		else if ( fetchExpression != null ) {
			final var clauseStack = getClauseStack();
			appendSql( " limit " );
			withClause( Clause.FETCH, () -> {
				renderFetchExpression( fetchExpression );
			} );
		}
	}

	protected void renderLimitOffsetClause(QueryPart queryPart) {
		if ( queryPart.isRoot() && hasLimit() ) {
			renderLimitOffsetClause( getOffsetParameter(), getLimitParameter() );
		}
		else {
			assertRowsOnlyFetchClauseType( queryPart );
			renderLimitOffsetClause( queryPart.getOffsetClauseExpression(), queryPart.getFetchClauseExpression() );
		}
	}

	protected void renderLimitOffsetClause(Expression offsetExpression, Expression fetchExpression) {
		if ( fetchExpression != null ) {
			appendSql( " limit " );
			withClause( Clause.FETCH, () -> {
				renderFetchExpression( fetchExpression );
			} );
		}
		else if ( offsetExpression != null ) {
			appendSql( " limit " );
			appendSql( Integer.MAX_VALUE );
		}
		if ( offsetExpression != null ) {
			final var clauseStack = getClauseStack();
			appendSql( " offset " );
			withClause( Clause.OFFSET, () -> {
				renderOffsetExpression( offsetExpression );
			} );
		}
	}

	protected void assertRowsOnlyFetchClauseType(QueryPart queryPart) {
		if ( !queryPart.isRoot() || !hasLimit() ) {
			final var fetchClauseType = queryPart.getFetchClauseType();
			if ( fetchClauseType != null && fetchClauseType != FetchClauseType.ROWS_ONLY ) {
				throw new IllegalArgumentException( "Can't emulate fetch clause type: " + fetchClauseType );
			}
		}
	}

	protected QueryPart getQueryPartForRowNumbering() {
		return queryPartForRowNumbering;
	}

	protected boolean isRowNumberingCurrentQueryPart() {
		return queryPartForRowNumbering != null;
	}

	protected void emulateFetchOffsetWithWindowFunctions(QueryPart queryPart, boolean emulateFetchClause) {
		if ( queryPart.isRoot() && hasLimit() ) {
			emulateFetchOffsetWithWindowFunctions(
					queryPart,
					getOffsetParameter(),
					getLimitParameter(),
					FetchClauseType.ROWS_ONLY,
					emulateFetchClause
			);
		}
		else {
			emulateFetchOffsetWithWindowFunctions(
					queryPart,
					queryPart.getOffsetClauseExpression(),
					queryPart.getFetchClauseExpression(),
					queryPart.getFetchClauseType(),
					emulateFetchClause
			);
		}
	}

	protected void emulateFetchOffsetWithWindowFunctions(
			QueryPart queryPart,
			Expression offsetExpression,
			Expression fetchExpression,
			FetchClauseType fetchClauseType,
			boolean emulateFetchClause) {
		withRowNumbering( queryPart, true, () -> {
			final String alias = "r_" + queryPartForRowNumberingAliasCounter + '_';
			queryPartForRowNumberingAliasCounter++;
			// We always need query wrapping if we are in a query group and the query part has a fetch clause
			final boolean needsParenthesis =
					queryPart instanceof QueryGroup && queryPart.hasOffsetOrFetchClause()
							&& !queryPart.isRoot();
			if ( needsParenthesis ) {
				appendSql( OPEN_PARENTHESIS );
			}
			appendSql( "select " );
			// When we emulate a root statement, we don't need to select the select items
			// to filter out the row number column we introduce, because we will simply ignore it anyway
			if ( getClauseStack().isEmpty() && !( getStatement() instanceof InsertSelectStatement )
					// If the query part is a child of a query group, we have can't do that,
					// since we need the select items to properly align in query group parts
					&& !( getCurrentQueryPart() instanceof QueryGroup ) ) {
				appendSql( '*' );
			}
			else if ( columnAliases != null ) {
				String separator = "";
				for ( String columnAlias : columnAliases ) {
					appendSql( separator );
					appendSql( alias );
					appendSql( '.' );
					appendSql( columnAlias );
					separator = COMMA_SEPARATOR;
				}
			}
			else {
				int size = 0;
				for ( var sqlSelection : queryPart.getFirstQuerySpec().getSelectClause().getSqlSelections() ) {
					size += sqlSelection.getExpressionType().getJdbcTypeCount();
				}
				String separator = "";
				for ( int i = 0; i < size; i++ ) {
					appendSql( separator );
					appendSql( alias );
					appendSql( ".c" );
					appendSql( i );
					separator = COMMA_SEPARATOR;
				}
			}
			appendSql( " from " );
			emulateFetchOffsetWithWindowFunctionsVisitQueryPart( queryPart );
			appendSql( WHITESPACE );
			appendSql( alias );
			appendSql( " where " );
			final var clauseStack = getClauseStack();
			withClause( Clause.WHERE, () -> {
				if ( emulateFetchClause && fetchExpression != null ) {
					switch ( fetchClauseType ) {
						case PERCENT_ONLY:
							appendSql( alias );
							appendSql( ".rn<=" );
							if ( offsetExpression != null ) {
								offsetExpression.accept( this );
								appendSql( '+' );
							}
							appendSql( "ceil(");
							appendSql( alias );
							appendSql( ".cnt*" );
							fetchExpression.accept( this );
							appendSql( "/100)" );
							break;
						case ROWS_ONLY:
							appendSql( alias );
							appendSql( ".rn<=" );
							if ( offsetExpression != null ) {
								offsetExpression.accept( this );
								appendSql( '+' );
							}
							fetchExpression.accept( this );
							break;
						case PERCENT_WITH_TIES:
							appendSql( alias );
							appendSql( ".rnk<=" );
							if ( offsetExpression != null ) {
								offsetExpression.accept( this );
								appendSql( '+' );
							}
							appendSql( "ceil(");
							appendSql( alias );
							appendSql( ".cnt*" );
							fetchExpression.accept( this );
							appendSql( "/100)" );
							break;
						case ROWS_WITH_TIES:
							appendSql( alias );
							appendSql( ".rnk<=" );
							if ( offsetExpression != null ) {
								offsetExpression.accept( this );
								appendSql( '+' );
							}
							fetchExpression.accept( this );
							break;
					}
				}
				// todo: not sure if databases handle order by row number or the original ordering better..
				if ( offsetExpression == null ) {
					renderPendingAdditionalWherePredicateAsConjunct();
					if ( queryPart.isRoot() ) {
						switch ( fetchClauseType ) {
							case PERCENT_ONLY:
							case ROWS_ONLY:
								appendSql( " order by " );
								appendSql( alias );
								appendSql( ".rn" );
								break;
							case PERCENT_WITH_TIES:
							case ROWS_WITH_TIES:
								appendSql( " order by " );
								appendSql( alias );
								appendSql( ".rnk" );
								break;
						}
					}
				}
				else {
					if ( emulateFetchClause && fetchExpression != null ) {
						appendSql( " and " );
					}
					appendSql( alias );
					appendSql( ".rn>" );
					offsetExpression.accept( this );
					renderPendingAdditionalWherePredicateAsConjunct();
					if ( queryPart.isRoot() ) {
						appendSql( " order by " );
						appendSql( alias );
						appendSql( ".rn" );
					}
				}

				// We render the FOR UPDATE clause in the outer query
				if ( queryPart instanceof QuerySpec querySpec ) {
					renderForUpdateClause( querySpec );
				}
			} );
			if ( needsParenthesis ) {
				appendSql( CLOSE_PARENTHESIS );
			}
		} );
	}

	/// Renders the pending additional WHERE predicate, if any, as a further
	/// conjunct of the predicate being rendered, and consumes it.
	private void renderPendingAdditionalWherePredicateAsConjunct() {
		final var additionalWherePredicate = this.additionalWherePredicate;
		if ( additionalWherePredicate != null && !additionalWherePredicate.isEmpty() ) {
			this.additionalWherePredicate = null;
			appendSql( " and " );
			additionalWherePredicate.accept( this );
		}
	}

	protected void emulateFetchOffsetWithWindowFunctionsVisitQueryPart(QueryPart queryPart) {
		appendSql( OPEN_PARENTHESIS );
		queryPart.accept( this );
		appendSql( CLOSE_PARENTHESIS );
	}

	protected final void withRowNumbering(QueryPart queryPart, boolean needsSelectAliases, Runnable r) {
		final var queryPartForRowNumbering = this.queryPartForRowNumbering;
		final int queryPartForRowNumberingClauseDepth = this.queryPartForRowNumberingClauseDepth;
		final boolean originalNeedsSelectAliases = this.needsSelectAliases;
		try {
			this.queryPartForRowNumbering = queryPart;
			this.queryPartForRowNumberingClauseDepth = clauseStack.depth();
			this.needsSelectAliases = needsSelectAliases;
			r.run();
		}
		finally {
			this.queryPartForRowNumbering = queryPartForRowNumbering;
			this.queryPartForRowNumberingClauseDepth = queryPartForRowNumberingClauseDepth;
			this.needsSelectAliases = originalNeedsSelectAliases;
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// SELECT clause

	@Override
	public final void visitSelectClause(SelectClause selectClause) {
		clauseStack.push( Clause.SELECT );

		try {
			renderSelectClause( selectClause );
		}
		finally {
			clauseStack.pop();
		}
	}

	/**
	 * Render the select clause after the base has established its clause-stack
	 * invariant.
	 */
	protected void renderSelectClause(SelectClause selectClause) {
		consumeLateralJoinPredicate();
		appendSql( "select " );
		if ( cteSelectHintPending != null ) {
			final var cte = cteSelectHintPending;
			cteSelectHintPending = null;
			renderCteSelectHint( cte );
		}
		if ( selectClause.isDistinct() ) {
			appendSql( "distinct " );
		}
		renderPaginationAtSelectClause();
		renderSelectItems( selectClause );
		renderVirtualSelections( selectClause );
	}

	/**
	 * Render a hint immediately after the first {@code select} keyword of the
	 * given CTE definition.
	 */
	protected void renderCteSelectHint(CteStatement cte) {
		// No-op by default
	}

	private void renderPaginationAtSelectClause() {
		if ( !( queryPartStack.getCurrent() instanceof QuerySpec querySpec ) ) {
			return;
		}
		final var plan = determinePaginationRenderingPlan( querySpec );
		if ( plan instanceof PaginationRenderingPlan.Top top ) {
			renderTopClause( querySpec, top.addOffset(), top.parenthesize() );
		}
		else if ( plan instanceof PaginationRenderingPlan.TopStartAt ) {
			renderTopStartAtClause( querySpec );
		}
		else if ( plan instanceof PaginationRenderingPlan.FirstSkip ) {
			renderFirstSkipClause( querySpec );
		}
		else if ( plan instanceof PaginationRenderingPlan.SkipFirst ) {
			renderSkipFirstClause( querySpec );
		}
		else if ( plan instanceof PaginationRenderingPlan.First ) {
			renderFirstClause( querySpec );
		}
		else if ( plan instanceof PaginationRenderingPlan.RowsTo ) {
			renderRowsToClause( querySpec );
		}
	}

	protected void renderSelectItems(SelectClause selectClause) {
		renderSelectItemsStandard( selectClause );
	}

	private void renderSelectItemsStandard(SelectClause selectClause) {
		final var sqlSelections = selectClause.getSqlSelections();
		final int size = sqlSelections.size();
		final var referenceStrategy = getGroupBySelectItemReferenceStrategy();
		// When the dialect needs to render the aliased expression and there are aliased group by items,
		// we need to inline parameters as the database would otherwise not be able to match the group by item
		// to the select item, ultimately leading to a query error
		final BitSet selectItemsToInline;
		if ( referenceStrategy == SelectItemReferenceStrategy.EXPRESSION ) {
			selectItemsToInline = getSelectItemsToInline();
		}
		else {
			selectItemsToInline = null;
		}
		final var original = parameterRenderingMode;
		final SqlAstNodeRenderingMode defaultRenderingMode;
		if ( getStatement() instanceof InsertSelectStatement && clauseStack.depth() == 1 && queryPartStack.depth() == 1 ) {
			// Databases support inferring parameter types for simple insert-select statements
			defaultRenderingMode = SqlAstNodeRenderingMode.DEFAULT;
		}
		else {
			defaultRenderingMode = SqlAstNodeRenderingMode.NO_PLAIN_PARAMETER;
		}
		if ( needsSelectAliases || referenceStrategy == SelectItemReferenceStrategy.ALIAS && hasSelectAliasInGroupByClause() ) {
			String separator = NO_SEPARATOR;
			int offset = 0;
			for ( int i = 0; i < size; i++ ) {
				final var sqlSelection = sqlSelections.get( i );
				if ( sqlSelection.isVirtual() ) {
					continue;
				}
				if ( selectItemsToInline != null && selectItemsToInline.get( i ) ) {
					parameterRenderingMode = SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS;
				}
				else {
					parameterRenderingMode = defaultRenderingMode;
				}
				final var expression = sqlSelection.getExpression();
				final var sqlTuple = getSqlTuple( expression );
				if ( sqlTuple != null ) {
					final var expressions = sqlTuple.getExpressions();
					for ( var e : expressions ) {
						appendSql( separator );
						renderProjectedExpression( e );
						appendSql( WHITESPACE );
						if ( columnAliases == null ) {
							appendSql( 'c' );
							appendSql( offset );
						}
						else {
							appendSql( columnAliases.get( offset ) );
						}
						offset++;
						separator = COMMA_SEPARATOR;
					}
				}
				else {
					appendSql( separator );
					renderProjectedExpression( expression );
					appendSql( WHITESPACE );
					if ( columnAliases == null ) {
						appendSql( 'c' );
						appendSql( offset );
					}
					else {
						appendSql( columnAliases.get( offset ) );
					}
					offset++;
					separator = COMMA_SEPARATOR;
				}
				parameterRenderingMode = original;
			}
			if ( queryPartForRowNumbering != null ) {
				renderRowNumberingSelectItems( selectClause, queryPartForRowNumbering );
			}
		}
		else {
			assert columnAliases == null;
			String separator = NO_SEPARATOR;
			for ( int i = 0; i < size; i++ ) {
				final var sqlSelection = sqlSelections.get( i );
				if ( sqlSelection.isVirtual() ) {
					continue;
				}
				appendSql( separator );
				if ( selectItemsToInline != null && selectItemsToInline.get( i ) ) {
					parameterRenderingMode = SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS;
				}
				else {
					parameterRenderingMode = defaultRenderingMode;
				}
				visitSqlSelection( sqlSelection );
				parameterRenderingMode = original;
				separator = COMMA_SEPARATOR;
			}
		}
	}

	protected final void renderVirtualSelections(SelectClause selectClause) {
		renderRecursiveCteVirtualSelections( selectClause );
	}

	private BitSet getSelectItemsToInline() {
		final var querySpec = (QuerySpec) getQueryPartStack().getCurrent();
		final var sqlSelections = querySpec.getSelectClause().getSqlSelections();
		final var bitSet = new BitSet( sqlSelections.size() );
		for ( var groupByClauseExpression : querySpec.getGroupByClauseExpressions() ) {
			final var selectItemReference = getSelectItemReference( groupByClauseExpression );
			if ( selectItemReference != null ) {
				bitSet.set( sqlSelections.indexOf( selectItemReference.getSelection() ) );
			}
		}
		return bitSet;
	}

	private boolean hasSelectAliasInGroupByClause() {
		final var querySpec = (QuerySpec) getQueryPartStack().getCurrent();
		for ( var groupByClauseExpression : querySpec.getGroupByClauseExpressions() ) {
			if ( getSelectItemReference( groupByClauseExpression ) != null ) {
				return true;
			}
		}
		return false;
	}

	protected final SqlSelectionExpression getSelectItemReference(Expression expression) {
		final var sqlTuple = getSqlTuple( expression );
		if ( sqlTuple != null ) {
			for ( var elementExpression : sqlTuple.getExpressions() ) {
				if ( elementExpression instanceof SqlSelectionExpression selection) {
					return selection;
				}
				else if ( elementExpression instanceof PathInterpretation<?> pathInterpretation
							&& pathInterpretation.getSqlExpression() instanceof SqlSelectionExpression selection ) {
					return selection;
				}
			}
		}
		else if ( expression instanceof SqlSelectionExpression selection ) {
			return selection;
		}
		else if ( expression instanceof PathInterpretation<?> pathInterpretation
					&& pathInterpretation.getSqlExpression() instanceof SqlSelectionExpression selection ) {
			return selection;
		}
		return null;
	}

	protected void renderRowNumberingSelectItems(SelectClause selectClause, QueryPart queryPart) {
		final var fetchClauseType = getFetchClauseTypeForRowNumbering( queryPart );
		if ( fetchClauseType != null ) {
			appendSql( COMMA_SEPARATOR_CHAR );
			switch ( fetchClauseType ) {
				case PERCENT_ONLY:
					appendSql( "count(*) over () cnt," );
				case ROWS_ONLY:
					renderRowNumber( selectClause, queryPart );
					appendSql( " rn" );
					break;
				case PERCENT_WITH_TIES:
					appendSql( "count(*) over () cnt," );
				case ROWS_WITH_TIES:
					if ( queryPart.getOffsetClauseExpression() != null ) {
						renderRowNumber( selectClause, queryPart );
						appendSql( " rn," );
					}
					if ( selectClause.isDistinct() ) {
						appendSql( "dense_rank()" );
					}
					else {
						appendSql( "rank()" );
					}
					visitOverClause(
							emptyList(),
							getSortSpecificationsRowNumbering( selectClause, queryPart )
					);
					appendSql( " rnk" );
					break;
			}
		}
	}

	protected FetchClauseType getFetchClauseTypeForRowNumbering(QueryPart queryPartForRowNumbering) {
		return queryPartForRowNumbering.isRoot() && hasLimit()
				? FetchClauseType.ROWS_ONLY
				: queryPartForRowNumbering.getFetchClauseType();
	}

	@Override
	public final void visitOver(Over<?> over) {
		renderOver( over );
	}

	protected void renderOver(Over<?> over) {
		final var overExpression = over.getExpression();
		overExpression.accept( this );
		final boolean orderedSetAggregate =
				overExpression instanceof OrderedSetAggregateFunctionExpression expression
						&& expression.getWithinGroup() != null
						&& !expression.getWithinGroup().isEmpty();
		visitOverClause(
				over.getPartitions(),
				over.getOrderList(),
				over.getMode(),
				over.getStartKind(),
				over.getStartExpression(),
				over.getEndKind(),
				over.getEndExpression(),
				over.getExclusion(),
				orderedSetAggregate
		);
	}

	protected final void visitOverClause(
			List<Expression> partitionExpressions,
			List<SortSpecification> sortSpecifications) {
		visitOverClause(
				partitionExpressions,
				sortSpecifications,
				FrameMode.RANGE,
				FrameKind.UNBOUNDED_PRECEDING,
				null,
				FrameKind.CURRENT_ROW,
				null,
				FrameExclusion.NO_OTHERS,
				false
		);
	}

	protected final void visitOverClause(
			List<Expression> partitionExpressions,
			List<SortSpecification> sortSpecifications,
			FrameMode mode,
			FrameKind startKind,
			Expression startExpression,
			FrameKind endKind,
			Expression endExpression,
			FrameExclusion exclusion,
			boolean orderedSetAggregate) {
		withClause( Clause.OVER, () -> renderOverClause(
				partitionExpressions,
				sortSpecifications,
				mode,
				startKind,
				startExpression,
				endKind,
				endExpression,
				exclusion,
				orderedSetAggregate
		) );
	}

	/// Render a window specification.
	///
	/// [Clause#OVER] is current on entry. The callback owns the ` over(` keyword
	/// and the closing parenthesis.
	protected void renderOverClause(
			List<Expression> partitionExpressions,
			List<SortSpecification> sortSpecifications,
			FrameMode mode,
			FrameKind startKind,
			Expression startExpression,
			FrameKind endKind,
			Expression endExpression,
			FrameExclusion exclusion,
			boolean orderedSetAggregate) {
		final var windowSupport = getDialect().getWindowFunctionSupport();
		if ( !windowSupport.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS ) ) {
			throw new UnsupportedOperationException( "Window functions are not supported by this Dialect" );
		}
		appendSql( " over(" );
		visitPartitionByClause( partitionExpressions );
		if ( !orderedSetAggregate ) {
			doRenderOrderBy( !partitionExpressions.isEmpty(), sortSpecifications );
		}
		if ( mode == FrameMode.RANGE && startKind == FrameKind.UNBOUNDED_PRECEDING
				&& endKind == FrameKind.CURRENT_ROW && exclusion == FrameExclusion.NO_OTHERS ) {
			// This is the default, so we don't need to render anything
		}
		else {
			final var frameFeature = switch ( mode ) {
				case ROWS -> WindowFunctionSupport.Feature.ROWS_FRAME;
				case RANGE -> WindowFunctionSupport.Feature.RANGE_FRAME;
				case GROUPS -> WindowFunctionSupport.Feature.GROUPS_FRAME;
			};
			if ( !windowSupport.supports( frameFeature ) ) {
				throw new UnsupportedOperationException(
						"Window " + mode + " frames are not supported by this Dialect"
				);
			}
			if ( exclusion != FrameExclusion.NO_OTHERS
					&& !windowSupport.supports( WindowFunctionSupport.Feature.FRAME_EXCLUSION ) ) {
				throw new UnsupportedOperationException( "Window frame exclusion is not supported by this Dialect" );
			}
			if ( !partitionExpressions.isEmpty() || !sortSpecifications.isEmpty() ) {
				append( WHITESPACE );
			}
			switch ( mode ) {
				case GROUPS:
					append( "groups " );
					break;
				case RANGE:
					append( "range " );
					break;
				case ROWS:
					append( "rows " );
					break;
			}
			if ( endKind == FrameKind.CURRENT_ROW ) {
				renderFrameKind( startKind, startExpression );
			}
			else {
				append( "between " );
				renderFrameKind( startKind, startExpression );
				append( " and " );
				renderFrameKind( endKind, endExpression );
			}
			switch ( exclusion ) {
				case TIES:
					append( " exclude ties" );
					break;
				case CURRENT_ROW:
					append( " exclude current row" );
					break;
				case GROUP:
					append( " exclude group" );
					break;
			}
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	private void renderFrameKind(FrameKind kind, Expression expression) {
		switch ( kind ) {
			case CURRENT_ROW:
				append( "current row" );
				break;
			case UNBOUNDED_PRECEDING:
				append( "unbounded preceding" );
				break;
			case UNBOUNDED_FOLLOWING:
				append( "unbounded following" );
				break;
			case OFFSET_PRECEDING:
				expression.accept( this );
				append( " preceding" );
				break;
			case OFFSET_FOLLOWING:
				expression.accept( this );
				append( " following" );
				break;
			default:
				throw new UnsupportedOperationException( "Unsupported frame kind: " + kind );
		}
	}

	protected void renderRowNumber(SelectClause selectClause, QueryPart queryPart) {
		if ( selectClause.isDistinct() ) {
			appendSql( "dense_rank()" );
		}
		else {
			appendSql( "row_number()" );
		}
		visitOverClause( emptyList(), getSortSpecificationsRowNumbering( selectClause, queryPart ) );
	}

	public static boolean isParameter(Expression expression) {
		return expression instanceof JdbcParameter || expression instanceof SqmParameterInterpretation;
	}

	/// Returns the version mapping when the expression is Hibernate's generated
	/// optimistic-lock version-seed parameter.
	///
	/// This method returns `null` for every other expression. It does not create
	/// the seed value, render the expression, or bind the parameter.
	///
	/// @since 8.0
	@SPI(USE)
	protected final @Nullable EntityVersionMapping getVersionSeedMapping(Expression expression) {
		return expression instanceof VersionTypeSeedParameterSpecification versionSeedParameter
				? versionSeedParameter.getVersionMapping()
				: null;
	}

	/// Whether the expression represents Hibernate's interpretation of an SQM
	/// parameter.
	///
	/// Unlike [#isParameter], this method returns `false` for an ordinary
	/// [JdbcParameter].
	///
	/// @since 8.0
	@SPI(USE)
	protected final boolean isParameterInterpretation(Expression expression) {
		return expression instanceof SqmParameterInterpretation;
	}

	protected final boolean isLiteral(Expression expression) {
		return expression instanceof Literal;
	}

	protected List<SortSpecification> getSortSpecificationsRowNumbering(
			SelectClause selectClause,
			QueryPart queryPart) {
		final List<SortSpecification> sortSpecifications =
				queryPart.hasSortSpecifications() ? queryPart.getSortSpecifications() : emptyList();
		if ( selectClause.isDistinct() ) {
			// When select distinct is used, we need to add all select items to the order by clause
			final var sqlSelections = new ArrayList<>( selectClause.getSqlSelections() );
			final int specificationsSize = sortSpecifications.size();
			for ( int i = sqlSelections.size() - 1; i != 0; i-- ) {
				final var selectionExpression = sqlSelections.get( i ).getExpression();
				for ( int j = 0; j < specificationsSize; j++ ) {
					final var expression = resolveAliasedExpression(
							sqlSelections,
							sortSpecifications.get( j ).getSortExpression()
					);
					if ( expression.equals( selectionExpression ) ) {
						sqlSelections.remove( i );
						break;
					}
				}
			}
			final int sqlSelectionsSize = sqlSelections.size();
			if ( sqlSelectionsSize == 0 ) {
				return sortSpecifications;
			}
			else {
				final var sortSpecificationsRowNumbering =
						new ArrayList<SortSpecification>( sqlSelectionsSize + specificationsSize );
				sortSpecificationsRowNumbering.addAll( sortSpecifications );
				for ( int i = 0; i < sqlSelectionsSize; i++ ) {
					sortSpecificationsRowNumbering.add(
							new SortSpecification(
									new SqlSelectionExpression( sqlSelections.get( i ) ),
									SortDirection.ASCENDING,
									Nulls.NONE
							)
					);
				}
				return sortSpecificationsRowNumbering;
			}
		}
		else if ( queryPart instanceof QueryGroup ) {
			// When the sort specifications come from a query group which uses positional references
			// we have to resolve to the actual selection expressions
			final int specificationsSize = sortSpecifications.size();
			final var sortSpecificationsRowNumbering = new ArrayList<SortSpecification>( specificationsSize );
			final var sqlSelections = selectClause.getSqlSelections();
			for ( int i = 0; i < specificationsSize; i++ ) {
				final var sortSpecification = sortSpecifications.get( i );
				final var sortExpression = sortSpecification.getSortExpression();
				final var sqlTuple = getSqlTuple( sortExpression );
				// a positional reference to an entity or embeddable is a tuple of its columns
				final var sortExpressions = sqlTuple == null ? List.of( sortExpression ) : sqlTuple.getExpressions();
				for ( var expression : sortExpressions ) {
					final int position;
					if ( expression instanceof SqlSelectionExpression selectionExpression ) {
						position = selectionExpression.getSelection().getValuesArrayPosition();
					}
					else if ( expression instanceof QueryLiteral<?> queryLiteral )  {
						assert queryLiteral.getLiteralValue() instanceof Integer;
						position = (Integer) queryLiteral.getLiteralValue();
					}
					else {
						throw new AssertionFailure( "Unrecognized sort expression" );
					}
					sortSpecificationsRowNumbering.add(
							new SortSpecification(
									new SqlSelectionExpression( sqlSelections.get( position ) ),
									sortSpecification.getSortOrder(),
									sortSpecification.getNullPrecedence()
							)
					);
				}
			}
			return sortSpecificationsRowNumbering;
		}
		else {
			return sortSpecifications;
		}
	}

	@Override
	public final void visitSqlSelection(SqlSelection sqlSelection) {
		renderSqlSelectExpression( sqlSelection.getExpression() );
	}

	protected void renderSqlSelectExpression(Expression expression) {
		final var sqlTuple = getSqlTuple( expression );
		if ( sqlTuple != null ) {
			boolean isFirst = true;
			for ( var e : sqlTuple.getExpressions() ) {
				if ( isFirst ) {
					isFirst = false;
				}
				else {
					appendSql( ',' );
				}
				renderProjectedExpression( e );
			}
		}
		else {
			renderProjectedExpression( expression );
		}
	}

	private static @Nullable OpaqueColumnValueTransformer opaqueTransformer(Expression expression) {
		final var column = expression.getColumnReference();
		return column != null && column.getValueTransformer() instanceof OpaqueColumnValueTransformer transformer
				? transformer
				: null;
	}

	private void renderProjectedExpression(Expression expression) {
		final var transformer = opaqueTransformer( expression );
		if ( transformer != null ) {
			if ( !(getCurrentQueryPart() instanceof QuerySpec query) || !query.isRoot()
					|| query.getSelectClause().isDistinct() || !(getStatement() instanceof SelectStatement) ) {
				throw new SemanticException( "A direct, non-distinct projection is required for "
						+ transformer.getValueDescription() );
			}
			expression.getColumnReference().withoutValueTransformer().accept( this );
		}
		else {
			renderSelectExpression( expression );
		}
	}

	/// A parameter projected by a derived table in an insert-select cannot
	/// always infer its SQL type from the target column.
	protected final boolean isInsertSelectParameter(Expression expression) {
		return isParameter( expression )
				&& getStatement() instanceof InsertSelectStatement
				&& getCurrentStatement() instanceof SelectStatement
				&& getParameterRenderingMode() == SqlAstNodeRenderingMode.DEFAULT;
	}

	protected void renderSelectExpression(Expression expression) {
		renderExpressionAsClauseItem( expression );
	}

	protected void renderExpressionAsClauseItem(Expression expression) {
		// Most databases do not support predicates as top-level items
		if ( expression instanceof Predicate ) {
			appendSql( "case when " );
			expression.accept( this );
			appendSql( " then " );
			dialect.getLiteralSupport().appendBooleanValueString( this, true );
			appendSql( " else " );
			dialect.getLiteralSupport().appendBooleanValueString( this, false );
			appendSql( " end" );
		}
		else {
			expression.accept( this );
		}
	}

	protected void renderSelectExpressionWithCastedOrInlinedPlainParameters(Expression expression) {
		// Null literals have to be cast in the select clause
		if ( expression instanceof Literal literal ) {
			if ( SqlAstTreeHelper.isNullLiteral( literal ) ) {
				renderCasted( literal );
			}
			else {
				renderLiteral( literal, true );
			}
		}
		else if ( isParameter( expression ) ) {
			final var parameterRenderingMode = getParameterRenderingMode();
			if ( parameterRenderingMode == SqlAstNodeRenderingMode.INLINE_PARAMETERS
					|| parameterRenderingMode == SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS ) {
				renderExpressionAsLiteral( expression, getJdbcParameterBindings() );
			}
			else {
				renderCasted( expression );
			}
		}
		else if ( expression instanceof CaseSimpleExpression caseSimpleExpression ) {
			renderCaseSimpleExpression( caseSimpleExpression, true );
		}
		else if ( expression instanceof CaseSearchedExpression caseSearchedExpression ) {
			renderCaseSearchedExpression( caseSearchedExpression, true );
		}
		else {
			renderExpressionAsClauseItem( expression );
		}
	}

	protected void renderCasted(Expression expression) {
		if ( expression instanceof SqmParameterInterpretation parameterInterpretation ) {
			expression = parameterInterpretation.getResolvedExpression();
		}
		final var target = expression instanceof SqlTypedExpression typed
				? castTarget( typed.getSqlTypedMapping() )
				: new CastTarget( expression.getExpressionType().getSingleJdbcMapping() );
		renderCasted( expression, target );
	}

	private static CastTarget castTarget(SqlTypedMapping mapping) {
		// A read template alone (for example, on an aggregate component) preserves the input length.
		final boolean transformed = mapping instanceof SelectableMapping selectable
				&& selectable.getValueTransformer() instanceof SqlColumnValueTransformer transformer
				&& transformer.hasWriteTransformation();
		return new CastTarget(
				mapping.getJdbcMapping(),
				transformed ? null : mapping.getLength(),
				mapping.getArrayLength(),
				mapping.getTemporalPrecision() != null ? mapping.getTemporalPrecision() : mapping.getPrecision(),
				mapping.getScale()
		);
	}

	protected void renderCasted(Expression expression, CastTarget target) {
		castFunction().render(
				this,
				List.of( expression, target ),
				(ReturnableType<?>) target.getJdbcMapping(),
				this
		);
	}

	@SuppressWarnings("unchecked")
	protected void renderLiteral(Literal literal, boolean castParameter) {
		assert literal.getExpressionType().getJdbcTypeCount() == 1;
		final JdbcLiteralFormatter<Object> literalFormatter = literal.getJdbcMapping().getJdbcLiteralFormatter();
		// If we encounter a plain literal in the select clause which has no literal formatter, we must render it as parameter
		if ( literalFormatter == null ) {
			final int parameterPosition = addParameterBinderOnly( literal );
			final var jdbcType = literal.getJdbcMapping().getJdbcType();
			final String marker = createParameterMarker( parameterPosition, jdbcType, literal );

			if ( castParameter ) {
				renderCasted( new LiteralAsParameter<>( literal, marker ) );
			}
			else {
				final var size = literal.getJdbcMapping() instanceof SqlTypedMapping sqlTypedMapping
						? sqlTypedMapping.toSize()
						: null;
				jdbcType.appendWriteExpression( marker, size, this, dialect );
			}
		}
		else {
			checkTemporalLiteral( literal.getJdbcMapping(), literal.getLiteralValue() );
			literalFormatter.appendJdbcLiteral(
					this,
					literal.getLiteralValue(),
					dialect,
					getWrapperOptions()
			);
		}
	}

	/// With temporal preservation enabled, a Java Time value is checked
	/// before it is rendered as a literal, whichever formatter renders it.
	private void checkTemporalLiteral(JdbcMapping jdbcMapping, Object literalValue) {
		TemporalPreservationGuard.checkLiteral(
				literalValue,
				jdbcMapping.getJdbcJavaType(),
				jdbcMapping.getJdbcType(),
				getWrapperOptions()
		);
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// FROM clause

	@Override
	public final void visitFromClause(FromClause fromClause) {
		if ( transformedColumnsQuery != null && transformedColumnsQuery.getQuerySpec() == queryPartStack.getCurrent() ) {
			final var query = transformedColumnsQuery;
			transformedColumnsQuery = query.getParent();
			try {
				appendSql( " from " );
				renderQueryPartTableReferenceWithSelectListAliases( query.getTableReference( sessionFactory ) );
			}
			finally {
				transformedColumnsQuery = query;
			}
			return;
		}
		if ( hasFrom( fromClause ) ) {
			appendSql( " from " );
			renderFromClauseSpaces( fromClause );
		}
		else {
			appendSql( getSelectOnlyFromClause() );
		}
	}

	protected final boolean hasFrom(FromClause fromClause) {
		return fromClause != null && !fromClause.getRoots().isEmpty();
	}

	protected final void renderFromClauseSpaces(FromClause fromClause) {
		try {
			clauseStack.push( Clause.FROM );
			String separator = NO_SEPARATOR;
			for ( var root : fromClause.getRoots() ) {
				separator = renderFromClauseRoot( root, separator );
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	protected void renderFromClauseAfterUpdateSet(UpdateStatement statement) {
		// No-op. Subclasses have to override this
	}

	protected void renderFromClauseExcludingDmlTargetReference(UpdateStatement statement) {
		final var fromClause = statement.getFromClause();
		if ( hasNonTrivialFromClause( fromClause ) ) {
			appendSql( " from " );
			withClause( Clause.FROM, () -> {
				final var roots = fromClause.getRoots();
				renderDmlTargetTableGroup( roots.get( 0 ) );
				for ( int i = 1; i < roots.size(); i++ ) {
					var root = roots.get( i );
					renderFromClauseRoot( root, COMMA_SEPARATOR );
				}
			} );
		}
	}

	/// A separate source table can be named directly in FROM. Rejoining the
	/// target by entity id would also match other revisions of the same entity.
	protected static boolean hasIndependentFromClause(UpdateStatement statement) {
		final var roots = statement.getFromClause().getRoots();
		return roots.size() == 2
				&& roots.get( 0 ).getPrimaryTableReference() == statement.getTargetTable()
				&& roots.get( 0 ).getTableReferenceJoins().isEmpty()
				&& !roots.get( 0 ).hasRealJoins()
				&& roots.get( 1 ).getPrimaryTableReference() instanceof NamedTableReference
				&& roots.get( 1 ).getTableReferenceJoins().isEmpty()
				&& !roots.get( 1 ).hasRealJoins();
	}

	protected void renderFromClauseJoiningDmlTargetReference(UpdateStatement statement) {
		final var fromClause = statement.getFromClause();
		if ( hasIndependentFromClause( statement ) ) {
			appendSql( " from " );
			withClause( Clause.FROM, () -> renderFromClauseRoot( fromClause.getRoots().get( 1 ), NO_SEPARATOR ) );
		}
		else if ( hasNonTrivialFromClause( fromClause ) ) {
			visitFromClause( fromClause );
			final var dmlTargetTableGroup = statement.getFromClause().getRoots().get( 0 );
			assert dmlTargetTableGroup.getPrimaryTableReference() == statement.getTargetTable();
			addAdditionalWherePredicate(
					// Render the match predicate like `table.ctid=alias.ctid`
					createRowMatchingPredicate(
							statement.getMutationTarget(),
							dmlTargetTableGroup,
							statement.getTargetTable().getTableExpression(),
							statement.getTargetTable().getIdentificationVariable()
					)
			);
		}
	}

	private Predicate createRowMatchingPredicate(
			MutationTarget mutationTarget,
			TableGroup dmlTargetTableGroup,
			String lhsAlias,
			String rhsAlias) {
		final var entityMappingType = dmlTargetTableGroup.getModelPart().asEntityMappingType();
		final var rowIdMapping = entityMappingType == null ? null : entityMappingType.getRowIdMapping();
		final String rowIdExpression = dialect.getRowIdSupport().resolveExpression( null );
		if ( rowIdMapping != null ) {
			return new ComparisonPredicate(
					new ColumnReference( lhsAlias, rowIdMapping ),
					ComparisonOperator.EQUAL,
					new ColumnReference( rhsAlias, rowIdMapping )
			);
		}
		else if ( rowIdExpression == null ) {
			final var identifierTableMapping = mutationTarget.getIdentifierTableMapping();
			final int jdbcTypeCount = identifierTableMapping.getKeyDetails().getJdbcTypeCount();
			final var targetExpressions = new ArrayList<ColumnReference>( jdbcTypeCount );
			final var sourceExpressions = new ArrayList<ColumnReference>( jdbcTypeCount );
			identifierTableMapping.getKeyDetails().forEachSelectable(
					(selectionIndex, selectableMapping) -> {
						targetExpressions.add( new ColumnReference( lhsAlias, selectableMapping ) );
						sourceExpressions.add( new ColumnReference( rhsAlias, selectableMapping ) );
					}
			);
			return new ComparisonPredicate(
					targetExpressions.size() == 1
							? targetExpressions.get( 0 )
							: new SqlTuple( targetExpressions, null ),
					ComparisonOperator.EQUAL,
					sourceExpressions.size() == 1
							? sourceExpressions.get( 0 )
							: new SqlTuple( sourceExpressions, null )
			);
		}
		else {
			return new SelfRenderingPredicate(
					new SelfRenderingSqlFragmentExpression(
							lhsAlias + "." + rowIdExpression + "=" + rhsAlias + "." + rowIdExpression
					)
			);
		}
	}

	private void renderDmlTargetTableGroup(TableGroup tableGroup) {
		assert getStatementStack().getCurrent() instanceof UpdateStatement updateStatement
			&& updateStatement.getTargetTable() == tableGroup.getPrimaryTableReference();
		appendSql( getSingleRowTableExpression() );
		if ( getDialect().getSingleRowTableSupport().canBeAliased() ) {
			appendSql( " d_" );
			if ( getDialect().getSingleRowTableSupport().needsColumnAlias() ) {
				appendSql( "(c0)" );
			}
		}
		renderTableReferenceJoins( tableGroup, LockMode.NONE );
		processNestedTableGroupJoins( tableGroup, null );
		processTableGroupJoins( tableGroup );
		if ( tableGroup.getModelPart() instanceof EntityPersister persister ) {
			final var querySpaces = (String[]) persister.getQuerySpaces();
			for ( int i = 0; i < querySpaces.length; i++ ) {
				registerAffectedTable( querySpaces[i] );
			}
		}
	}

	protected String renderFromClauseRoot(TableGroup root, String separator) {
		if ( root.isVirtual() ) {
			for ( var tableGroupJoin : root.getTableGroupJoins() ) {
				addAdditionalWherePredicate( tableGroupJoin.getPredicate() );
				separator = renderFromClauseRoot( tableGroupJoin.getJoinedGroup(), separator );
			}
			for ( var tableGroupJoin : root.getNestedTableGroupJoins() ) {
				addAdditionalWherePredicate( tableGroupJoin.getPredicate() );
				separator = renderFromClauseRoot( tableGroupJoin.getJoinedGroup(), separator );
			}
		}
		else if ( root.isInitialized() ) {
			appendSql( separator );
			renderRootTableGroup( root, null );
			separator = COMMA_SEPARATOR;
		}
		return separator;
	}

	private void renderRootTableGroup(TableGroup tableGroup, List<TableGroupJoin> tableGroupJoinCollector) {
		final var effectiveLockMode = determineRootTableGroupLockMode( tableGroup );
		renderPrimaryTableReference( tableGroup, effectiveLockMode, false );

		if ( tableGroup.isLateral() && !dialect.getSubquerySupport().supports( LATERAL ) ) {
			addAdditionalWherePredicate( determineLateralEmulationPredicate( tableGroup ) );
		}

		// the root's secondary tables follow the root
		renderTableReferenceJoins( tableGroup, effectiveLockMode );
		processNestedTableGroupJoins( tableGroup, tableGroupJoinCollector );
		if ( tableGroupJoinCollector != null ) {
			tableGroupJoinCollector.addAll( tableGroup.getTableGroupJoins() );
		}
		else {
			processTableGroupJoins( tableGroup );
		}
		if ( tableGroup.getModelPart() instanceof EntityPersister persister ) {
			final var querySpaces = (String[]) persister.getQuerySpaces();
			for ( int i = 0; i < querySpaces.length; i++ ) {
				registerAffectedTable( querySpaces[i] );
			}
		}
	}

	/**
	 * Called to render the joined TableGroup from a {@linkplain TableGroupJoin}
	 * @param tableGroupJoin The joined TableGroup
	 * @param tableGroupJoinCollector Collector for any nested TableGroupJoins
	 */
	private void renderJoinedTableGroup(TableGroupJoin tableGroupJoin, Predicate predicate, List<TableGroupJoin> tableGroupJoinCollector) {
		final var lockModeToApply = determineJoinedTableGroupLockMode( tableGroupJoin );
		var tableGroup = tableGroupJoin.getJoinedGroup();

		final boolean realTableGroup;
		int swappedJoinIndex = -1;
		boolean forceLeftJoin = false;
		if ( tableGroup.isRealTableGroup() ) {
			if ( hasNestedTableGroupsToRender( tableGroup.getNestedTableGroupJoins() ) ) {
				// If there are nested table groups, we need to render a real table group
				realTableGroup = true;
			}
			else {
				// Determine the reference join indexes of the table reference used in the predicate
				final int referenceJoinIndexForPredicateSwap = TableGroupHelper.findReferenceJoinForPredicateSwap(
						tableGroup,
						predicate
				);
				if ( referenceJoinIndexForPredicateSwap == TableGroupHelper.REAL_TABLE_GROUP_REQUIRED ) {
					// Means that real table group rendering is necessary
					realTableGroup = true;
				}
				else if ( referenceJoinIndexForPredicateSwap == TableGroupHelper.NO_TABLE_GROUP_REQUIRED ) {
					// Means that no swap is necessary to avoid the table group rendering
					realTableGroup = false;
					forceLeftJoin = !tableGroup.canUseInnerJoins();
				}
				else {
					// Means that real table group rendering can be avoided if the primary table reference is swapped
					// with the table reference join at the given index
					realTableGroup = false;
					forceLeftJoin = !tableGroup.canUseInnerJoins();
					swappedJoinIndex = referenceJoinIndexForPredicateSwap;

					// Render the table reference of the table reference join first
					final var tableReferenceJoin = tableGroup.getTableReferenceJoins().get( swappedJoinIndex );
					// along with the predicate for the table group
					if ( needsLateralJoinForSubquery( tableGroupJoin.getJoinType(), predicate ) ) {
						renderLateralTableJoin( tableReferenceJoin.getJoinedTableReference(), lockModeToApply, predicate );
					}
					else {
						renderNamedTableReference( tableReferenceJoin.getJoinedTableReference(), lockModeToApply );
						if ( predicate != null ) {
							appendSql( " on " );
							predicate.accept( this );
						}
					}

					// Then render the join syntax and fall through to rendering the primary table reference
					appendSql( WHITESPACE );
					if ( tableGroup.canUseInnerJoins() ) {
						appendSql( tableReferenceJoin.getJoinType().getText() );
					}
					else {
						append( "left " );
					}
					appendSql( "join " );
				}
			}
		}
		else {
			realTableGroup = false;
		}
		if ( realTableGroup ) {
			appendSql( OPEN_PARENTHESIS );
		}

		if ( !realTableGroup && swappedJoinIndex == -1
				&& needsLateralJoin( tableGroupJoin.getJoinType(), predicate )
				&& !shouldInlineCte( tableGroup )
				&& tableGroup.getPrimaryTableReference() instanceof NamedTableReference table ) {
			renderLateralTableJoin( table, lockModeToApply, predicate );
			predicate = null;
		}
		else {
			renderPrimaryTableReference( tableGroup, lockModeToApply, realTableGroup );
		}
		final List<TableGroupJoin> tableGroupJoinJoins;

		if ( realTableGroup ) {
			// For real table groups, we collect all normal table group joins within that table group
			// The purpose of that is to render them in-order outside of the group/parenthesis
			// This is necessary for at least Derby but is also a lot easier to read
			renderTableReferenceJoins( tableGroup, lockModeToApply );
			if ( tableGroupJoinCollector == null ) {
				tableGroupJoinJoins = new ArrayList<>();
				processNestedTableGroupJoins( tableGroup, tableGroupJoinJoins );
			}
			else {
				tableGroupJoinJoins = null;
				processNestedTableGroupJoins( tableGroup, tableGroupJoinCollector );
			}
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			tableGroupJoinJoins = null;
		}

		// Predicate was already rendered when swappedJoinIndex is not equal to -1
		if ( predicate != null && swappedJoinIndex == -1 ) {
			appendSql( " on " );
			predicate.accept( this );
		}
		if ( tableGroup.isLateral() && !dialect.getSubquerySupport().supports( LATERAL ) ) {
			final var lateralEmulationPredicate = determineLateralEmulationPredicate( tableGroup );
			if ( lateralEmulationPredicate != null ) {
				if ( predicate == null ) {
					appendSql( " on " );
				}
				else {
					appendSql( " and " );
				}
				lateralEmulationPredicate.accept( this );
			}
		}

		if ( !realTableGroup ) {
			renderTableReferenceJoins( tableGroup, lockModeToApply, swappedJoinIndex, forceLeftJoin );
			processNestedTableGroupJoins( tableGroup, tableGroupJoinCollector );
		}
		if ( tableGroupJoinCollector != null ) {
			tableGroupJoinCollector.addAll( tableGroup.getTableGroupJoins() );
		}
		else {
			if ( tableGroupJoinJoins != null ) {
				for ( var tableGroupJoinJoin : tableGroupJoinJoins ) {
					processTableGroupJoin( tableGroupJoinJoin, null );
				}
			}
			processTableGroupJoins( tableGroup );
		}

		var modelPart = tableGroup.getModelPart();
		if ( modelPart instanceof EntityPersister persister ) {
			final var querySpaces = (String[]) persister.getQuerySpaces();
			for ( int i = 0; i < querySpaces.length; i++ ) {
				registerAffectedTable( querySpaces[i] );
			}
		}
	}

	/// @deprecated Ignores its argument. Use [#needsLocking()].
	@SPI(USE)
	@Deprecated(since = "8.0", forRemoval = true)
	protected final boolean needsLocking(QuerySpec querySpec) {
		return needsLocking();
	}

	private boolean hasNestedTableGroupsToRender(List<TableGroupJoin> nestedTableGroupJoins) {
		for ( var nestedTableGroupJoin : nestedTableGroupJoins ) {
			final var joinedGroup = nestedTableGroupJoin.getJoinedGroup();
			if ( !joinedGroup.isInitialized() ) {
				continue;
			}
			if ( joinedGroup.isVirtual() ) {
				if ( hasNestedTableGroupsToRender( joinedGroup.getNestedTableGroupJoins() ) ) {
					return true;
				}
			}
			else {
				return true;
			}
		}

		return false;
	}

	private void renderPrimaryTableReference(
			TableGroup tableGroup,
			LockMode lockMode,
			boolean beginsNestedJoinGroup) {
		if ( shouldInlineCte( tableGroup ) ) {
			inlineCteTableGroup( tableGroup, lockMode, beginsNestedJoinGroup );
			return;
		}
		final var tableReference = tableGroup.getPrimaryTableReference();
		renderPrimaryTableReferencePrefix( new PrimaryTableReferenceContextImpl(
				determinePrimaryTableReferenceKind( tableReference ),
				isSubqueryLike( tableReference ),
				beginsNestedJoinGroup
		) );
		if ( tableReference instanceof NamedTableReference namedTableReference ) {
			renderNamedTableReference( namedTableReference, lockMode );
		}
		else if ( tableReference instanceof DerivedTableReference derivedTableReference ) {
			renderDerivedTableReference( derivedTableReference );
		}
		else {
			throw new AssertionFailure( "Unexpected table reference type" );
		}
	}

	/// Render any database-specific introducer immediately before a primary table
	/// reference.
	///
	/// Override this focused hook for grammar such as a required `table` prefix.
	/// Do not render the reference itself or change traversal state.
	@SPI(IMPLEMENT)
	protected void renderPrimaryTableReferencePrefix(PrimaryTableReferenceContext context) {
	}

	private static PrimaryTableReferenceKind determinePrimaryTableReferenceKind(TableReference tableReference) {
		if ( tableReference instanceof NamedTableReference ) {
			return PrimaryTableReferenceKind.NAMED;
		}
		if ( tableReference instanceof QueryPartTableReference ) {
			return PrimaryTableReferenceKind.QUERY_PART;
		}
		if ( tableReference instanceof ValuesTableReference ) {
			return PrimaryTableReferenceKind.VALUES;
		}
		if ( tableReference instanceof FunctionTableReference ) {
			return PrimaryTableReferenceKind.FUNCTION;
		}
		throw new AssertionFailure( "Unexpected table reference type" );
	}

	private static boolean isSubqueryLike(TableReference tableReference) {
		return tableReference instanceof QueryPartTableReference
				|| tableReference instanceof NamedTableReference namedTableReference
				&& namedTableReference.getTableId().startsWith( "(select" );
	}

	/// Registers a rendered root with the current locking strategy when this is
	/// the locking target, and returns its effective lock mode, otherwise NONE.
	/// This is not a pure getter: call once per actual root rendering. A callback
	/// decorating standard rendering must not register the same root separately.
	/// The borrowed group is not retained; registration is not rolled back on
	/// failure. This operation does not select a replacement locking policy.
	///
	/// @since 8.0
	@SPI(USE)
	protected final LockMode determineRootTableGroupLockMode(TableGroup tableGroup) {
		if ( lockingClauseStrategy != null ) {
			if ( getCurrentQueryPart() == lockingTarget ) {
				if ( lockingClauseStrategy.registerRoot( tableGroup ) ) {
					return getEffectiveLockMode();
				}
			}
		}
		return LockMode.NONE;
	}

	private LockMode determineJoinedTableGroupLockMode(TableGroupJoin join) {
		if ( lockingClauseStrategy != null ) {
			if ( getCurrentQueryPart() == lockingTarget ) {
				if ( lockingClauseStrategy.registerJoin( join ) ) {
					return getEffectiveLockMode();
				}
			}
		}

		return LockMode.NONE;
	}

	private void renderDerivedTableReference(DerivedTableReference tableReference) {
		withDerivedTableRenderingContext( tableReference, plan -> {
			if ( !tableReference.isLateral() ) {
				tableReference.accept( this );
				return;
			}

			switch ( plan.lateralReferenceStyle() ) {
				case KEYWORD -> {
					appendSql( "lateral " );
					tableReference.accept( this );
				}
				case IMPLICIT -> tableReference.accept( this );
				case EMULATED_QUERY_PART -> renderEmulatedLateralQueryPart( tableReference );
				case ARRAY_UNNEST -> {
					appendSql( "unnest(array" );
					tableReference.accept( this );
					appendSql( CLOSE_PARENTHESIS );
					renderDerivedTableReferenceIdentificationVariable(
							tableReference,
							plan.columnAliasing(),
							true
					);
				}
			}
		} );
	}

	private void renderEmulatedLateralQueryPart(DerivedTableReference tableReference) {
		if ( !( tableReference instanceof QueryPartTableReference queryPartTableReference ) ) {
			throw new IllegalStateException( "Lateral query-part emulation requires a query-part table reference" );
		}
		final var emulationStatement = stripToSelectClause( queryPartTableReference.getStatement() );
		final var queryPart = queryPartTableReference.getStatement().getQueryPart();
		final var emulationQueryPart = emulationStatement.getQueryPart();
		final List<String> columnNames;
		if ( queryPart instanceof QuerySpec querySpec && needsLateralSortExpressionVirtualSelections( querySpec ) ) {
			// One of our lateral emulations requires that sort expressions are present in the select clause
			// when the query spec uses limit/offset. Add selections for these, if necessary.
			columnNames = new ArrayList<>( queryPartTableReference.getColumnNames() );
			final var emulationQuerySpec = (QuerySpec) emulationQueryPart;
			final var sqlSelections = emulationQuerySpec.getSelectClause().getSqlSelections();
			final var sortSpecifications = queryPart.getSortSpecifications();
			for ( int i = 0; i < sortSpecifications.size(); i++ ) {
				final var sortSpecification = sortSpecifications.get( i );
				final int sortSelectionIndex = getSortSelectionIndex( querySpec, sortSpecification );
				if ( sortSelectionIndex == -1 ) {
					columnNames.add( "sort_col_" + i );
					sqlSelections.add(
							new SqlSelectionImpl(
									sqlSelections.size(),
									sortSpecification.getSortExpression()
							)
					);
				}
			}
		}
		else {
			columnNames = queryPartTableReference.getColumnNames();
		}
		new QueryPartTableReference(
				emulationStatement,
				tableReference.getIdentificationVariable(),
				columnNames,
				false,
				sessionFactory
		).accept( this );
	}

	private void inlineCteTableGroup(
			TableGroup tableGroup,
			LockMode lockMode,
			boolean beginsNestedJoinGroup) {
		// Emulate CTE with a query part table reference
		final var tableReference = tableGroup.getPrimaryTableReference();
		final var cteStatement = getCteStatement( tableReference.getTableId() );
		final var cteColumns = cteStatement.getCteTable().getCteColumns();
		final var columnNames = new ArrayList<String>( cteColumns.size() );
		for ( var cteColumn : cteColumns ) {
			columnNames.add( cteColumn.getColumnExpression() );
		}
		final var cteDefinition = (SelectStatement) cteStatement.getCteDefinition();
		final boolean correlated = statementStack.getCurrent() instanceof SelectStatement selectStatement
				&& !selectStatement.getQueryPart().isRoot();
		final var queryPartTableGroup = new QueryPartTableGroup(
				tableGroup.getNavigablePath(),
				cteStatement.getCteTable().getTableGroupProducer(),
				cteDefinition,
				tableReference.getIdentificationVariable(),
				columnNames,
				correlated,
				true,
				null
		);
		final var oldLimit = limit;
		limit = null;
		statementStack.push( cteDefinition );
		try {
			withDerivedTableRenderingContext(
					(DerivedTableReference) queryPartTableGroup.getPrimaryTableReference(),
					DerivedTableKind.INLINE_CTE,
					plan -> {
						renderPrimaryTableReference( queryPartTableGroup, lockMode, beginsNestedJoinGroup );
						if ( correlated
								&& plan.lateralReferenceStyle() == LateralReferenceStyle.EMULATED_QUERY_PART ) {
							addAdditionalWherePredicate( determineLateralEmulationPredicate( queryPartTableGroup ) );
						}
					}
			);
		}
		finally {
			statementStack.pop();
			limit = oldLimit;
		}
	}

	@SPI(USE)
	protected final boolean hasTargetTableCorrelation(MutationStatement statement) {
		final String targetAlias = statement.getTargetTable().getIdentificationVariable();
		return statement instanceof AbstractUpdateOrDeleteStatement
				&& targetAlias != null
				&& CorrelationChecker.hasCorrelation( statement, targetAlias );
	}

	@SPI(USE)
	protected final boolean hasNestedOrTargetTableCorrelation(MutationStatement statement) {
		return NestedOrTargetTableCorrelationVisitor.hasCorrelation( statement );
	}

	private void renderNamedTableReference(
			NamedTableReference tableReference, LockMode lockMode) {
		if ( tableReference instanceof ChangeTableReference changeTable ) {
			appendSql( changeTable.getKind().name().toLowerCase( Locale.ROOT ) );
			appendSql( " table (" );
			changeTable.getMutation().accept( this );
			appendSql( CLOSE_PARENTHESIS );
			renderTableReferenceIdentificationVariable( changeTable );
			return;
		}
		if ( getCurrentQueryPart() instanceof QuerySpec query
				&& query.getMutationLock() != null && query.getMutationLock().includes( tableReference ) ) {
			lockMode = LockMode.PESSIMISTIC_WRITE;
		}
		final String tableExpression = tableReference.getTableExpression();
		final boolean unionTableReference = tableReference instanceof UnionTableReference union
				&& union.isDerivedTable();
		final var pruningPredicate = nonemptyPredicate( tableReference.getPruningPredicate() );
		if ( unionTableReference ) {
			renderUnionTableExpression( tableExpression, lockMode );
		}
		else if ( pruningPredicate != null ) {
			appendSql( "(select * from " );
			appendSql( tableExpression );
			renderTableReferenceAlias( NamedTableReference.PRUNING_ALIAS, TableReferenceAliasContext.FROM );
			withClause( Clause.WHERE, () -> renderWhereClause( pruningPredicate, null ) );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			appendSql( tableExpression );
		}
		registerAffectedTable( tableReference );
		if ( renderAsOfClause( tableReference ) ) {
			appendSql( WHITESPACE );
			appendSql( dialect.getTemporalTableSupport().getAsOfOperator( getTemporalTableStrategy() ) );
			appendSql( WHITESPACE );
			tableReference.getAsOfTransactionIdentifier().accept( this );
		}
		renderTableReferenceIdentificationVariable( tableReference );
		if ( !unionTableReference ) {
			renderTableLockHint( tableExpression, lockMode );
		}
	}

	private void renderUnionTableExpression(String tableExpression, LockMode lockMode) {
		int memberStart = 0;
		int unionIndex;
		while ( ( unionIndex = tableExpression.indexOf( UNION_ALL, memberStart ) ) != -1 ) {
			append( tableExpression, memberStart, unionIndex );
			renderTableLockHint( unionMemberExpression( tableExpression, memberStart, unionIndex ), lockMode );
			appendSql( UNION_ALL );
			memberStart = unionIndex + UNION_ALL.length();
		}
		final int closingParenthesis = tableExpression.length() - 1;
		append( tableExpression, memberStart, closingParenthesis );
		renderTableLockHint(
				unionMemberExpression( tableExpression, memberStart, closingParenthesis ),
				lockMode
		);
		appendSql( CLOSE_PARENTHESIS );
	}

	private static String unionMemberExpression(String tableExpression, int start, int end) {
		final int expressionStart = start == 0 ? 1 : start;
		return tableExpression.substring( expressionStart, end ).strip();
	}

	private void renderTableLockHint(String tableExpression, LockMode lockMode) {
		appendSql( TableLockHintRendererSupport.renderHint(
				dialect.getLockingSupport(),
				lockMode,
				Timeouts.interpretMilliSeconds( getEffectiveLockTimeout( lockMode ) ),
				tableExpression
		) );
	}

	private boolean renderAsOfClause(NamedTableReference tableReference) {
		return tableReference.getAsOfTransactionIdentifier() != null
			&& sessionFactory.getChangesetCoordinator().isIdentifierTypeInstant()
			&& statementStack.getCurrent() instanceof SelectStatement
			&& dialect.getTemporalTableSupport().useAsOfOperator( getTemporalTableStrategy() );
	}

	private TemporalTableStrategy getTemporalTableStrategy() {
		return sessionFactory.getSessionFactoryOptions().getTemporalTableStrategy();
	}

	@Override
	public final void visitValuesTableReference(ValuesTableReference tableReference) {
		withDerivedTableRenderingContext( tableReference, plan -> {
			if ( !( plan instanceof DerivedTableRenderingPlan.Values valuesPlan ) ) {
				throw new IllegalStateException( "Expected a values-table rendering plan, but got " + plan );
			}
			renderValuesTableReference( tableReference, valuesPlan );
		} );
	}

	@Override
	public final void visitQueryPartTableReference(QueryPartTableReference tableReference) {
		withDerivedTableRenderingContext( tableReference, plan -> {
			if ( !( plan instanceof DerivedTableRenderingPlan.QueryPart queryPartPlan ) ) {
				throw new IllegalStateException( "Expected a query-part rendering plan, but got " + plan );
			}
			renderQueryPartTableReference( tableReference, queryPartPlan );
		} );
	}

	/// Renders a borrowed query-part reference under a validated plan and final
	/// derived-table context. Inherits the enclosing clause/query part and
	/// applicable parameter mode; owns prefix, parentheses and reference/column
	/// aliases. Traverse the contained statement through its final entry point.
	/// Do not retain or mutate arguments. Override grammar or call `super` once
	/// to render the standard reference and each alias exactly once.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderQueryPartTableReference(
			QueryPartTableReference tableReference,
			DerivedTableRenderingPlan.QueryPart plan) {
		if ( plan.tablePrefix() ) {
			appendSql( "table " );
		}
		if ( plan.columnAliasing() == DerivedColumnAliasing.SELECT_LIST ) {
			renderQueryPartTableReferenceWithSelectListAliases( tableReference );
		}
		else {
			renderQueryPartTableReferenceContents( tableReference );
			renderDerivedTableReferenceIdentificationVariable( tableReference, plan.columnAliasing() );
		}
	}

	private void renderQueryPartTableReferenceContents(QueryPartTableReference tableReference) {
		if ( tableReference.getQueryPart().isRoot() ) {
			appendSql( OPEN_PARENTHESIS );
			tableReference.getStatement().accept( this );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			tableReference.getStatement().accept( this );
		}
	}

	/// Renders a borrowed values reference under a validated plan and final
	/// derived-table context. Inherits enclosing clause/query-part and parameter
	/// mode; owns VALUES versus SELECT/UNION grammar, parentheses and aliases.
	/// No synthetic query part is established. Do not retain or mutate arguments.
	/// Override grammar or call `super` once for the complete standard reference.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderValuesTableReference(
			ValuesTableReference tableReference,
			DerivedTableRenderingPlan.Values plan) {
		if ( plan.renderingStyle() == ValuesTableRenderingStyle.SELECT_UNION
				&& plan.columnAliasing() == DerivedColumnAliasing.SELECT_LIST ) {
			renderValuesTableReferenceWithSelectListAliases( tableReference );
		}
		else {
			appendSql( OPEN_PARENTHESIS );
			if ( plan.renderingStyle() == ValuesTableRenderingStyle.SELECT_UNION ) {
				renderValuesListAsSelectUnion( tableReference.getValuesList() );
			}
			else {
				renderValuesListStandard( tableReference.getValuesList() );
			}
			appendSql( CLOSE_PARENTHESIS );
			renderDerivedTableReferenceIdentificationVariable( tableReference, plan.columnAliasing() );
		}
	}

	@Override
	public final void visitFunctionTableReference(FunctionTableReference tableReference) {
		withDerivedTableRenderingContext( tableReference, plan -> {
			if ( !( plan instanceof DerivedTableRenderingPlan.Function functionPlan ) ) {
				throw new IllegalStateException( "Expected a function-table rendering plan, but got " + plan );
			}
			tableReference.getFunctionExpression().accept( this );
			if ( !tableReference.rendersIdentifierVariable() ) {
				renderDerivedTableReferenceIdentificationVariable(
						tableReference,
						functionPlan.columnAliasing()
				);
			}
		} );
	}

	@Override
	@SPI(USE)
	public final void renderNamedSetReturningFunction(
			String functionName,
			List<? extends SqlAstNode> sqlAstArguments,
			SetReturningFunctionType tupleType,
			String tableIdentifierVariable,
			SqlAstNodeRenderingMode argumentRenderingMode) {
		final var ordinalityPart = tupleType.findSubPart( CollectionPart.Nature.INDEX.getName() );
		final String ordinalityColumnName;
		if ( ordinalityPart == null ) {
			ordinalityColumnName = null;
		}
		else {
			final var basicOrdinalityPart = ordinalityPart.asBasicValuedModelPart();
			if ( basicOrdinalityPart == null ) {
				throw new IllegalStateException( "Set-returning-function ordinality part must be basic-valued" );
			}
			ordinalityColumnName = basicOrdinalityPart.getSelectionExpression();
		}

		final var request = new SetReturningFunctionRenderingRequestImpl(
				ordinalityPart != null,
				ordinalityColumnName
		);
		final var support = getSetReturningFunctionRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Set-returning-function rendering support must not be null" );
		}
		final var plan = support.determinePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Set-returning-function rendering plan must not be null" );
		}
		validateNamedSetReturningFunctionPlan( functionName, request, plan );
		renderNamedSetReturningFunction(
				functionName,
				sqlAstArguments,
				argumentRenderingMode,
				request,
				plan,
				tableIdentifierVariable
		);
	}

	private static void validateNamedSetReturningFunctionPlan(
			String functionName,
			SetReturningFunctionRenderingRequest request,
			SetReturningFunctionRenderingPlan plan) {
		if ( plan instanceof SetReturningFunctionRenderingPlan.Native nativePlan ) {
			if ( request.ordinalityRequested()
					&& nativePlan.ordinality() == SetReturningFunctionRenderingPlan.Native.Ordinality.NONE ) {
				throw new IllegalStateException( "Native plan does not render requested ordinality" );
			}
			if ( !request.ordinalityRequested()
					&& nativePlan.ordinality() == SetReturningFunctionRenderingPlan.Native.Ordinality.WITH_ORDINALITY ) {
				throw new IllegalStateException( "Native with-ordinality plan requires requested ordinality" );
			}
		}
		else if ( plan instanceof SetReturningFunctionRenderingPlan.TableWrapped ) {
			if ( request.ordinalityRequested() ) {
				throw new IllegalStateException( "Table-wrapped plan does not render requested ordinality" );
			}
		}
		else if ( plan instanceof SetReturningFunctionRenderingPlan.DerivedOrdinality ) {
			if ( !request.ordinalityRequested() || request.ordinalityColumnName() == null ) {
				throw new IllegalStateException( "Derived-ordinality plan requires requested ordinality" );
			}
		}
		else {
			throw new UnsupportedOperationException(
					"Database does not support the requested ordinality for named set-returning function '"
							+ functionName + "'" );
		}
	}

	/// Renders a named set-returning invocation after final request/plan validation,
	/// in caller clause/query-part context. Arguments and plan are borrowed;
	/// do not retain or mutate them. The table identifier is forwarded unchanged,
	/// including null. Own invocation/ordinality grammar and internal emulation
	/// aliases, but not the outer function-table alias. Render arguments under
	/// their supplied mode, not a global body-wide mode. Override grammar or
	/// call `super` once for standard rendering without repeating validation.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderNamedSetReturningFunction(
			String functionName,
			List<? extends SqlAstNode> sqlAstArguments,
			SqlAstNodeRenderingMode argumentRenderingMode,
			SetReturningFunctionRenderingRequest request,
			SetReturningFunctionRenderingPlan plan,
			String tableIdentifierVariable) {
		if ( plan instanceof SetReturningFunctionRenderingPlan.Native nativePlan ) {
			renderSimpleNamedFunction( functionName, sqlAstArguments, argumentRenderingMode );
			if ( nativePlan.ordinality()
					== SetReturningFunctionRenderingPlan.Native.Ordinality.WITH_ORDINALITY ) {
				appendSql( " with ordinality" );
			}
		}
		else if ( plan instanceof SetReturningFunctionRenderingPlan.TableWrapped ) {
			renderSetReturningFunctionInvocation(
					functionName,
					sqlAstArguments,
					argumentRenderingMode,
					SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper.TABLE
			);
		}
		else if ( plan instanceof SetReturningFunctionRenderingPlan.DerivedOrdinality derivedPlan ) {
			if ( derivedPlan.lateral() ) {
				appendSql( "lateral " );
			}
			appendSql( "(select t.*, " );
			renderOrdinalityExpression( derivedPlan.expression() );
			appendSql( WHITESPACE );
			appendSql( request.ordinalityColumnName() );
			appendSql( " from " );
			renderSetReturningFunctionInvocation(
					functionName,
					sqlAstArguments,
					argumentRenderingMode,
					derivedPlan.invocationWrapper()
			);
			appendSql( " t)" );
		}
		else {
			throw new UnsupportedOperationException(
					"Database does not support the requested ordinality for named set-returning function '"
							+ functionName + "'"
			);
		}
	}

	private void renderSetReturningFunctionInvocation(
			String functionName,
			List<? extends SqlAstNode> sqlAstArguments,
			SqlAstNodeRenderingMode argumentRenderingMode,
			SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper wrapper) {
		if ( wrapper == SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper.TABLE ) {
			appendSql( "table(" );
		}
		renderSimpleNamedFunction( functionName, sqlAstArguments, argumentRenderingMode );
		if ( wrapper == SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper.TABLE ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	private void renderOrdinalityExpression(
			SetReturningFunctionRenderingPlan.DerivedOrdinality.OrdinalityExpression expression) {
		switch ( expression ) {
			case ROW_NUMBER -> appendSql( "row_number() over()" );
			case ROW_NUMBER_DUMMY_ORDER -> appendSql( "row_number() over(order by (select 1))" );
			case ROWNUM -> appendSql( "rownum" );
		}
	}

	/// Renders a standard function invocation with each borrowed argument rendered
	/// under the supplied mode. Does not change the parameter mode for the whole
	/// body, establish a clause, or select an ordinality plan.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderSimpleNamedFunction(String functionName, List<? extends SqlAstNode> sqlAstArguments, SqlAstNodeRenderingMode argumentRenderingMode) {
		appendSql( functionName );
		appendSql( '(' );
		if ( !sqlAstArguments.isEmpty() ) {
			render( sqlAstArguments.get( 0 ), argumentRenderingMode );
			for ( int i = 1; i < sqlAstArguments.size(); i++ ) {
				appendSql( ',' );
				render( sqlAstArguments.get( i ), argumentRenderingMode );
			}
		}
		appendSql( ')' );
	}

	/// Supplies the strategy which selects named set-returning-function plans.
	///
	/// Override this hook to select native invocation, wrapping, or ordinality
	/// emulation while leaving argument traversal and SQL emission to the
	/// translator. The support must not be `null` and must not retain a supplied
	/// request.
	@SPI({ IMPLEMENT, SUPPLY })
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return dialect.getDefaultOrdinalityColumnName() == null
				? StandardSetReturningFunctionRenderingSupport.NATIVE
				: StandardSetReturningFunctionRenderingSupport.NATIVE_WITH_ORDINALITY;
	}

	@Internal
	private record SetReturningFunctionRenderingRequestImpl(
			boolean ordinalityRequested,
			@Nullable String ordinalityColumnName) implements SetReturningFunctionRenderingRequest {
	}

	/// Whether the current QueryPart requires select list aliases
	protected final boolean needsSelectAliases() {
		return needsSelectAliases;
	}

	protected final void renderQueryPartTableReferenceWithSelectListAliases(
			QueryPartTableReference tableReference) {
		final boolean needsSelectAliases = this.needsSelectAliases;
		final var columnAliases = this.columnAliases;
		try {
			this.needsSelectAliases = true;
			this.columnAliases = tableReference.getColumnNames();
			renderQueryPartTableReferenceContents( tableReference );
		}
		finally {
			this.needsSelectAliases = needsSelectAliases;
			this.columnAliases = columnAliases;
		}
		renderDerivedTableReferenceIdentificationVariable(
				tableReference,
				DerivedColumnAliasing.SELECT_LIST
		);
	}

	protected final void renderValuesTableReferenceWithSelectListAliases(
			ValuesTableReference tableReference) {
		final var valuesList = tableReference.getValuesList();
		append( '(' );
		final var clauseStack = getClauseStack();
		clauseStack.push( Clause.VALUES );
		try {
			// We render the first select statement with aliases
			clauseStack.push( Clause.SELECT );

			try {
				appendSql( "select " );

				renderCommaSeparatedSelectExpression(
						valuesList.get( 0 ).getExpressions(),
						tableReference.getColumnNames()
				);
				appendSql( getSelectOnlyFromClause() );
			}
			finally {
				clauseStack.pop();
			}
			// The others, without the aliases
			for ( int i = 1; i < valuesList.size(); i++ ) {
				appendSql( " union all " );
				renderExpressionsAsSubquery( valuesList.get( i ).getExpressions() );
			}
		}
		finally {
			clauseStack.pop();
		}
		append( ')' );
		renderTableReferenceIdentificationVariable( tableReference );
	}

	protected final void renderDerivedTableReferenceIdentificationVariable(
			DerivedTableReference tableReference) {
		final var plan = currentDerivedTableRenderingContext != null
				&& currentDerivedTableRenderingContext.tableReference() == tableReference
						? currentDerivedTableRenderingContext.plan()
						: determineDerivedTableRenderingPlan( createDerivedTableRenderingRequest( tableReference ) );
		renderDerivedTableReferenceIdentificationVariable( tableReference, plan.columnAliasing() );
	}

	private void renderDerivedTableReferenceIdentificationVariable(
			DerivedTableReference tableReference,
			DerivedColumnAliasing columnAliasing) {
		renderDerivedTableReferenceIdentificationVariable( tableReference, columnAliasing, false );
	}

	private void renderDerivedTableReferenceIdentificationVariable(
			DerivedTableReference tableReference,
			DerivedColumnAliasing columnAliasing,
			boolean outsideArrayUnnestWrapper) {
		if ( !outsideArrayUnnestWrapper
				&& currentDerivedTableRenderingContext != null
				&& currentDerivedTableRenderingContext.request().lateral()
				&& currentDerivedTableRenderingContext.plan().lateralReferenceStyle()
						== LateralReferenceStyle.ARRAY_UNNEST ) {
			return;
		}
		final String identificationVariable = tableReference.getIdentificationVariable();
		if ( identificationVariable != null ) {
			renderTableReferenceIdentificationVariable( tableReference );
			if ( columnAliasing == DerivedColumnAliasing.DECLARATION ) {
				final var columnNames = tableReference.getColumnNames();
				append( OPEN_PARENTHESIS );
				append( columnNames.get( 0 ) );
				for ( int i = 1; i < columnNames.size(); i++ ) {
					append( COMMA_SEPARATOR );
					append( columnNames.get( i ) );
				}
				append( CLOSE_PARENTHESIS );
			}
		}
	}

	/// Supplies the strategy which selects derived-table rendering plans.
	///
	/// Override this hook to customize query-part, values-table, or function-table
	/// syntax without overriding their traversal callbacks. The returned support
	/// must be non-null and must not retain supplied requests or translator state.
	@SPI({ IMPLEMENT, SUPPLY })
	protected DerivedTableRenderingSupport getDerivedTableRenderingSupport() {
		return StandardDerivedTableRenderingSupport.STANDARD;
	}

	protected final boolean isRenderingLateralDerivedTable() {
		return currentDerivedTableRenderingContext != null
				&& currentDerivedTableRenderingContext.request().lateral();
	}

	protected final boolean isRenderingCorrelatedDerivedTable() {
		return isRenderingLateralDerivedTable();
	}

	protected final boolean isRenderingDerivedTable(DerivedTableKind kind) {
		return currentDerivedTableRenderingContext != null
				&& currentDerivedTableRenderingContext.request().kind() == kind;
	}

	protected final void withoutLateralDerivedTableContext(Runnable renderer) {
		final var current = currentDerivedTableRenderingContext;
		if ( current == null || !current.request().lateral() ) {
			renderer.run();
			return;
		}
		final var request = current.request();
		currentDerivedTableRenderingContext = new DerivedTableRenderingContext(
				current.tableReference(),
				new DerivedTableRenderingRequestImpl(
						request.kind(),
						false,
						request.queryPartRoot(),
						request.columnNames(),
						request.supportsLateralKeyword()
				),
				current.plan()
		);
		try {
			renderer.run();
		}
		finally {
			currentDerivedTableRenderingContext = current;
		}
	}

	private void withDerivedTableRenderingContext(
			DerivedTableReference tableReference,
			Consumer<DerivedTableRenderingPlan> renderer) {
		withDerivedTableRenderingContext( tableReference, null, renderer );
	}

	private void withDerivedTableRenderingContext(
			DerivedTableReference tableReference,
			@Nullable DerivedTableKind explicitKind,
			Consumer<DerivedTableRenderingPlan> renderer) {
		if ( currentDerivedTableRenderingContext != null
				&& currentDerivedTableRenderingContext.tableReference() == tableReference ) {
			renderer.accept( currentDerivedTableRenderingContext.plan() );
			return;
		}

		final var request = createDerivedTableRenderingRequest( tableReference, explicitKind );
		final var plan = determineDerivedTableRenderingPlan( request );
		final var previous = currentDerivedTableRenderingContext;
		currentDerivedTableRenderingContext = new DerivedTableRenderingContext( tableReference, request, plan );
		try {
			if ( plan.renderingMode() == null ) {
				renderer.accept( plan );
			}
			else {
				withParameterRenderingMode( plan.renderingMode(), () -> renderer.accept( plan ) );
			}
		}
		finally {
			currentDerivedTableRenderingContext = previous;
		}
	}

	private DerivedTableRenderingRequest createDerivedTableRenderingRequest(
			DerivedTableReference tableReference) {
		return createDerivedTableRenderingRequest( tableReference, null );
	}

	private DerivedTableRenderingRequest createDerivedTableRenderingRequest(
			DerivedTableReference tableReference,
			@Nullable DerivedTableKind explicitKind) {
		final DerivedTableKind kind;
		final boolean queryPartRoot;
		if ( tableReference instanceof QueryPartTableReference queryPartTableReference ) {
			if ( explicitKind != null
					&& explicitKind != DerivedTableKind.QUERY_PART
					&& explicitKind != DerivedTableKind.INLINE_CTE ) {
				throw new IllegalArgumentException( "Unexpected query-part derived-table kind: " + explicitKind );
			}
			kind = explicitKind == null ? DerivedTableKind.QUERY_PART : explicitKind;
			queryPartRoot = queryPartTableReference.getQueryPart().isRoot();
		}
		else if ( tableReference instanceof ValuesTableReference ) {
			if ( explicitKind != null && explicitKind != DerivedTableKind.VALUES ) {
				throw new IllegalArgumentException( "Unexpected values derived-table kind: " + explicitKind );
			}
			kind = DerivedTableKind.VALUES;
			queryPartRoot = false;
		}
		else if ( tableReference instanceof FunctionTableReference ) {
			if ( explicitKind != null && explicitKind != DerivedTableKind.FUNCTION ) {
				throw new IllegalArgumentException( "Unexpected function derived-table kind: " + explicitKind );
			}
			kind = DerivedTableKind.FUNCTION;
			queryPartRoot = false;
		}
		else {
			throw new IllegalStateException( "Unexpected derived-table reference: " + tableReference );
		}
		return new DerivedTableRenderingRequestImpl(
				kind,
				tableReference.isLateral(),
				queryPartRoot,
				tableReference.getColumnNames(),
				dialect.getSubquerySupport().supports( LATERAL )
		);
	}

	private DerivedTableRenderingPlan determineDerivedTableRenderingPlan(
			DerivedTableRenderingRequest request) {
		final var support = getDerivedTableRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Derived-table rendering support must not be null" );
		}
		final var plan = support.determinePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Derived-table rendering plan must not be null" );
		}
		if ( ( request.kind() == DerivedTableKind.QUERY_PART
				|| request.kind() == DerivedTableKind.INLINE_CTE )
				&& !( plan instanceof DerivedTableRenderingPlan.QueryPart )
				|| request.kind() == DerivedTableKind.VALUES
				&& !( plan instanceof DerivedTableRenderingPlan.Values )
				|| request.kind() == DerivedTableKind.FUNCTION
				&& !( plan instanceof DerivedTableRenderingPlan.Function ) ) {
			throw new IllegalStateException(
					"Derived-table rendering plan " + plan + " does not match request kind " + request.kind()
			);
		}
		return plan;
	}

	@Internal
	private record DerivedTableRenderingRequestImpl(
			DerivedTableKind kind,
			boolean lateral,
			boolean queryPartRoot,
			List<String> columnNames,
			boolean supportsLateralKeyword) implements DerivedTableRenderingRequest {
		private DerivedTableRenderingRequestImpl {
			columnNames = List.copyOf( columnNames );
		}
	}

	@Internal
	private record PrimaryTableReferenceContextImpl(
			PrimaryTableReferenceKind kind,
			boolean subqueryLike,
			boolean beginsNestedJoinGroup) implements PrimaryTableReferenceContext {
	}

	private record DerivedTableRenderingContext(
			DerivedTableReference tableReference,
			DerivedTableRenderingRequest request,
			DerivedTableRenderingPlan plan) {
	}

	@SPI(USE)
	protected final void renderTableReferenceIdentificationVariable(TableReference tableReference) {
		final String identificationVariable = tableReference.getIdentificationVariable();
		if ( identificationVariable != null ) {
			renderTableReferenceAlias(
					identificationVariable,
					determineTableReferenceAliasContext( tableReference )
			);
		}
	}

	/// Render a table-reference alias in its semantic statement context.
	///
	/// Override this hook when target-table alias syntax differs from ordinary
	/// from-clause alias syntax. Implementations must render the supplied alias
	/// exactly once and must not retain the context.
	@SPI(IMPLEMENT)
	protected void renderTableReferenceAlias(String alias, TableReferenceAliasContext context) {
		append( WHITESPACE );
		append( alias );
	}

	private TableReferenceAliasContext determineTableReferenceAliasContext(TableReference tableReference) {
		final var mutationStatement = getCurrentDmlStatement();
		if ( mutationStatement == null || mutationStatement.getTargetTable() != tableReference ) {
			return TableReferenceAliasContext.FROM;
		}
		if ( mutationStatement instanceof InsertSelectStatement ) {
			return TableReferenceAliasContext.INSERT_TARGET;
		}
		if ( mutationStatement instanceof UpdateStatement ) {
			return TableReferenceAliasContext.UPDATE_TARGET;
		}
		if ( mutationStatement instanceof DeleteStatement ) {
			return TableReferenceAliasContext.DELETE_TARGET;
		}
		return TableReferenceAliasContext.FROM;
	}

	protected final void registerAffectedTable(NamedTableReference tableReference) {
		tableReference.applyAffectedTableNames( this::registerAffectedTable );
	}

	protected final void registerAffectedTable(String tableExpression) {
		affectedTableNames.add( tableExpression );
	}

	/// Supplies the strategy which selects table-join rendering plans.
	///
	/// Override this hook for contextual alternatives such as comma joins or
	/// `apply` syntax. The translator remains responsible for predicates and
	/// traversal. The support must not be `null` and must not retain a supplied
	/// request.
	@SPI({ IMPLEMENT, SUPPLY })
	protected TableJoinRenderingSupport getTableJoinRenderingSupport() {
		return StandardTableJoinRenderingSupport.STANDARD;
	}

	/// How to render a subquery in an `on` clause that references a table
	/// of a query enclosing the query containing the join.
	@Incubating(since = "8.0")
	@SPI(USE)
	protected enum NestedJoinCorrelation {
		/// Keep the subquery in the join predicate.
		NATIVE,
		/// Filter the joined rows in a lateral derived table.
		LATERAL,
		/// Add `offset 0 rows` to keep the optimizer from merging the lateral query.
		LATERAL_WITH_OFFSET
	}

	@Incubating(since = "8.0")
	@SPI(IMPLEMENT)
	protected NestedJoinCorrelation getNestedJoinCorrelation() {
		return NestedJoinCorrelation.NATIVE;
	}

	private void consumeLateralJoinPredicate() {
		if ( lateralJoinPredicate != null ) {
			addAdditionalWherePredicate( lateralJoinPredicate );
			lateralJoinPredicate = null;
		}
	}

	private void renderTableReferenceJoins(TableGroup tableGroup, LockMode lockMode) {
		renderTableReferenceJoins( tableGroup, lockMode, -1, false );
	}

	private void renderTableReferenceJoins(TableGroup tableGroup, LockMode lockMode, int swappedJoinIndex, boolean forceLeftJoin) {
		final var joins = tableGroup.getTableReferenceJoins();
		if ( joins == null || joins.isEmpty() ) {
			return;
		}

		if ( swappedJoinIndex != -1 ) {
			// Finish the join against the primary table reference after the swap
			final var swappedJoin = joins.get( swappedJoinIndex );
			if ( swappedJoin.getPredicate() != null && !swappedJoin.getPredicate().isEmpty() ) {
				appendSql( " on " );
				swappedJoin.getPredicate().accept( this );
			}
		}

		for ( int i = 0; i < joins.size(); i++ ) {
			// Skip the swapped join since it was already rendered
			if ( swappedJoinIndex != i ) {
				final var tableJoin = joins.get( i );
				final var joinType = forceLeftJoin ? SqlAstJoinType.LEFT : tableJoin.getJoinType();
				final var predicate = tableJoin.getPredicate();
				final var renderingRequest = createTableJoinRenderingRequest(
						TableJoinKind.TABLE_REFERENCE,
						joinType,
						false,
						predicate
				);
				final var renderingPlan = determineTableJoinRenderingPlan( renderingRequest );
				if ( renderingPlan instanceof TableJoinRenderingPlan.Standard ) {
					appendSql( WHITESPACE );
					appendSql( joinType.getText() );
					appendSql( "join " );
					if ( needsLateralJoin( joinType, predicate ) ) {
						renderLateralTableJoin( tableJoin.getJoinedTableReference(), lockMode, predicate );
					}
					else {
						renderNamedTableReference( tableJoin.getJoinedTableReference(), lockMode );
						renderTableJoinPredicate( predicate );
					}
				}
				else if ( renderingPlan instanceof TableJoinRenderingPlan.Comma ) {
					appendSql( COMMA_SEPARATOR_CHAR );
					renderNamedTableReference( tableJoin.getJoinedTableReference(), lockMode );
					if ( predicate != null && !predicate.isEmpty() ) {
						addAdditionalWherePredicate( predicate );
					}
				}
				else if ( renderingPlan instanceof TableJoinRenderingPlan.Unsupported ) {
					throw unsupportedTableJoin( renderingRequest );
				}
				else {
					throw new IllegalStateException(
							"Unsupported table-reference join rendering plan: " + renderingPlan
					);
				}
			}
		}
	}

	private boolean needsLateralJoin(SqlAstJoinType joinType, Predicate predicate) {
		if ( needsLateralJoinForSubquery( joinType, predicate ) ) {
			return true;
		}
		if ( predicate == null || queryPartStack.depth() < 2
				|| getNestedJoinCorrelation() == NestedJoinCorrelation.NATIVE
				|| joinType != SqlAstJoinType.INNER && joinType != SqlAstJoinType.LEFT ) {
			return false;
		}
		// References to the query containing the join are legal. Only check its ancestors.
		final var aliases = new HashSet<String>();
		for ( int i = 1; i < queryPartStack.depth(); i++ ) {
			if ( queryPartStack.peek( i ) instanceof QuerySpec outer ) {
				outer.getFromClause().visitTableReferences( table -> {
					final var alias = table.getIdentificationVariable();
					if ( alias != null ) {
						aliases.add( alias );
					}
				} );
			}
		}
		return !aliases.isEmpty() && CorrelationChecker.hasCorrelation( predicate, aliases );
	}

	private boolean needsLateralJoinForSubquery(SqlAstJoinType joinType, Predicate predicate) {
		final var subquerySupport = dialect.getSubquerySupport();
		return !subquerySupport.supports( JOIN_PREDICATE )
			&& subquerySupport.supports( LATERAL )
			&& ( joinType == SqlAstJoinType.INNER || joinType == SqlAstJoinType.LEFT )
			&& predicate != null
			&& SqlAstTreeHelper.containsSubquery( predicate );
	}

	private void renderLateralTableJoin(NamedTableReference table, LockMode lockMode, Predicate predicate) {
		// Filter the joined rows before null extension, just as the ON clause would.
		if ( usesLateralKeyword() ) {
			appendSql( "lateral " );
		}
		appendSql( "(select * from " );
		renderNamedTableReference( table, lockMode );
		withClause( Clause.WHERE, () -> renderWhereClause( predicate, null ) );
		if ( getNestedJoinCorrelation() == NestedJoinCorrelation.LATERAL_WITH_OFFSET ) {
			appendSql( " offset 0 rows" );
		}
		appendSql( CLOSE_PARENTHESIS );
		renderTableReferenceIdentificationVariable( table );
		appendSql( " on 1=1" );
	}

	private boolean usesLateralKeyword() {
		final var request = new DerivedTableRenderingRequestImpl(
				DerivedTableKind.QUERY_PART,
				true,
				false,
				List.of(),
				true
		);
		return determineDerivedTableRenderingPlan( request ).lateralReferenceStyle() == LateralReferenceStyle.KEYWORD;
	}

	private void renderTableJoinPredicate(Predicate predicate) {
		if ( predicate != null && !predicate.isEmpty() ) {
			appendSql( " on " );
			predicate.accept( this );
		}
	}

	private void processTableGroupJoins(TableGroup source) {
		source.visitTableGroupJoins( tableGroupJoin -> processTableGroupJoin( tableGroupJoin, null ) );
	}

	private void processNestedTableGroupJoins(TableGroup source, List<TableGroupJoin> tableGroupJoinCollector) {
		source.visitNestedTableGroupJoins( tableGroupJoin -> processTableGroupJoin( tableGroupJoin, tableGroupJoinCollector ) );
	}

	private void processTableGroupJoin(TableGroupJoin tableGroupJoin, List<TableGroupJoin> tableGroupJoinCollector) {
		final var joinedGroup = tableGroupJoin.getJoinedGroup();

		if ( joinedGroup.isVirtual() ) {
			processNestedTableGroupJoins( joinedGroup, tableGroupJoinCollector );
			if ( tableGroupJoinCollector != null ) {
				tableGroupJoinCollector.addAll( joinedGroup.getTableGroupJoins() );
			}
			else {
				processTableGroupJoins( joinedGroup );
			}
		}
		else if ( joinedGroup.isInitialized() ) {
			renderTableGroupJoin(
					tableGroupJoin,
					tableGroupJoinCollector
			);
		}
		// A lazy table group, even if uninitialized, might contain table group joins
		else if ( joinedGroup instanceof LazyTableGroup ) {
			processNestedTableGroupJoins( joinedGroup, tableGroupJoinCollector );
			if ( tableGroupJoinCollector != null ) {
				tableGroupJoinCollector.addAll( joinedGroup.getTableGroupJoins() );
			}
			else {
				processTableGroupJoins( joinedGroup );
			}
		}
	}

	private void renderTableGroupJoin(TableGroupJoin tableGroupJoin, List<TableGroupJoin> tableGroupJoinCollector) {
		final var joinPredicate = tableGroupJoin.getPredicate();
		final var renderingRequest = createTableJoinRenderingRequest(
				TableJoinKind.TABLE_GROUP,
				tableGroupJoin.getJoinType(),
				tableGroupJoin.getJoinedGroup().isLateral(),
				joinPredicate
		);
		final var renderingPlan = determineTableJoinRenderingPlan( renderingRequest );
		if ( renderingPlan instanceof TableJoinRenderingPlan.Standard ) {
			renderStandardTableGroupJoin( tableGroupJoin, joinPredicate, tableGroupJoinCollector );
		}
		else if ( renderingPlan instanceof TableJoinRenderingPlan.Comma ) {
			appendSql( COMMA_SEPARATOR_CHAR );
			renderJoinedTableGroup( tableGroupJoin, null, tableGroupJoinCollector );
			if ( joinPredicate != null && !joinPredicate.isEmpty() ) {
				addAdditionalWherePredicate( joinPredicate );
			}
		}
		else if ( renderingPlan instanceof TableJoinRenderingPlan.Apply apply ) {
			appendSql( WHITESPACE );
			appendSql( apply.kind() == TableJoinRenderingPlan.Apply.Kind.OUTER ? "outer apply " : "cross apply " );
			if ( joinPredicate == null || joinPredicate.isEmpty() ) {
				renderJoinedTableGroup( tableGroupJoin, null, tableGroupJoinCollector );
			}
			else {
				final var previousLateralJoinPredicate = lateralJoinPredicate;
				lateralJoinPredicate = joinPredicate;
				try {
					renderJoinedTableGroup( tableGroupJoin, null, tableGroupJoinCollector );
				}
				finally {
					lateralJoinPredicate = previousLateralJoinPredicate;
				}
			}
		}
		else if ( renderingPlan instanceof TableJoinRenderingPlan.Unsupported ) {
			throw unsupportedTableJoin( renderingRequest );
		}
		else {
			throw new IllegalStateException( "Unsupported table-group join rendering plan: " + renderingPlan );
		}
	}

	private void renderStandardTableGroupJoin(
			TableGroupJoin tableGroupJoin,
			Predicate joinPredicate,
			List<TableGroupJoin> tableGroupJoinCollector) {
		appendSql( WHITESPACE );
		final boolean isCrossJoin = tableGroupJoin.getJoinType() == SqlAstJoinType.CROSS;
		if ( !isCrossJoin || dialect.supportsCrossJoin() ) {
			appendSql( tableGroupJoin.getJoinType().getText() );
		}
		appendSql( "join " );

		final Predicate predicate;
		if ( joinPredicate == null ) {
			predicate =
					!isCrossJoin || !dialect.supportsCrossJoin()
							? new BooleanExpressionPredicate( new QueryLiteral<>( true, getBooleanType() ) )
							: null;
		}
		else {
			predicate = joinPredicate;
		}
		renderJoinedTableGroup(
				tableGroupJoin,
				predicate != null && !predicate.isEmpty() ? predicate : null,
				tableGroupJoinCollector
		);
	}

	private TableJoinRenderingRequest createTableJoinRenderingRequest(
			TableJoinKind kind,
			SqlAstJoinType joinType,
			boolean lateral,
			Predicate predicate) {
		return new TableJoinRenderingRequestImpl(
				kind,
				joinType,
				lateral,
				isInRecursiveQueryPart(),
				predicate != null && !predicate.isEmpty()
		);
	}

	private TableJoinRenderingPlan determineTableJoinRenderingPlan(TableJoinRenderingRequest request) {
		final var support = getTableJoinRenderingSupport();
		if ( support == null ) {
			throw new IllegalStateException( "Table join rendering support must not be null" );
		}
		final var plan = support.determinePlan( request );
		if ( plan == null ) {
			throw new IllegalStateException( "Table join rendering plan must not be null" );
		}
		return plan;
	}

	private UnsupportedOperationException unsupportedTableJoin(TableJoinRenderingRequest request) {
		return new UnsupportedOperationException(
				"Unsupported " + request.joinType().name()
						+ " join rendering for " + request.kind()
						+ " (recursive query part: " + request.recursiveQueryPart() + ")"
		);
	}

	@Internal
	private record TableJoinRenderingRequestImpl(
			TableJoinKind kind,
			SqlAstJoinType joinType,
			boolean lateral,
			boolean recursiveQueryPart,
			boolean predicatePresent) implements TableJoinRenderingRequest {
	}

	protected Predicate determineLateralEmulationPredicate(TableGroup tableGroup) {
		if ( tableGroup.getPrimaryTableReference() instanceof QueryPartTableReference tableReference ) {
			final var columnNames = tableReference.getColumnNames();
			final var columnReferences = new ArrayList<ColumnReference>( columnNames.size() );
			final var statement = tableReference.getStatement();
			for ( String columnName : columnNames ) {
				columnReferences.add(
						new ColumnReference(
								tableReference,
								columnName,
								false,
								null,
								null
						)
				);
			}

			// The following optimization only makes sense if the necessary features are supported natively
			if ( ( columnReferences.size() == 1 || dialect.getRowValueSupport().supports( EQUALITY_COMPARISON ) )
					&& dialect.getRowValueSupport().supports( DISTINCTNESS_COMPARISON )
					&& dialect.getPredicateSupport().supports( DISTINCT_FROM ) ) {
				// Special case for limit 1 sub-queries to avoid double nested sub-query
				// ... x(c) on x.c is not distinct from (... fetch first 1 rows only)
				if ( isFetchFirstRowOnly( statement.getQueryPart() ) ) {
					return new ComparisonPredicate(
							new SqlTuple( columnReferences, tableGroup.getModelPart() ),
							ComparisonOperator.NOT_DISTINCT_FROM,
							statement
					);
				}
			}

			final var intType = getIntegerType();
			final var booleanType = getBooleanType();

			// Render with exists intersect sub-query if possible as that is shorter and more efficient
			// ... x(c) on exists(select x.c intersect ...)
			if ( shouldEmulateLateralWithIntersect( statement.getQueryPart() ) ) {
				final var lhsReferencesQuery = new QuerySpec( false );
				for ( var columnReference : columnReferences ) {
					lhsReferencesQuery.getSelectClause().addSqlSelection( new SqlSelectionImpl( columnReference ) );
				}
				final var queryParts = new ArrayList<QueryPart>( 2 );
				queryParts.add( lhsReferencesQuery );
				queryParts.add( statement.getQueryPart() );
				return new ExistsPredicate(
						new SelectStatement(
								statement,
								new QueryGroup( false, SetOperator.INTERSECT, queryParts ),
								emptyList()
						),
						false,
						booleanType
				);
			}

			if ( dialect.getSubquerySupport().supports( NESTED_CORRELATION ) ) {
				// Double nested sub-query rendering might not work on all DBs
				// We try to avoid this as much as possible as it is not very efficient and some DBs don't like it
				// when a correlation happens in a sub-query that is not a direct child
				// ... x(c) on exists(select 1 from (...) synth_(c) where x.c distinct from synth_.c)
				final var subTableGroup = new QueryPartTableGroup(
						tableGroup.getNavigablePath(),
						(TableGroupProducer) tableGroup.getModelPart(),
						new SelectStatement( statement.getQueryPart() ),
						"synth_",
						columnNames,
						false,
						true,
						sessionFactory
				);
				final var subColumnReferences = new ArrayList<ColumnReference>( columnNames.size() );
				for ( String columnName : columnNames ) {
					subColumnReferences.add(
							new ColumnReference(
									subTableGroup.getPrimaryTableReference(),
									columnName,
									false,
									null,
									null
							)
					);
				}
				final var existsQuery = new QuerySpec( false, 1 );
				existsQuery.getSelectClause().addSqlSelection(
						new SqlSelectionImpl( new QueryLiteral<>( 1, intType ) )
				);
				existsQuery.getFromClause().addRoot( subTableGroup );
				existsQuery.applyPredicate(
						new ComparisonPredicate(
								new SqlTuple( columnReferences, tableGroup.getModelPart() ),
								ComparisonOperator.NOT_DISTINCT_FROM,
								new SqlTuple( subColumnReferences, tableGroup.getModelPart() )
						)
				);

				return new ExistsPredicate(
					new SelectStatement( statement, existsQuery, emptyList() ),
					false,
						booleanType
				);
			}
			final var queryPart = statement.getQueryPart();
			if ( !( queryPart instanceof QuerySpec querySpec ) ) {
				// We can't use double nesting, but we need to add filter conditions, so fail if this is a query group
				throw new UnsupportedOperationException( "Can't emulate lateral query group with limit/offset" );
			}

			// The last possible way to emulate lateral subqueries is to check if the correlated subquery has a result for a row.
			// Note though, that if the subquery has a limit/offset, an additional condition is needed as can be seen below
			// ... x(c) on exists(select 1 from ... and sub_.c not distinct from x.c)

			final var subExpressions = new ArrayList<Expression>( columnNames.size() );
			for ( var sqlSelection : querySpec.getSelectClause().getSqlSelections() ) {
				final var selectionExpression = sqlSelection.getExpression();
				final var sqlTuple = getSqlTuple( selectionExpression );
				if ( sqlTuple == null ) {
					subExpressions.add( selectionExpression );
				}
				else {
					subExpressions.addAll( sqlTuple.getExpressions() );
				}
			}
			final var existsQuery = new QuerySpec( false, querySpec.getFromClause().getRoots().size() );
			existsQuery.getFromClause().getRoots().addAll( querySpec.getFromClause().getRoots() );
			existsQuery.applyPredicate( querySpec.getWhereClauseRestrictions() );
			existsQuery.setGroupByClauseExpressions( querySpec.getGroupByClauseExpressions() );
			existsQuery.setHavingClauseRestrictions( querySpec.getHavingClauseRestrictions() );
			existsQuery.getSelectClause().addSqlSelection(
					new SqlSelectionImpl( new QueryLiteral<>( 1, intType ) )
			);
			existsQuery.applyPredicate(
					new ComparisonPredicate(
							new SqlTuple( columnReferences, tableGroup.getModelPart() ),
							ComparisonOperator.NOT_DISTINCT_FROM,
							new SqlTuple( subExpressions, tableGroup.getModelPart() )
					)
			);

			final var existsPredicate = new ExistsPredicate(
					new SelectStatement( statement, existsQuery, emptyList() ),
					false,
					booleanType
			);
			if ( !queryPart.hasOffsetOrFetchClause() ) {
				return existsPredicate;
			}
			// Emulation of lateral subqueries that use limit/offset additionally needs to compare the count of matched rows
			// ... x(c, s1) on (select count(*) from ... and sub_.s1<=x.s1) between ? and ?
			// Essentially, the subquery determines how many rows come before the current row (including that),
			// and we check if the count value is between offset and (offset+limit)

			final var countQuery = new QuerySpec( querySpec.isRoot(), querySpec.getFromClause().getRoots().size() );
			countQuery.getFromClause().getRoots().addAll( querySpec.getFromClause().getRoots() );
			countQuery.applyPredicate( querySpec.getWhereClauseRestrictions() );
			countQuery.setGroupByClauseExpressions( querySpec.getGroupByClauseExpressions() );
			countQuery.setHavingClauseRestrictions( querySpec.getHavingClauseRestrictions() );
			countQuery.getSelectClause().addSqlSelection(
					new SqlSelectionImpl(
							new SelfRenderingAggregateFunctionSqlAstExpression<>(
									"count",
									(sqlAppender, sqlAstArguments, returnType, walker)
											-> sqlAppender.append( "count(*)" ),
									List.of( Star.INSTANCE ),
									null,
									intType,
									intType
							)
					)
			);

			// Add conditions that handle the sorting of rows
			final var sortSpecifications = queryPart.getSortSpecifications();
			for ( int i = 0; i < sortSpecifications.size(); i++ ) {
				final var sortSpecification = sortSpecifications.get( i );
				final int sortSelectionIndex = getSortSelectionIndex( querySpec, sortSpecification );

				final ColumnReference currentRowColumnReference;
				final Expression sortExpression;
				if ( sortSelectionIndex == -1 ) {
					currentRowColumnReference = new ColumnReference(
							tableReference,
							"sort_col_" + i,
							false,
							null,
							null
					);
					sortExpression = sortSpecification.getSortExpression();
				}
				else {
					currentRowColumnReference = columnReferences.get( sortSelectionIndex );
					sortExpression = querySpec.getSelectClause().getSqlSelections().get( sortSelectionIndex ).getExpression();
				}
				// The following filter predicate will use <= for ascending and >= for descending sorting,
				// since the goal is to match all rows that come "before" the current row (including that).
				// The usual predicates are like "sortExpression <= currentRowColumnExpression",
				// but we always have to take care of null precedence handling unless we know a column is not null.
				// If nulls are to be sorted first, we can unconditionally add "... or sortExpression is null".
				// If nulls are to be sorted last, we can only add the null check if the current row column is null
				// i.e. we add "... or (currentRowColumnExpression is null and sortExpression is null)".
				final boolean isNullsFirst = isNullsFirst( sortSpecification );
				final Predicate nullHandlingPredicate;
				if ( isNullsFirst ) {
					nullHandlingPredicate = new NullnessPredicate( sortExpression );
				}
				else {
					nullHandlingPredicate = new Junction(
							Junction.Nature.CONJUNCTION,
							List.of(
									new NullnessPredicate( sortExpression ),
									new NullnessPredicate( currentRowColumnReference )
							),
							booleanType
					);
				}
				countQuery.applyPredicate(
						new Junction(
								Junction.Nature.DISJUNCTION,
								List.of(
										nullHandlingPredicate,
										new ComparisonPredicate(
												sortExpression,
												sortSpecification.getSortOrder() == SortDirection.DESCENDING
														? ComparisonOperator.GREATER_THAN_OR_EQUAL
														: ComparisonOperator.LESS_THAN_OR_EQUAL,
												currentRowColumnReference
										)
								),
								booleanType
						)
				);
			}

			final Expression countLower;
			final Expression countUpper;
			if ( queryPart.getOffsetClauseExpression() == null ) {
				countLower = new QueryLiteral<>( 1, intType );
				countUpper = queryPart.getFetchClauseExpression();
			}
			else {
				countLower = new BinaryArithmeticExpression(
						queryPart.getOffsetClauseExpression(),
						BinaryArithmeticOperator.ADD,
						new QueryLiteral<>( 1, intType ),
						intType
				);
				countUpper = new BinaryArithmeticExpression(
						queryPart.getOffsetClauseExpression(),
						BinaryArithmeticOperator.ADD,
						queryPart.getFetchClauseExpression(),
						intType
				);
			}
			return new Junction(
					Junction.Nature.CONJUNCTION,
					List.of(
							existsPredicate,
							new BetweenPredicate(
									new SelectStatement( statement, countQuery, emptyList() ),
									countLower,
									countUpper,
									false,
									booleanType
							)
					),
					booleanType
			);
		}
		return null;
	}

	protected boolean shouldEmulateLateralWithIntersect(QueryPart queryPart) {
		return dialect.getSetOperationSupport().supports( SetOperator.INTERSECT );
	}

	private boolean isNullsFirst(SortSpecification sortSpecification) {
		var nullPrecedence = sortSpecification.getNullPrecedence();
		if ( nullPrecedence == null || nullPrecedence == Nulls.NONE ) {
			nullPrecedence = switch ( dialect.getNullOrderingSupport().getDefaultOrdering() ) {
				case FIRST -> Nulls.FIRST;
				case LAST -> Nulls.LAST;
				case SMALLEST ->
						sortSpecification.getSortOrder() == SortDirection.ASCENDING
								? Nulls.FIRST
								: Nulls.LAST;
				case GREATEST ->
						sortSpecification.getSortOrder() == SortDirection.DESCENDING
								? Nulls.FIRST
								: Nulls.LAST;
			};
		}
		return nullPrecedence == Nulls.FIRST;
	}

	private int getSortSelectionIndex(QuerySpec querySpec, SortSpecification sortSpecification) {
		final var sortExpression = sortSpecification.getSortExpression();
		if ( sortExpression instanceof SqlSelectionExpression selectionExpression ) {
			return selectionExpression.getSelection().getValuesArrayPosition();
		}
		else {
			final var sqlSelections = querySpec.getSelectClause().getSqlSelections();
			for ( int j = 0; j < sqlSelections.size(); j++ ) {
				final var sqlSelection = sqlSelections.get( j );
				if ( sqlSelection.getExpression() == sortExpression ) {
					return j;
				}
			}
		}
		return -1;
	}

	private boolean isFetchFirstRowOnly(QueryPart queryPart) {
		return queryPart.getFetchClauseType() == FetchClauseType.ROWS_ONLY
			&& queryPart.getFetchClauseExpression() != null
			&& Integer.valueOf( 1 ).equals( getLiteralValue( queryPart.getFetchClauseExpression() ) );
	}

	private SelectStatement stripToSelectClause(SelectStatement statement) {
		return new SelectStatement(
				statement,
				stripToSelectClause( statement.getQueryPart() ),
				emptyList()
		);
	}

	private QueryPart stripToSelectClause(QueryPart queryPart) {
		if ( queryPart instanceof QueryGroup queryGroup ) {
			return stripToSelectClause( queryGroup );
		}
		else if ( queryPart instanceof QuerySpec querySpec) {
			return stripToSelectClause( querySpec );
		}
		else {
			throw new AssertionFailure( "Unexpected query part" );
		}
	}

	private QueryGroup stripToSelectClause(QueryGroup queryGroup) {
		final var parts = new ArrayList<QueryPart>( queryGroup.getQueryParts().size() );
		for ( var queryPart : queryGroup.getQueryParts() ) {
			parts.add( stripToSelectClause( queryPart ) );
		}
		return new QueryGroup( queryGroup.isRoot(), queryGroup.getSetOperator(), parts );
	}

	private QuerySpec stripToSelectClause(QuerySpec querySpec) {
		final var groupByExpressions = querySpec.getGroupByClauseExpressions();
		if ( groupByExpressions != null && !groupByExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Can't emulate lateral join for query spec with group by clause" );
		}
		final var havingRestrictions = querySpec.getHavingClauseRestrictions();
		if ( havingRestrictions != null && !havingRestrictions.isEmpty() ) {
			throw new UnsupportedOperationException( "Can't emulate lateral join for query spec with having clause" );
		}
		final var roots = querySpec.getFromClause().getRoots();
		final var newQuerySpec = new QuerySpec( querySpec.isRoot(), roots.size() );
		for ( var root : roots ) {
			newQuerySpec.getFromClause().addRoot( root );
		}
		final var selectClause = querySpec.getSelectClause();
		for ( var selection : selectClause.getSqlSelections() ) {
			if ( AggregateFunctionChecker.hasAggregateFunctions( selection.getExpression() ) ) {
				throw new UnsupportedOperationException( "Can't emulate lateral join for query spec with aggregate function" );
			}
			newQuerySpec.getSelectClause().addSqlSelection( selection );
		}
		return newQuerySpec;
	}

	private boolean needsLateralSortExpressionVirtualSelections(QuerySpec querySpec) {
		return !( ( querySpec.getSelectClause().getSqlSelections().size() == 1
						|| dialect.getRowValueSupport().supports( EQUALITY_COMPARISON ) )
					&& dialect.getPredicateSupport().supports( DISTINCT_FROM )
					&& isFetchFirstRowOnly( querySpec ) )
			&& !shouldEmulateLateralWithIntersect( querySpec )
			&& !dialect.getSubquerySupport().supports( NESTED_CORRELATION )
			&& querySpec.hasOffsetOrFetchClause();
	}

	@Override
	public final void visitTableGroup(TableGroup tableGroup) {
		// TableGroup and TableGroup handling should be performed as part of `#visitFromClause`...
		throw new UnsupportedOperationException( "This should never be invoked as org.hibernate.query.sqm.sql.BaseSqmToSqlAstConverter.visitTableGroup should handle this" );
	}

	@Override
	public final void visitTableGroupJoin(TableGroupJoin tableGroupJoin) {
		// TableGroup and TableGroupJoin handling should be performed as part of `#visitFromClause`...
		throw new UnsupportedOperationException( "This should never be invoked as org.hibernate.query.sqm.sql.BaseSqmToSqlAstConverter.visitTableGroup should handle this" );
	}

	@Override
	public final void visitNamedTableReference(NamedTableReference tableReference) {
		// nothing to do... handled via TableGroup#render
	}

	@Override
	public final void visitTableReferenceJoin(TableReferenceJoin tableReferenceJoin) {
		// nothing to do... handled within TableGroupTableGroup#render
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Expressions

	@Override
	public final void visitColumnReference(ColumnReference columnReference) {
		renderColumnReference( columnReference );
	}

	protected void renderColumnReference(ColumnReference columnReference) {
		if ( transformedColumnsQuery != null ) {
			final var reference = transformedColumnsQuery.resolveColumn( columnReference );
			if ( reference != null ) {
				reference.appendColumnForWrite( this );
				return;
			}
		}
		if ( columnReference.getValueTransformer() != null ) {
			renderColumnRead( columnReference, determineColumnReferenceQualifier( columnReference ) );
		}
		else if ( currentValuesRowReferenceStyle == ValuesRowReferenceStyle.VALUES_FUNCTION
				&& "excluded".equals( columnReference.getQualifier() )
				&& statementStack.getCurrent() instanceof InsertSelectStatement insertStatement
				&& insertStatement.getSourceSelectStatement() == null ) {
			appendSql( "values(" );
			columnReference.appendColumnExpression( this, null );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			columnReference.appendColumnExpression( this, determineColumnReferenceQualifier( columnReference ) );
		}
	}

	@Override
	public final void visitNestedColumnReference(NestedColumnReference nestedColumnReference) {
		renderNestedColumnReference( nestedColumnReference );
	}

	protected void renderNestedColumnReference(NestedColumnReference nestedColumnReference) {
		if ( nestedColumnReference.getValueTransformer() != null ) {
			renderColumnRead( nestedColumnReference, nestedColumnReference.getQualifier() );
		}
		else {
			nestedColumnReference.getBaseExpression().accept( this );
			appendSql( '.' );
			appendSql( nestedColumnReference.getColumnExpression() );
		}
	}

	@Override
	public final void visitAggregateColumnWriteExpression(AggregateColumnWriteExpression aggregateColumnWriteExpression) {
		renderAggregateColumnWriteExpression( aggregateColumnWriteExpression );
	}

	protected void renderAggregateColumnWriteExpression(AggregateColumnWriteExpression aggregateColumnWriteExpression) {
		aggregateColumnWriteExpression.appendWriteExpression(
				this,
				this,
				determineColumnReferenceQualifier( aggregateColumnWriteExpression.getColumnReference() )
		);
	}

	protected String determineColumnReferenceQualifier(ColumnReference columnReference) {
		final var qualifierSupport = getDialect().getDmlTargetColumnQualifierSupport();
		final MutationStatement currentDmlStatement;
		final String dmlAlias;
		if ( qualifierSupport == DmlTargetColumnQualifierSupport.TABLE_ALIAS
				|| ( currentDmlStatement = getCurrentDmlStatement() ) == null
				|| ( dmlAlias = currentDmlStatement.getTargetTable().getIdentificationVariable() ) == null
				|| !dmlAlias.equals( columnReference.getQualifier() ) ) {
			return columnReference.getQualifier();
		}
		// Qualify the column reference with the table expression also when in subqueries
		else if ( qualifierSupport != DmlTargetColumnQualifierSupport.NONE || !queryPartStack.isEmpty() ) {
			return getCurrentDmlStatement().getTargetTable().getTableExpression();
		}
		else {
			return null;
		}
	}

	@Override
	public final void visitExtractUnit(ExtractUnit extractUnit) {
		renderExtractUnit( extractUnit );
	}

	protected void renderExtractUnit(ExtractUnit extractUnit) {
		appendSql( dialect.getTemporalOperationSupport().translateExtractField( extractUnit.getUnit() ) );
	}

	@Override
	public final void visitDurationUnit(DurationUnit unit) {
		renderDurationUnit( unit );
	}

	protected void renderDurationUnit(DurationUnit unit) {
		appendSql( dialect.getTemporalOperationSupport().translateDurationField( unit.getUnit() ) );
	}

	@Override
	public final void visitFormat(Format format) {
		renderFormat( format );
	}

	protected void renderFormat(Format format) {
		appendSql( '\'' );
		dialect.getTemporalFormatSupport().appendFormat( this, format.getFormat() );
		appendSql( '\'' );
	}

	@Override
	public final void visitStar(Star star) {
		renderStar( star );
	}

	protected void renderStar(Star star) {
		appendSql( '*' );
	}

	@Override
	public final void visitTrimSpecification(TrimSpecification trimSpecification) {
		renderTrimSpecification( trimSpecification );
	}

	protected void renderTrimSpecification(TrimSpecification trimSpecification) {
		appendSql( WHITESPACE );
		appendSql( trimSpecification.getSpecification().toSqlText() );
		appendSql( WHITESPACE );
	}

	@Override
	public final void visitCastTarget(CastTarget castTarget) {
		renderCastTarget( castTarget );
	}

	protected void renderCastTarget(CastTarget castTarget) {
		appendSql( DdlTypeHelper.getCastTypeName( castTarget, sessionFactory.getTypeConfiguration() ) );
	}

	@Override
	public final void visitDistinct(Distinct distinct) {
		renderDistinct( distinct );
	}

	protected void renderDistinct(Distinct distinct) {
		appendSql( "distinct " );
		distinct.getExpression().accept( this );
	}

	@Override
	public final void visitOverflow(Overflow overflow) {
		renderOverflow( overflow );
	}

	protected void renderOverflow(Overflow overflow) {
		overflow.getSeparatorExpression().accept( this );
		appendSql( " on overflow " );
		if ( overflow.getFillerExpression() == null ) {
			appendSql( "error" );
		}
		else {
			appendSql( " truncate " );
			overflow.getFillerExpression().accept( this );
			if ( overflow.isWithCount() ) {
				appendSql( " with count" );
			}
			else {
				appendSql( " without count" );
			}
		}
	}

	@Override
	public final void visitParameter(JdbcParameter jdbcParameter) {
		final var requestedMode = parameterRenderingMode;
		parameterRenderingMode = SqlAstNodeRenderingMode.DEFAULT;
		try {
			renderParameter( jdbcParameter,
					jdbcParameter.getParameterBinder().isSessionBound()
							? withoutInlining( requestedMode )
							: requestedMode );
		}
		finally {
			parameterRenderingMode = requestedMode;
		}
	}

	/// Render a JDBC parameter.
	///
	/// On entry the parameter rendering mode in effect is
	/// [SqlAstNodeRenderingMode#DEFAULT], so that a parameter rendered again as
	/// part of this rendering, as the argument of a cast for example, is
	/// rendered as a plain marker. `requestedMode` is the mode the caller asked
	/// for; an override which needs the nested rendering to see it can restore it
	/// with [#withParameterRenderingMode(SqlAstNodeRenderingMode, Runnable)]. The
	/// visitor restores `requestedMode` when this method returns or throws.
	///
	/// A parameter rendered as a marker must be rendered through
	/// [#renderBoundParameter(JdbcParameter)], which registers its binder.
	///
	/// @param jdbcParameter the parameter to render
	/// @param requestedMode the rendering mode requested for the parameter
	/// The value of a [session-bound][JdbcParameterBinder#isSessionBound]
	/// parameter is not known until execution, so it cannot be inlined.
	private static SqlAstNodeRenderingMode withoutInlining(SqlAstNodeRenderingMode mode) {
		return switch ( mode ) {
			case INLINE_PARAMETERS, INLINE_ALL_PARAMETERS -> SqlAstNodeRenderingMode.DEFAULT;
			default -> mode;
		};
	}

	protected void renderParameter(JdbcParameter jdbcParameter, SqlAstNodeRenderingMode requestedMode) {
		switch ( requestedMode ) {
			case NO_UNTYPED:
			case NO_PLAIN_PARAMETER:
				renderCasted( jdbcParameter );
				break;
			case INLINE_PARAMETERS:
			case INLINE_ALL_PARAMETERS:
				renderExpressionAsLiteral( jdbcParameter, jdbcParameterBindings );
				break;
			case WRAP_ALL_PARAMETERS:
				renderWrappedParameter( jdbcParameter );
				break;
			case DEFAULT:
			default:
				renderBoundParameter( jdbcParameter );
				break;
		}
	}

	/// Registers the binder for the parameter, exactly once, and renders its
	/// marker through [#renderParameterAsParameter(int, JdbcParameter)].
	protected final void renderBoundParameter(JdbcParameter jdbcParameter) {
		final int parameterPosition = addParameterBinder( jdbcParameter );
		renderParameterAsParameter( parameterPosition, jdbcParameter );
	}

	/// Renders an expression at a position where it is directly the value of a column,
	/// i.e. as element of the `values` clause of an `insert` statement or as right hand side
	/// of an assignment in the `set` clause of an `update` statement.
	/// This applies to query parameters as well as to the value expressions of table mutations.
	/// If the expression is rendered as nothing but a parameter marker, the binder of the parameter
	/// is registered with [ParameterContext#DIRECT_COLUMN_VALUE], which allows a
	/// [org.hibernate.type.descriptor.ValueBinder] to choose a more efficient way to bind the value.
	///
	/// @since 8.0
	@Incubating(since = "8.0")
	protected final void renderDirectColumnValue(Expression expression) {
		final int start = sqlBuffer.length();
		final int binderCount = parameterBinders.size();
		// With native parameter markers, the binder is shared by all occurrences of the parameter
		final int sharedPosition = expression instanceof JdbcParameter jdbcParameter
				? getParameterBinderPosition( jdbcParameter )
				: -1;
		final var sharedBinder = sharedPosition == -1 ? null : parameterBinders.get( sharedPosition - 1 );

		expression.accept( this );

		final int parameterPosition;
		if ( sharedBinder != null && parameterBinders.size() == binderCount ) {
			parameterPosition = sharedPosition;
		}
		else if ( sharedBinder == null && parameterBinders.size() == binderCount + 1 ) {
			parameterPosition = binderCount + 1;
		}
		else {
			// The expression is not rendered as a single parameter
			return;
		}
		final var expressionType = expression.getExpressionType();
		if ( expressionType != null && expressionType.getJdbcTypeCount() == 1 ) {
			final String parameterMarker = parameterMarkerStrategy.createMarker(
					parameterPosition,
					expressionType.getSingleJdbcMapping().getJdbcType()
			);
			if ( parameterMarker.contentEquals( sqlBuffer.subSequence( start, sqlBuffer.length() ) ) ) {
				// Nothing but the parameter marker was rendered
				parameterBinders.set(
						parameterPosition - 1,
						// A shared binder only has the context if all previous occurrences are direct column values
						sharedBinder == null
								? parameterBinders.get( parameterPosition - 1 )
										.withParameterContext( ParameterContext.DIRECT_COLUMN_VALUE )
								: sharedBinder
				);
			}
		}
	}

	protected void renderWrappedParameter(JdbcParameter jdbcParameter) {
		withClause( Clause.SELECT, () -> {
			appendSql( "(select " );
			renderCasted( jdbcParameter );
			appendSql( getSelectOnlyFromClause() );
			appendSql( ')' );
		} );
	}

	/// The SQL expression for a bound parameter, before any JDBC write
	/// transformation. A procedural block may reference a named input here
	/// and declare its JDBC marker in the statement prefix.
	@SPI(IMPLEMENT)
	protected String createParameterMarker(int position, JdbcType jdbcType, Expression parameter) {
		return parameterMarkerStrategy.createMarker( position, jdbcType );
	}

	/**
	 * Renders a parameter marker for the given position
	 */
	protected void renderParameterAsParameter(int position, JdbcParameter jdbcParameter) {
		final var jdbcType = jdbcParameter.getExpressionType().getJdbcMapping( 0 ).getJdbcType();
		assert jdbcType != null;
		final String parameterMarker = createParameterMarker( position, jdbcType, jdbcParameter );
		final var size =
				jdbcParameter.getExpressionType() instanceof SqlTypedMapping sqlTypedMapping
						? sqlTypedMapping.toSize()
						: jdbcParameter instanceof SqlTypedExpression parameter
								? parameter.getSqlTypedMapping().toSize()
								: null;
		jdbcType.appendWriteExpression( parameterMarker, size, this, dialect );
	}

	protected final int addParameterBinder(JdbcParameter parameter) {
		return addParameterBinder( parameter, parameter.getParameterBinder() );
	}

	protected final int addParameterBinder(JdbcParameter parameter, JdbcParameterBinder parameterBinder) {
		final Integer parameterId = parameter.getParameterId();
		if ( ParameterMarkerStrategyStandard.isStandardRenderer( parameterMarkerStrategy )
			|| parameterId == null ) {
			return addParameterBinderOnly( parameterBinder );
		}
		else {
			parameterIdToBinderIndex = ensureCapacity( parameterIdToBinderIndex, parameterId + 1 );
			int binderIndex = parameterIdToBinderIndex[parameterId];
			if ( binderIndex == -1 ) {
				parameterIdToBinderIndex[parameterId] = binderIndex = addParameterBinderOnly( parameterBinder );
			}
			else {
				// The binder is shared by all occurrences of the parameter,
				// so it may only keep a context which is valid for all occurrences
				parameterBinders.set(
						binderIndex - 1,
						parameterBinders.get( binderIndex - 1 ).withParameterContext( ParameterContext.OTHER )
				);
			}
			return binderIndex;
		}
	}

	/// The position of the binder which is already registered for the parameter
	/// and shared by all its occurrences, or -1 if there is none.
	private int getParameterBinderPosition(JdbcParameter parameter) {
		final Integer parameterId = parameter.getParameterId();
		return ParameterMarkerStrategyStandard.isStandardRenderer( parameterMarkerStrategy )
			|| parameterId == null
			|| parameterIdToBinderIndex == null
			|| parameterId >= parameterIdToBinderIndex.length
				? -1
				: parameterIdToBinderIndex[parameterId];
	}

	private static int[] ensureCapacity(int[] array, int minCapacity) {
		int oldCapacity;
		if ( array == null ) {
			oldCapacity = 0;
			array = new int[minCapacity];
		}
		else {
			oldCapacity = array.length;
			if ( minCapacity > oldCapacity ) {
				int newCapacity = oldCapacity + (oldCapacity >> 1);
				newCapacity = Math.max( Math.max( newCapacity, minCapacity ), 10 );
				array = Arrays.copyOf( array, newCapacity );
			}
		}
		for ( int i = oldCapacity; i < array.length; i++ ) {
			array[i] = -1;
		}
		return array;
	}

	private int addParameterBinderOnly(JdbcParameterBinder parameterBinder) {
		parameterBinders.add( parameterBinder );
		return parameterBinders.size();
	}

	@Override
	public final void render(SqlAstNode sqlAstNode, SqlAstNodeRenderingMode renderingMode) {
		final var original = this.parameterRenderingMode;
		if ( original != SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS
				&& original != SqlAstNodeRenderingMode.WRAP_ALL_PARAMETERS ) {
			this.parameterRenderingMode = renderingMode;
		}
		try {
			sqlAstNode.accept( this );
		}
		finally {
			this.parameterRenderingMode = original;
		}
	}

	protected final void withParameterRenderingMode(SqlAstNodeRenderingMode renderingMode, Runnable runnable) {
		final var original = this.parameterRenderingMode;
		if ( original != SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS
				&& original != SqlAstNodeRenderingMode.WRAP_ALL_PARAMETERS ) {
			this.parameterRenderingMode = renderingMode;
		}
		try {
			runnable.run();
		}
		finally {
			this.parameterRenderingMode = original;
		}
	}

	@Override
	public final void visitTuple(SqlTuple tuple) {
		renderTuple( tuple );
	}

	protected void renderTuple(SqlTuple tuple) {
		// A tuple in a values clause of an insert-select statement must be unwrapped,
		// since the assignment target is also unwrapped to the individual column references
		final boolean wrap = clauseStack.getCurrent() != Clause.VALUES;
		if ( wrap ) {
			appendSql( OPEN_PARENTHESIS );
		}

		renderCommaSeparated( tuple.getExpressions() );

		if ( wrap ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected final void renderCommaSeparated(Iterable<? extends SqlAstNode> expressions) {
		String separator = NO_SEPARATOR;
		for ( var expression : expressions ) {
			appendSql( separator );
			expression.accept( this );
			separator = COMMA_SEPARATOR;
		}
	}

	protected final void renderCommaSeparatedSelectExpression(Iterable<? extends SqlAstNode> expressions) {
		String separator = NO_SEPARATOR;
		for ( var expression : expressions ) {
			final var sqlTuple = getSqlTuple( expression );
			if ( sqlTuple != null ) {
				for ( var e : sqlTuple.getExpressions() ) {
					appendSql( separator );
					renderSelectExpression( e );
					separator = COMMA_SEPARATOR;
				}
			}
			else if ( expression instanceof Expression expr ) {
				appendSql( separator );
				renderSelectExpression( expr );
			}
			else {
				appendSql( separator );
				expression.accept( this );
			}
			separator = COMMA_SEPARATOR;
		}
	}

	protected final void renderCommaSeparatedSelectExpression(Iterable<? extends SqlAstNode> expressions, Iterable<String> aliases) {
		String separator = NO_SEPARATOR;
		final var aliasIterator = aliases.iterator();
		for ( var expression : expressions ) {
			final var sqlTuple = getSqlTuple( expression );
			if ( sqlTuple != null ) {
				for ( var e : sqlTuple.getExpressions() ) {
					appendSql( separator );
					renderSelectExpression( e );
					separator = COMMA_SEPARATOR;
				}
			}
			else if ( expression instanceof Expression expr ) {
				appendSql( separator );
				renderSelectExpression( expr );
			}
			else {
				appendSql( separator );
				expression.accept( this );
			}
			separator = COMMA_SEPARATOR;
			append( WHITESPACE );
			append( aliasIterator.next() );
		}
	}

	@Override
	public final void visitCollation(Collation collation) {
		renderCollation( collation );
	}

	protected void renderCollation(Collation collation) {
		appendSql( collation.getCollation() );
	}

	@Override
	public final void visitSqlSelectionExpression(SqlSelectionExpression expression) {
		renderSqlSelectionExpression( expression );
	}

	protected void renderSqlSelectionExpression(SqlSelectionExpression expression) {
		if ( dialect.supportsOrdinalSelectItemReference() ) {
			appendSql( expression.getSelection().getJdbcResultSetIndex() );
		}
		else {
			expression.getSelection().getExpression().accept( this );
		}
	}

	@Override
	public final void visitEntityTypeLiteral(EntityTypeLiteral expression) {
		renderEntityTypeLiteral( expression );
	}

	protected void renderEntityTypeLiteral(EntityTypeLiteral expression) {
		appendSql( expression.getEntityTypeDescriptor().getDiscriminatorSQLValue() );
	}

	@Override
	public final void visitEmbeddableTypeLiteral(EmbeddableTypeLiteral expression) {
		renderEmbeddableTypeLiteral( expression );
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	protected void renderEmbeddableTypeLiteral(EmbeddableTypeLiteral expression) {
		final BasicValueConverter valueConverter = expression.getJdbcMapping().getValueConverter();
		appendSql( jdbcLiteral(
				valueConverter != null
						? valueConverter.toRelationalValue( expression.getEmbeddableClass() )
						: expression.getEmbeddableClass(),
				expression.getExpressionType().getSingleJdbcMapping().getJdbcLiteralFormatter(),
				getDialect()
		) );
	}

	@Override
	public final void visitBinaryArithmeticExpression(BinaryArithmeticExpression arithmeticExpression) {
		renderBinaryArithmeticExpression( arithmeticExpression );
	}

	protected void renderBinaryArithmeticExpression(BinaryArithmeticExpression arithmeticExpression) {
		final var arithmeticSupport = dialect.getArithmeticSupport();
		final var lhs = arithmeticExpression.getLeftHandOperand();
		final var rhs = arithmeticExpression.getRightHandOperand();
		if ( isIntegerDivisionEmulationRequired( arithmeticExpression ) ) {
			switch ( arithmeticSupport.getIntegerDivisionForm() ) {
				case FLOOR:
					// the standard form below supplies the parentheses
					appendSql( "floor" );
					break;
				case DIV_OPERATOR:
					appendSql( OPEN_PARENTHESIS );
					renderArithmeticOperand( lhs );
					appendSql( " div " );
					renderArithmeticOperand( rhs );
					appendSql( CLOSE_PARENTHESIS );
					return;
				case CAST_INTEGER:
					appendSql( "cast(" );
					renderArithmeticOperand( lhs );
					appendSql( arithmeticExpression.getOperator().getOperatorSqlTextString() );
					renderArithmeticOperand( rhs );
					appendSql( " as int)" );
					return;
				case DIV_FUNCTION:
					appendSql( "div(" );
					renderArithmeticOperand( lhs );
					appendSql( ',' );
					renderArithmeticOperand( rhs );
					appendSql( CLOSE_PARENTHESIS );
					return;
				case BACKSLASH:
					renderArithmeticOperand( lhs );
					appendSql( " \\ " );
					renderArithmeticOperand( rhs );
					return;
				case NATIVE:
					break;
			}
		}
		if ( arithmeticExpression.getOperator() == BinaryArithmeticOperator.MODULO
				&& arithmeticSupport.getModuloForm() == ArithmeticSupport.ModuloForm.FUNCTION ) {
			append( "mod" );
			appendSql( OPEN_PARENTHESIS );
			renderArithmeticOperand( lhs );
			appendSql( ',' );
			renderArithmeticOperand( rhs );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			appendSql( OPEN_PARENTHESIS );
			renderArithmeticOperand( lhs );
			appendSql( arithmeticExpression.getOperator().getOperatorSqlTextString() );
			renderArithmeticOperand( rhs );
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected void renderArithmeticOperand(Expression expression) {
		final var coercionSupport = dialect.getExpressionCoercionSupport();
		if ( coercionSupport.requires( ExpressionCoercionSupport.Requirement.TYPED_ARITHMETIC_OPERANDS ) ) {
			render( expression, SqlAstNodeRenderingMode.NO_UNTYPED );
		}
		else if ( coercionSupport.requires( ExpressionCoercionSupport.Requirement.TYPED_ARITHMETIC_PARAMETERS ) ) {
			render( expression, SqlAstNodeRenderingMode.NO_PLAIN_PARAMETER );
		}
		else {
			expression.accept( this );
		}
	}

	@Override
	public final void visitDuration(Duration duration) {
		renderDuration( duration );
	}

	protected void renderDuration(Duration duration) {
		if ( duration.getExpressionType().getJdbcMapping().getJdbcType().isInterval() ) {
			if ( duration.getMagnitude() instanceof Literal literal ) {
				renderIntervalLiteral( literal, duration.getUnit() );
			}
			else {
				renderInterval( duration );
			}
		}
		else {
			duration.getMagnitude().accept( this );
			// Convert to NANOSECOND because DurationJavaType requires values in that unit
			appendSql( duration.getUnit().conversionFactor( NANOSECOND, dialect ) );
		}
	}

	protected void renderInterval(Duration duration) {
		final var unit = duration.getUnit();
		appendSql( "(interval '1' " );
		final var targetResolution = switch ( unit ) {
			case NANOSECOND -> SECOND;
			case SECOND, MINUTE, HOUR, DAY, MONTH, YEAR -> unit;
			case WEEK -> DAY;
			case QUARTER -> MONTH;
			case DATE, TIME, EPOCH, DAY_OF_MONTH, DAY_OF_WEEK, DAY_OF_YEAR, WEEK_OF_MONTH, WEEK_OF_YEAR, OFFSET,
				TIMEZONE_HOUR, TIMEZONE_MINUTE, NATIVE ->
					throw new IllegalArgumentException( "Invalid duration unit: " + unit );
		};
		appendSql( targetResolution.toString() );
		appendSql( '*' );
		duration.getMagnitude().accept( this );
		appendSql( duration.getUnit().conversionFactor( targetResolution, dialect ) );
		appendSql( ')' );
	}

	protected void renderIntervalLiteral(Literal literal, TemporalUnit unit) {
		final Number value = (Number) literal.getLiteralValue();
		dialect.getLiteralSupport().appendIntervalLiteral( this, switch ( unit ) {
			case NANOSECOND -> java.time.Duration.ofNanos( value.longValue() );
			case SECOND -> java.time.Duration.ofSeconds( value.longValue() );
			case MINUTE -> java.time.Duration.ofMinutes( value.longValue() );
			case HOUR -> java.time.Duration.ofHours( value.longValue() );
			case DAY -> Period.ofDays( value.intValue() );
			case WEEK -> Period.ofWeeks( value.intValue() );
			case MONTH -> Period.ofMonths( value.intValue() );
			case YEAR -> Period.ofYears( value.intValue() );
			case QUARTER -> Period.ofMonths( value.intValue() * 3 );
			case DATE, TIME, EPOCH, DAY_OF_MONTH, DAY_OF_WEEK, DAY_OF_YEAR, WEEK_OF_MONTH, WEEK_OF_YEAR, OFFSET,
				TIMEZONE_HOUR, TIMEZONE_MINUTE, NATIVE ->
					throw new IllegalArgumentException( "Invalid duration unit: " + unit );
		} );
	}

	@Override
	public final void visitConversion(Conversion conversion) {
		renderConversion( conversion );
	}

	protected void renderConversion(Conversion conversion) {
		final var duration = conversion.getDuration();
		duration.getMagnitude().accept( this );
		appendSql( duration.getUnit().conversionFactor( conversion.getUnit(), dialect ) );
	}

	@Override
	public final void visitCaseSearchedExpression(CaseSearchedExpression caseSearchedExpression) {
		renderCaseSearchedExpression( caseSearchedExpression, false );
	}

	protected void renderCaseSearchedExpression(CaseSearchedExpression caseSearchedExpression, boolean inSelect) {
		if ( inSelect ) {
			renderAnsiCaseSearchedExpression( caseSearchedExpression, this::renderSelectExpression );
		}
		else {
			renderAnsiCaseSearchedExpression( caseSearchedExpression, e -> e.accept( this ) );
		}
	}

	protected void renderAnsiCaseSearchedExpression(
			CaseSearchedExpression caseSearchedExpression,
			Consumer<Expression> resultRenderer) {
		if ( requiresCastOfCaseResultParameter() && areAllResultsParameters( caseSearchedExpression ) ) {
			final var firstResult = caseSearchedExpression.getWhenFragments().get( 0 ).getResult();
			doRenderAnsiCaseSearchedExpression(
					caseSearchedExpression,
					castingFirstResult( firstResult, resultRenderer )
			);
		}
		else {
			doRenderAnsiCaseSearchedExpression( caseSearchedExpression, resultRenderer );
		}
	}

	private boolean requiresCastOfCaseResultParameter() {
		return parameterRenderingMode == SqlAstNodeRenderingMode.DEFAULT
			&& dialect.getExpressionCoercionSupport()
					.requires( ExpressionCoercionSupport.Requirement.CAST_CASE_RESULT_PARAMETER );
	}

	@Nonnull
	private Consumer<Expression> castingFirstResult(Expression firstResult, Consumer<Expression> resultRenderer) {
		return result -> {
			if ( result == firstResult ) {
				renderCasted( result );
			}
			else {
				resultRenderer.accept( result );
			}
		};
	}

	private void doRenderAnsiCaseSearchedExpression(
			CaseSearchedExpression caseSearchedExpression,
			Consumer<Expression> resultRenderer) {
		final var whenFragments = caseSearchedExpression.getWhenFragments();

		// Handle empty CASE expression (HHH-20949)
		// This can occur with @ConcreteProxy and JOINED inheritance when table references are not available
		if ( whenFragments.isEmpty() ) {
			final var otherwise = caseSearchedExpression.getOtherwise();
			if ( otherwise != null ) {
				resultRenderer.accept( otherwise );
			}
			else {
				resultRenderer.accept( new JdbcLiteral<>( null,
						caseSearchedExpression.getExpressionType().getSingleJdbcMapping() ) );
			}
			return;
		}

		appendSql( "case" );
		for ( var whenFragment : whenFragments ) {
			appendSql( " when " );
			withParameterRenderingMode(
					SqlAstNodeRenderingMode.DEFAULT,
					() -> whenFragment.getPredicate().accept( this )
			);
			appendSql( " then " );
			resultRenderer.accept( whenFragment.getResult() );
		}

		final var otherwise = caseSearchedExpression.getOtherwise();
		if ( otherwise != null ) {
			appendSql( " else " );
			resultRenderer.accept( otherwise );
		}

		appendSql( " end" );
	}

	protected void renderDecodeCaseSearchedExpression(@Nonnull CaseSearchedExpression caseSearchedExpression) {
		final var whenFragments = caseSearchedExpression.getWhenFragments();

		// Handle empty CASE expression (HHH-20949)
		// This can occur with @ConcreteProxy and JOINED inheritance when table references are not available
		if ( whenFragments.isEmpty() ) {
			final var otherwise = caseSearchedExpression.getOtherwise();
			if ( otherwise != null ) {
				otherwise.accept( this );
			}
			else {
				appendSql( "null" );
			}
			return;
		}

		appendSql( "decode( " );
		final int caseNumber = whenFragments.size();
		CaseSearchedExpression.WhenFragment firstWhenFragment = null;
		for ( int i = 0; i < caseNumber; i++ ) {
			final var whenFragment = whenFragments.get( i );
			final var predicate = whenFragment.getPredicate();
			if ( i != 0 ) {
				appendSql( ',' );
				withParameterRenderingMode(
						SqlAstNodeRenderingMode.DEFAULT,
						() -> getLeftHandExpression( predicate ).accept( this )
				);
				appendSql( ',' );
				whenFragment.getResult().accept( this );
			}
			else {
				withParameterRenderingMode(
						SqlAstNodeRenderingMode.DEFAULT,
						() -> getLeftHandExpression( predicate ).accept( this )
				);
				firstWhenFragment = whenFragment;
			}
		}
		appendSql( ',' );
		firstWhenFragment.getResult().accept( this );

		final var otherwise = caseSearchedExpression.getOtherwise();
		if ( otherwise != null ) {
			appendSql( ',' );
			otherwise.accept( this );
		}

		appendSql( CLOSE_PARENTHESIS );
	}

	@Override
	public final void visitCaseSimpleExpression(CaseSimpleExpression caseSimpleExpression) {
		renderAnsiCaseSimpleExpression( caseSimpleExpression, e -> e.accept( this ) );
	}

	protected void renderCaseSimpleExpression(CaseSimpleExpression caseSimpleExpression, boolean inSelect) {
		if ( inSelect ) {
			renderAnsiCaseSimpleExpression( caseSimpleExpression, this::renderSelectExpression );
		}
		else {
			renderAnsiCaseSimpleExpression( caseSimpleExpression, e -> e.accept( this ) );
		}
	}

	protected void renderAnsiCaseSimpleExpression(
			CaseSimpleExpression caseSimpleExpression,
			Consumer<Expression> resultRenderer) {
		if ( requiresCastOfCaseResultParameter() && areAllResultsParameters( caseSimpleExpression ) ) {
			final var firstResult = caseSimpleExpression.getWhenFragments().get( 0 ).getResult();
			doRenderAnsiCaseSimpleExpression(
					caseSimpleExpression,
					castingFirstResult( firstResult, resultRenderer )
			);
		}
		else {
			doRenderAnsiCaseSimpleExpression( caseSimpleExpression, resultRenderer );
		}
	}

	private void doRenderAnsiCaseSimpleExpression(
			CaseSimpleExpression caseSimpleExpression,
			Consumer<Expression> resultRenderer) {
		final var whenFragments = caseSimpleExpression.getWhenFragments();

		// Handle empty CASE expression (HHH-20949)
		// This can occur with @ConcreteProxy and JOINED inheritance when table references are not available
		if ( whenFragments.isEmpty() ) {
			final var otherwise = caseSimpleExpression.getOtherwise();
			if ( otherwise != null ) {
				resultRenderer.accept( otherwise );
			}
			else {
				resultRenderer.accept( new JdbcLiteral<>( null, caseSimpleExpression.getExpressionType().getSingleJdbcMapping() ) );
			}
			return;
		}

		appendSql( "case " );
		withParameterRenderingMode(
				SqlAstNodeRenderingMode.DEFAULT,
				() -> caseSimpleExpression.getFixture().accept( this )
		);
		for ( var whenFragment : whenFragments ) {
			appendSql( " when " );
			withParameterRenderingMode(
					SqlAstNodeRenderingMode.DEFAULT,
					() -> whenFragment.getCheckValue().accept( this )
			);
			appendSql( " then " );
			resultRenderer.accept( whenFragment.getResult() );
		}
		final var otherwise = caseSimpleExpression.getOtherwise();
		if ( otherwise != null ) {
			appendSql( " else " );
			resultRenderer.accept( otherwise );
		}
		appendSql( " end" );
	}

	protected boolean areAllResultsParameters(@Nonnull CaseSearchedExpression caseSearchedExpression) {
		final var whenFragments = caseSearchedExpression.getWhenFragments();
		if ( !whenFragments.isEmpty() ) {
			final var firstResult = whenFragments.get( 0 ).getResult();
			if ( isParameter( firstResult ) ) {
				for ( int i = 1; i < whenFragments.size(); i++ ) {
					if ( !isParameter( whenFragments.get( i ).getResult() ) ) {
						return false;
					}
				}
				return true;
			}
		}
		return false;
	}

	protected boolean areAllResultsParameters(@Nonnull CaseSimpleExpression caseSimpleExpression) {
		final var whenFragments = caseSimpleExpression.getWhenFragments();
		if ( !whenFragments.isEmpty() ) {
			final var firstResult = whenFragments.get( 0 ).getResult();
			if ( isParameter( firstResult ) ) {
				for ( int i = 1; i < whenFragments.size(); i++ ) {
					if ( !isParameter( whenFragments.get( i ).getResult() ) ) {
						return false;
					}
				}
				return true;
			}
		}
		return false;
	}

	@Override
	public final void visitAny(Any any) {
		renderAny( any );
	}

	protected void renderAny(Any any) {
		appendSql( "any" );
		any.getSubquery().accept( this );
	}

	@Override
	public final void visitEvery(Every every) {
		renderEvery( every );
	}

	protected void renderEvery(Every every) {
		appendSql( "all" );
		every.getSubquery().accept( this );
	}

	@Override
	public final void visitSummarization(Summarization every) {
		renderSummarization( every );
	}

	protected void renderSummarization(Summarization every) {
		// nothing to do... handled within #renderGroupByItem
	}

	@Override
	public final void visitJdbcLiteral(JdbcLiteral<?> jdbcLiteral) {
		renderJdbcLiteral( jdbcLiteral );
	}

	protected void renderJdbcLiteral(JdbcLiteral<?> jdbcLiteral) {
		visitLiteral( jdbcLiteral );
	}

	@Override
	public final void visitQueryLiteral(QueryLiteral<?> queryLiteral) {
		renderQueryLiteral( queryLiteral );
	}

	protected void renderQueryLiteral(QueryLiteral<?> queryLiteral) {
		visitLiteral( queryLiteral );
	}

	@Override
	public final <N extends Number> void visitUnparsedNumericLiteral(UnparsedNumericLiteral<N> literal) {
		renderUnparsedNumericLiteral( literal );
	}

	protected <N extends Number> void renderUnparsedNumericLiteral(UnparsedNumericLiteral<N> literal) {
		final String literalValue = literal.getUnparsedLiteralValue();
		appendSql( literalValue );
		switch ( literal.getTypeCategory() ) {
			case FLOAT, DOUBLE:
				// HQL literals like 1f should be rendered as 1.0
				if ( literalValue.indexOf( '.' ) < 0
					&& literalValue.indexOf( 'e' ) < 0
					&& literalValue.indexOf( 'E' ) < 0 ) {
					appendSql( ".0" );
				}
		}
	}

	private void visitLiteral(Literal literal) {
		if ( !(literal instanceof UnparsedNumericLiteral<?>) && literal.getLiteralValue() == null ) {
			renderNull( literal );
		}
		else {
			renderLiteral( literal, false );
		}
	}

	protected void renderNull(Literal literal) {
		if ( getParameterRenderingMode() == SqlAstNodeRenderingMode.NO_UNTYPED ) {
			renderCasted( literal );
		}
		else {
			appendSql( SqlAppender.NULL_KEYWORD );
		}
	}

	protected void renderAsLiteral(JdbcParameter jdbcParameter, Object literalValue) {
		if ( literalValue == null ) {
			renderNull( new QueryLiteral<>( null, (BasicValuedMapping) jdbcParameter.getExpressionType() ) );
		}
		else {
			assert jdbcParameter.getExpressionType().getJdbcTypeCount() == 1;
			final var jdbcMapping = jdbcParameter.getExpressionType().getSingleJdbcMapping();
			//noinspection unchecked
			final JdbcLiteralFormatter<Object> literalFormatter = jdbcMapping.getJdbcLiteralFormatter();
			if ( literalFormatter == null ) {
				throw new IllegalArgumentException( "Can't render parameter as literal, no literal formatter found" );
			}
			else {
				checkTemporalLiteral( jdbcMapping, literalValue );
				literalFormatter.appendJdbcLiteral( this, literalValue, dialect, getWrapperOptions() );
			}
		}
	}

	@Override
	public final void visitUnaryOperationExpression(UnaryOperation unaryOperationExpression) {
		renderUnaryOperationExpression( unaryOperationExpression );
	}

	protected void renderUnaryOperationExpression(UnaryOperation unaryOperationExpression) {
		if ( unaryOperationExpression.getOperator() == UnaryArithmeticOperator.UNARY_PLUS ) {
			appendSql( UnaryArithmeticOperator.UNARY_PLUS.getOperatorChar() );
		}
		else {
			appendSql( UnaryArithmeticOperator.UNARY_MINUS.getOperatorChar() );
		}

		unaryOperationExpression.getOperand().accept( this );
	}

	@Override
	public final void visitModifiedSubQueryExpression(ModifiedSubQueryExpression expression) {
		renderModifiedSubQueryExpression( expression );
	}

	protected void renderModifiedSubQueryExpression(ModifiedSubQueryExpression expression) {
		final var modifier = expression.getModifier();
		appendSql( modifier.getSqlName() );
		appendSql( " " );
		expression.getSubQuery().accept( this );
	}

	@Override
	public final void visitSelfRenderingPredicate(SelfRenderingPredicate selfRenderingPredicate) {
		renderSelfRenderingPredicate( selfRenderingPredicate );
	}

	protected void renderSelfRenderingPredicate(SelfRenderingPredicate selfRenderingPredicate) {
		// todo (6.0) render boolean expression as comparison predicate if necessary
		selfRenderingPredicate.getSelfRenderingExpression().renderToSql( this, this, getSessionFactory() );
	}

	@Override
	public final void visitSelfRenderingExpression(SelfRenderingExpression expression) {
		renderSelfRenderingExpression( expression );
	}

	protected void renderSelfRenderingExpression(SelfRenderingExpression expression) {
		expression.renderToSql( this, this, getSessionFactory() );
	}

//	@Override
//	public void visitPluralAttribute(PluralAttributeReference pluralAttributeReference) {
//		// todo (6.0) - is this valid in the general sense?  Or specific to things like order-by rendering?
//		//		long story short... what should we do here?
//	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Predicates

	@Override
	public final void visitBooleanExpressionPredicate(BooleanExpressionPredicate booleanExpressionPredicate) {
		renderBooleanExpressionPredicate( booleanExpressionPredicate );
	}

	protected void renderBooleanExpressionPredicate(BooleanExpressionPredicate booleanExpressionPredicate) {
		if ( dialect.getPredicateSupport().supports( PredicateSupport.Capability.BOOLEAN_EXPRESSION ) ) {
			final boolean isNegated = booleanExpressionPredicate.isNegated();
			if ( isNegated ) {
				appendSql( "not(" );
			}
			booleanExpressionPredicate.getExpression().accept( this );
			if ( isNegated ) {
				appendSql( CLOSE_PARENTHESIS );
			}
			return;
		}
		// Most databases do not support boolean expressions in a predicate context, so we render `expr=true`
		appendSql( '(' );
		booleanExpressionPredicate.getExpression().accept( this );
		appendSql( '=' );
		dialect.getLiteralSupport().appendBooleanValueString( this, !booleanExpressionPredicate.isNegated() );
		appendSql( ')' );
	}

	@Override
	public final void visitBetweenPredicate(BetweenPredicate betweenPredicate) {
		renderBetweenPredicate( betweenPredicate );
	}

	protected void renderBetweenPredicate(BetweenPredicate betweenPredicate) {
		final var tuple = getSqlTuple( betweenPredicate.getExpression() );
		if ( tuple != null && tuple.getExpressions().size() > 1 ) {
			// A multi-column BETWEEN is rendered as two lexicographic comparisons,
			// each native or emulated as the dialect requires, with ordinary SQL
			// null semantics. A database which accepts row values in an ordering
			// comparison need not accept them in BETWEEN: MySQL and MariaDB do not.
			final boolean negated = betweenPredicate.isNegated();
			appendSql( OPEN_PARENTHESIS );
			visitRelationalPredicate( new ComparisonPredicate(
					betweenPredicate.getExpression(),
					negated ? ComparisonOperator.LESS_THAN : ComparisonOperator.GREATER_THAN_OR_EQUAL,
					betweenPredicate.getLowerBound() ) );
			appendSql( negated ? " or " : " and " );
			visitRelationalPredicate( new ComparisonPredicate(
					betweenPredicate.getExpression(),
					negated ? ComparisonOperator.GREATER_THAN : ComparisonOperator.LESS_THAN_OR_EQUAL,
					betweenPredicate.getUpperBound() ) );
			appendSql( CLOSE_PARENTHESIS );
			return;
		}
		betweenPredicate.getExpression().accept( this );
		if ( betweenPredicate.isNegated() ) {
			appendSql( " not" );
		}
		appendSql( " between " );
		betweenPredicate.getLowerBound().accept( this );
		appendSql( " and " );
		betweenPredicate.getUpperBound().accept( this );
	}

	@Override
	public final void visitFilterPredicate(FilterPredicate filterPredicate) {
		renderFilterPredicate( filterPredicate );
	}

	protected void renderFilterPredicate(FilterPredicate filterPredicate) {
		// visits each fragment with " and " between them
		final var filters = filterPredicate.getFragments();
		for ( int i = 0; i < filters.size(); i++ ) {
			final var filter = filters.get( i );
			visitFilterFragmentPredicate( filter );
			if ( i + 1 < filters.size() ) {
				appendSql( " and " );
			}
		}
	}

	@Override
	public final void visitFilterFragmentPredicate(FilterFragmentPredicate filter) {
		renderFilterFragmentPredicate( filter );
	}

	protected void renderFilterFragmentPredicate(FilterFragmentPredicate filter) {
		appendSql( OPEN_PARENTHESIS );
		// process a specific filter
		final String sqlFragment = filter.getSqlFragment();
		if ( filter.getParameters() == null ) {
			sqlBuffer.append( sqlFragment );
		}
		else {
			int lastEnd = 0;
			for ( int p = 0; p < filter.getParameters().size(); p++ ) {
				final var parameter = filter.getParameters().get( p );
				lastEnd = processFilterParameter( parameter, sqlFragment, lastEnd );
			}
			if ( lastEnd < sqlFragment.length() ) {
				append( sqlFragment, lastEnd, sqlFragment.length() );
			}
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	private int processFilterParameter(FilterFragmentParameter parameter, String sqlFragment, int startPosition) {
		final String marker = ":" + parameter.getFilterName() + "." + parameter.getParameterName();
		final int markerStart = indexOfFilterParameter( sqlFragment, marker, startPosition );

		appendSql( sqlFragment.substring( startPosition, markerStart ) );

		final int parameterListSize = parameter.getParameterListSize();
		if ( parameterListSize >= 0 ) {
			for ( int valueIndex = 0; valueIndex < parameterListSize; valueIndex++ ) {
				if ( valueIndex > 0 ) {
					appendSql( "," );
				}
				renderBoundParameter( new FilterJdbcParameter( parameter, valueIndex ) );
			}
		}
		else {
			renderBoundParameter( new FilterJdbcParameter( parameter ) );
		}

		return markerStart + marker.length();
	}

	@Override
	public final void visitSqlFragmentPredicate(SqlFragmentPredicate predicate) {
		renderSqlFragmentPredicate( predicate );
	}

	protected void renderSqlFragmentPredicate(SqlFragmentPredicate predicate) {
		assert isNotEmpty( predicate.getSqlFragment() );
		appendSql( predicate.getSqlFragment() );
	}

	@Override
	public final void visitGroupedPredicate(GroupedPredicate groupedPredicate) {
		renderGroupedPredicate( groupedPredicate );
	}

	protected void renderGroupedPredicate(GroupedPredicate groupedPredicate) {
		if ( !groupedPredicate.isEmpty() ) {
			appendSql( OPEN_PARENTHESIS );
			groupedPredicate.getSubPredicate().accept( this );
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	@Override
	public final void visitInListPredicate(InListPredicate inListPredicate) {
		final var operand = inListPredicate.getTestExpression();
		final var equality = equalityComparison( operand );
		if ( equality != null && inListPredicate.getListExpressions().stream().allMatch( AbstractSqlAstTranslator::isSingleValue ) ) {
			renderInListPredicate( new TransformedInListPredicate( inListPredicate, equality ) );
		}
		else {
			renderInListPredicate( inListPredicate );
		}
	}

	private static boolean isParameterOrLiteral(Expression expression) {
		return isParameter( expression ) || expression instanceof Literal;
	}

	// Decide whether we may split and pad using the original operands, but
	// count the SQL expressions after expanding each value for comparison.
	private static final class TransformedInListPredicate extends InListPredicate {
		private final boolean parameterList;

		TransformedInListPredicate(InListPredicate predicate, Equality equality) {
			super(
					equality.column( predicate.getTestExpression().getColumnReference().withoutValueTransformer() ),
					new ArrayList<>( predicate.getListExpressions().size() ),
					predicate.isNegated(),
					predicate.getExpressionType()
			);
			boolean simple = true;
			for ( var expression : predicate.getListExpressions() ) {
				simple &= isParameterOrLiteral( expression );
				getListExpressions().addAll( equality.values( expression ) );
			}
			parameterList = simple;
		}
	}

	protected void renderInListPredicate(InListPredicate inListPredicate) {
		final var listExpressions = inListPredicate.getListExpressions();
		if ( listExpressions.isEmpty() ) {
			appendSql( "1=" + ( inListPredicate.isNegated() ? "1" : "0" ) );
			return;
		}

		Function<Expression, Expression> itemAccessor = Function.identity();
		final SqlTuple lhsTuple;
		if ( ( lhsTuple = getSqlTuple( inListPredicate.getTestExpression() ) ) != null ) {
			if ( lhsTuple.getExpressions().size() == 1 ) {
				// Special case for tuples with arity 1 as any DBMS supports scalar IN predicates
				if ( getSqlTuple( listExpressions.get( 0 ) ) != null ) {
					itemAccessor = listExpression ->
							getSqlTuple( listExpression )
									.getExpressions().get( 0 );
				}
			}
			else if ( !dialect.getRowValueSupport().supports( IN_LIST ) ) {
				// Some DBs like Oracle support tuples only for the IN subquery predicate
				if ( dialect.getRowValueSupport().supports( IN_SUBQUERY )
						&& dialect.getValuesListSupport().supports( ValuesListSupport.Context.QUERY ) ) {
					inListPredicate.getTestExpression().accept( this );
					if ( inListPredicate.isNegated() ) {
						appendSql( " not" );
					}
					appendSql( " in (" );
					renderExpressionsAsValuesSubquery( lhsTuple.getExpressionType().getJdbcTypeCount(), listExpressions );
					appendSql( CLOSE_PARENTHESIS );
				}
				else if ( dialect.getRowValueSupport().supports( IN_SUBQUERY )
						&& dialect.getSetOperationSupport().supports( SetOperator.UNION_ALL )
						&& preferUnionQueryForTupleInListPredicate() ) {
					inListPredicate.getTestExpression().accept( this );
					if ( inListPredicate.isNegated() ) {
						appendSql( " not" );
					}
					appendSql( " in (" );
					String separator = NO_SEPARATOR;
					for ( var expression : listExpressions ) {
						appendSql( separator );
						renderExpressionsAsSubquery(
								getSqlTuple( expression ).getExpressions()
						);
						separator = " union all ";
					}
					appendSql( CLOSE_PARENTHESIS );
				}
				else {
					final var tupleComparisonOperator = inListPredicate.isNegated() ?
							ComparisonOperator.NOT_EQUAL :
							ComparisonOperator.EQUAL;
					final String expressionJunction = inListPredicate.isNegated() ? " and " : " or ";
					appendSql( OPEN_PARENTHESIS );
					String separator = NO_SEPARATOR;
					for ( var expression : listExpressions ) {
						appendSql(separator);
						emulateTupleComparison(
								lhsTuple.getExpressions(),
								SqlTupleContainer.getSqlTuple(expression).getExpressions(),
								tupleComparisonOperator,
								true
						);
						separator = expressionJunction;
					}
					appendSql( CLOSE_PARENTHESIS );
				}
				return;
			}
		}

		final boolean transformedParameters = inListPredicate instanceof TransformedInListPredicate transformed
				&& transformed.parameterList;
		int bindValueCount = listExpressions.size();
		int bindValueCountWithPadding = bindValueCount;

		int inExprLimit = dialect.getParameterLimits().inExpressionCountLimit();

		if ( getSessionFactory().getSessionFactoryOptions().inClauseParameterPaddingEnabled() ) {
			bindValueCountWithPadding = addPadding( bindValueCount, inExprLimit );
		}

		final boolean parenthesis = !inListPredicate.isNegated()
				&& inExprLimit > 0 && listExpressions.size() > inExprLimit;
		if ( parenthesis ) {
			appendSql( OPEN_PARENTHESIS );
		}

		inListPredicate.getTestExpression().accept( this );
		if ( inListPredicate.isNegated() ) {
			appendSql( " not" );
		}
		appendSql( " in (" );
		String separator = NO_SEPARATOR;

		final var iterator = listExpressions.iterator();
		Expression listExpression = null;
		int clauseItemNumber = 0;
		for ( int i = 0; i < bindValueCountWithPadding; i++, clauseItemNumber++ ) {
			if ( inExprLimit > 0 && inExprLimit == clauseItemNumber ) {
				clauseItemNumber = 0;
				appendInClauseSeparator( inListPredicate );
				separator = NO_SEPARATOR;
			}

			if ( iterator.hasNext() ) { // If the iterator is exhausted, reuse the last expression for padding.
				listExpression = itemAccessor.apply( iterator.next() );
			}
			// The only way for expression to be null is if listExpressions is empty,
			// but if that is the case the code takes an early exit.
			assert listExpression != null;

			appendSql( separator );
			listExpression.accept( this );
			separator = COMMA_SEPARATOR;

			// If we encounter an expression that is not a parameter or literal, we reset the inExprLimit and
			// bindValueMaxCount and just render through the in list expressions as they are without padding/splitting
			if ( !transformedParameters && !isParameterOrLiteral( listExpression ) ) {
				inExprLimit = 0;
				bindValueCountWithPadding = bindValueCount;
			}
		}

		appendSql( CLOSE_PARENTHESIS );
		if ( parenthesis ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	protected boolean preferUnionQueryForTupleInListPredicate() {
		return true;
	}

	protected void renderExpressionsAsValuesSubquery(int tupleSize, List<Expression> listExpressions) {
		appendSql( "select" );
		char separator = ' ';
		for ( int i = 0; i < tupleSize; i++ ) {
			appendSql( separator );
			appendSql( "v_.c" );
			appendSql( i );
			separator = ',';
		}
		appendSql( " from (values" );
		separator = ' ';
		for ( var expression : listExpressions ) {
			appendSql( separator );
			appendSql( OPEN_PARENTHESIS );
			renderCommaSeparated( SqlTupleContainer.getSqlTuple( expression ).getExpressions() );
			appendSql( CLOSE_PARENTHESIS );
			separator = ',';
		}
		appendSql( CLOSE_PARENTHESIS );
		appendSql( " v_" );
		separator = '(';
		for ( int i = 0; i < tupleSize; i++ ) {
			appendSql( separator );
			appendSql( "c" );
			appendSql( i );
			separator = ',';
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	private void appendInClauseSeparator(InListPredicate inListPredicate) {
		appendSql( CLOSE_PARENTHESIS );
		appendSql( inListPredicate.isNegated() ? " and " : " or " );
		inListPredicate.getTestExpression().accept( this );
		if ( inListPredicate.isNegated() ) {
			appendSql( " not" );
		}
		appendSql( " in " );
		appendSql( OPEN_PARENTHESIS );
	}

	private static int addPadding(int bindValueCount, int inExprLimit) {
		final int ceilingPowerOfTwo = MathHelper.ceilingPowerOfTwo( bindValueCount );
		if ( inExprLimit <= 0 || ceilingPowerOfTwo <= inExprLimit ) {
			return ceilingPowerOfTwo;
		}
		else {
			final int numberOfInClauses = MathHelper.divideRoundingUp( bindValueCount, inExprLimit );
			final int numberOfInClausesWithPadding = MathHelper.ceilingPowerOfTwo( numberOfInClauses );
			return numberOfInClausesWithPadding * inExprLimit;
		}
	}

	@Override
	public final void visitInArrayPredicate(InArrayPredicate inArrayPredicate) {
		renderInArrayPredicate( inArrayPredicate );
	}

	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		sqlBuffer.append( "array_contains(" );
		inArrayPredicate.getArrayParameter().accept( this );
		sqlBuffer.append( "," );
		inArrayPredicate.getTestExpression().accept( this );
		sqlBuffer.append( ')' );
	}

	@Override
	public final void visitInSubQueryPredicate(InSubQueryPredicate inSubQueryPredicate) {
		renderInSubQueryPredicate( inSubQueryPredicate );
	}

	protected void renderInSubQueryPredicate(InSubQueryPredicate inSubQueryPredicate) {
		final SqlTuple lhsTuple;
		if ( ( lhsTuple = getSqlTuple( inSubQueryPredicate.getTestExpression() ) ) != null ) {
			if ( lhsTuple.getExpressions().size() == 1 ) {
				// Special case for tuples with arity 1 as any DBMS supports scalar IN predicates
				lhsTuple.getExpressions().get( 0 ).accept( this );
				if ( inSubQueryPredicate.isNegated() ) {
					appendSql( " not" );
				}
				appendSql( " in " );
				inSubQueryPredicate.getSubQuery().accept( this );
			}
			else if ( !dialect.getRowValueSupport().supports( IN_SUBQUERY ) ) {
				emulateSubQueryRelationalRestrictionPredicate(
						inSubQueryPredicate,
						inSubQueryPredicate.isNegated(),
						inSubQueryPredicate.getSubQuery(),
						lhsTuple,
						this::renderSelectTupleComparison,
						ComparisonOperator.EQUAL
				);
			}
			else {
				inSubQueryPredicate.getTestExpression().accept( this );
				if ( inSubQueryPredicate.isNegated() ) {
					appendSql( " not" );
				}
				appendSql( " in " );
				inSubQueryPredicate.getSubQuery().accept( this );
			}
		}
		else {
			inSubQueryPredicate.getTestExpression().accept( this );
			if ( inSubQueryPredicate.isNegated() ) {
				appendSql( " not" );
			}
			appendSql( " in " );
			inSubQueryPredicate.getSubQuery().accept( this );
		}
	}

	protected <X extends Expression> void emulateSubQueryRelationalRestrictionPredicate(
			Predicate predicate,
			boolean negated,
			SelectStatement selectStatement,
			X lhsTuple,
			SubQueryRelationalRestrictionEmulationRenderer<X> renderer,
			ComparisonOperator tupleComparisonOperator) {
		if ( selectStatement.getQueryPart() instanceof QuerySpec querySpec
				&& querySpec.getFetchClauseExpression() == null
				&& querySpec.getOffsetClauseExpression() == null ) {
			// We can only emulate the tuple subquery predicate as exists predicate when there are no limit/offsets
			if ( negated ) {
				appendSql( "not " );
			}
			appendSql( "exists" );
			renderRelationalEmulationSubQuery(
					querySpec,
					lhsTuple,
					renderer,
					tupleComparisonOperator
			);
		}
		else {
			// TODO: We could use nested queries and use row numbers to emulate this
			throw new IllegalArgumentException(
					"Can't emulate relational tuple subquery predicate with limit/offset or set operations: " + predicate );
		}
	}

	/// Renders within a nested query part which is rendered by hand, not through
	/// its visitor: the query part is current and row numbering is suspended
	/// for the duration of `renderer`.
	private void withSubQueryPart(QueryPart subQuery, Runnable renderer) {
		final var queryPartForRowNumbering = this.queryPartForRowNumbering;
		final int queryPartForRowNumberingClauseDepth = this.queryPartForRowNumberingClauseDepth;
		final boolean needsSelectAliases = this.needsSelectAliases;
		this.queryPartForRowNumbering = null;
		this.queryPartForRowNumberingClauseDepth = -1;
		this.needsSelectAliases = false;
		queryPartStack.push( subQuery );
		try {
			renderer.run();
		}
		finally {
			queryPartStack.pop();
			this.queryPartForRowNumbering = queryPartForRowNumbering;
			this.queryPartForRowNumberingClauseDepth = queryPartForRowNumberingClauseDepth;
			this.needsSelectAliases = needsSelectAliases;
		}
	}

	protected <X extends Expression> void renderRelationalEmulationSubQuery(
			QuerySpec subQuery,
			X lhsTuple,
			SubQueryRelationalRestrictionEmulationRenderer<X> renderer,
			ComparisonOperator tupleComparisonOperator) {
		withSubQueryPart( subQuery, () -> {
			appendSql( OPEN_PARENTHESIS );
			if ( !subQuery.getGroupByClauseExpressions().isEmpty()
					|| subQuery.getHavingClauseRestrictions() != null ) {
				// If we have a group by or having clause, we have to move the tuple comparison emulation to the HAVING clause.
				// Also, we need to explicitly include the selections to avoid 'invalid HAVING clause' errors
				visitSelectClause( subQuery.getSelectClause() );
				renderFromWhereGroupBy( subQuery, SelectItemReferenceStrategy.EXPRESSION );

				appendSql( " having " );
				withClause( Clause.HAVING, () -> {
					renderer.renderComparison(
							subQuery.getSelectClause().getSqlSelections(),
							lhsTuple,
							tupleComparisonOperator
					);
					final var havingClauseRestrictions = subQuery.getHavingClauseRestrictions();
					if ( havingClauseRestrictions != null ) {
						appendSql( " and (" );
						havingClauseRestrictions.accept( this );
						appendSql( CLOSE_PARENTHESIS );
					}
				} );
			}
			else {
				// If we have no group by or having clause, we can move the tuple comparison emulation to the WHERE clause
				appendSql( "select 1" );
				visitFromClause( subQuery.getFromClause() );
				appendSql( " where " );
				withClause( Clause.WHERE, () -> {
					renderer.renderComparison(
							subQuery.getSelectClause().getSqlSelections(),
							lhsTuple,
							tupleComparisonOperator
					);
					final var whereClauseRestrictions = subQuery.getWhereClauseRestrictions();
					if ( whereClauseRestrictions != null ) {
						appendSql( " and (" );
						whereClauseRestrictions.accept( this );
						appendSql( CLOSE_PARENTHESIS );
					}
				} );
			}

			appendSql( CLOSE_PARENTHESIS );
		} );
	}

	protected interface SubQueryRelationalRestrictionEmulationRenderer<X extends Expression> {
		void renderComparison(final List<SqlSelection> lhsExpressions, X rhsExpression, ComparisonOperator operator);
	}

	/**
	 * An optimized emulation for relational tuple sub-query comparisons.
	 * The idea of this method is to use limit 1 to select the max or min tuple and only compare against that.
	 */
	protected void emulateQuantifiedTupleSubQueryPredicate(
			Predicate predicate,
			SelectStatement selectStatement,
			SqlTuple lhsTuple,
			ComparisonOperator tupleComparisonOperator) {
		if ( selectStatement.getQueryPart() instanceof QuerySpec querySpec
				&& querySpec.getFetchClauseExpression() == null
				&& querySpec.getOffsetClauseExpression() == null ) {
			// We can only emulate the tuple subquery predicate comparing against the top element when there are no limit/offsets
			lhsTuple.accept( this );
			appendSql( tupleComparisonOperator.sqlText() );
			renderQuantifiedEmulationSubQuery(
					querySpec,
					tupleComparisonOperator
			);
		}
		else {
			// TODO: We could use nested queries and use row numbers to emulate this
			throw new IllegalArgumentException(
					"Can't emulate quantified tuple subquery predicate with limit/offset or set operations: " + predicate );
		}
	}

	protected void renderQuantifiedEmulationSubQuery(
			QuerySpec subQuery,
			ComparisonOperator tupleComparisonOperator) {
		withSubQueryPart( subQuery, () -> {
			appendSql( OPEN_PARENTHESIS );
			visitSelectClause( subQuery.getSelectClause() );
			renderFromWhereGroupBy( subQuery, getGroupBySelectItemReferenceStrategy() );
			visitHavingClause( subQuery );

			appendSql( " order by " );
			final var sqlSelections = subQuery.getSelectClause().getSqlSelections();
			final String order;
			if ( tupleComparisonOperator == ComparisonOperator.LESS_THAN
					|| tupleComparisonOperator == ComparisonOperator.LESS_THAN_OR_EQUAL ) {
				// Default order is asc so we don't need to specify the order explicitly
				order = "";
			}
			else {
				order = " desc";
			}
			appendSql( '1' );
			appendSql( order );
			for ( int i = 1; i < sqlSelections.size(); i++ ) {
				appendSql( COMMA_SEPARATOR_CHAR );
				appendSql( i + 1 );
				appendSql( order );
			}
			renderFetchFirstRow();
			appendSql( CLOSE_PARENTHESIS );
		} );
	}

	protected void renderFetchFirstRow() {
		renderFetch(
				new QueryLiteral<>( 1, getIntegerType() ),
				null,
				FetchClauseType.ROWS_ONLY
		);
	}

	@Override
	public final void visitExistsPredicate(ExistsPredicate existsPredicate) {
		renderExistsPredicate( existsPredicate );
	}

	protected void renderExistsPredicate(ExistsPredicate existsPredicate) {
		if ( existsPredicate.isNegated() ) {
			appendSql( "not " );
		}
		appendSql( "exists" );
		existsPredicate.getExpression().accept( this );
	}

	@Override
	public final void visitJunction(Junction junction) {
		renderJunction( junction );
	}

	protected void renderJunction(Junction junction) {
		if ( junction.isEmpty() ) {
			return;
		}

		final var nature = junction.getNature();
		final String separator = nature == Junction.Nature.CONJUNCTION ? " and " : " or ";
		final var predicates = junction.getPredicates();
		visitJunctionPredicate( nature, predicates.get( 0 ) );
		for ( int i = 1; i < predicates.size(); i++ ) {
			appendSql( separator );
			visitJunctionPredicate( nature, predicates.get( i ) );
		}
	}

	private void visitJunctionPredicate(Junction.Nature nature, Predicate p) {
		if ( p instanceof Junction junction ) {
			// If we have the same nature, or if this is a disjunction and the operand is a conjunction,
			// then we don't need parenthesis, because the AND operator binds stronger
			if ( nature == junction.getNature() || nature == Junction.Nature.DISJUNCTION ) {
				p.accept( this );
			}
			else {
				appendSql( OPEN_PARENTHESIS );
				p.accept( this );
				appendSql( CLOSE_PARENTHESIS );
			}
		}
		else {
			p.accept( this );
		}
	}

	@Override
	public final void visitLikePredicate(LikePredicate likePredicate) {
		renderLikePredicateExpression( likePredicate );
	}

	protected void renderLikePredicateExpression(LikePredicate likePredicate) {
		if ( likePredicate.isCaseSensitive() ) {
			likePredicate.getMatchExpression().accept( this );
			if ( likePredicate.isNegated() ) {
				appendSql( " not" );
			}
			appendSql( " like " );
			renderLikePredicate( likePredicate );
		}
		else {
			final var caseInsensitiveLikeOperator =
					dialect.getPredicateSupport().getCaseInsensitiveLikeOperator();
			if ( caseInsensitiveLikeOperator.isPresent() ) {
				likePredicate.getMatchExpression().accept( this );
				if ( likePredicate.isNegated() ) {
					appendSql( " not" );
				}
				appendSql( WHITESPACE );
				appendSql( caseInsensitiveLikeOperator.get() );
				appendSql( WHITESPACE );
				renderLikePredicate( likePredicate );
			}
			else {
				renderCaseInsensitiveLikeEmulation(likePredicate.getMatchExpression(), likePredicate.getPattern(), likePredicate.getEscapeCharacter(), likePredicate.isNegated());
			}
		}
	}

	protected void renderLikePredicate(LikePredicate likePredicate) {
		likePredicate.getPattern().accept( this );
		renderEscapeCharacter( likePredicate.getEscapeCharacter() );
	}

	protected void renderEscapeCharacter(Expression escapeCharacter) {
		if ( escapeCharacter != null ) {
			appendSql( " escape " );
			escapeCharacter.accept( this );
		}
	}

	protected void renderCaseInsensitiveLikeEmulation(Expression lhs, Expression rhs, Expression escapeCharacter, boolean negated) {
		//LOWER(lhs) operator LOWER(rhs)
		appendSql( dialect.getLowercaseFunction() );
		appendSql( OPEN_PARENTHESIS );
		lhs.accept( this );
		appendSql( CLOSE_PARENTHESIS );
		if ( negated ) {
			appendSql( " not" );
		}
		appendSql( " like " );
		appendSql( dialect.getLowercaseFunction() );
		appendSql( OPEN_PARENTHESIS );
		renderLikePattern(rhs, escapeCharacter);
		appendSql( CLOSE_PARENTHESIS );
		renderEscapeCharacter(  escapeCharacter );
	}

	protected void renderLikePattern(Expression pattern, Expression escapeCharacter) {
		pattern.accept( this );
	}

	/// Whether a like predicate emulating the equality comparison of LOB values
	/// needs the operands to be swapped, as the pattern operand must be a value,
	/// since the functions escaping the pattern can't be applied on LOB columns.
	@SPI(USE)
	protected static boolean isLikeEqualityOperandSwapNeeded(Expression lhs, ComparisonOperator operator, Expression rhs) {
		return switch ( operator ) {
			case EQUAL, NOT_EQUAL, DISTINCT_FROM, NOT_DISTINCT_FROM -> isLikeEqualityPatternValue( lhs )
					&& !isLikeEqualityPatternValue( rhs );
			default -> false;
		};
	}

	private static boolean isLikeEqualityPatternValue(Expression expression) {
		return expression instanceof JdbcParameter
			|| expression instanceof SqmParameterInterpretation
			|| expression instanceof Literal;
	}

	/// Renders an in predicate as a disjunction of comparisons, or for negated predicates,
	/// a conjunction of comparisons, for databases that can't compare certain types like LOBs
	/// in an in predicate, but support comparing them through [#renderComparison].
	@SPI(USE)
	protected void renderInListPredicateAsComparisons(Expression testExpression, InListPredicate inListPredicate) {
		final boolean negated = inListPredicate.isNegated();
		final var operator = negated ? ComparisonOperator.NOT_EQUAL : ComparisonOperator.EQUAL;
		String separator = "";
		appendSql( OPEN_PARENTHESIS );
		for ( var listExpression : inListPredicate.getListExpressions() ) {
			appendSql( separator );
			final var tuple = SqlTupleContainer.getSqlTuple( listExpression );
			renderComparison(
					testExpression,
					operator,
					tuple != null && tuple.getExpressions().size() == 1 ? tuple.getExpressions().get( 0 ) : listExpression
			);
			separator = negated ? " and " : " or ";
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	/// Renders the pattern operand of a like predicate that emulates an equality comparison,
	/// escaping the backslash, which is used as escape character, and all other `specialCharacters`
	/// by prefixing them with a backslash, so that the pattern matches only the exact value.
	/// Also renders the `escape` clause.
	///
	/// @param pattern the value to compare against
	/// @param replaceFunction the name of the function that replaces all occurrences of a substring
	/// @param specialCharacters the characters, other than the backslash, with a special meaning in like patterns
	@SPI(USE)
	protected void renderEscapedLikeEqualityPattern(
			Expression pattern,
			String replaceFunction,
			String specialCharacters) {
		final var sb = new StringBuilder();
		for ( int i = 0; i < specialCharacters.length() + 1; i++ ) {
			sb.append( replaceFunction ).append( '(' );
		}
		appendSql( sb.toString() );
		pattern.accept( this );
		appendSql( ",'\\','\\\\')" );
		for ( int i = 0; i < specialCharacters.length(); i++ ) {
			final char c = specialCharacters.charAt( i );
			appendSql( ",'" + c + "','\\" + c + "')" );
		}
		appendSql( " escape '\\'" );
	}

	protected void renderBackslashEscapedLikePattern(
			Expression pattern,
			Expression escapeCharacter,
			boolean noBackslashEscapes) {
		// Check if escapeCharacter was explicitly set and do nothing in that case
		// Note: this does not cover cases where it's set via parameter binding
		boolean isExplicitEscape = false;
		if ( escapeCharacter instanceof Literal literal ) {
			final Object literalValue = literal.getLiteralValue();
			isExplicitEscape = literalValue != null && !literalValue.toString().equals( "" );
		}
		if ( isExplicitEscape ) {
			pattern.accept( this );
		}
		else {
			// Since escape with empty or null character is ignored we need
			// four backslashes to render a single one in a like pattern
			if ( pattern instanceof Literal literal ) {
				final Object literalValue = literal.getLiteralValue();
				if ( literalValue == null ) {
					pattern.accept( this );
				}
				else {
					appendBackslashEscapedLikeLiteral( this, literalValue.toString(), noBackslashEscapes );
				}
			}
			else {
				// replace(<pattern>,'\\','\\\\')
				appendSql( "replace" );
				appendSql( OPEN_PARENTHESIS );
				pattern.accept( this );
				if ( noBackslashEscapes ) {
					appendSql( ",'\\','\\\\'" );
				}
				else {
					appendSql( ",'\\\\','\\\\\\\\'" );
				}
				appendSql( CLOSE_PARENTHESIS );
			}
		}
	}

	protected void appendBackslashEscapedLikeLiteral(SqlAppender appender, String literal, boolean noBackslashEscapes) {
		appender.appendSql( '\'' );
		for ( int i = 0; i < literal.length(); i++ ) {
			final char c = literal.charAt( i );
			switch ( c ) {
				case '\'':
					appender.appendSql( '\'' );
					break;
				case '\\':
					if ( noBackslashEscapes ) {
						appender.appendSql( '\\' );
					}
					else {
						appender.appendSql( "\\\\\\" );
					}
					break;
			}
			appender.appendSql( c );
		}
		appender.appendSql( '\'' );
	}

	@Override
	public final void visitNegatedPredicate(NegatedPredicate negatedPredicate) {
		renderNegatedPredicate( negatedPredicate );
	}

	protected void renderNegatedPredicate(NegatedPredicate negatedPredicate) {
		if ( !negatedPredicate.isEmpty() ) {
			appendSql( "not(" );
			negatedPredicate.getPredicate().accept( this );
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	@Override
	public final void visitNullnessPredicate(NullnessPredicate nullnessPredicate) {
		renderNullnessPredicate( nullnessPredicate );
	}

	protected void renderNullnessPredicate(NullnessPredicate nullnessPredicate) {
		final var expression = nullnessPredicate.getExpression();
		final String predicateValue = nullnessPredicate.isNegated() ? " is not null" : " is null";
		final SqlTuple tuple;
		if ( ( tuple = getSqlTuple( expression ) ) != null ) {
			String separator = NO_SEPARATOR;
			// HQL has different semantics for the not null check on embedded attribute mappings
			// as the embeddable is not considered as null, if at least one sub-part is not null
			if ( nullnessPredicate.isNegated()
					&& expression.getExpressionType() instanceof AttributeMapping ) {
				appendSql( '(' );
				for ( var exp : tuple.getExpressions() ) {
					appendSql( separator );
					exp.accept( this );
					appendSql( predicateValue );
					separator = " or ";
				}
				appendSql( ')' );
			}
			// For the is null check, and also for tuples in SQL in general,
			// the semantics is that all sub-parts must match the predicate
			else {
				for ( var exp : tuple.getExpressions() ) {
					appendSql( separator );
					exp.accept( this );
					appendSql( predicateValue );
					separator = " and ";
				}
			}
			return;
		}
		if ( opaqueTransformer( expression ) != null ) {
			expression.getColumnReference().withoutValueTransformer().accept( this );
		}
		else {
			expression.accept( this );
		}
		appendSql( predicateValue );
	}

	@Override
	public final void visitThruthnessPredicate(ThruthnessPredicate thruthnessPredicate) {
		renderThruthnessPredicate( thruthnessPredicate );
	}

	protected void renderThruthnessPredicate(ThruthnessPredicate thruthnessPredicate) {
		if ( dialect.getPredicateSupport().supports( TRUTHNESS ) ) {
			thruthnessPredicate.getExpression().accept( this );
			appendSql(" is ");
			if ( thruthnessPredicate.isNegated() ) {
				appendSql("not ");
			}
			appendSql( thruthnessPredicate.getBooleanValue() );
		}
		else {
			String literalTrue = dialect.getLiteralSupport().toBooleanValueString(true);
			String literalFalse = dialect.getLiteralSupport().toBooleanValueString(false);
			appendSql("(case ");
			thruthnessPredicate.getExpression().accept(this);
			appendSql(" when ");
			appendSql(thruthnessPredicate.getBooleanValue() ? literalTrue : literalFalse);
			appendSql(" then ");
			appendSql(thruthnessPredicate.isNegated()? literalFalse : literalTrue);
			appendSql(" when ");
			appendSql(thruthnessPredicate.getBooleanValue() ? literalFalse : literalTrue);
			appendSql(" then ");
			appendSql(thruthnessPredicate.isNegated()? literalTrue : literalFalse);
			appendSql(" else ");
			appendSql(thruthnessPredicate.isNegated()? literalTrue : literalFalse);
			appendSql(" end = ");
			appendSql(literalTrue);
			appendSql(")");
		}
	}

	@Override
	public final void visitRelationalPredicate(ComparisonPredicate comparisonPredicate) {
		final var operator = comparisonPredicate.getOperator();
		switch ( operator ) {
			case EQUAL, NOT_EQUAL, DISTINCT_FROM, NOT_DISTINCT_FROM -> {
				final var lhs = comparisonPredicate.getLeftHandExpression();
				final var rhs = comparisonPredicate.getRightHandExpression();
				if ( renderEqualityComparison( lhs, operator, rhs ) || renderEqualityComparison( rhs, operator, lhs ) ) {
					return;
				}
			}
		}
		renderRelationalPredicate( comparisonPredicate );
	}

	private boolean renderEqualityComparison(Expression operand, ComparisonOperator operator, Expression value) {
		final var equality = equalityComparison( operand );
		if ( equality == null || !isSingleValue( value ) ) {
			return false;
		}
		final var stored = operand.getColumnReference().withoutValueTransformer();
		final var other = equalityComparison( value );
		if ( other != null ) {
			if ( !equality.canCompareDirectlyWith( other ) ) {
				return false;
			}
			renderRelationalPredicate( new ComparisonPredicate(
					stored,
					operator,
					value.getColumnReference().withoutValueTransformer()
			) );
			return true;
		}
		final var column = equality.column( stored );
		final var values = equality.values( value );
		if ( values.size() == 1 ) {
			renderRelationalPredicate( new ComparisonPredicate( column, operator, values.get( 0 ) ) );
		}
		else {
			final boolean matchAny = operator == ComparisonOperator.EQUAL || operator == ComparisonOperator.NOT_DISTINCT_FROM;
			appendSql( '(' );
			for ( int i = 0; i < values.size(); i++ ) {
				if ( i > 0 ) {
					appendSql( matchAny ? " or " : " and " );
				}
				renderRelationalPredicate( new ComparisonPredicate( column, operator, values.get( i ) ) );
			}
			appendSql( ')' );
		}
		return true;
	}

	private @Nullable Equality equalityComparison(Expression operand) {
		// A mutation parameter also describes its column, but still needs to be bound.
		if ( operand instanceof JdbcParameter ) {
			return null;
		}
		final var column = operand.getColumnReference();
		// A column projected by a derived table is already transformed.
		return column == null || column.getValueTransformer() == null
				|| transformedColumnsQuery != null && transformedColumnsQuery.resolveColumn( column ) != null
				? null
				: column.getValueTransformer().getEqualityComparison();
	}

	private static boolean isSingleValue(Expression expression) {
		if ( expression instanceof SelectStatement || expression instanceof Any || expression instanceof Every ) {
			return false;
		}
		final var type = expression.getExpressionType();
		return type != null && type.getJdbcTypeCount() == 1
				&& !type.getSingleJdbcMapping().getJdbcType().isArray();
	}

	protected void renderRelationalPredicate(ComparisonPredicate comparisonPredicate) {
		// todo (6.0) : do we want to allow multi-valued parameters in a relational predicate?
		//		yes means we'd have to support dynamically converting this predicate into
		//		an IN predicate or an OR predicate
		//
		//		NOTE: JPA does not define support for multi-valued parameters here.
		//
		// If we decide to support that ^^  we should validate that *both* sides of the
		//		predicate are multi-valued parameters.  because...
		//		well... its stupid :)

		final SqlTuple lhsTuple;
		final SqlTuple rhsTuple;
		if ( ( lhsTuple = getSqlTuple( comparisonPredicate.getLeftHandExpression() ) ) != null ) {
			final var rhsExpression = comparisonPredicate.getRightHandExpression();
			final boolean all;
			final SelectStatement subquery;

			// Handle emulation of quantified comparison
			if ( rhsExpression instanceof SelectStatement selectStatement ) {
				subquery = selectStatement;
				all = true;
			}
			else if ( rhsExpression instanceof Every every ) {
				subquery = every.getSubquery();
				all = true;
			}
			else if ( rhsExpression instanceof Any any ) {
				subquery = any.getSubquery();
				all = false;
			}
			else {
				subquery = null;
				all = false;
			}

			final var operator = comparisonPredicate.getOperator();
			if ( lhsTuple.getExpressions().size() == 1 ) {
				// Special case for tuples with arity 1 as any DBMS supports scalar IN predicates
				if ( subquery == null && (rhsTuple = getSqlTuple(
						comparisonPredicate.getRightHandExpression() )) != null ) {
					renderComparison(
							lhsTuple.getExpressions().get( 0 ),
							operator,
							rhsTuple.getExpressions().get( 0 )
					);
				}
				else {
					renderComparison( lhsTuple.getExpressions().get( 0 ), operator, rhsExpression );
				}
			}
			else if ( subquery != null && !dialect.getRowValueSupport().supports( QUANTIFIED_COMPARISON ) ) {
				// For quantified relational comparisons, we can do an optimized emulation
				if ( !needsTupleComparisonEmulation( operator ) && all ) {
					switch ( operator ) {
						case LESS_THAN:
						case LESS_THAN_OR_EQUAL:
						case GREATER_THAN:
						case GREATER_THAN_OR_EQUAL: {
							emulateQuantifiedTupleSubQueryPredicate(
									comparisonPredicate,
									subquery,
									lhsTuple,
									operator
							);
							return;
						}
						case NOT_EQUAL:
						case EQUAL:
						case DISTINCT_FROM:
						case NOT_DISTINCT_FROM: {
							// For this special case, we can rely on scalar subquery handling,
							// given that the subquery fetches only one row
							if ( isFetchFirstRowOnly( subquery.getQueryPart() ) ) {
								renderComparison( lhsTuple, operator, subquery );
								return;
							}
						}
					}
				}
				emulateSubQueryRelationalRestrictionPredicate(
						comparisonPredicate,
						all,
						subquery,
						lhsTuple,
						this::renderSelectTupleComparison,
						all ? operator.negated() : operator
				);
			}
			else if ( needsTupleComparisonEmulation( operator ) ) {
				rhsTuple = getSqlTuple( rhsExpression );
				assert rhsTuple != null;
				// If the DB supports tuples in the IN list predicate, use that syntax as it's more concise
				if ( ( operator == ComparisonOperator.EQUAL || operator == ComparisonOperator.NOT_EQUAL )
						&& dialect.getRowValueSupport().supports( IN_LIST ) ) {
					comparisonPredicate.getLeftHandExpression().accept( this );
					if ( operator == ComparisonOperator.NOT_EQUAL ) {
						appendSql( " not" );
					}
					appendSql( " in (" );
					rhsTuple.accept( this );
					appendSql( CLOSE_PARENTHESIS );
				}
				else {
					emulateTupleComparison(
							lhsTuple.getExpressions(),
							rhsTuple.getExpressions(),
							operator,
							true
					);
				}
			}
			else {
				renderComparison( comparisonPredicate.getLeftHandExpression(), operator, rhsExpression );
			}
		}
		else if ( ( rhsTuple = getSqlTuple( comparisonPredicate.getRightHandExpression() ) ) != null ) {
			final var lhsExpression = comparisonPredicate.getLeftHandExpression();

			if ( lhsExpression instanceof SqlTupleContainer
					|| lhsExpression instanceof SelectStatement selectStatement
							&& selectStatement.getQueryPart() instanceof QueryGroup ) {
				if ( rhsTuple.getExpressions().size() == 1 ) {
					// Special case for tuples with arity 1 as any DBMS supports scalar IN predicates
					renderComparison(
							lhsExpression,
							comparisonPredicate.getOperator(),
							rhsTuple.getExpressions().get( 0 )
					);
				}
				else if ( !needsTupleComparisonEmulation( comparisonPredicate.getOperator() ) ) {
					renderComparison(
							lhsExpression,
							comparisonPredicate.getOperator(),
							comparisonPredicate.getRightHandExpression()
					);
				}
				else {
					emulateSubQueryRelationalRestrictionPredicate(
							comparisonPredicate,
							false,
							(SelectStatement) lhsExpression,
							rhsTuple,
							this::renderSelectTupleComparison,
							// Since we switch the order of operands, we have to invert the operator
							comparisonPredicate.getOperator().invert()
					);
				}
			}
			else {
				throw new IllegalStateException(
						"Unsupported tuple comparison combination. LHS is neither a tuple nor a tuple subquery but RHS is a tuple: " + comparisonPredicate );
			}
		}
		else {
			renderComparison(
					comparisonPredicate.getLeftHandExpression(),
					comparisonPredicate.getOperator(),
					comparisonPredicate.getRightHandExpression()
			);
		}
	}

	private boolean needsTupleComparisonEmulation(ComparisonOperator operator) {
		if ( !dialect.getRowValueSupport().supports( EQUALITY_COMPARISON ) ) {
			return true;
		}
		return switch (operator) {
			case LESS_THAN, LESS_THAN_OR_EQUAL, GREATER_THAN, GREATER_THAN_OR_EQUAL ->
					!dialect.getRowValueSupport().supports( ORDERING_COMPARISON );
			case DISTINCT_FROM, NOT_DISTINCT_FROM ->
					!dialect.getRowValueSupport().supports( DISTINCTNESS_COMPARISON )
							|| !dialect.getPredicateSupport().supports( DISTINCT_FROM );
			default -> false;
		};
	}

	/// The reusable single-row table expression supplied by the Dialect.
	protected String getSingleRowTableExpression() {
		return dialect.getSingleRowTableSupport().getTableExpression();
	}

	/// The complete optional `from` fragment for an otherwise table-less select.
	protected String getSelectOnlyFromClause() {
		return dialect.getSingleRowTableSupport().getSelectOnlyFromClause();
	}

	protected enum LockStrategy {
		CLAUSE,
		FOLLOW_ON,
		NONE
	}

	private T translateTableMutation(TableMutation<?> mutation) {
		mutation.accept( this );
		final var sql = getSql();
		final var operation = mutation.createMutationOperation( sql, parameterBinders );
		if ( insertSelectSourceStart != 0 && operation instanceof JdbcInsertMutation insert ) {
			// TableInsertSelect copies may affect zero or many rows per key. They
			// need no individual row counts. Each arm restricts a source key by
			// equality, so binding a null key for an unused arm selects no rows.
			final var additionalSource = " union all " + sql.substring( insertSelectSourceStart );
			//noinspection unchecked
			return (T) new JdbcInsertMutation( insert, size -> sql + additionalSource.repeat( size - 1 ) );
		}
		//noinspection unchecked
		return (T) operation;
	}

	@Override
	public final void visitStandardTableInsert(TableInsertStandard tableInsert) {
		clauseStack.push( Clause.INSERT );
		try {
			if ( tableInsert.getNumberOfReturningColumns() > 0
					&& renderLegacyReturningInsert( tableInsert ) ) {
				return;
			}
			renderReturningMutation(
					MutationKind.INSERT,
					ReturningMutationSource.MODEL,
					tableInsert.getReturningColumns(),
					() -> renderStandardTableInsert( tableInsert )
			);
		}
		finally {
			clauseStack.pop();
		}
	}

	/// Temporary escape hatch for the legacy H2 identity-returning path, which
	/// renders an additional statement and cannot be expressed as a single
	/// returning plan.
	///
	/// @return `true` if this method rendered the complete insert
	@SPI(IMPLEMENT)
	protected boolean renderLegacyReturningInsert(TableInsertStandard tableInsert) {
		return false;
	}

	@SPI(IMPLEMENT)
	protected void renderStandardTableInsert(TableInsertStandard tableInsert) {
		if ( tableInsert instanceof OptionalTableInsert ) {
			throw new IllegalQueryOperationException( "Optional table insert is not supported" );
		}
		renderInsertInto( tableInsert );
	}

	protected void renderInsertInto(TableInsertStandard tableInsert) {
		applySqlComment( tableInsert.getMutationComment() );

		if ( tableInsert.getNumberOfValueBindings() == 0 ) {
			renderInsertIntoNoColumns( tableInsert );
			return;
		}

		renderIntoIntoAndTable( tableInsert );

		tableInsert.forEachValueBinding( (columnPosition, columnValueBinding) -> {
			if ( columnPosition == 0 ) {
				sqlBuffer.append( '(' );
			}
			else {
				sqlBuffer.append( ',' );
			}
			sqlBuffer.append( columnValueBinding.getColumnReference().getColumnExpression() );
		} );

		if ( tableInsert.getSourceSelect() != null ) {
			appendSql( ") " );
			tableInsert.getSourceSelect().accept( this );
			return;
		}

		final boolean selectSource = tableInsert.hasValueSubquery()
				&& !dialect.getSubquerySupport().supports( SubquerySupport.Feature.INSERT_VALUES );
		withClause( selectSource ? Clause.SELECT : Clause.VALUES, () -> {
			sqlBuffer.append( selectSource ? ") select " : ") values (" );

			tableInsert.forEachValueBinding( (columnPosition, columnValueBinding) -> {
				if ( columnPosition > 0 ) {
					sqlBuffer.append( ',' );
				}
				renderDirectColumnValue( columnValueBinding.getValueExpression() );
			} );
		} );

		sqlBuffer.append( selectSource ? getSelectOnlyFromClause() : ")" );
	}

	/**
	 * Renders the {@code insert into <table name>} portion of an insert
	 */
	protected void renderIntoIntoAndTable(TableInsertStandard tableInsert) {
		sqlBuffer.append( "insert into " );

		appendSql( tableInsert.getMutatingTable().getTableName() );
		registerAffectedTable( tableInsert.getMutatingTable().getTableName() );

		sqlBuffer.append( ' ' );
	}

	/// Render a complete `insert into` statement for an insert with no column
	/// value bindings.
	///
	/// Override this method when the database uses syntax other than the generic
	/// `values ( )` form. Call [#renderIntoIntoAndTable] when the standard table
	/// rendering and affected-table registration are appropriate, then append the
	/// database-specific no-column syntax. If the database cannot express this
	/// operation, throw a [org.hibernate.MappingException] which identifies the
	/// affected table and Dialect.
	///
	/// @param tableInsert the supported model insert to render
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderInsertIntoNoColumns(TableInsertStandard tableInsert) {
		renderIntoIntoAndTable( tableInsert );
		sqlBuffer.append( "values ( )" );
	}

	@Override
	public final void visitCustomTableInsert(TableInsertCustomSql tableInsert) {
		renderCustomTableInsert( tableInsert );
	}

	protected void renderCustomTableInsert(TableInsertCustomSql tableInsert) {
		assert sqlBuffer.toString().isEmpty();
		sqlBuffer.append( tableInsert.getCustomSql() );

		tableInsert.forEachParameter( this::addParameterBinder );
	}

	/// Renders `insert into target (...) select ... from source where ...`,
	/// copying a row of the source table to the target table.
	///
	/// If the source row is optional, the select reads the key from an anchor
	/// table, to which the source table is outer joined.
	///
	/// If the source table holds several rows with the key, the select reads the
	/// last of them, which is the row with no later row. The later row is found
	/// by an outer join and not by a subquery, since the source table may be the
	/// target table, which some databases do not allow a subquery to read.
	///
	/// A parameter in the select list is rendered as this dialect renders any
	/// parameter which is a select item, since some databases do not infer the
	/// type of a parameter in that position.
	@Override
	public final void visitTableInsertSelect(TableInsertSelect tableInsert) {
		withClause( Clause.INSERT, () -> renderTableInsertSelect( tableInsert ) );
	}

	/// Render a row-copy insert within the INSERT scope established by
	/// [#visitTableInsertSelect(TableInsertSelect)]. Delegating to `super` retains
	/// the standard select-list and restriction scopes and parameter rendering.
	protected void renderTableInsertSelect(TableInsertSelect tableInsert) {
		renderTableInsertSelectStandard( tableInsert );
	}

	private void renderTableInsertSelectStandard(TableInsertSelect tableInsert) {
		final String rowOrderColumn = tableInsert.getRowOrderColumn();
		final String openRowColumn = tableInsert.getOpenRowColumn();
		final String sourceQualifier =
				tableInsert.getAnchorTableName() == null && rowOrderColumn == null && openRowColumn == null
						? ""
						: "s.";
		final var keyRestrictions = tableInsert.getKeyRestrictions();
		final var copiedColumns = tableInsert.getCopiedColumns();
		final var valueBindings = tableInsert.getValueBindings();

		applySqlComment( tableInsert.getMutationComment() );

		final String targetTableName = tableInsert.getMutatingTable().getTableName();
		appendSql( "insert into " );
		appendSql( targetTableName );
		registerAffectedTable( targetTableName );

		appendSql( ' ' );
		char separator = '(';
		for ( var restriction : keyRestrictions ) {
			appendSql( separator );
			appendSql( restriction.getColumnReference().getColumnExpression() );
			separator = ',';
		}
		for ( String column : copiedColumns ) {
			appendSql( separator );
			appendSql( column );
			separator = ',';
		}
		for ( var binding : valueBindings ) {
			appendSql( separator );
			appendSql( binding.getColumnReference().getColumnExpression() );
			separator = ',';
		}

		appendSql( ") " );
		if ( !dialect.supports( InsertSelectExecution.BATCH ) ) {
			insertSelectSourceStart = sqlBuffer.length();
		}
		appendSql( "select " );
		clauseStack.push( Clause.SELECT );
		try {
			String selectSeparator = "";
			for ( int i = 0; i < keyRestrictions.size(); i++ ) {
				appendSql( selectSeparator );
				appendSql( keyColumn( tableInsert, i ) );
				selectSeparator = ",";
			}
			for ( String column : copiedColumns ) {
				appendSql( selectSeparator );
				appendSql( sourceQualifier );
				appendSql( column );
				selectSeparator = ",";
			}
			for ( var binding : valueBindings ) {
				appendSql( selectSeparator );
				final var value = binding.getValueExpression();
				if ( value instanceof ColumnValueParameter ) {
					renderSelectExpression( value );
				}
				else {
					value.accept( this );
				}
				selectSeparator = ",";
			}
		}
		finally {
			clauseStack.pop();
		}

		appendSql( " from " );
		renderCopiedRowSource( tableInsert );

		clauseStack.push( Clause.WHERE );
		try {
			String restrictionSeparator = " where ";
			for ( int i = 0; i < keyRestrictions.size(); i++ ) {
				appendSql( restrictionSeparator );
				renderCopiedKeyRestriction( tableInsert, i );
				restrictionSeparator = " and ";
			}
			if ( rowOrderColumn != null ) {
				// no later row
				appendSql( " and n." );
				appendSql( rowOrderColumn );
				appendSql( " is null" );
			}
			else if ( openRowColumn != null ) {
				final String sourceRestriction = tableInsert.getSourceRestriction();
				if ( sourceRestriction != null ) {
					appendSql( " and (" );
					appendSql( sourceRestriction );
					appendSql( ')' );
				}
				// no open row with the key and identity
				appendSql( " and n." );
				appendSql( keyRestrictions.get( 0 ).getColumnReference().getColumnExpression() );
				appendSql( " is null" );
			}
		}
		finally {
			clauseStack.pop();
		}
	}

	/// The table holding the copied row, outer joined to its anchor table if it
	/// has one, or to its own later rows if it holds several rows with the key,
	/// or to the open rows of the mutating table if only the rows it lacks are
	/// copied.
	private void renderCopiedRowSource(TableInsertSelect tableInsert) {
		final String sourceTableName = tableInsert.getSourceTableName();
		final String anchorTableName = tableInsert.getAnchorTableName();
		final String rowOrderColumn = tableInsert.getRowOrderColumn();
		final var keyRestrictions = tableInsert.getKeyRestrictions();
		if ( anchorTableName != null ) {
			appendSql( anchorTableName );
			appendSql( " a left join " );
			appendSql( sourceTableName );
			appendSql( " s" );
			String joinSeparator = " on ";
			for ( int i = 0; i < keyRestrictions.size(); i++ ) {
				appendSql( joinSeparator );
				appendSql( "s." );
				appendSql( keyRestrictions.get( i ).getColumnReference().getColumnExpression() );
				appendSql( '=' );
				appendSql( keyColumn( tableInsert, i ) );
				joinSeparator = " and ";
			}
		}
		else if ( rowOrderColumn != null ) {
			appendSql( sourceTableName );
			appendSql( " s left join " );
			appendSql( sourceTableName );
			appendSql( " n on " );
			for ( int i = 0; i < keyRestrictions.size(); i++ ) {
				appendSql( "n." );
				appendSql( keyRestrictions.get( i ).getColumnReference().getColumnExpression() );
				appendSql( '=' );
				appendSql( keyColumn( tableInsert, i ) );
				appendSql( " and " );
			}
			appendSql( "n." );
			appendSql( rowOrderColumn );
			appendSql( ">s." );
			appendSql( rowOrderColumn );
		}
		else if ( tableInsert.getOpenRowColumn() != null ) {
			appendSql( sourceTableName );
			appendSql( " s left join " );
			appendSql( tableInsert.getMutatingTable().getTableName() );
			appendSql( " n on " );
			for ( int i = 0; i < keyRestrictions.size(); i++ ) {
				appendSql( "n." );
				appendSql( keyRestrictions.get( i ).getColumnReference().getColumnExpression() );
				appendSql( '=' );
				appendSql( keyColumn( tableInsert, i ) );
				appendSql( " and " );
			}
			for ( String column : tableInsert.getRowIdentityColumns() ) {
				appendSql( "n." );
				appendSql( column );
				appendSql( "=s." );
				appendSql( column );
				appendSql( " and " );
			}
			appendSql( "n." );
			appendSql( tableInsert.getOpenRowColumn() );
			appendSql( " is null" );
		}
		else {
			appendSql( sourceTableName );
		}
	}

	/// The copy preserves stored keys, but the parameter is a domain identifier.
	private void renderCopiedKeyRestriction(TableInsertSelect tableInsert, int position) {
		final var binding = tableInsert.getKeyRestrictions().get( position );
		if ( tableInsert.getAnchorTableName() == null ) {
			final boolean qualified = tableInsert.getRowOrderColumn() != null || tableInsert.getOpenRowColumn() != null;
			renderKeyRestriction( binding, qualified ? "s" : null );
		}
		else {
			// A secondary table may use a different name for the key column.
			final var key = binding.getColumnReference();
			final var anchor = new ColumnReference(
					"a",
					tableInsert.getAnchorKeyColumns().get( position ),
					false,
					key.getValueTransformer(),
					key.getJdbcMapping()
			);
			renderKeyRestriction( anchor, "a", binding.getValueExpression() );
		}
	}

	/// The key column from which the select reads the key of the copied row.
	private static String keyColumn(TableInsertSelect tableInsert, int position) {
		if ( tableInsert.getAnchorTableName() != null ) {
			return "a." + tableInsert.getAnchorKeyColumns().get( position );
		}
		else {
			final String keyColumn =
					tableInsert.getKeyRestrictions().get( position ).getColumnReference().getColumnExpression();
			return tableInsert.getRowOrderColumn() == null && tableInsert.getOpenRowColumn() == null
					? keyColumn
					: "s." + keyColumn;
		}
	}

	@Override
	public final void visitStandardTableUpdate(TableUpdateStandard tableUpdate) {
		clauseStack.push( Clause.UPDATE );
		try {
			renderReturningMutation(
					MutationKind.UPDATE,
					ReturningMutationSource.MODEL,
					tableUpdate.getReturningColumns(),
					() -> {
						renderStandardTableUpdate( tableUpdate );
						if ( tableUpdate.getAdditionalRestriction() != null ) {
							appendSql( " and " );
							tableUpdate.getAdditionalRestriction().accept( this );
						}
					}
			);
		}
		finally {
			clauseStack.pop();
		}
	}

	@SPI(IMPLEMENT)
	protected void renderStandardTableUpdate(TableUpdateStandard tableUpdate) {
		visitTableUpdate( tableUpdate );
		if ( tableUpdate.getWhereFragment() != null ) {
			sqlBuffer.append( " and (" ).append( tableUpdate.getWhereFragment() ).append( ")" );
		}
	}

	@Override
	public final void visitOptionalTableUpdate(OptionalTableUpdate tableUpdate) {
		withClause( Clause.UPDATE, () -> renderOptionalTableUpdate( tableUpdate ) );
	}

	/// Render an optional table update.
	///
	/// [Clause#UPDATE] is current on entry. The default renders the standard
	/// update, without the returning handling of
	/// [#visitStandardTableUpdate(TableUpdateStandard)].
	protected void renderOptionalTableUpdate(OptionalTableUpdate tableUpdate) {
		visitTableUpdate( tableUpdate );
	}

	/// The alias to use for the target table and its columns in a model update.
	@SPI(IMPLEMENT)
	protected @Nullable String getTableUpdateAlias(String tableName) {
		return null;
	}

	private void visitTableUpdate(LogicalTableUpdate<? extends MutationOperation> tableUpdate) {
		applySqlComment( tableUpdate.getMutationComment() );

		final var tableName = tableUpdate.getMutatingTable().getTableName();
		final var alias = getTableUpdateAlias( tableName );
		sqlBuffer.append( "update " );
		appendSql( tableName );
		if ( alias != null ) {
			renderTableReferenceAlias( alias, TableReferenceAliasContext.UPDATE_TARGET );
		}
		registerAffectedTable( tableName );

		clauseStack.push( Clause.SET );
		try {
			sqlBuffer.append( " set" );
			tableUpdate.forEachValueBinding( (columnPosition, columnValueBinding) -> {
				if ( columnPosition == 0 ) {
					sqlBuffer.append( ' ' );
				}
				else {
					sqlBuffer.append( ',' );
				}
				columnValueBinding.getColumnReference().appendColumnForWrite( this, alias );
				sqlBuffer.append( '=' );
				renderDirectColumnValue( columnValueBinding.getValueExpression() );
			} );
		}
		finally {
			clauseStack.pop();
		}

		clauseStack.push( Clause.WHERE );
		try {
			sqlBuffer.append( " where" );
			tableUpdate.forEachKeyBinding( (position, columnValueBinding) -> {
				if ( position == 0 ) {
					sqlBuffer.append( ' ' );
				}
				else {
					sqlBuffer.append( " and " );
				}
				renderKeyRestriction( columnValueBinding, alias );
			} );

			if ( tableUpdate.getNumberOfOptimisticLockBindings() > 0 ) {
				tableUpdate.forEachOptimisticLockBinding( (position, columnValueBinding) -> {
					sqlBuffer.append( " and " );
					if ( renderTenantRestriction( columnValueBinding, alias ) ) {
						return;
					}
					renderColumnRead( columnValueBinding.getColumnReference(), alias );
					renderRestrictionValue( columnValueBinding );
				} );
			}

		}
		finally {
			clauseStack.pop();
		}
	}

	protected final void renderRestrictionValue(ColumnValueBinding binding) {
		if ( binding.isNull() ) {
			appendSql( " is null" );
		}
		else {
			appendSql( '=' );
			binding.getValueExpression().accept( this );
		}
	}

	// The merge source has already applied the write transformation.
	final void renderMergeKeyComparison(ColumnReference column) {
		final var equality = equalityComparison( column );
		final var key = equality != null && equality.canCompareDirectlyWith( equality )
				? column.withoutValueTransformer()
				: column;
		renderColumnRead( key, "t" );
		appendSql( '=' );
		renderColumnRead( key, "s" );
	}

	private void renderKeyRestriction(ColumnValueBinding binding, @Nullable String alias) {
		final var column = alias == null
				? binding.getColumnReference()
				: new ColumnReference( alias, binding.getSelectableMapping() );
		renderKeyRestriction( column, alias, binding.getValueExpression() );
	}

	private void renderKeyRestriction(ColumnReference column, @Nullable String alias, Expression value) {
		if ( !renderEqualityComparison( column, ComparisonOperator.EQUAL, value ) ) {
			renderColumnRead( column, alias );
			appendSql( '=' );
			value.accept( this );
		}
	}

	/// Renders the value read from the given column, qualified by the given
	/// qualifier, applying any [value transformer][ColumnReference#getValueTransformer].
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	protected final void renderColumnRead(ColumnReference column, @Nullable String qualifier) {
		final var transformer = column.getValueTransformer();
		if ( transformer instanceof OpaqueColumnValueTransformer opaque ) {
			throw new SemanticException( "Cannot use " + opaque.getValueDescription() + " in a SQL expression" );
		}
		if ( transformer instanceof SqlColumnValueTransformer sql ) {
			sql.read( column.withoutValueTransformer( qualifier ) ).accept( this );
		}
		else {
			column.appendColumnExpression( this, qualifier );
		}
	}

	/**
	 * Render an equality restriction whose null parameter denotes a root tenant.
	 * Qualify both references when a merge exposes source and target columns.
	 */
	@Incubating(since = "8.0")
	@SPI(IMPLEMENT)
	protected boolean renderTenantRestriction(ColumnValueBinding binding, String qualifier) {
		if ( binding instanceof TenantIdColumnValueBinding ) {
			renderColumnRead( binding.getColumnReference(), qualifier );
			appendSql( "=coalesce(" );
			binding.getValueExpression().accept( this );
			appendSql( ',' );
			renderColumnRead( binding.getColumnReference(), qualifier );
			appendSql( ')' );
			return true;
		}
		return false;
	}

	protected void applySqlComment(String comment) {
		if ( sessionFactory.getSessionFactoryOptions().isCommentsEnabled() ) {
			if ( comment != null ) {
				appendSql( "/* " );
				appendSql( org.hibernate.sql.spi.SqlComments.escape( comment ) );
				appendSql( " */" );
			}
		}
	}

	@Override
	public final void visitCustomTableUpdate(TableUpdateCustomSql tableUpdate) {
		renderCustomTableUpdate( tableUpdate );
	}

	protected void renderCustomTableUpdate(TableUpdateCustomSql tableUpdate) {
		assert sqlBuffer.toString().isEmpty();
		sqlBuffer.append( tableUpdate.getCustomSql() );

		tableUpdate.forEachParameter( this::addParameterBinder );
	}

	@Override
	public final void visitStandardTableDelete(TableDeleteStandard tableDelete) {
		renderReturningMutation(
				MutationKind.DELETE,
				ReturningMutationSource.MODEL,
				List.of(),
				() -> withClause( Clause.DELETE, () -> renderStandardTableDelete( tableDelete ) )
		);
	}

	/// Renders a borrowed standard model-delete body inside DELETE, inheriting
	/// caller statement/query-part and parameter mode without a synthetic query
	/// part. Own comment, target and restrictions; returning orchestration stays
	/// outside DELETE. Override grammar or call `super` once, preserving binders,
	/// tenant/optimistic-lock semantics and affected-table registration.
	///
	/// @since 8.0
	@SPI(IMPLEMENT)
	protected void renderStandardTableDelete(TableDeleteStandard tableDelete) {
		renderStandardTableDeleteTarget( tableDelete );
		renderStandardTableDeleteRestrictions( tableDelete );
	}

	/// Renders the comment and delete target, and registers its affected table.
	/// Inherits DELETE; emits no restrictions. The argument is borrowed.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderStandardTableDeleteTarget(TableDeleteStandard tableDelete) {
		applySqlComment( tableDelete.getMutationComment() );

		sqlBuffer.append( "delete from " );
		appendSql( tableDelete.getMutatingTable().getTableName() );
		registerAffectedTable( tableDelete.getMutatingTable().getTableName() );
	}

	/// Renders the complete standard model-delete restrictions inside WHERE,
	/// preserving key/optimistic-lock binder order, null handling, tenant
	/// customization and where-fragment grouping. Does not consume the query
	/// additional-predicate collector. The argument is borrowed.
	///
	/// @since 8.0
	@SPI(USE)
	protected final void renderStandardTableDeleteRestrictions(TableDeleteStandard tableDelete) {
		withClause( Clause.WHERE, () -> renderStandardTableDeleteRestrictionsBody( tableDelete ) );
	}

	private void renderStandardTableDeleteRestrictionsBody(TableDeleteStandard tableDelete) {
		sqlBuffer.append( " where " );

		tableDelete.forEachKeyBinding( (columnPosition, columnValueBinding) -> {
			renderKeyRestriction( columnValueBinding, null );

			if ( columnPosition < tableDelete.getNumberOfKeyBindings() - 1 ) {
				sqlBuffer.append( " and " );
			}
		} );

		if ( tableDelete.getNumberOfOptimisticLockBindings() > 0 ) {
			sqlBuffer.append( " and " );

			tableDelete.forEachOptimisticLockBinding( (columnPosition, columnValueBinding) -> {
				if ( renderTenantRestriction( columnValueBinding, null ) ) {
					if ( columnPosition < tableDelete.getNumberOfOptimisticLockBindings() - 1 ) {
						sqlBuffer.append( " and " );
					}
					return;
				}
				renderColumnRead( columnValueBinding.getColumnReference(), null );
				renderRestrictionValue( columnValueBinding );

				if ( columnPosition < tableDelete.getNumberOfOptimisticLockBindings() - 1 ) {
					sqlBuffer.append( " and " );
				}
			} );
		}

		if ( tableDelete.getWhereFragment() != null ) {
			sqlBuffer.append( " and (" ).append( tableDelete.getWhereFragment() ).append( ")" );
		}
	}

	@Override
	public final void visitCustomTableDelete(TableDeleteCustomSql tableDelete) {
		renderCustomTableDelete( tableDelete );
	}

	protected void renderCustomTableDelete(TableDeleteCustomSql tableDelete) {
		assert sqlBuffer.toString().isEmpty();
		sqlBuffer.append( tableDelete.getCustomSql() );

		tableDelete.forEachParameter( this::addParameterBinder );
	}
}
