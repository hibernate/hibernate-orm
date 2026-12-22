package org.hibernate.orm.test.sql.ast;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.lock.spi.LockingClauseStrategy;
import org.hibernate.dialect.sql.ast.internal.OracleSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.AbstractSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.ChangeTableKind;
import org.hibernate.dialect.sql.ast.spi.DerivedColumnAliasing;
import org.hibernate.dialect.sql.ast.spi.DerivedTableKind;
import org.hibernate.dialect.sql.ast.spi.DerivedTableRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.DerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.LateralReferenceStyle;
import org.hibernate.dialect.sql.ast.spi.QueryMutationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SelectItemReferenceStrategy;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingRequest;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.dialect.sql.ast.spi.StandardInsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardQueryMutationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.TableReferenceAliasContext;
import org.hibernate.dialect.sql.ast.spi.UpdateRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.ValuesTableRenderingStyle;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityRowIdMapping;
import org.hibernate.metamodel.mapping.internal.MutableSelectableMapping;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TableDeleteStandard;
import org.hibernate.sql.ast.spi.model.TableUpdateStandard;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.SetReturningFunctionType;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.ParameterizedSqlExpression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.from.ValuesTableGroup;
import org.hibernate.sql.ast.spi.query.from.ValuesTableReference;
import org.hibernate.sql.ast.spi.query.insert.ConflictClause;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.internal.JdbcSelectWithActions;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/// Provider-facing grammar hooks, borrowed predicates and failure scope ownership.
///
/// @author Steve Ebersole
class SqlAstTranslatorHookTests {
	private static final TypeConfiguration TYPES = new TypeConfiguration();

	@Test
	void hookAndUtilitySignaturesHaveTheirContractualVisibilityAndFinality() throws Exception {
		assertHook( "renderInsertStatement", InsertSelectStatement.class, InsertConflictRenderingPlan.class );
		assertHook( "renderStandardTableDelete", TableDeleteStandard.class );
		assertHook( "renderQueryPartTableReference", QueryPartTableReference.class, DerivedTableRenderingPlan.QueryPart.class );
		assertHook( "renderValuesTableReference", ValuesTableReference.class, DerivedTableRenderingPlan.Values.class );
		assertHook( "renderNamedSetReturningFunction", String.class, List.class, SqlAstNodeRenderingMode.class,
				SetReturningFunctionRenderingRequest.class, SetReturningFunctionRenderingPlan.class, String.class );
		assertHook( "renderReturningClause", List.class );
		assertHook( "renderWhereClause", Predicate.class, Predicate.class );
		assertUtility( "renderReturningColumnList", List.class );
		assertUtility( "determineRootTableGroupLockMode", TableGroup.class );
		assertUtility( "renderInsertTarget", InsertSelectStatement.class );
		assertUtility( "renderInsertSource", InsertSelectStatement.class, InsertConflictRenderingPlan.class );
		assertUtility( "renderConflictClause", InsertSelectStatement.class, InsertConflictRenderingPlan.class );
		assertUtility( "renderStandardTableDeleteTarget", TableDeleteStandard.class );
		assertUtility( "renderStandardTableDeleteRestrictions", TableDeleteStandard.class );
		assertUtility( "renderSimpleNamedFunction", String.class, List.class, SqlAstNodeRenderingMode.class );
		assertUtility( "hasWhere", Predicate.class );
	}

	private static void assertHook(String name, Class<?>... types) throws Exception {
		final int modifiers = AbstractSqlAstTranslator.class.getDeclaredMethod( name, types ).getModifiers();
		assertThat( Modifier.isProtected( modifiers ) ).as( name ).isTrue();
		assertThat( Modifier.isFinal( modifiers ) ).as( name ).isFalse();
	}

	private static void assertUtility(String name, Class<?>... types) throws Exception {
		final int modifiers = AbstractSqlAstTranslator.class.getDeclaredMethod( name, types ).getModifiers();
		assertThat( Modifier.isProtected( modifiers ) && Modifier.isFinal( modifiers ) ).as( name ).isTrue();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void insertAndReturningHooksSupportDecorationAndReplacement(boolean replace) {
		final var statement = insert( true );
		final var translator = mutation( statement );
		translator.replace = replace;
		translator.visitInsertStatement( statement );
		assertThat( translator.events ).containsExactly( "insert:null", "returning:null" );
		assertThat( translator.sql() ).isEqualTo( "/*insert*/insert into work_item(id) values (1)"
				+ (replace ? " yield id,version" : " returning id,version") );
		assertThat( translator.getAffectedTableNames() ).containsExactly( "work_item" );
		assertThat( translator.currentStatementInInsert ).isSameAs( statement );
		assertThat( translator.getCurrentClause() ).isNull();
		assertThat( translator.returningColumns ).containsExactlyElementsOf( statement.getReturningColumns() );
		assertThatExceptionOfType( UnsupportedOperationException.class )
				.isThrownBy( () -> translator.returningColumns.clear() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void singleRowInsertPreservesValuesForOracleGeneratedKeys() {
		final var dialect = new OracleDialect( DatabaseVersion.make( 19 ) );
		final var statement = insert( false );
		final var subquery = new QuerySpec( false );
		subquery.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, literal( 1 ) ) );
		statement.setValuesList( List.of( new Values( List.of( new SelectStatement( subquery ) ) ) ) );
		final var translator = new OracleSqlAstTranslator<JdbcOperationQueryMutation>(
				new SqlAstTranslationRequest.QueryMutation( factory( dialect ), statement )
		);
		final var operation = translator.translate( null, new QueryOptionsImpl() );
		assertThat( operation.getSqlString() ).isEqualTo( "insert into work_item(id) values ((select 1 from dual))" );
	}

	@Test
	void replacingInsertCannotBypassInvalidConflictValidation() {
		final var statement = insert( false );
		statement.setConflictClause( new ConflictClause( null, List.of(), List.of(), null ) );
		final var translator = mutation( statement );
		translator.replace = true;
		translator.conflictSupport = request -> new InsertConflictRenderingPlan.None();
		assertThatThrownBy( () -> translator.visitInsertStatement( statement ) )
				.isInstanceOf( IllegalQueryOperationException.class );
		assertThat( translator.events ).isEmpty();
		assertThat( translator.sql() ).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void returningHookIsNotCalledForNoneOrChangeTable(boolean changeTable) {
		final var statement = insert( changeTable );
		final var translator = mutation( statement );
		translator.returningSupport = request -> changeTable
				? new ReturningRenderingPlan.ChangeTable( ChangeTableKind.NEW )
				: new ReturningRenderingPlan.None();
		translator.visitInsertStatement( statement );
		assertThat( translator.events ).containsExactly( "insert:null" );
		assertThat( translator.sql() ).doesNotContain( " returning " );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void deleteHookOwnsBodyInsideFinalDeleteScope(boolean replace) {
		final var translator = select();
		translator.replace = replace;
		final var table = workItemTable();
		final var deletion = new TableDeleteStandard(
				table,
				null,
				null,
				List.of( binding( "id", literal( 1 ) ) ),
				List.of(
						binding( "version", literal( null ) ),
						binding( "status", literal( 2 ) ),
						binding( "tenant_id", literal( null ) )
				),
				List.of(),
				"active=1 or archived=1"
		);
		translator.visitStandardTableDelete( deletion );
		assertThat( translator.events ).containsExactly( "delete:DELETE" );
		assertThat( translator.sql() ).isEqualTo( "/*delete*/delete from work_item where id=1 and version is null"
				+ " and status=2 and tenant_id=7 and (active=1 or archived=1)" );
		assertThat( translator.getAffectedTableNames() ).containsExactly( "work_item" );
		assertThat( translator.getCurrentQueryPart() ).isNull();
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void derivedReferenceHooksSupportDecorationAndReplacement(boolean replace) {
		final var translator = select();
		translator.replace = replace;
		final var source = querySpec();
		translator.visitQueryPartTableReference( new QueryPartTableReference(
				new SelectStatement( source ), "d", List.of( "value" ), false, translator.getSessionFactory() ) );
		translator.visitValuesTableReference( new ValuesTableReference(
				List.of( new Values( List.of( literal( 2 ) ) ) ), "v", List.of( "value" ),
				translator.getSessionFactory() ) );
		assertThat( translator.events ).containsExactly( "query-part:null", "values:null" );
		assertThat( translator.sql() ).isEqualTo( replace
				? "/*query-part*/(select 1 value) d/*values*/(select 2 value) v"
				: "/*query-part*/(select 1) d(value)/*values*/(values (2)) v(value)" );
		assertThat( translator.getCurrentQueryPart() ).isNull();
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void functionHookReceivesIdentifierAndPreservesPerArgumentMode(boolean replace) {
		for (String identifier : new String[] { "f", null }) {
			final var translator = select();
			translator.replace = replace;
			final SqlAstNode argument = mock( SqlAstNode.class );
			doAnswer( invocation -> {
				assertThat( translator.mode() ).isEqualTo( SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS );
				translator.appendSql( "1" );
				return null;
			} ).when( argument ).accept( translator );
			translator.renderNamedSetReturningFunction( "series", List.of( argument ), tuple( false ),
					identifier, SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS );
			assertThat( translator.events ).containsExactly( "function:null" );
			assertThat( translator.identifier ).isEqualTo( identifier );
			assertThat( translator.sql() ).isEqualTo( "/*function*/series(1)" );
			assertThat( translator.mode() ).isEqualTo( SqlAstNodeRenderingMode.DEFAULT );
		}
	}

	@Test
	void functionPlanValidationCannotBeBypassedByReplacement() {
		final List<SetReturningFunctionRenderingPlan> plans = List.of(
				new SetReturningFunctionRenderingPlan.Native( SetReturningFunctionRenderingPlan.Native.Ordinality.NONE ),
				new SetReturningFunctionRenderingPlan.TableWrapped(),
				new SetReturningFunctionRenderingPlan.Unsupported() );
		for (var plan : plans) {
			final var translator = select();
			translator.replace = true;
			translator.functionSupport = request -> plan;
			assertThatThrownBy( () -> translator.renderNamedSetReturningFunction(
					"series", List.of(), tuple( true ), "f", SqlAstNodeRenderingMode.DEFAULT ) )
					.isInstanceOf( plan instanceof SetReturningFunctionRenderingPlan.Unsupported
							? UnsupportedOperationException.class : IllegalStateException.class );
			assertThat( translator.events ).isEmpty();
			assertThat( translator.sql() ).isEmpty();
		}
		final var translator = select();
		translator.functionSupport = request -> new SetReturningFunctionRenderingPlan.Native(
				SetReturningFunctionRenderingPlan.Native.Ordinality.WITH_ORDINALITY );
		assertThatThrownBy( () -> translator.renderNamedSetReturningFunction(
				"series", List.of(), tuple( false ), null, SqlAstNodeRenderingMode.DEFAULT ) )
				.isInstanceOf( IllegalStateException.class );
		assertThat( translator.events ).isEmpty();
		assertThat( translator.sql() ).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void whereSnapshotsRemainUnchangedIncludingSharedConjunctions(boolean replace) {
		for (boolean shared : new boolean[] { false, true }) {
			final var translator = select();
			translator.replace = replace;
			final var inner = new Junction( Junction.Nature.DISJUNCTION );
			inner.add( new SqlFragmentPredicate( "a=1 or b=2" ) );
			inner.add( new SqlFragmentPredicate( "c=3" ) );
			final var explicit = new Junction();
			explicit.add( inner );
			explicit.add( new SqlFragmentPredicate( "d=4" ) );
			final var additional = shared ? explicit : new Junction();
			if ( !shared ) {
				additional.add( new SqlFragmentPredicate( "e=5" ) );
			}
			final var explicitChildren = List.copyOf( explicit.getPredicates() );
			final var innerChildren = List.copyOf( inner.getPredicates() );
			final var additionalChildren = List.copyOf( additional.getPredicates() );
			translator.collect( additional );
			translator.where( explicit );
			assertThat( translator.explicit ).isSameAs( explicit );
			assertThat( translator.additional ).isSameAs( additional );
			assertThat( explicit.getPredicates() ).containsExactlyElementsOf( explicitChildren );
			assertThat( inner.getPredicates() ).containsExactlyElementsOf( innerChildren );
			assertThat( additional.getPredicates() ).containsExactlyElementsOf( additionalChildren );
			assertThat( explicit.getNature() ).isEqualTo( Junction.Nature.CONJUNCTION );
			assertThat( inner.getNature() ).isEqualTo( Junction.Nature.DISJUNCTION );
			assertThat( translator.sql() ).contains( ") and (" );
			assertThat( translator.hasRestrictions() ).isFalse();
		}
	}

	@Test
	void opaqueOrOperandsAreAlwaysParenthesized() {
		final var translator = select();
		translator.collect( new SqlFragmentPredicate( "c=3 or d=4" ) );
		translator.where( new SqlFragmentPredicate( "a=1 or b=2" ) );
		assertThat( translator.sql() ).isEqualTo( " where (a=1 or b=2) and (c=3 or d=4)" );
	}

	@Test
	void emptyWhereDoesNotInvokeProviderAndHasWhereDoesNotConsume() {
		final var translator = select();
		translator.collect( new Junction() );
		translator.where( new Junction() );
		assertThat( translator.events ).isEmpty();
		assertThat( translator.sql() ).isEmpty();
		translator.collect( new SqlFragmentPredicate( "a=1" ) );
		assertThat( translator.hasRestrictions() ).isTrue();
		assertThat( translator.hasRestrictions() ).isTrue();
		translator.where( null );
		assertThat( translator.sql() ).isEqualTo( " where a=1" );
	}

	@Test
	void sameCollectorAdditionsAreRejectedButNestedQuerySpecsAreIndependent() {
		final var translator = select();
		final Predicate explicit = mock( Predicate.class );
		doAnswer( invocation -> {
			translator.collect( null );
			translator.collect( new Junction() );
			assertThatExceptionOfType( IllegalStateException.class )
					.isThrownBy( () -> translator.collect( new SqlFragmentPredicate( "late=1" ) ) );
			final var nested = new SelectStatement( querySpec() );
			translator.visitSelectStatement( nested );
			translator.visitSelectStatement( nested );
			translator.visitSelectStatement( new SelectStatement( querySpec() ) );
			assertThatExceptionOfType( IllegalStateException.class )
					.isThrownBy( () -> translator.collect( new SqlFragmentPredicate( "still_late=1" ) ) );
			return null;
		} ).when( explicit ).accept( translator );
		translator.seedFromClause = true;
		translator.where( explicit );
		assertThat( translator.sql().split( "where nested=1", -1 ) ).hasSize( 4 );
		assertThat( translator.hasRestrictions() ).isFalse();
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@Test
	void failingWhereUnwindsScopeWithoutRestoringDetachedValue() {
		final var translator = select();
		final RuntimeException failure = new RuntimeException( "expected" );
		final Predicate explicit = mock( Predicate.class );
		doAnswer( invocation -> { throw failure; } ).when( explicit ).accept( translator );
		translator.collect( new SqlFragmentPredicate( "pending=1" ) );
		translator.withClause( Clause.SELECT, () -> {
			assertThatThrownBy( () -> translator.where( explicit ) ).isSameAs( failure );
			assertThat( translator.getCurrentClause() ).isEqualTo( Clause.SELECT );
			assertThat( translator.hasRestrictions() ).isFalse();
			// Probe scope restoration only; translation is not resumed after failure.
			translator.collect( new SqlFragmentPredicate( "after_failure=1" ) );
			assertThat( translator.hasRestrictions() ).isTrue();
		} );
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void mergeHelperRestoresScopesForTargetSourcePredicateAndAssignmentFailures(boolean throughInsert) {
		for (String location : List.of( "target", "source", "predicate", "assignment" )) {
			final var statement = insert( false );
			final var translator = mutation( statement );
			final RuntimeException failure = new RuntimeException( location );
			translator.failure = failure;
			translator.failureLocation = location;
			translator.conflictSupport = request -> new InsertConflictRenderingPlan.Merge( false );
			final var assignment = new Assignment( column( "id" ), literal( 2 ) );
			final Predicate predicate = mock( Predicate.class );
			doAnswer( invocation -> {
				if ( location.equals( "predicate" ) ) {
					throw failure;
				}
				translator.appendSql( "id=1" );
				return null;
			} ).when( predicate ).accept( translator );
			statement.setConflictClause( new ConflictClause( null, List.of( "id" ), List.of( assignment ), predicate ) );
			translator.withClause( Clause.SELECT, () -> {
				final var before = translator.currentStatement();
				assertThatThrownBy( () -> {
					if ( throughInsert ) {
						translator.visitInsertStatement( statement );
					}
					else {
						translator.merge( statement );
					}
				} ).isSameAs( failure );
				assertThat( translator.getCurrentClause() ).isEqualTo( Clause.SELECT );
				assertThat( translator.currentStatement() ).isSameAs( before );
				assertThat( translator.getCurrentQueryPart() ).isNull();
			} );
			assertThat( translator.getCurrentClause() ).isNull();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void mergePathKeepsItsSelectedTerminator(boolean terminate) {
		final var statement = insert( false );
		statement.setConflictClause( new ConflictClause( null, List.of( "id" ), List.of(), null ) );
		final var translator = mutation( statement );
		translator.conflictSupport = request -> new InsertConflictRenderingPlan.Merge( terminate );
		translator.visitInsertStatement( statement );
		assertThat( translator.sql() ).startsWith( "/*insert*/merge into work_item w using " )
				.contains( " on (w.id=excluded.id) when not matched then insert (id) values (excluded.id)" )
				.endsWith( terminate ? ");" : ")" );
		assertThat( translator.getCurrentClause() ).isNull();
		assertThat( translator.getAffectedTableNames() ).containsExactly( "work_item" );
	}

	@Test
	void insertSelectTraversesItsSourceThroughTheFinalEntry() {
		final var statement = insert( false );
		statement.setSourceSelectStatement( querySpec() );
		final var translator = mutation( statement );
		translator.visitInsertStatement( statement );
		assertThat( translator.sql() ).isEqualTo( "/*insert*/insert into work_item(id) select 1" );
		assertThat( translator.currentStatement() ).isSameAs( statement );
		assertThat( translator.getCurrentQueryPart() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void whereHooksPreserveBinderOrderAndSharedArgumentCardinality(boolean replace) {
		for (boolean shared : new boolean[] { false, true }) {
			final var translator = select();
			translator.replace = replace;
			final var first = new JdbcParameterImpl( TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER ) );
			final var second = new JdbcParameterImpl( TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER ) );
			final var explicit = new ComparisonPredicate( literal( 1 ), ComparisonOperator.EQUAL, first );
			final var additional = shared ? explicit : new ComparisonPredicate( literal( 2 ), ComparisonOperator.EQUAL, second );
			translator.collect( additional );
			translator.where( explicit );
			assertThat( translator.sql() ).isEqualTo( shared ? " where (1=?) and (1=?)" : " where (1=?) and (2=?)" );
			assertThat( translator.getParameterBindersForTest() ).containsExactly( first, shared ? first : second );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void updateDistinguishesNullAndNonNullOptimisticLockValues() {
		final var translator = select();
		final var update = new TableUpdateStandard(
				workItemTable(),
				null,
				null,
				List.of( binding( "status", literal( null ) ) ),
				List.of( binding( "id", literal( 1 ) ) ),
				List.of( binding( "status", literal( 2 ) ), binding( "priority", literal( null ) ) )
		);
		translator.visitStandardTableUpdate( update );
		assertThat( translator.sql() )
				.isEqualTo( "update work_item set status=null where id=1 and status=2 and priority is null" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void columnWriteTemplatePreservesQuotedMarkersAndBinderOrder() {
		final var translator = select();
		final var first = new ColumnValueParameter( column( "first_value" ) );
		final var second = new ColumnValueParameter( column( "second_value" ) );
		final var expression = new ParameterizedSqlExpression(
				"coalesce('?', ?, \"?\", ?, ?, ?)",
				List.of( literal( 1 ), first, literal( 2 ), second ),
				first.getJdbcMapping()
		);
		expression.accept( translator );
		assertThat( translator.sql() ).isEqualTo( "coalesce('?', 1, \"?\", ?, 2, ?)" );
		assertThat( translator.getParameterBindersForTest() ).containsExactly( first, second );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void deleteRestrictionFailureUnwindsBothWhereAndDelete() {
		final var translator = select();
		final var table = workItemTable();
		final var failure = new RuntimeException( "delete restriction" );
		final var value = new QueryLiteral<>( 1, TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER ) ) {
			@Override
			public void accept(SqlAstWalker walker) {
				assertThat( translator.getCurrentClause() ).isEqualTo( Clause.WHERE );
				throw failure;
			}
		};
		final var deletion = new TableDeleteStandard(
				table,
				null,
				null,
				List.of( binding( "id", value ) ),
				List.of(),
				List.of()
		);
		translator.withClause( Clause.SELECT, () -> {
			assertThatThrownBy( () -> translator.visitStandardTableDelete( deletion ) ).isSameAs( failure );
			assertThat( translator.getCurrentClause() ).isEqualTo( Clause.SELECT );
		} );
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void rootLockModeRegistersExactlyOnceForStandardOrReplacementRendering(boolean replacement) {
		final var strategy = mock( LockingClauseStrategy.class );
		final var dialect = new H2Dialect() {
			@Override
			public LockingClauseStrategy getLockingClauseStrategy(QuerySpec querySpec, LockOptions lockOptions) {
				return strategy;
			}
		};
		final var root = mock( TableGroup.class );
		when( root.isInitialized() ).thenReturn( true );
		when( root.getPrimaryTableReference() ).thenReturn( new NamedTableReference( "work_item", "w" ) );
		when( strategy.registerRoot( root ) ).thenReturn( true );
		final var nestedRoot = mock( TableGroup.class );
		when( nestedRoot.isInitialized() ).thenReturn( true );
		when( nestedRoot.getPrimaryTableReference() ).thenReturn( new NamedTableReference( "audit_item", "a" ) );
		final var nested = new QuerySpec( false );
		nested.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, literal( 1 ) ) );
		nested.getFromClause().addRoot( nestedRoot );
		final var derivedRoot = mock( TableGroup.class );
		when( derivedRoot.isInitialized() ).thenReturn( true );
		final var nestedReference = new QueryPartTableReference( new SelectStatement( nested ), "d", List.of( "value" ), false, factory() );
		when( derivedRoot.getPrimaryTableReference() ).thenReturn( nestedReference );
		when( strategy.registerRoot( derivedRoot ) ).thenReturn( true );
		final var query = querySpec();
		query.getFromClause().addRoot( root );
		query.getFromClause().addRoot( derivedRoot );
		final var translator = new Provider<>( new SqlAstTranslationRequest.Select( factory( dialect ), new SelectStatement( query ) ) );
		translator.replaceRootRendering = replacement;
		final var operation = translator.translate( null, new QueryOptionsImpl() );
		verify( strategy, times( 1 ) ).registerRoot( root );
		verify( strategy, times( 1 ) ).registerRoot( derivedRoot );
		verify( strategy, never() ).registerRoot( nestedRoot );
		if ( replacement ) {
			assertThat( translator.rootModes ).containsExactly( LockMode.NONE, LockMode.NONE );
		}
		assertThat( operation.getSqlString() ).isEqualTo( "select 1 from work_item w,/*query-part*/(select 1 from audit_item a) d(value)" );
	}

	@Test
	void invalidDerivedOrdinalityIsRejectedBeforeReplacementRendering() {
		final var malformed = mock( SetReturningFunctionType.class );
		final var part = mock( BasicValuedModelPart.class );
		when( part.asBasicValuedModelPart() ).thenReturn( part );
		when( malformed.findSubPart( any() ) ).thenReturn( part );
		for (var tupleType : List.of( tuple( false ), malformed )) {
			final var translator = select();
			translator.replace = true;
			translator.functionSupport = request -> new SetReturningFunctionRenderingPlan.DerivedOrdinality(
					SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper.NONE,
					SetReturningFunctionRenderingPlan.DerivedOrdinality.OrdinalityExpression.ROW_NUMBER, false );
			assertThatThrownBy( () -> translator.renderNamedSetReturningFunction(
					"series", List.of(), tupleType, null, SqlAstNodeRenderingMode.DEFAULT ) )
					.isInstanceOf( IllegalStateException.class );
			assertThat( translator.events ).isEmpty();
			assertThat( translator.sql() ).isEmpty();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void standardConflictActionsReachDecoratingAndReplacingInsertHooks(boolean replace) {
		for (boolean update : new boolean[] { false, true }) {
			final var statement = insert( false );
			statement.setConflictClause( new ConflictClause( null, List.of( "id" ),
					update ? List.of( new Assignment( column( "id" ), literal( 2 ) ) ) : List.of(), null ) );
			final var translator = mutation( statement );
			translator.replace = replace;
			translator.conflictSupport = StandardInsertConflictRenderingSupport.STANDARD;
			translator.visitInsertStatement( statement );
			assertThat( translator.insertPlan ).isInstanceOf( InsertConflictRenderingPlan.Standard.class );
			assertThat( translator.events ).containsExactly( "insert:null" );
			assertThat( translator.sql() ).isEqualTo( "/*insert*/insert into work_item(id) values (1) on conflict(id) do "
					+ (update ? "update set id=2" : "nothing") );
			assertThat( translator.getAffectedTableNames() ).containsExactly( "work_item" );
			assertThat( translator.currentStatementInInsert ).isSameAs( statement );
			assertThat( translator.getCurrentClause() ).isNull();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void unsupportedReturningIsRejectedBeforeInsertAndReturningCallbacks(boolean replace) {
		final var statement = insert( true );
		final var translator = mutation( statement );
		translator.replace = replace;
		translator.returningSupport = request -> new ReturningRenderingPlan.None();
		assertThatExceptionOfType( UnsupportedOperationException.class )
				.isThrownBy( () -> translator.visitInsertStatement( statement ) );
		assertThat( translator.events ).isEmpty();
		assertThat( translator.sql() ).isEmpty();
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void functionHooksPreserveSuccessfulOrdinalityAndTableWrappingPlans(boolean replace) {
		final List<SetReturningFunctionRenderingPlan> plans = List.of(
				new SetReturningFunctionRenderingPlan.Native( SetReturningFunctionRenderingPlan.Native.Ordinality.WITH_ORDINALITY ),
				new SetReturningFunctionRenderingPlan.TableWrapped(),
				new SetReturningFunctionRenderingPlan.DerivedOrdinality(
						SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper.TABLE,
						SetReturningFunctionRenderingPlan.DerivedOrdinality.OrdinalityExpression.ROW_NUMBER, true ) );
		for (var plan : plans) {
			final boolean ordinal = !(plan instanceof SetReturningFunctionRenderingPlan.TableWrapped);
			final var translator = select();
			translator.replace = replace;
			translator.functionSupport = request -> plan;
			translator.renderNamedSetReturningFunction( "series", List.of(), tuple( ordinal ), "f", SqlAstNodeRenderingMode.INLINE_ALL_PARAMETERS );
			assertThat( translator.functionPlan ).isSameAs( plan );
			assertThat( translator.requestedOrdinality ).isEqualTo( ordinal );
			assertThat( translator.requestedOrdinalityColumn ).isEqualTo( ordinal ? "ordinality_" : null );
			assertThat( translator.identifier ).isEqualTo( "f" );
			assertThat( translator.events ).containsExactly( "function:null" );
			final String expected;
			if ( plan instanceof SetReturningFunctionRenderingPlan.Native ) {
				expected = "series() with ordinality";
			}
			else if ( plan instanceof SetReturningFunctionRenderingPlan.TableWrapped ) {
				expected = "table(series())";
			}
			else {
				final String alias = replace ? "f" : "t";
				expected = "lateral (select " + alias + ".*, row_number() over() ordinality_ from table(series()) " + alias + ")";
			}
			assertThat( translator.sql() ).isEqualTo( "/*function*/" + expected );
			assertThat( translator.mode() ).isEqualTo( SqlAstNodeRenderingMode.DEFAULT );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void nestedValuesHookHasItsOwnContextAndRestoresTheLateralQueryPart(boolean replace) {
		final var factory = factory( new PostgreSQLDialect() );
		final var query = querySpec();
		query.getFromClause().addRoot( new ValuesTableGroup( new NavigablePath( "v" ), mock( TableGroupProducer.class ),
				List.of( new Values( List.of( literal( 2 ) ) ) ), "v", List.of( "value" ), true, factory ) );
		final var outer = querySpec();
		outer.getFromClause().addRoot( new QueryPartTableGroup( new NavigablePath( "d" ), mock( TableGroupProducer.class ),
				new SelectStatement( query ), "d", List.of( "value" ), true, true, factory ) );
		final var statement = new SelectStatement( outer );
		final var translator = new Provider<>( new SqlAstTranslationRequest.Select( factory, statement ) );
		translator.replace = replace;
		translator.derivedSupport = request -> request.kind() == DerivedTableKind.QUERY_PART
				? new DerivedTableRenderingPlan.QueryPart( DerivedColumnAliasing.SELECT_LIST, LateralReferenceStyle.KEYWORD, false, SqlAstNodeRenderingMode.INLINE_PARAMETERS )
				: new DerivedTableRenderingPlan.Values( DerivedColumnAliasing.SELECT_LIST, ValuesTableRenderingStyle.SELECT_UNION, SqlAstNodeRenderingMode.NO_PLAIN_PARAMETER );
		translator.visitSelectStatement( statement );
		assertThat( translator.derivedContexts ).containsExactly(
				"query-part:true:INLINE_PARAMETERS", "values:false:NO_PLAIN_PARAMETER", "query-part-restored:true:INLINE_PARAMETERS" );
		assertThat( translator.events ).containsExactly( "query-part:FROM", "values:FROM" );
		assertThat( translator.sql() ).isEqualTo( "select 1 from lateral /*query-part*/(select 1 value from /*values*/(select 2 value) v) d" );
		assertThat( translator.lateral() ).isFalse();
		assertThat( translator.mode() ).isEqualTo( SqlAstNodeRenderingMode.DEFAULT );
		assertThat( translator.getCurrentClause() ).isNull();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void updateAndDeleteWhereHooksUseTheStatementCollectorWithoutAQueryPart(boolean replace) {
		for (boolean update : new boolean[] { false, true }) {
			final var first = new JdbcParameterImpl( literal( 1 ).getJdbcMapping() );
			final var second = new JdbcParameterImpl( literal( 2 ).getJdbcMapping() );
			final var restriction = new ComparisonPredicate( literal( 1 ), ComparisonOperator.EQUAL, first );
			final var additional = new ComparisonPredicate( literal( 2 ), ComparisonOperator.EQUAL, second );
			final var target = new NamedTableReference( "work_item", "w" );
			final MutationStatement statement = update
					? new UpdateStatement( target, List.of( new Assignment( column( "id" ), literal( 3 ) ) ), restriction )
					: new DeleteStatement( target, restriction );
			final var translator = mutation( statement );
			translator.replace = replace;
			translator.collect( additional );
			statement.accept( translator );
			assertThat( translator.whereStatement ).isSameAs( statement );
			assertThat( translator.whereQueryPart ).isNull();
			assertThat( translator.explicit ).isSameAs( restriction );
			assertThat( translator.additional ).isSameAs( additional );
			assertThat( translator.events ).containsExactly( "where:WHERE" );
			assertThat( translator.sql() ).endsWith( " where (1=?) and (2=?)" );
			assertThat( translator.getParameterBindersForTest() ).containsExactly( first, second );
			assertThat( translator.hasRestrictions() ).isFalse();
			assertThat( translator.getCurrentClause() ).isNull();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void joinedUpdateCollectsTheRealRowMatchingPredicateBeforeTheWhereHook(boolean replace) {
		final var translator = updateWithLookup( replace, true );
		assertThat( translator.additional ).isInstanceOf( ComparisonPredicate.class );
		assertThat( translator.sql() )
				.endsWith( " from work_item w join work_detail d on w.id=d.id,lookup_item l where (1=?) and (work_item.rid=w.rid)" );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void independentUpdateSourceNeedsNoRowMatchingPredicate(boolean replace) {
		final var translator = updateWithLookup( replace, false );
		assertThat( translator.additional ).isNull();
		assertThat( translator.sql() ).endsWith( " from lookup_item l where 1=?" );
	}

	private static Provider<JdbcOperationQueryMutation> updateWithLookup(boolean replace, boolean joined) {
		final var target = new NamedTableReference( "work_item", "w" );
		final var targetGroup = mock( TableGroup.class );
		final var entity = mock( EntityMappingType.class );
		final var rowId = mock( EntityRowIdMapping.class );
		when( targetGroup.isInitialized() ).thenReturn( true );
		when( targetGroup.getPrimaryTableReference() ).thenReturn( target );
		when( targetGroup.getModelPart() ).thenReturn( entity );
		if ( joined ) {
			final var join = new TableReferenceJoin(
					true,
					new NamedTableReference( "work_detail", "d" ),
					new SqlFragmentPredicate( "w.id=d.id" )
			);
			when( targetGroup.getTableReferenceJoins() ).thenReturn( List.of( join ) );
		}
		when( entity.asEntityMappingType() ).thenReturn( entity );
		when( entity.getRowIdMapping() ).thenReturn( rowId );
		when( rowId.getSelectionExpression() ).thenReturn( "rid" );
		when( rowId.getJdbcMapping() ).thenReturn( literal( 1 ).getJdbcMapping() );
		final var otherGroup = mock( TableGroup.class );
		when( otherGroup.isInitialized() ).thenReturn( true );
		when( otherGroup.getPrimaryTableReference() ).thenReturn( new NamedTableReference( "lookup_item", "l" ) );
		final var from = new FromClause();
		from.addRoot( targetGroup );
		from.addRoot( otherGroup );
		final var parameter = new JdbcParameterImpl( literal( 1 ).getJdbcMapping() );
		final var restriction = new ComparisonPredicate( literal( 1 ), ComparisonOperator.EQUAL, parameter );
		final var statement = new UpdateStatement( target, from, List.of( new Assignment( column( "id" ), literal( 3 ) ) ), restriction );
		final var translator = mutation( statement );
		translator.replace = replace;
		translator.joinDmlTarget = true;
		translator.visitUpdateStatement( statement );
		assertThat( translator.whereStatement ).isSameAs( statement );
		assertThat( translator.whereQueryPart ).isNull();
		assertThat( translator.explicit ).isSameAs( restriction );
		assertThat( translator.getParameterBindersForTest() ).containsExactly( parameter );
		assertThat( translator.hasRestrictions() ).isFalse();
		assertThat( translator.getCurrentClause() ).isNull();
		return translator;
	}

	private static QueryLiteral<Integer> literal(Integer value) {
		return new QueryLiteral<>( value, TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER ) );
	}

	private static MutatingTableReference workItemTable() {
		final var table = mock( MutatingTableReference.class );
		when( table.getTableName() ).thenReturn( "work_item" );
		return table;
	}

	private static ColumnValueBinding binding(String name, Expression value) {
		final var column = column( name );
		final var mapping = new MutableSelectableMapping( "work_item", column.getJdbcMapping(), new String[] { name } );
		return new ColumnValueBinding( column, mapping, value );
	}

	private static ColumnReference column(String name) {
		return new ColumnReference( new NamedTableReference( "work_item", "w" ), name, TYPES.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER ) );
	}

	private static QuerySpec querySpec() {
		final var spec = new QuerySpec( true );
		spec.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, literal( 1 ) ) );
		return spec;
	}

	private static InsertSelectStatement insert(boolean returning) {
		final var statement = new InsertSelectStatement( new NamedTableReference( "work_item", "w" ),
				returning ? List.of( column( "id" ), column( "version" ) ) : List.of() );
		statement.addTargetColumnReference( column( "id" ) );
		statement.setValuesList( List.of( new Values( List.of( literal( 1 ) ) ) ) );
		return statement;
	}

	private static SetReturningFunctionType tuple(boolean ordinal) {
		final var type = mock( SetReturningFunctionType.class );
		if ( ordinal ) {
			final var part = mock( BasicValuedModelPart.class );
			when( part.asBasicValuedModelPart() ).thenReturn( part );
			when( part.getSelectionExpression() ).thenReturn( "ordinality_" );
			when( type.findSubPart( any() ) ).thenReturn( part );
		}
		return type;
	}

	private static SessionFactoryImplementor factory() {
		return factory( new H2Dialect() );
	}

	private static SessionFactoryImplementor factory(Dialect dialect) {
		final var factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );
		when( factory.getJdbcServices().getDialect() ).thenReturn( dialect );
		when( factory.getTypeConfiguration() ).thenReturn( TYPES );
		when( factory.getJdbcSelectWithActionsBuilder() ).thenAnswer( invocation -> new JdbcSelectWithActions.Builder() );
		when( factory.getJdbcServices().getParameterMarkerStrategy() ).thenReturn( ParameterMarkerStrategyStandard.INSTANCE );
		return factory;
	}

	private static Provider<JdbcSelect> select() {
		return new Provider<>( new SqlAstTranslationRequest.Select( factory(), new SelectStatement( querySpec() ) ) );
	}

	private static Provider<JdbcOperationQueryMutation> mutation(MutationStatement statement) {
		return new Provider<>( new SqlAstTranslationRequest.QueryMutation( factory(), statement ) );
	}

	private static class Provider<T extends JdbcOperation> extends StandardSqlAstTranslator<T> {
		private final List<String> events = new ArrayList<>();
		private boolean replace;
		private boolean replaceRootRendering;
		private final List<LockMode> rootModes = new ArrayList<>();
		private boolean joinDmlTarget;
		private Statement whereStatement;
		private QueryPart whereQueryPart;
		private InsertConflictRenderingPlan insertPlan;
		private SetReturningFunctionRenderingPlan functionPlan;
		private boolean requestedOrdinality;
		private String requestedOrdinalityColumn;
		private DerivedTableRenderingSupport derivedSupport;
		private final List<String> derivedContexts = new ArrayList<>();
		private Predicate explicit;
		private Predicate additional;
		private boolean seedFromClause;
		private String identifier;
		private List<ColumnReference> returningColumns;
		private MutationStatement currentStatementInInsert;
		private InsertConflictRenderingSupport conflictSupport;
		private ReturningRenderingSupport returningSupport;
		private SetReturningFunctionRenderingSupport functionSupport = request ->
				new SetReturningFunctionRenderingPlan.Native( SetReturningFunctionRenderingPlan.Native.Ordinality.NONE );
		private String failureLocation;
		private RuntimeException failure;

		Provider(SqlAstTranslationRequest<? extends Statement, T> request) {
			super( request );
		}

		String sql() { return getSql(); }
		List<JdbcParameterBinder> getParameterBindersForTest() { return getParameterBinders(); }
		void collect(Predicate p) { addAdditionalWherePredicate( p ); }
		void where(Predicate p) { visitWhereClause( p ); }
		boolean hasRestrictions() { return hasWhere( null ); }
		SqlAstNodeRenderingMode mode() { return getParameterRenderingMode(); }
		boolean lateral() { return isRenderingLateralDerivedTable(); }
		Statement currentStatement() { return getCurrentStatement(); }
		void merge(InsertSelectStatement statement) { renderInsertStatementAsMerge( statement ); }

		@Override
		protected String renderFromClauseRoot(TableGroup root, String separator) {
			if ( replaceRootRendering && root.getPrimaryTableReference() instanceof NamedTableReference table ) {
				rootModes.add( determineRootTableGroupLockMode( root ) );
				appendSql( separator );
				appendSql( table.getTableExpression() );
				appendSql( " " );
				appendSql( table.getIdentificationVariable() );
				registerAffectedTable( table.getTableExpression() );
				return ",";
			}
			return super.renderFromClauseRoot( root, separator );
		}

		private void event(String hook) { events.add( hook + ":" + getCurrentClause() ); }

		@Override
		protected void renderInsertStatement(InsertSelectStatement statement, InsertConflictRenderingPlan plan) {
			event( "insert" );
			insertPlan = plan;
			currentStatementInInsert = (MutationStatement) getCurrentStatement();
			appendSql( "/*insert*/" );
			if ( replace && !(plan instanceof InsertConflictRenderingPlan.Merge) ) {
				renderInsertTarget( statement );
				renderInsertSource( statement, plan );
				renderConflictClause( statement, plan );
			}
			else {
				super.renderInsertStatement( statement, plan );
			}
		}

		@Override
		protected void renderReturningClause(List<ColumnReference> columns) {
			event( "returning" );
			returningColumns = columns;
			if ( replace ) {
				appendSql( " yield " );
				renderReturningColumnList( columns );
			}
			else {
				super.renderReturningClause( columns );
			}
		}

		@Override
		protected void renderStandardTableDelete(TableDeleteStandard deletion) {
			event( "delete" );
			appendSql( "/*delete*/" );
			if ( replace ) {
				renderStandardTableDeleteTarget( deletion );
				renderStandardTableDeleteRestrictions( deletion );
			}
			else {
				super.renderStandardTableDelete( deletion );
			}
		}

		@Override
		protected void renderQueryPartTableReference(QueryPartTableReference reference, DerivedTableRenderingPlan.QueryPart plan) {
			event( "query-part" );
			if ( derivedSupport != null ) {
				assertThat( isRenderingDerivedTable( DerivedTableKind.QUERY_PART ) ).isTrue();
				derivedContexts.add( "query-part:" + lateral() + ":" + mode() );
			}
			appendSql( "/*query-part*/" );
			if ( replace ) {
				renderQueryPartTableReferenceWithSelectListAliases( reference );
			}
			else {
				super.renderQueryPartTableReference( reference, plan );
			}
			if ( derivedSupport != null ) {
				assertThat( isRenderingDerivedTable( DerivedTableKind.QUERY_PART ) ).isTrue();
				derivedContexts.add( "query-part-restored:" + lateral() + ":" + mode() );
			}
		}

		@Override
		protected void renderValuesTableReference(ValuesTableReference reference, DerivedTableRenderingPlan.Values plan) {
			if ( "source".equals( failureLocation ) ) { throw failure; }
			event( "values" );
			if ( derivedSupport != null ) {
				assertThat( isRenderingDerivedTable( DerivedTableKind.VALUES ) ).isTrue();
				derivedContexts.add( "values:" + lateral() + ":" + mode() );
			}
			appendSql( "/*values*/" );
			if ( replace ) {
				renderValuesTableReferenceWithSelectListAliases( reference );
			}
			else {
				super.renderValuesTableReference( reference, plan );
			}
		}

		@Override
		protected void renderNamedSetReturningFunction(String name, List<? extends SqlAstNode> arguments,
				SqlAstNodeRenderingMode mode, SetReturningFunctionRenderingRequest request,
				SetReturningFunctionRenderingPlan plan, String tableIdentifier) {
			event( "function" );
			assertThat( getParameterRenderingMode() ).isEqualTo( SqlAstNodeRenderingMode.DEFAULT );
			identifier = tableIdentifier;
			functionPlan = plan;
			requestedOrdinality = request.ordinalityRequested();
			requestedOrdinalityColumn = request.ordinalityColumnName();
			appendSql( "/*function*/" );
			if ( replace ) {
				if ( plan instanceof SetReturningFunctionRenderingPlan.DerivedOrdinality derivedPlan ) {
					assertThat( derivedPlan.lateral() ).isTrue();
					assertThat( derivedPlan.invocationWrapper() ).isEqualTo( SetReturningFunctionRenderingPlan.DerivedOrdinality.InvocationWrapper.TABLE );
					assertThat( derivedPlan.expression() ).isEqualTo( SetReturningFunctionRenderingPlan.DerivedOrdinality.OrdinalityExpression.ROW_NUMBER );
					appendSql( "lateral (select f.*, row_number() over() " );
					appendSql( request.ordinalityColumnName() );
					appendSql( " from table(" );
					renderSimpleNamedFunction( name, arguments, mode );
					appendSql( ") f)" );
				}
				else {
					if ( plan instanceof SetReturningFunctionRenderingPlan.TableWrapped ) { appendSql( "table(" ); }
					renderSimpleNamedFunction( name, arguments, mode );
					if ( plan instanceof SetReturningFunctionRenderingPlan.TableWrapped ) { appendSql( ')' ); }
					if ( plan instanceof SetReturningFunctionRenderingPlan.Native nativePlan
							&& nativePlan.ordinality() == SetReturningFunctionRenderingPlan.Native.Ordinality.WITH_ORDINALITY ) {
						appendSql( " with ordinality" );
					}
				}
			}
			else { super.renderNamedSetReturningFunction( name, arguments, mode, request, plan, tableIdentifier ); }
		}

		@Override
		protected void renderWhereClause(Predicate restrictions, Predicate additionalRestrictions) {
			event( "where" );
			whereStatement = getCurrentStatement();
			whereQueryPart = getCurrentQueryPart();
			explicit = restrictions;
			additional = additionalRestrictions;
			if ( replace ) {
				appendSql( " where " );
				if ( restrictions != null && additionalRestrictions != null ) {
					appendSql( '(' ); restrictions.accept( this ); appendSql( ") and (" );
					additionalRestrictions.accept( this ); appendSql( ')' );
				}
				else { (restrictions == null ? additionalRestrictions : restrictions).accept( this ); }
			}
			else { super.renderWhereClause( restrictions, additionalRestrictions ); }
		}

		@Override
		protected void renderFromWhereGroupBy(QuerySpec spec, SelectItemReferenceStrategy strategy) {
			if ( seedFromClause ) { collect( new SqlFragmentPredicate( "nested=1" ) ); }
			super.renderFromWhereGroupBy( spec, strategy );
		}

		@Override
		protected void renderTableReferenceAlias(String alias, TableReferenceAliasContext context) {
			if ( "target".equals( failureLocation ) && getCurrentClause() == Clause.MERGE ) { throw failure; }
			super.renderTableReferenceAlias( alias, context );
		}

		@Override
		protected boolean renderTenantRestriction(ColumnValueBinding binding, String qualifier) {
			if ( binding.getColumnReference().getColumnExpression().equals( "tenant_id" ) ) {
				assertThat( getCurrentClause() ).isEqualTo( Clause.WHERE );
				appendSql( "tenant_id=7" );
				return true;
			}
			return false;
		}

		@Override
		protected void renderSetAssignment(Assignment assignment) {
			if ( "assignment".equals( failureLocation ) ) { throw failure; }
			super.renderSetAssignment( assignment );
		}

		@Override
		protected DerivedTableRenderingSupport getDerivedTableRenderingSupport() {
			return derivedSupport == null ? super.getDerivedTableRenderingSupport() : derivedSupport;
		}

		@Override
		protected QueryMutationRenderingSupport getQueryMutationRenderingSupport() {
			return joinDmlTarget ? StandardQueryMutationRenderingSupport.withNonTrivialUpdatePlan( new UpdateRenderingPlan.Direct() )
					: super.getQueryMutationRenderingSupport();
		}

		@Override
		protected void renderFromClauseAfterUpdateSet(UpdateStatement statement) {
			if ( joinDmlTarget ) { renderFromClauseJoiningDmlTargetReference( statement ); }
			else { super.renderFromClauseAfterUpdateSet( statement ); }
		}

		@Override
		protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
			return conflictSupport == null ? super.getInsertConflictRenderingSupport() : conflictSupport;
		}

		@Override
		protected ReturningRenderingSupport getReturningRenderingSupport() {
			return returningSupport == null ? super.getReturningRenderingSupport() : returningSupport;
		}

		@Override
		protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() { return functionSupport; }
	}
}
