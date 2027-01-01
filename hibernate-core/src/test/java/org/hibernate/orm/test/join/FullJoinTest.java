package org.hibernate.orm.test.join;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import org.hibernate.Session;
import org.hibernate.annotations.Bag;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.SQLJoinTableRestriction;
import org.hibernate.annotations.SecondaryRow;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.community.dialect.TiDBDialect;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HANADialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Distinct;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DialectFeatureChecks.SupportsUuidGeneration;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static jakarta.persistence.GenerationType.SEQUENCE;
import static jakarta.persistence.InheritanceType.JOINED;
import static jakarta.persistence.criteria.JoinType.FULL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.data.Offset.offset;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
@Jpa(
		annotatedClasses = {
				FullJoinTest.Thing.class,
				FullJoinTest.OtherThing.class,
				FullJoinTest.FormulaThing.class,
				FullJoinTest.SequenceHolder.class,
				FullJoinTest.Item.class,
				FullJoinTest.SpecialItem.class,
				FullJoinTest.Detail.class
		},
		useCollectingStatementInspector = true
)
class FullJoinTest {
	private static final long LINKED_THING_ID = 1L;
	private static final long UNLINKED_THING_ID = 2L;
	private static final long LINKED_OTHER_THING_ID = 3L;
	private static final long UNLINKED_OTHER_THING_ID = 4L;
	private static final String SEQUENCE_NAME = "full_join_seq";
	// Only equal-id pairs consume a sequence value. Exactly one of them matches.
	private static final String VOLATILE_FULL_JOIN = """
			full join Thing b on a.id = b.id and case when a.id = b.id then %s else 0 end = 1
			""";
	private static final String VOLATILE_ROOT = "FormulaThing a " + VOLATILE_FULL_JOIN;
	private static final String COLLECTION_PREDICATES = """
			1 = 1, true
			t.id = 1, true
			t.id = :id, true
			o.id = 3, true
			t.name is not null, false
			t.id = 2, false
			""";
	private static final String ORACLE_CORRELATED_COUNT_BUG =
			"Oracle 18 and 21 return incorrect distinct counts for correlated full joins";
	private static final String HSQL_FILTER_FIXED_BUG =
			"fix verified in 2.7.5 RC5";
	private static final String HSQL_CORRELATED_AGGREGATE_BUG =
			"Native HSQLDB SQL fails with a GROUP BY or general error for outer references in aggregate arguments";
	private static final String HANA_CORRELATED_AGGREGATE =
			"HANA rejects these outer references in aggregate arguments even without a full join (errors 260 and 275)";
	private static final String HSQL_FULL_JOIN_DIVISION_BUG =
			"Native HSQLDB FULL JOIN raises division by zero even though no joined row has a zero divisor";
	private static final String SQL_SERVER_CORRELATED_AGGREGATE =
			"SQL Server error 8124: an aggregate argument cannot mix outer references with local columns";
	private static final String SQL_SERVER_AGGREGATE_SUBQUERY =
			"SQL Server error 130: an aggregate argument cannot contain a subquery, including in an emulated FILTER";
	private static final String TIDB_CORRELATED_AGGREGATE_BUG =
			"TiDB ONLY_FULL_GROUP_BY rejects an outer column alongside count(*) in a scalar subquery";
	private static final String TIDB_CORRELATED_WINDOW_BUG =
			"TiDB cannot resolve an unprojected outer column in EXISTS inside a window function argument";
	private static final String NO_QUERY_TRANSFORMATION = "NO_QUERY_TRANSFORMATION";

	@BeforeEach
	void prepareData(EntityManagerFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final var thing = new Thing( LINKED_THING_ID );
					final var otherThing = new OtherThing( LINKED_OTHER_THING_ID );
					thing.otherThing = otherThing;
					otherThing.things.add( thing );
					session.persist( otherThing );
					session.persist( thing );
					session.persist( new Thing( UNLINKED_THING_ID ) );
					session.persist( new OtherThing( UNLINKED_OTHER_THING_ID ) );
				}
		);
	}

	@AfterEach
	void cleanUp(EntityManagerFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void countMatchedAndUnmatchedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select count(*) from Thing t full join t.otherThing o";
			assertEquals( List.of( 3L ), session.createQuery( hql, Long.class ).getResultList() );
			final var query = session.createQuery( hql + " where t.id is null and :enabled = 1", Long.class );
			assertEquals( List.of( 1L ), query.setParameter( "enabled", 1 ).getResultList() );
			assertEquals( List.of( 0L ), query.setParameter( "enabled", 0 ).getResultList() );
			final var leftRows = session.createQuery( hql + " where t.id is not null and :enabled = 1", Long.class );
			assertEquals( List.of( 2L ), leftRows.setParameter( "enabled", 1 ).getResultList() );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"count(t.id), 2",
			"count(distinct t.id), 2",
			"count(*) + 1, 4"
	})
	void countExpressionsReturnOneRow(String expression, long expected, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select " + expression + " from Thing t full join t.otherThing o";
			assertEquals( List.of( expected ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({ "1 = 0, 2", "1 = 1, 5" })
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			reason = "Oracle rejects an aggregate and a scalar subquery in the select list without GROUP BY (ORA-00937)"
	)
	void countAddsScalarSubqueryOnce(String restriction, long expected, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// The scalar subquery still counts both Things when the join contributes no rows.
			final var hql = """
					select count(*) + (select count(*) from Thing x)
					from Thing t full join t.otherThing o
					where %s
					""".formatted( restriction );
			assertEquals( List.of( expected ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = {
			"coalesce(a.id, b.id)",
			"case when a.id is not null then a.id else b.id end"
	})
	void aggregateAcrossNestedFullJoins(String key, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*), count(distinct c.id), count(a.id), count(b.id), sum(c.id)
					from Thing a full join Thing b on a.id = b.id and b.id = 1
					full join Thing c on c.id = %s
					""".formatted( key );
			assertThat( session.createQuery( hql, Object[].class ).getSingleResult() )
					.containsExactly( 3L, 2L, 2L, 2L, 5L );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void aggregateAcrossUnionBranches(EntityManagerFactoryScope scope) {
		// HQL entity joins usually flatten. Build a nested operand explicitly
		// to exercise the set-operation fallback.
		scope.inTransaction( session -> {
			final var factory = session.getEntityManagerFactory().unwrap( SessionFactoryImplementor.class );
			final var type = factory.getTypeConfiguration().getBasicTypeForJavaType( Long.class );
			final var left = thingTable( factory, "lhs" );
			final var right = thingTable( factory, "rhs" );
			final var one = new QueryLiteral<>( 1L, type );
			final var leftId = new ColumnReference( left.getPrimaryTableReference(), "id", type );
			final var rightId = new ColumnReference( right.getPrimaryTableReference(), "id", type );
			final var on = new Junction();
			on.add( new ComparisonPredicate( leftId, ComparisonOperator.EQUAL, rightId ) );
			on.add( new ComparisonPredicate( rightId, ComparisonOperator.EQUAL, one ) );
			left.addNestedTableGroupJoin( new TableGroupJoin(
					right.getNavigablePath(),
					SqlAstJoinType.FULL,
					right,
					on
			) );
			final var query = new QuerySpec( true );
			query.getFromClause().addRoot( left );
			final var count = (FunctionRenderer) factory.getQueryEngine().getSqmFunctionRegistry()
					.findFunctionDescriptor( "count" );
			for ( var argument : List.of( Star.INSTANCE, new Distinct( one ), new Distinct( rightId ) ) ) {
				query.getSelectClause().addSqlSelection( new SelfRenderingAggregateFunctionSqlAstExpression<>(
						"count",
						count,
						List.of( argument ),
						null,
						type,
						type
				) );
			}
			final var request = new SqlAstTranslationRequest.Select( factory, new SelectStatement( query ) );
			final var translator = scope.getDialect().getSqlAstTranslatorFactory().buildTranslator( request );
			final var sql = translator.translate( JdbcParameterBindings.NO_BINDINGS, QueryOptions.NONE ).getSqlString();
			final var row = session.createNativeQuery( sql, Object[].class ).getSingleResult();
			assertThat( row ).extracting( value -> ( (Number) value ).longValue() ).containsExactly( 3L, 1L, 2L );
		} );
	}

	private static StandardTableGroup thingTable(SessionFactoryImplementor factory, String alias) {
		return new StandardTableGroup(
				false,
				new NavigablePath( alias ),
				factory.getMappingMetamodel().getEntityDescriptor( Thing.class ),
				alias,
				new NamedTableReference( "Thing", alias ),
				null,
				factory
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"'', '',",
			"'', order by min(a.id + 1),",
			"'', order by min(a.nextId),",
			"'', order by max(a.nextId),",
			"max(a.nextId), '', 3",
			"min(a.nextId), order by max(b.id), 2"
	})
	void aggregateProjectionAndOrderPreserveMatches(
			String aggregate,
			String ordering,
			Long expected,
			EntityManagerFactoryScope scope
	) {
		final var hql = """
				select count(*), count(b.id) %s
				from FormulaThing a full join (select x.id as id from Thing x) b
					on a.id = b.id and case when a.id = b.id then %%s else 0 end = 1
				%s
				""".formatted( aggregate.isEmpty() ? "" : ", " + aggregate, ordering );
		assertJoinEvaluation( scope, hql, 2, rows -> {
			assertThat( rows ).hasSize( 1 );
			final var result = expected == null ? new Object[] { 3L, 2L } : new Object[] { 3L, 2L, expected };
			assertThat( rows.get( 0 ) ).containsExactly( result );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void countRowsAndNonNullIds(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var hql = "select count(*), count(o.id) from Thing t full join t.otherThing o";
			final var query = session.createSelectionQuery( hql, Object[].class );
			assertAll(
					() -> assertThat( query.list() ).containsExactly( new Object[] { 3L, 2L } ),
					() -> assertEquals( 1L, query.getResultCount() )
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "", "having count(*) > 2" })
	void nullKeysFormOneGroup(String having, EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			// Both Things have null names, so the unmatched OtherThing belongs to the same group.
			final var hql = "select t.name, count(*) from Thing t full join t.otherThing o group by t.name " + having;
			final var query = session.createSelectionQuery( hql, Object[].class );
			assertAll(
					() -> assertThat( query.list() ).containsExactly( new Object[] { null, 3L } ),
					() -> assertEquals( 1L, query.getResultCount() )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void distinctCountMergesEqualValuesFromBothSides(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Both unmatched rows contribute the same value, even though they come from different branches.
			final var hql = """
					select count(distinct case when t.id is null or o.id is null then 1 else 2 end)
					from Thing t full join t.otherThing o
					""";
			assertEquals( List.of( 2L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void distinctTupleCountIgnoresCrossJoinDuplicates(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// The cross join duplicates each pair. Keep both components non-null
			// for dialects that ignore partially null tuples.
			final var hql = """
					select count(distinct (coalesce(t.id, 0), coalesce(o.id, 0)))
					from Thing t full join t.otherThing o cross join Thing x
					""";
			assertEquals( List.of( 3L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	// FILTER miscounts fixed in HSQLDB 2.7.5 RC5. Related MOD fix: https://sourceforge.net/p/hsqldb/bugs/1750/
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = HSQLDialect.class,
			majorVersion = 2,
			minorVersion = 7,
			microVersion = 5,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = HSQL_FILTER_FIXED_BUG
	)
	void filteredCountReturnsOneRow(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select count(*) filter (where t.id is not null) from Thing t full join t.otherThing o";
			assertEquals( List.of( 2L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = HSQLDialect.class,
			majorVersion = 2,
			minorVersion = 7,
			microVersion = 5,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = HSQL_FILTER_FIXED_BUG
	)
	void eachCountAppliesItsOwnFilter(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*), count(*) filter (where o.id is not null),
						count(distinct t.id) filter (where o.id is null)
					from Thing t full join t.otherThing o
					""";
			assertThat( session.createQuery( hql, Object[].class ).getSingleResult() )
					.containsExactly( 3L, 2L, 1L );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void filteredDistinctCountIgnoresDuplicates(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// The cross join duplicates the only non-null Thing id that passes the filter.
			final var hql = """
					select count(distinct t.id) filter (where o.id is not null)
					from Thing t full join t.otherThing o cross join Thing x
					""";
			assertEquals( List.of( 1L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = HSQLDialect.class,
			majorVersion = 2,
			minorVersion = 7,
			microVersion = 5,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = HSQL_FILTER_FIXED_BUG
	)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_AGGREGATE_SUBQUERY)
	void existsFilterCountsDistinctLinkedIds(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(distinct t.id) filter (where exists (
						select 1 from Thing u where u.id = t.id and u.otherThing is not null
					))
					from Thing t full join t.otherThing o
					""";
			assertEquals( List.of( 1L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_AGGREGATE_SUBQUERY)
	void notExistsFilterCountsUnmatchedRightRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Only the unmatched OtherThing has no Thing pointing to it.
			final var hql = """
					select count(*), count(*) filter (where o.id is not null and not exists (
						select 1 from Thing u where fk(u.otherThing) = o.id
					))
					from Thing t full join t.otherThing o
					""";
			assertThat( session.createQuery( hql, Object[].class ).getSingleResult() )
					.containsExactly( 3L, 1L );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({ "count(*) over (), 3", "count(t.id) over (), 2", "count(*) over () + 1, 4" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void windowCountSpansAllRows(String expression, long expected, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select " + expression + " from Thing t full join t.otherThing o";
			final var counts = session.createQuery( hql, Long.class ).getResultList();
			assertThat( counts ).containsExactly( expected, expected, expected );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void windowCountPreservesUnmatchedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var hql = "select count(*) over (), t.id from Thing t full join t.otherThing o";
			final var query = session.createSelectionQuery( hql, Object[].class );
			assertAll(
					() -> assertThat( query.list() ).containsExactlyInAnyOrder(
							new Object[] { 3L, LINKED_THING_ID },
							new Object[] { 3L, UNLINKED_THING_ID },
							new Object[] { 3L, null }
					),
					() -> assertEquals( 3L, query.getResultCount() )
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "in", "= any" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void windowCountFiltersByIdMembership(String operator, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) filter (where t.id %s (select u.id from Thing u)) over ()
					from Thing t full join t.otherThing o
					""".formatted( operator );
			assertEquals( List.of( 2L, 2L, 2L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@SkipForDialect(dialectClass = TiDBDialect.class, reason = TIDB_CORRELATED_WINDOW_BUG)
	void windowFilterPreservesMultiColumnExists(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// A derived window argument must not supply aliases to the two inner selections.
			final var hql = """
					select count(*) filter (where exists (select u.id, u.name from Thing u where u.id = t.id)) over ()
					from Thing t full join t.otherThing o
					""";
			assertEquals( List.of( 2L, 2L, 2L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void uncorrelatedExistsIncludesEveryWindowRow(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) filter (where exists (select u.id, u.name from Thing u)) over ()
					from Thing t
					""";
			assertEquals( List.of( 2L, 2L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@SkipForDialect(dialectClass = TiDBDialect.class, reason = TIDB_CORRELATED_WINDOW_BUG)
	void correlatedWindowFilterCountsOnlyLinkedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) filter (where exists (
						select 1 from Thing u where u.id = t.id and u.otherThing is not null
					)) over ()
					from Thing t
					""";
			assertEquals( List.of( 1L, 1L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void filteredWindowCountRetainsUnmatchedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) filter (where exists (select 1 from Thing u where u.id = t.id)) over (), t.id
					from Thing t full join t.otherThing o
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { 2L, LINKED_THING_ID },
					new Object[] { 2L, UNLINKED_THING_ID },
					new Object[] { 2L, null }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@SkipForDialect(dialectClass = TiDBDialect.class, reason = TIDB_CORRELATED_WINDOW_BUG)
	void windowCountIncludesOnlyUnmatchedRightRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Only the unmatched OtherThing qualifies, but all three rows must survive.
			final var hql = """
					select count(*) filter (where not exists (select 1 from Thing u where u.id = t.id)) over ()
					from Thing t full join t.otherThing o
					""";
			assertEquals( List.of( 1L, 1L, 1L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@SkipForDialect(
			dialectClass = DB2Dialect.class,
			reason = "Db2 does not support correlated scalar subqueries in ORDER BY"
	)
	void windowCountPreservesOrderByCorrelatedSubquery(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) over (), t.id from Thing t full join t.otherThing o
					where t.id is not null
					order by (select max(u.id) from Thing u where u.id = t.id) desc
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactly(
					new Object[] { 2L, 2L },
					new Object[] { 2L, 1L }
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "t.id, o.id", "(t.id, o.id)" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void windowCountIncludesRowsSkippedByOffset(String orderBy, EntityManagerFactoryScope scope) {
		assertWindowCountWithOffset( orderBy, scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@SkipForDialect(
			dialectClass = DB2Dialect.class,
			reason = "Db2 does not support correlated scalar subqueries in ORDER BY"
	)
	void windowCountWithOffsetAndCorrelatedOrderBy(EntityManagerFactoryScope scope) {
		assertWindowCountWithOffset( "(select max(u.id) from Thing u where u.id = t.id)", scope );
	}

	private void assertWindowCountWithOffset(String orderBy, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) over () from Thing t full join t.otherThing o
					order by %s offset 1 row
					""".formatted( orderBy );
			assertEquals( List.of( 3L, 3L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void distinctLiteralReturnsOneRow(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select distinct 1 from Thing t full join t.otherThing o";
			assertEquals( List.of( 1 ), session.createQuery( hql, Integer.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinMatchesDerivedIds(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"select a.id, b.id from Thing a full join (select x.id as id from Thing x) b on a.id = b.id",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { UNLINKED_THING_ID, UNLINKED_THING_ID }
		);
	}

	enum DerivedJoin {
		ENTITY(
				"select a.id, b.id",
				"full join Thing b on a.id = b.id",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID }
		),
		DERIVED_TABLE(
				"select a.id, b.id",
				"full join (select u.id as id from Thing u) b on a.id = b.id where 1 = 1",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID }
		),
		DUPLICATE_MATCHES(
				"select a.id, b.id",
				"full join (select 1L as id from Thing t) b on a.id = b.id",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { LINKED_THING_ID, LINKED_THING_ID }
		),
		AFTER_LEFT_JOIN(
				"select a.id, b.id, c.id",
				"left join Thing b on a.id = b.id full join Thing c on b.id = c.id",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, null, UNLINKED_THING_ID }
		),
		CHAINED_ON_ROOT(
				"select a.id, b.id, c.id",
				"full join Thing b on a.id = b.id full join Thing c on a.id = c.id",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID, null },
				new Object[] { null, null, UNLINKED_THING_ID }
		),
		CHAINED_ON_BOTH_SIDES(
				"select a.id, b.id, c.id",
				"full join Thing b on a.id = b.id full join Thing c on a.id = c.id and b.id = c.id",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID, null },
				new Object[] { null, null, UNLINKED_THING_ID }
		);

		final String hql;
		final Object[][] expected;

		DerivedJoin(String select, String joins, Object[]... expected) {
			this.hql = select + " from (select %s as id from Thing t where t.id = 1) a " + joins;
			this.expected = expected;
		}
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@EnumSource(DerivedJoin.class)
	void derivedRootPreservesJoinRows(DerivedJoin join, EntityManagerFactoryScope scope) {
		assertJoinRows( scope, join.hql.formatted( "t.id" ), join.expected );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsLateralOrSubqueryInOnClause.class)
	void lateralJoinBeforeFullJoin(EntityManagerFactoryScope scope) {
		assertLateralJoinBeforeFullJoin( scope, "" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsLateralOrSubqueryInOnClause.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInCorrelatedSubquery.class)
	void limitedLateralJoinBeforeFullJoin(EntityManagerFactoryScope scope) {
		assertLateralJoinBeforeFullJoin( scope, "order by t.id fetch first 1 row only" );
	}

	private void assertLateralJoinBeforeFullJoin(EntityManagerFactoryScope scope, String limit) {
		assertJoinRows(
				scope,
				"""
						select a.id, b.id, c.id from Thing a
						join lateral (select t.id as id from Thing t where a.id = t.id %s) b on 1 = 1
						full join Thing c on b.id = c.id
						where 1 = 1
						""".formatted( limit ),
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { UNLINKED_THING_ID, UNLINKED_THING_ID, UNLINKED_THING_ID }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@EnumSource(DerivedJoin.class)
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void derivedRootIsEvaluatedOnce(DerivedJoin join, EntityManagerFactoryScope scope) {
		// The single derived row matches id 1. Rescanning it would match id 2 instead.
		assertThat( queryWithSequence( scope, join.hql ) ).containsExactlyInAnyOrder( join.expected );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void multiRowDerivedInputIsEvaluatedOnce(boolean derivedFirst, EntityManagerFactoryScope scope) {
		final var derived = "(select %s as id from Thing t)";
		final var from = derivedFirst ? derived + " a full join Thing b" : "Thing a full join " + derived + " b";
		final var hql = "select a.id, b.id from " + from + " on a.id = b.id";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { 1L, 1L },
				new Object[] { 2L, 2L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void correlatedCteAfterDerivedFullJoin(EntityManagerFactoryScope scope) {
		// The unmatched right row has a null a.id and must fail the correlated EXISTS.
		assertJoinRows(
				scope,
				"""
						select a.id, b.id
						from (select t.id as id from Thing t where t.id = 1) a
						full join (select u.id as id from Thing u) b on a.id = b.id
						where exists (
							with C as (select x.id as id from Thing x where x.id = a.id)
							select c.id from C c
						)
						""",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void nestedFullJoinEvaluatesDerivedRootOnce(EntityManagerFactoryScope scope) {
		final var hql = """
				select d.leftId, d.rightId from (
					select a.id as leftId, b.id as rightId
					from (select %s as id from Thing t where t.id = 1) a
					full join (select u.id as id from Thing u) b on a.id = b.id
				) d
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void cteRootIsEvaluatedOnce(EntityManagerFactoryScope scope) {
		final var hql = """
				with C as (select %s as id from Thing t where t.id = 1)
				select a.id, b.id from C a full join Thing b on a.id = b.id
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void chainedFullJoinsReuseCteRoot(EntityManagerFactoryScope scope) {
		final var hql = """
				with C as (select %s as id from Thing t where t.id = 1)
				select a.id, b.id, c.id from C a
				full join Thing b on a.id = b.id
				full join Thing c on a.id = c.id
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder( DerivedJoin.CHAINED_ON_ROOT.expected );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@RequiresDialectFeature(feature = SupportsRand.class)
	void volatileRightSideDoesNotRescanRoot(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id from (select %s as id from Thing t where t.id = 1) a
				full join (select t.id as id, rand() as r from Thing t) b on a.id = b.id and b.r >= 0
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void joinedDerivedTableIsEvaluatedOnce(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id, c.id from Thing a
				join (select %s as id from Thing t where t.id = 1) b on a.id = b.id
				full join Thing c on b.id = c.id
				where coalesce(a.id, c.id) > 0
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, null, UNLINKED_THING_ID }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = {
			"where 1 = 1",
			", Thing x where x.id = 1",
			", (select t.id as id from Thing t where t.id = 1) x",
			", (select t.name as name from Thing t where t.id = 1) x",
			", Thing x left join Thing y on x.id = y.id where x.id = 1"
	})
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void matchedRowsDoNotReappearAsUnmatched(String restriction, EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id from Thing a " + VOLATILE_FULL_JOIN + restriction;
		assertVolatileJoinPairs( queryWithSequence( scope, hql ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void matchedBasicElementDoesNotReappearAsUnmatched(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> session.find( OtherThing.class, LINKED_OTHER_THING_ID ).numbers.add( 7L ) );
		final var hql = """
				select o.id, n from OtherThing o full join o.numbers n
					on case when o.id = 3 and n = 7 then %s else 0 end = 1,
				Thing x where x.id = 1
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_OTHER_THING_ID, 7L },
				new Object[] { UNLINKED_OTHER_THING_ID, null }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@ValueSource(strings = { "associatedThings", "things" })
	void matchedCollectionElementDoesNotReappearAsUnmatched(String collection, EntityManagerFactoryScope scope) {
		final var hql = """
				select o.id, t.id from OtherThing o full join o.%s t
					on case when o.id = 3 and t.id = 1 then %%s else 0 end = 1,
				Thing x where x.id = 1
				""".formatted( collection );
		final var expected = new ArrayList<Object[]>();
		expected.add( new Object[] { LINKED_OTHER_THING_ID, LINKED_THING_ID } );
		expected.add( new Object[] { UNLINKED_OTHER_THING_ID, null } );
		// With an explicit ON, the join table and its elements form a single operand.
		if ( collection.equals( "associatedThings" ) ) {
			expected.add( new Object[] { null, UNLINKED_THING_ID } );
		}
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrderElementsOf( expected );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void matchedRestrictedLinkDoesNotReappearAsUnmatched(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Only links with a negative owner id are visible through restrictedThings.
			final var owner = new OtherThing( -1L );
			owner.things.add( session.find( Thing.class, UNLINKED_THING_ID ) );
			session.persist( owner );
		} );
		final var hql = """
				select o.id, t.id from OtherThing o full join o.restrictedThings t
					on case when o.id = -1 and t.id = 2 then %s else 0 end = 1
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { -1L, UNLINKED_THING_ID },
				new Object[] { LINKED_OTHER_THING_ID, null },
				new Object[] { UNLINKED_OTHER_THING_ID, null }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@ValueSource(strings = { "bag", "indexedThings", "restrictedBag" })
	void duplicateLinksMatchIndependently(String collection, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( OtherThing.class, LINKED_OTHER_THING_ID );
			final var element = session.find( Thing.class, LINKED_THING_ID );
			final var links = collection.equals( "bag" ) ? owner.bag : owner.indexedThings;
			links.add( element );
			links.add( element );
			if ( collection.equals( "restrictedBag" ) ) {
				// The third position is hidden by a column not mapped by the bag.
				links.add( session.find( Thing.class, UNLINKED_THING_ID ) );
			}
		} );
		final var hql = """
				select o.id, t.id from OtherThing o full join o.%s t
					on case when o.id = 3 and t.id = 1 then %%s else 0 end = 1
				""".formatted( collection );
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_OTHER_THING_ID, LINKED_THING_ID },
				new Object[] { UNLINKED_OTHER_THING_ID, null },
				new Object[] { null, LINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void matchedLinkDoesNotHideAnotherLinkOfTheSameOwner(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> session.find( OtherThing.class, LINKED_OTHER_THING_ID )
				.things.add( session.find( Thing.class, UNLINKED_THING_ID ) ) );
		final var hql = """
				select o.id, t.id, u.id from OtherThing o full join o.things t
					on case when o.id = 3 and t.id = 1 then %s else 0 end = 1
				left join t.otherThing u
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_OTHER_THING_ID, LINKED_THING_ID, LINKED_OTHER_THING_ID },
				new Object[] { UNLINKED_OTHER_THING_ID, null, null },
				new Object[] { null, UNLINKED_THING_ID, null }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@CsvSource({
			"count(*), a.id = b.id, 1",
			"count(*), case when a.id = 2 then 1L else a.id end = b.id, 2",
			"count(1), case when a.id = 2 then 1L else a.id end = b.id, 2"
	})
	void correlatedFullJoinCountsVolatileMatchesOnce(
			String count,
			String predicate,
			int matches,
			EntityManagerFactoryScope scope
	) {
		// PostgreSQL needs an equality between the inputs even when both left rows match b.id = 1.
		final var hql = """
				select x.id, (
					select %1$s from Thing a full join Thing b
						on %2$s and case when x.id = 1 and %2$s then %%s else 3 end <= %3$d
				) from Thing x
				""".formatted( count, predicate, matches );
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, 3L },
				new Object[] { UNLINKED_THING_ID, 4L }
		);
	}

	@ParameterizedTest
	@CsvSource({
			"count(*), 'where 1 = 1', 3, 4",
			"count(*), 'where b.id is not null', 2, 2",
			"count(a.id), '', 2, 2",
			"count(b.id), '', 2, 2",
			"count(distinct case when a.id is null then b.id end), '', 1, 2",
			"sum(1), '', 3, 4",
			"count(*) + 0, '', 3, 4",
			"floor(count(*)), '', 3, 4",
			"ceiling(count(*)), '', 3, 4",
			"abs(count(*)), '', 3, 4",
			"'coalesce(count(*), 0L)', '', 3, 4",
			"count(floor(b.id)), '', 2, 2",
			"count(ceiling(b.id)), '', 2, 2",
			"count(abs(b.id)), '', 2, 2",
			"count(abs(a.id)), '', 2, 2",
			"'count(coalesce(a.id, b.id))', '', 3, 4",
			"'count(nullif(a.id, b.id))', '', 1, 2",
			"count(*), 'order by count(*)', 3, 4"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void correlatedAggregateReusesMatches(
			String aggregate,
			String suffix,
			long withMatch,
			long withoutMatch,
			EntityManagerFactoryScope scope
	) {
		assertCorrelatedAggregate( scope, aggregate, suffix, withMatch, withoutMatch );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void correlatedAggregatePreservesUnpairedKeys(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new OtherThing( LINKED_THING_ID ) ) );
		// Only id 1 occurs on both sides. A failed match produces two single-sided rows.
		final var hql = """
				select x.id, (
					select sum(case when a.id is null then 10 when b.id is null then 1 else 100 end)
					from Thing a full join OtherThing b
						on case when x.id = 1 and a.id = b.id then %s else 0 end = 1 and b.id = a.id
				) from Thing x
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, 121L },
				new Object[] { UNLINKED_THING_ID, 32L }
		);
	}

	@ParameterizedTest
	@ValueSource(strings = { "b.id is not null", "floor(b.id) > 0" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@SkipForDialect(
			dialectClass = HSQLDialect.class,
			majorVersion = 2,
			minorVersion = 7,
			microVersion = 5,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = HSQL_FILTER_FIXED_BUG
	)
	void correlatedFilteredCountReusesMatches(String filter, EntityManagerFactoryScope scope) {
		assertCorrelatedAggregate( scope, "count(*) filter(where " + filter + ")", "", 2, 2 );
	}

	@ParameterizedTest
	@ValueSource(strings = { "a.id", "abs(a.id)" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@SkipForDialect(
			dialectClass = HSQLDialect.class,
			reason = "Native correlated FULL JOIN loses the unmatched right row when filtering on a null left key"
	)
	void correlatedCountOfUnmatchedRows(String key, EntityManagerFactoryScope scope) {
		assertCorrelatedAggregate( scope, "count(*)", "where " + key + " is null", 1, 2 );
	}

	private static void assertCorrelatedAggregate(
			EntityManagerFactoryScope scope,
			String aggregate,
			String suffix,
			long withMatch,
			long withoutMatch
	) {
		final var hql = """
				select x.id, (
					select %s from Thing a full join Thing b
						on a.id = b.id and case when x.id = 1 and a.id = b.id then %%s else 0 end = 1
					%s
				) from Thing x
				""".formatted( aggregate, suffix );
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, withMatch },
				new Object[] { UNLINKED_THING_ID, withoutMatch }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@CsvSource({ "count(0), 3, 4", "count(null), 0, 0", "count(distinct 1), 1, 1" })
	void correlatedFullJoinCountsLiterals(
			String count,
			long withMatch,
			long withoutMatch,
			EntityManagerFactoryScope scope
	) {
		final var hql = """
				select x.id, (
					select %s from Thing a full join Thing b
						on a.id = b.id and case when x.id = 1 and a.id = b.id then %%s else 0 end = 1
				) from Thing x
				""".formatted( count );
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, withMatch },
				new Object[] { UNLINKED_THING_ID, withoutMatch }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void correlatedFullJoinCountsMatchedLinksOnce(EntityManagerFactoryScope scope) {
		final var hql = """
				select x.id, (
					select count(*) from OtherThing o full join o.things t
						on case when o.id = 3 and t.id = x.id then %s else 0 end = 1
				) from Thing x
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, 2L },
				new Object[] { UNLINKED_THING_ID, 3L }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "left", "right" })
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void precedingJoinPreservesVolatileMatches(String joinType, EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id from Thing a " + joinType + " join Thing c on a.id = c.id "
				+ VOLATILE_FULL_JOIN;
		assertVolatileJoinPairs( queryWithSequence( scope, hql ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void precedingRightJoinPreservesNullExtendedRoot(EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, c.id from Thing a right join Thing c on a.id = c.id and a.id = 1 "
				+ VOLATILE_FULL_JOIN;
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, null, UNLINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID, null }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void volatileMatchUsesPrecedingRightJoinKey(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id, c.id from Thing a
				right join Thing c on a.id = c.id and a.id = 1
				full join Thing b on c.id = b.id
					and case when c.id = 2 and b.id = 2 then %s else 0 end = 1
				""";
		assertThat( queryWithSequence( scope, hql ) ).containsExactlyInAnyOrder(
				new Object[] { LINKED_THING_ID, null, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID, UNLINKED_THING_ID },
				new Object[] { null, LINKED_THING_ID, null }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void emptyDerivedRootEliminatesVolatileJoinRows(EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id from Thing a " + VOLATILE_FULL_JOIN
				+ ", (select t.id as id from Thing t where 1 = 0) x";
		assertThat( queryWithSequence( scope, hql ) ).isEmpty();
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "Thing x", "(select t.id as id from Thing t) x" })
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void cartesianProductPreservesVolatileMatches(String sibling, EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, x.id from Thing a " + VOLATILE_FULL_JOIN + ", " + sibling;
		assertCartesianPairs( queryWithSequence( scope, hql ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void secondFullJoinPreservesVolatileMatches(EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, c.id from Thing a " + VOLATILE_FULL_JOIN
				+ "full join Thing c on b.id = c.id";
		final var rows = queryWithSequence( scope, hql );
		assertVolatileJoinPairs( rows );
		assertThat( rows ).allSatisfy( row -> assertEquals( row[1], row[2] ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void formulaProjectionPreservesVolatileMatches(EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, a.nextId from FormulaThing a " + VOLATILE_FULL_JOIN;
		final var rows = queryWithSequence( scope, hql );
		assertVolatileJoinPairs( rows );
		assertThat( rows ).allSatisfy( row -> assertEquals( row[0] == null ? null : (Long) row[0] + 1, row[2] ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void precedingLeftJoinPreservesVolatileFormulaProjection(EntityManagerFactoryScope scope) {
		// Joining on the primary key leaves exactly one left row per Thing.
		final var hql = """
				select a.id, b.id, a.nextId from FormulaThing a
				left join Thing p on p.id = a.id
				""" + VOLATILE_FULL_JOIN;
		assertJoinEvaluation( scope, hql, 2, FullJoinTest::assertFormulaProjection );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void formulaProjectionPreservesNullExtendedRoot(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id, p.id, a.nextId from FormulaThing a
				right join Thing p on p.id = a.id and p.id = 1
				""" + VOLATILE_FULL_JOIN;
		assertJoinEvaluation( scope, hql, 1, rows -> assertThat( rows ).containsExactlyInAnyOrder(
				new Object[] { 1L, 1L, 1L, 2L },
				new Object[] { null, null, 2L, null },
				new Object[] { null, 2L, null, null }
		) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@ValueSource(booleans = { true, false })
	void multipleFullJoinRootsPreserveVolatileMatches(boolean volatileFirst, EntityManagerFactoryScope scope) {
		final var volatileRoot = "Thing a " + VOLATILE_FULL_JOIN;
		final var other = "Thing c full join Thing d on c.id = d.id";
		final var roots = volatileFirst ? volatileRoot + ", " + other : other + ", " + volatileRoot;
		final var rows = queryWithSequence( scope, "select a.id, b.id, c.id, d.id from " + roots );
		assertCartesianPairs( rows );
		assertThat( rows ).allSatisfy( row -> assertEquals( row[2], row[3] ) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"true, c.id = d.id",
			"false, c.id = d.id",
			"true, cast(c.id as long) = d.id",
			"false, cast(c.id as long) = d.id",
			"true, abs(c.id) = d.id",
			"false, abs(c.id) = d.id",
			"true, c.id = abs(d.id)",
			"false, c.id = abs(d.id)",
			"true, c.id + 0 = d.id",
			"false, c.id + 0 = d.id",
			"true, 'coalesce(c.id, 0L) = d.id'",
			"false, 'coalesce(c.id, 0L) = d.id'"
	})
	void independentRootExpressionsPreserveVolatileMatches(
			boolean volatileFirst,
			String predicate,
			EntityManagerFactoryScope scope
	) {
		final var other = "Thing c full join Thing d on " + predicate;
		final var roots = volatileFirst ? VOLATILE_ROOT + ", " + other : other + ", " + VOLATILE_ROOT;
		assertJoinEvaluation( scope, "select a.id, b.id, c.id, d.id from " + roots, 2, rows -> {
			assertCartesianPairs( rows );
			assertThat( rows ).allSatisfy( row -> assertEquals( row[2], row[3] ) );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { true, false })
	void formulaOnIndependentRootPreservesMatches(boolean volatileFirst, EntityManagerFactoryScope scope) {
		final var other = "Thing c full join Thing d on abs(c.id) = d.id";
		final var roots = volatileFirst ? VOLATILE_ROOT + ", " + other : other + ", " + VOLATILE_ROOT;
		final var hql = "select count(*), count(b.id), max(a.nextId) from " + roots;
		assertJoinEvaluation( scope, hql, 2, rows -> {
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 ) ).containsExactly( 6L, 4L, 3L );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { true, false })
	void independentRootsPreserveDuplicateAndUnmatchedPairs(boolean reversed, EntityManagerFactoryScope scope) {
		final var matches = "Thing a full join Thing b on abs(a.id) = b.id";
		final var partial = "Thing c full join Thing d on abs(c.id) = d.id + 1";
		assertJoinRows(
				scope,
				"select c.id, d.id from " + ( reversed ? partial + ", " + matches : matches + ", " + partial ),
				new Object[] { 2L, 1L },
				new Object[] { 2L, 1L },
				new Object[] { null, 2L },
				new Object[] { null, 2L },
				new Object[] { 1L, null },
				new Object[] { 1L, null }
		);
	}

	private static void assertCartesianPairs(List<Object[]> rows) {
		// Both rows of the independent root must see the same three full join pairs.
		assertThat( rows ).hasSize( 6 );
		for ( var id : List.of( LINKED_THING_ID, UNLINKED_THING_ID ) ) {
			assertVolatileJoinPairs( rows.stream().filter( row -> id.equals( row[2] ) ).toList() );
		}
		assertEquals( 3L, rows.stream().map( row -> tuple( row[0], row[1] ) ).distinct().count() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void twoVolatileRootsEvaluateEachPairOnce(EntityManagerFactoryScope scope) {
		// All sequence values are positive, so neither the pair nor root evaluation order matters.
		final var hql = """
				select a.id, b.id, c.id, d.id
				from FormulaThing a full join Thing b
					on a.id = b.id and case when a.id = b.id then %s else 0 end > 0,
				FormulaThing c full join Thing d
					on d.id = c.id and case when d.id = c.id then %s else 0 end > 0
				""";
		assertJoinEvaluation( scope, hql, 4, rows -> assertThat( rows ).containsExactlyInAnyOrder(
				new Object[] { 1L, 1L, 1L, 1L },
				new Object[] { 1L, 1L, 2L, 2L },
				new Object[] { 2L, 2L, 1L, 1L },
				new Object[] { 2L, 2L, 2L, 2L }
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void independentRootWithFollowingJoinReusesMatches(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id, x.id
				from Thing x full join Thing y on abs(x.id) = y.id,
				Thing a full join Thing b
					on a.id = b.id and case when a.id = b.id then %s else 0 end = 1
				left join Thing c on b.id = c.id
				""";
		final var rows = queryWithSequence( scope, hql );
		assertThat( rows ).hasSize( 6 );
		final var first = rows.stream().filter( row -> row[2].equals( LINKED_THING_ID ) ).toList();
		final var second = rows.stream().filter( row -> row[2].equals( UNLINKED_THING_ID ) ).toList();
		assertVolatileJoinPairs( first );
		assertThat( second ).map( row -> tuple( row[0], row[1] ) ).containsExactlyInAnyOrderElementsOf(
				first.stream().map( row -> tuple( row[0], row[1] ) ).toList()
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void precedingRightJoinEvaluatesOnlyRealPairs(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id, c.id from FormulaThing a
				right join Thing b on a.id = b.id and case when a.id = b.id then %s else 0 end > 0
				full join Thing c on b.id = c.id
				""";
		assertJoinEvaluation( scope, hql, 2, rows -> assertThat( rows ).containsExactlyInAnyOrder(
				new Object[] { 1L, 1L, 1L },
				new Object[] { 2L, 2L, 2L }
		) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"id, ''",
			"id, 'order by 1, 2'",
			"id, 'order by 2, 1'",
			"fj_row, ''",
			"FJ_ROW, 'order by 2, 1'"
	})
	void ctePreservesVolatileMatches(String column, String ordering, EntityManagerFactoryScope scope) {
		final var hql = """
				with ids as (select x.id as %1$s from Thing x)
				select a.id, b.%1$s from FormulaThing a full join ids b
					on b.%1$s = a.id and case when a.id = b.%1$s then %%s else 0 end = 1
				%2$s
				""".formatted( column, ordering );
		assertJoinEvaluation( scope, hql, 2, FullJoinTest::assertVolatileJoinPairs );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "", ", Thing y where y.id = 1" })
	void inlineDerivedTablePreservesVolatileMatches(String sibling, EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id from FormulaThing a full join (select x.id as id from Thing x) b
					on b.id = a.id and case when a.id = b.id then %s else 0 end = 1
				""" + sibling;
		assertJoinEvaluation( scope, hql, 2, FullJoinTest::assertVolatileJoinPairs );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { true, false })
	void onlyUnmatchedRightRows(boolean cte, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = unmatchedRightRows( cte ).formatted( "a.id" );
			final var rows = session.createQuery( hql, Object[].class ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 ) ).containsExactly( cte
					? new Object[] { null, UNLINKED_THING_ID }
					: new Object[] { UNLINKED_THING_ID } );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { true, false })
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	@SkipForDialect(dialectClass = HSQLDialect.class,
			reason = "Native HSQLDB full join loses the unmatched row when filtering a volatile join by left id is null")
	void volatileJoinLeavesOneUnmatchedRightRow(boolean cte, EntityManagerFactoryScope scope) {
		final var rows = queryWithSequence( scope, unmatchedRightRows( cte ), 2L );
		assertThat( rows ).hasSize( 1 );
		if ( cte ) {
			assertThat( rows.get( 0 )[0] ).isNull();
		}
		assertThat( rows.get( 0 )[cte ? 1 : 0] ).isIn( LINKED_THING_ID, UNLINKED_THING_ID );
	}

	private static String unmatchedRightRows(boolean cte) {
		return cte ? """
				with ids as (select x.id as id from Thing x)
				select a.id, b.id from FormulaThing a full join ids b
					on a.id = b.id and case when a.id = b.id then %s else 0 end = 1
				where a.id is null
				""" : "select b.id from " + VOLATILE_ROOT + "where a.id is null";
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = {
			"full join (select x.id as id from Thing x) b",
			"left join (select x.id as id from Thing x) p on p.id = a.id full join Thing b"
	})
	void derivedJoinPreservesVolatileFormulaProjection(String joins, EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id, a.nextId from FormulaThing a %s
					on a.id = b.id and case when a.id = b.id then %%s else 0 end = 1
				""".formatted( joins );
		assertJoinEvaluation( scope, hql, 2, FullJoinTest::assertFormulaProjection );
	}

	private static void assertFormulaProjection(List<Object[]> rows) {
		assertVolatileJoinPairs( rows );
		assertThat( rows ).allSatisfy( row -> assertEquals( row[0] == null ? null : (Long) row[0] + 1, row[2] ) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "right join Thing c on 1 = 1", "full join Thing c on 1 = 1" })
	void followingJoinPreservesVolatileCartesianProduct(String join, EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, c.id from " + VOLATILE_ROOT + join;
		assertJoinEvaluation( scope, hql, 2, FullJoinTest::assertCartesianPairs );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "a.id", "b.id" })
	void followingRightJoinEvaluatesEachPairOnce(String key, EntityManagerFactoryScope scope) {
		// Project both sides so the result depends on which pair matched in the full join.
		final var hql = "select a.id, b.id, c.id from " + VOLATILE_ROOT + "right join Thing c on c.id = " + key;
		final int preserved = key.equals( "a.id" ) ? 0 : 1;
		assertJoinEvaluation( scope, hql, 2, rows -> {
			assertThat( rows ).extracting( row -> row[preserved], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1L, 1L ), tuple( 2L, 2L ) );
			assertThat( rows ).filteredOn( row -> row[1 - preserved] != null )
					.singleElement().satisfies( row -> assertEquals( row[0], row[1] ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void disjointFullJoinEvaluatesEachPairOnce(EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, c.id from " + VOLATILE_ROOT + "full join Thing c on 1 = 0";
		assertJoinEvaluation( scope, hql, 2, rows -> {
			assertVolatileJoinPairs( rows.stream().filter( row -> row[2] == null ).toList() );
			assertThat( rows ).filteredOn( row -> row[2] != null ).containsExactlyInAnyOrder(
					new Object[] { null, null, 1L },
					new Object[] { null, null, 2L }
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "a.id", "b.id", "coalesce(a.id, b.id)" })
	void chainedFullJoinEvaluatesEachPairOnce(String key, EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id, c.id, " + key + " from " + VOLATILE_ROOT
				+ "full join Thing c on c.id = " + key;
		assertJoinEvaluation( scope, hql, 2, rows -> {
			assertVolatileJoinPairs( rows );
			assertThat( rows ).allSatisfy( row -> assertEquals( row[3], row[2] ) );
		} );
	}

	private static void assertJoinEvaluation(
			EntityManagerFactoryScope scope,
			String hql,
			long expected,
			Consumer<List<Object[]>> checkRows
	) {
		// The identifiers 1 and 2 give the same matches as one valid sequence order.
		// Exercise the relational result even where NEXT VALUE FOR is illegal in ON.
		scope.inTransaction( session -> checkRows.accept(
				session.createQuery( hql.formatted( "a.id", "c.id" ), Object[].class ).getResultList()
		) );
		if ( new SupportsOrderedSequenceInQueryExpressions().apply( scope.getDialect() ) ) {
			checkRows.accept( queryWithSequence( scope, hql, expected ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsOrderedSequenceInQueryExpressions.class)
	void formulaRestrictionPreservesVolatileMatches(EntityManagerFactoryScope scope) {
		final var hql = "select a.id, b.id from FormulaThing a " + VOLATILE_FULL_JOIN
				+ "where a.nextId > 1 or a.id is null";
		assertVolatileJoinPairs( queryWithSequence( scope, hql ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void volatileFormulaInJoinPredicateIsEvaluatedOnce(EntityManagerFactoryScope scope) {
		assertJoinEvaluation( scope, "select a.id, b.id from " + VOLATILE_ROOT, 2, FullJoinTest::assertVolatileJoinPairs );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsSequenceReadExpression.class)
	void transformedColumnInJoinPredicateIsEvaluatedOnce(EntityManagerFactoryScope scope) {
		final var hql = """
				select a.id, b.id from FormulaThing a full join Thing b
					on a.id = b.id and case when a.id = b.id then a.transformedValue else 0 end = 1,
				Thing x where x.id = 1
				""";
		assertVolatileJoinPairs( queryWithSequence( scope, hql ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void volatileFormulaCountsEachSideOnce(EntityManagerFactoryScope scope) {
		final var hql = "select count(*), count(a.id), count(b.id) from " + VOLATILE_ROOT;
		assertJoinEvaluation( scope, hql, 2, rows -> {
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 ) ).containsExactly( 3L, 2L, 2L );
		} );
	}

	private static void assertVolatileJoinPairs(List<Object[]> rows) {
		// Either equal-id pair may be evaluated first.
		assertThat( rows ).satisfiesAnyOf(
				result -> assertJoinPairs( result, LINKED_THING_ID, UNLINKED_THING_ID ),
				result -> assertJoinPairs( result, UNLINKED_THING_ID, LINKED_THING_ID )
		);
	}

	private static void assertJoinPairs(List<? extends Object[]> rows, long matched, long unmatched) {
		assertThat( rows ).extracting( (Object[] row) -> row[0], (Object[] row) -> row[1] ).containsExactlyInAnyOrder(
				tuple( matched, matched ),
				tuple( unmatched, null ),
				tuple( null, unmatched )
		);
	}

	private static List<Object[]> queryWithSequence(EntityManagerFactoryScope scope, String hql) {
		return queryWithSequence( scope, hql, null );
	}

	private static List<Object[]> queryWithSequence(EntityManagerFactoryScope scope, String hql, Long expected) {
		final var dialect = scope.getDialect();
		final var sequences = dialect.getSequenceSupport();
		final var nextValue = sequences.getSelectSequenceNextValString( SEQUENCE_NAME );
		return scope.fromTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var wrapper = SupportsOrderedSequenceInQueryExpressions.sequenceFunction( dialect, nextValue );
			if ( wrapper != null ) {
				session.createNativeMutationQuery( wrapper ).executeUpdate();
			}
			try {
				final var nextId = wrapper != null ? "function(full_join_next_id as Long)"
						: "cast(sql('" + nextValue.replace( "'", "''" ) + "') as long)";
				final var query = expected != null && SupportsOrderedSequenceInQueryExpressions.supportsFormula( dialect )
						? hql.formatted( "a.sequenceValue", "c.sequenceValue" )
						: hql.formatted( nextId, nextId );
				final var rows = session.createQuery( query, Object[].class ).getResultList();
				if ( expected != null ) {
					// Reading the next value works even when the dialect has no current-value expression.
					final var next = session.createNativeQuery( sequences.getSequenceNextValString( SEQUENCE_NAME ), Long.class )
							.getSingleResult();
					assertEquals( expected + 1, next );
				}
				return rows;
			}
			finally {
				if ( wrapper != null ) {
					session.createNativeMutationQuery( "drop function full_join_next_id" ).executeUpdate();
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsGenerateSeries.class)
	void lateralSeriesStartsAtFullJoinRootId(EntityManagerFactoryScope scope) {
		assertLateralSeries( scope, "full join", "a.id" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsGenerateSeries.class)
	void lateralSeriesUsesFullJoinStep(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select a.id, b.id, n
						from Thing a full join Thing b on abs(a.id) = 3 - b.id
						join lateral generate_series(a.id, 3L, b.id) n
						""",
				new Object[] { 1L, 2L, 1L },
				new Object[] { 1L, 2L, 3L },
				new Object[] { 2L, 1L, 2L },
				new Object[] { 2L, 1L, 3L }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsGenerateSeries.class)
	@CsvSource({
			"join, a.id + 0",
			"join, abs(a.id)",
			"join, 'coalesce(a.id, b.id)'",
			"full join, a.id + 0",
			"full join, abs(a.id)",
			"full join, 'coalesce(a.id, b.id)'"
	})
	void lateralSeriesStartsAtCorrelatedExpression(String join, String start, EntityManagerFactoryScope scope) {
		assertLateralSeries( scope, join, start );
	}

	private void assertLateralSeries(EntityManagerFactoryScope scope, String join, String start) {
		assertJoinRows(
				scope,
				"""
						select a.id, b.id, n
						from Thing a %s Thing b on abs(a.id) = b.id
						join lateral generate_series(%s, 3L) n
						""".formatted( join, start ),
				new Object[] { 1L, 1L, 1L },
				new Object[] { 1L, 1L, 2L },
				new Object[] { 1L, 1L, 3L },
				new Object[] { 2L, 2L, 2L },
				new Object[] { 2L, 2L, 3L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsLateralOrSubqueryInOnClause.class)
	void lateralJoinAfterDerivedFullJoin(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select a.id, b.id, c.id
						from (select t.id as id from Thing t where t.id = 1) a
						full join (select t.id as id from Thing t) b on a.id = b.id
						left join lateral (select x.id as id from Thing x where x.id = a.id) c on 1 = 1
						""",
				new Object[] { LINKED_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID, null }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void derivedFullJoinWithCorrelatedSelectionAndOrdering(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select a.id, b.id, (select count(*) from Thing x where x.id = a.id)
					from (select t.id as id from Thing t where t.id = 1) a
					full join (select t.id as id from Thing t) b on a.id = b.id
					where exists (select 1 from Thing y where y.id = b.id)
					order by b.id desc
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactly(
					new Object[] { null, UNLINKED_THING_ID, 0L },
					new Object[] { LINKED_THING_ID, LINKED_THING_ID, 1L }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void derivedFullJoinGroupsProjectedColumns(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select b.id as keyId, count(a.id)
					from (select t.id as id from Thing t where t.id = :id) a
					full join (select t.id as id from Thing t) b on a.id = b.id
					group by b.id having count(a.id) >= :minimum
					order by keyId
					""";
			final var query = session.createQuery( hql, Object[].class ).setParameter( "id", LINKED_THING_ID );
			assertThat( query.setParameter( "minimum", 0L ).getResultList() ).containsExactly(
					new Object[] { LINKED_THING_ID, 1L },
					new Object[] { UNLINKED_THING_ID, 0L }
			);
			assertThat( query.setParameter( "minimum", 1L ).getSingleResult() ).containsExactly( LINKED_THING_ID, 1L );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void derivedFullJoinFiltersAfterMatching(EntityManagerFactoryScope scope) {
		// Excluding the match must not turn it into an unmatched right row.
		assertJoinRows(
				scope,
				"""
						select a.id, b.id
						from (select t.id as id from Thing t where t.id = 1) a
						full join (select u.id as id from Thing u) b on a.id = b.id
						where a.id is null and exists (select 1 from Thing x where x.id = b.id)
						""",
				new Object[] { null, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinPreservesDuplicateRightRows(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select a.id, b.id
						from (select t.id as id from Thing t where t.id = 1) a
						full join (select u.id as id from Thing u cross join Thing v) b on a.id = b.id
						""",
				new Object[] { 1L, 1L },
				new Object[] { 1L, 1L },
				new Object[] { null, 2L },
				new Object[] { null, 2L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void derivedFullJoinCountsDuplicateNullRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Nulls never match under equality. Preserve both rows from each side.
			final var hql = """
					select count(*)
					from (select t.name as name from Thing t) a
					full join (select u.name as name from Thing u) b on a.name = b.name
					""";
			assertEquals( 4L, session.createQuery( hql, Long.class ).getSingleResult() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void emptyDerivedRootPreservesAllRightRows(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select a.id, b.id from (select t.id as id from Thing t where 1 = 0) a
						full join Thing b on a.id = b.id
						""",
				new Object[] { null, LINKED_THING_ID },
				new Object[] { null, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinPreservesDuplicateNullRowsFromDerivedTable(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Neither null name matches. Both derived rows must survive, even though they are identical.
			final var hql = """
					select a.id, b.name from Thing a
					full join (select x.name as name from Thing x) b on a.name = b.name
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { LINKED_THING_ID, null },
					new Object[] { UNLINKED_THING_ID, null },
					new Object[] { null, null },
					new Object[] { null, null }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinMatchesCteIds(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					with C as (select x.id as id from Thing x)
					select a.id, b.id from Thing a full join C b on a.id = b.id
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { LINKED_THING_ID, LINKED_THING_ID },
					new Object[] { UNLINKED_THING_ID, UNLINKED_THING_ID }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinPreservesDuplicateNullRowsFromCte(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					with C as (select x.name as name from Thing x)
					select a.name, b.id from C a full join Thing b on a.name = b.name
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { null, LINKED_THING_ID },
					new Object[] { null, UNLINKED_THING_ID },
					new Object[] { null, null },
					new Object[] { null, null }
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "a.id", "abs(a.id)" })
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_FULL_JOIN_DIVISION_BUG)
	void formulaFilterSkipsRejectedRows(String key, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// A rejected copy with a null id must not reach the division in the formula.
			final var hql = """
					select a.id from FormulaThing a full join Thing b on %s = b.id
					where a.quotient = 2
					""".formatted( key );
			assertEquals( List.of( LINKED_THING_ID ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void joinKeyCombinesFunctionAndOuterId(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select x.id, (select count(*) from Thing a full join Thing b on abs(a.id) + x.id = b.id)
						from Thing x
						""",
				new Object[] { LINKED_THING_ID, 3L },
				new Object[] { UNLINKED_THING_ID, 4L }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"'1 / coalesce(a.id, 0L)', a.id = b.id",
			"'mod(1, coalesce(a.id, 0L))', abs(a.id) = b.id"
	})
	void correlatedCountSkipsRejectedRows(String argument, String condition, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Both pairs match, so the count argument never has a null left id.
			final var hql = """
					select x.id from Thing x
					where x.id in (
						select count(%s)
						from Thing a full join Thing b on %s and abs(x.id) > 0
					)
					""".formatted( argument, condition );
			assertEquals( List.of( UNLINKED_THING_ID ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void leftJoinMatchesByFormula(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select a.id, c.id from FormulaThing a full join Thing b on a.id = b.id
					left join Thing c on a.quotient = c.id
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { LINKED_THING_ID, UNLINKED_THING_ID },
					new Object[] { UNLINKED_THING_ID, LINKED_THING_ID }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_FULL_JOIN_DIVISION_BUG)
	void whereClauseSkipsRejectedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Only the spurious pair (null, 3) would divide by zero.
			final var hql = """
					select t.id, o.id from Thing t full join t.otherThing o
					where 1 / (coalesce(t.id, 0) + o.id - 3) = 1
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { LINKED_THING_ID, LINKED_OTHER_THING_ID },
					new Object[] { null, UNLINKED_OTHER_THING_ID }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void secondFullJoinSkipsRejectedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// The second Thing matches neither of the rows with a non-null OtherThing.
			final var hql = """
					select t.id, o.id, u.id from Thing t full join t.otherThing o
					full join Thing u on 1 / (coalesce(t.id, 0) + o.id - 3) = u.id
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { LINKED_THING_ID, LINKED_OTHER_THING_ID, LINKED_THING_ID },
					new Object[] { UNLINKED_THING_ID, null, null },
					new Object[] { null, UNLINKED_OTHER_THING_ID, LINKED_THING_ID },
					new Object[] { null, null, UNLINKED_THING_ID }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void leftJoinSkipsRejectedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select t.id, o.id, u.id from Thing t full join t.otherThing o
					left join Thing u on 1 / (coalesce(t.id, 0) + o.id - 3) = u.id
					""";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).containsExactlyInAnyOrder(
					new Object[] { LINKED_THING_ID, LINKED_OTHER_THING_ID, LINKED_THING_ID },
					new Object[] { UNLINKED_THING_ID, null, null },
					new Object[] { null, UNLINKED_OTHER_THING_ID, LINKED_THING_ID }
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "things", "associatedThings" })
	void leftJoinMatchesUnassociatedElements(String collection, EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select o.id, t.id, u.id from OtherThing o full join o.%s t
						left join Thing u on u.id = t.id
						""".formatted( collection ),
				new Object[] { LINKED_OTHER_THING_ID, LINKED_THING_ID, LINKED_THING_ID },
				new Object[] { UNLINKED_OTHER_THING_ID, null, null },
				new Object[] { null, UNLINKED_THING_ID, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinPreservesOwnersWhenAllLinksAreExcluded(EntityManagerFactoryScope scope) {
		// The join table restriction excludes the only link. Both owners have empty collections.
		assertJoinRows(
				scope,
				"select o.id, t.id from OtherThing o full join o.restrictedThings t",
				new Object[] { LINKED_OTHER_THING_ID, null },
				new Object[] { UNLINKED_OTHER_THING_ID, null }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource(textBlock = COLLECTION_PREDICATES)
	void explicitOnPreservesOnlyLinkedElements(String predicate, boolean matches, EntityManagerFactoryScope scope) {
		// Native SQL groups the link and element tables before applying the explicit ON predicate.
		scope.inTransaction( session -> {
			final var hql = "select o.id, t.id from OtherThing o full join o.things t on " + predicate;
			final var query = session.createQuery( hql, Object[].class );
			if ( !query.getParameters().isEmpty() ) {
				query.setParameter( "id", LINKED_THING_ID );
			}
			if ( !matches ) {
				assertThat( query.getResultList() ).containsExactlyInAnyOrder(
						new Object[] { LINKED_OTHER_THING_ID, null },
						new Object[] { UNLINKED_OTHER_THING_ID, null },
						new Object[] { null, LINKED_THING_ID }
				);
			}
			else {
				assertThat( query.getResultList() ).containsExactlyInAnyOrder(
						new Object[] { LINKED_OTHER_THING_ID, LINKED_THING_ID },
						new Object[] { UNLINKED_OTHER_THING_ID, null }
				);
			}
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { true, false })
	void criteriaFullJoinBindsParametersInEitherOrder(boolean reversed, EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var cb = entityManager.unwrap( Session.class ).getCriteriaBuilder();
			final var query = cb.createQuery( Object[].class );
			final var left = query.from( Thing.class );
			final var right = left.join( Thing.class, FULL );
			final var leftId = left.<Long>get( "id" );
			final var rightId = right.<Long>get( "id" );
			final var offset = cb.parameter( Long.class, "delta" );
			final var target = cb.parameter( Long.class, "target" );
			final var match = cb.equal( cb.sum( leftId, offset ), rightId );
			final var filter = cb.equal( rightId, target );
			right.on( reversed ? cb.and( filter, match ) : cb.and( match, filter ) );
			query.select( cb.array( leftId, rightId ) );
			final var selection = entityManager.createQuery( query );
			selection.setParameter( target, 2L );
			selection.setParameter( offset, 1L );
			assertThat( selection.getResultList() ).containsExactlyInAnyOrder(
					new Object[] { 1L, 2L },
					new Object[] { 2L, null },
					new Object[] { null, 1L }
			);
			selection.setParameter( offset, -1L );
			selection.setParameter( target, 1L );
			assertThat( selection.getResultList() ).containsExactlyInAnyOrder(
					new Object[] { 2L, 1L },
					new Object[] { 1L, null },
					new Object[] { null, 2L }
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"things, t.otherThing u",
			"associatedThings, t.otherThing u",
			"things, OtherThing u on t.otherThing = u",
			"associatedThings, OtherThing u on t.otherThing = u"
	})
	void rightJoinPreservesUnlinkedOwners(String collection, String join, EntityManagerFactoryScope scope) {
		final var from = "from OtherThing o full join o." + collection + " t on 1 = 1 right join " + join;
		assertJoinRows(
				scope,
				"select o.id, t.id, u.id " + from,
				new Object[] { LINKED_OTHER_THING_ID, LINKED_THING_ID, LINKED_OTHER_THING_ID },
				new Object[] { null, null, UNLINKED_OTHER_THING_ID }
		);
		assertCountAndResultCount( scope, from, 2L );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "things", "associatedThings" })
	void countIncludesOwnersWithEmptyCollections(String collection, EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			session.getTransaction().setRollbackOnly();
			assertEquals( 1, session.createMutationQuery( "delete from Thing where otherThing is null" ).execute() );
			final long expectedCount = 2L;
			final var fromClause = "from OtherThing o full join o." + collection + " t";
			final var count = session.createSelectionQuery( "select count(*) " + fromClause, Long.class );
			final var selection = session.createSelectionQuery( "select t.id " + fromClause, Long.class );
			assertAll(
					() -> assertEquals( List.of( expectedCount ), count.getResultList() ),
					() -> assertEquals( expectedCount, selection.getResultCount() ),
					() -> assertThat( selection.list() ).containsExactlyInAnyOrder( LINKED_THING_ID, null )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void selfMatchPreservesFullJoinCount(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Each Thing matches itself, so the second join adds no rows.
			final var hql = "select count(*) from Thing t full join t.otherThing o full join Thing u on t.id = u.id";
			assertEquals( List.of( 3L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void secondFullJoinMatchesBothSides(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// The Thing without an association matches both null foreign keys.
			final var hql = """
					select count(*) from Thing t full join t.otherThing o
					full join Thing u on coalesce(fk(t.otherThing), 0) = coalesce(fk(u.otherThing), 0)
					""";
			assertEquals( List.of( 3L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void secondFullJoinMatchesOnlyRightSide(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Only one Thing matches the unmatched OtherThing. The other adds a fourth row.
			final var hql = """
					select count(*) from Thing t full join t.otherThing o
					full join Thing u on coalesce(t.id, 0) = case when fk(u.otherThing) is null then 0 else -1 end
					""";
			assertEquals( List.of( 4L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void chainedFullJoinsReturnEachThingOnce(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select t.id from Thing t full join t.otherThing o
					full join Thing u on t.id = u.id
					where t.id is not null
					""";
			final var query = session.unwrap( Session.class ).createSelectionQuery( hql, Long.class );
			assertAll(
					() -> assertEquals( 2L, query.getResultCount() ),
					() -> assertThat( query.list() ).containsExactlyInAnyOrder( LINKED_THING_ID, UNLINKED_THING_ID )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinAfterLeftJoinMatchesRoot(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			// A null OtherThing does not prevent the Thing from matching itself.
			final var fromClause = "from Thing t left join t.otherThing o full join Thing u on t.id = u.id";
			final var count = session.createSelectionQuery( "select count(*) " + fromClause, Long.class );
			final var selection = session.createSelectionQuery( "select t.id " + fromClause, Long.class );
			assertAll(
					() -> assertEquals( List.of( 2L ), count.getResultList() ),
					() -> assertEquals( 2L, selection.getResultCount() ),
					() -> assertThat( selection.list() ).containsExactlyInAnyOrder( LINKED_THING_ID, UNLINKED_THING_ID )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void countJoinsOnSeparateRoots(EntityManagerFactoryScope scope) {
		// Each root contributes two rows to the Cartesian product.
		final var fromClause = """
				from Thing t full join t.otherThing o
				right join Thing v on t.id = v.id,
				Thing u full join u.otherThing p
				where u.id is not null
				""";
		assertCountAndResultCount( scope, fromClause, 4L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = HSQLDialect.class,
			reason = "Native HSQLDB SQL returns 7 instead of 9 rows for two comma-separated FULL JOINs"
	)
	void countCartesianProductOfFullJoins(EntityManagerFactoryScope scope) {
		// Each full join contributes three rows, including one with a null root.
		final var fromClause = """
				from Thing t full join t.otherThing o,
				Thing u full join u.otherThing p
				""";
		assertCountAndResultCount( scope, fromClause, 9L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void rightJoinCanMatchNullRoot(EntityManagerFactoryScope scope) {
		// Only the unmatched OtherThing can match the Thing without an association.
		final var fromClause = """
				from Thing t full join t.otherThing o
				right join Thing u on coalesce(t.id, 0) = case when fk(u.otherThing) is null then 0 else -1 end
				where o.id is not null
				""";
		assertCountAndResultCount( scope, fromClause, 1L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void repeatedRightJoinsLimitSubqueries(EntityManagerFactoryScope scope) {
		final var hql = """
				select w.id from Thing t full join t.otherThing o
				right join Thing u on t.id = u.id and t.id = :matchedId
				right join Thing v on t.id = v.id and t.id = :matchedId
				right join Thing w on t.id = w.id and t.id = :matchedId
				""";
		assertBoundedSubqueryCount( scope, hql, 0 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void rightJoinsOnPreviousAliasLimitSubqueries(EntityManagerFactoryScope scope) {
		final var hql = """
				select w.id from Thing t full join t.otherThing o
				right join Thing u on o.id = fk(u.otherThing) and u.id = :matchedId
				right join Thing v on u.id = v.id and u.id = :matchedId
				right join Thing w on v.id = w.id and v.id = :matchedId
				""";
		assertBoundedSubqueryCount( scope, hql, 0 );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({ "right, 0", "full, 4" })
	void joinsOnCoalescedAliasesLimitSubqueries(
			String joinType,
			int unmatchedRows,
			EntityManagerFactoryScope scope
	) {
		// Only one id matches throughout. Each full join preserves one more row for the other id.
		final var hql = """
				select w.id from Thing t full join Thing o on t.id = o.id and o.id = :matchedId
				%1$s join Thing u on coalesce(t.id, o.id) = u.id and u.id = :matchedId
				%1$s join Thing v on coalesce(t.id, u.id) = v.id and v.id = :matchedId
				%1$s join Thing w on coalesce(t.id, v.id) = w.id and w.id = :matchedId
				""".formatted( joinType );
		assertBoundedSubqueryCount( scope, hql, unmatchedRows );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void coalescedJoinMatchesBothRootAndRightOnlyRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Swap the two ids so the full join can use equality even on PostgreSQL.
			// The first v occurs with both the second Thing and a null root.
			// The latter row matches the first w, so no additional w row is needed.
			final var hql = """
					select w.id from Thing t full join Thing o on t.id = o.id
					right join Thing u on t.id <> u.id and u.id = :first
					full join Thing v on coalesce(t.id, u.id) = case when v.id = :first then :second else :first end
					full join Thing w on coalesce(t.id, v.id) = w.id
					""";
			final var query = session.createQuery( hql, Long.class )
					.setParameter( "first", LINKED_THING_ID )
					.setParameter( "second", UNLINKED_THING_ID );
			assertThat( query.getResultList() )
					.containsExactlyInAnyOrder( LINKED_THING_ID, UNLINKED_THING_ID, UNLINKED_THING_ID );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void arithmeticFullJoinsOnPreviousAliasLimitSubqueries(EntityManagerFactoryScope scope) {
		// Each join adds an unmatched id 1. Of the six rows, only two have a non-null w.
		final var hql = """
				select w.id from Thing t full join Thing o on t.id + :matchedId = o.id
				full join Thing u on o.id + 1 = u.id
				full join Thing v on u.id + 1 = v.id
				full join Thing w on v.id + 1 = w.id
				""";
		assertBoundedSubqueryCount( scope, hql, 4 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void reversedEqualityOperandsLimitSubqueries(EntityManagerFactoryScope scope) {
		final var hql = """
				select w.id from Thing t full join Thing o on t.id = o.id and o.id = :matchedId
				full join Thing u on u.id = coalesce(t.id, o.id) and u.id = :matchedId
				full join Thing v on v.id = coalesce(t.id, u.id) and v.id = :matchedId
				full join Thing w on w.id = coalesce(t.id, v.id) and w.id = :matchedId
				""";
		assertBoundedSubqueryCount( scope, hql, 4 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void coalescedFullJoinAliasesLimitSubqueries(EntityManagerFactoryScope scope) {
		final var hql = """
				select w.id from Thing t full join Thing o on t.id = o.id and o.id = :matchedId
				full join Thing u on coalesce(o.id, t.id) = u.id and u.id = :matchedId
				full join Thing v on coalesce(u.id, o.id, t.id) = v.id and v.id = :matchedId
				full join Thing w on coalesce(v.id, u.id, o.id, t.id) = w.id and w.id = :matchedId
				""";
		assertBoundedSubqueryCount( scope, hql, 4 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void reversedArithmeticOperandsLimitSubqueries(EntityManagerFactoryScope scope) {
		final var hql = """
				select w.id from Thing t full join Thing o on :matchedId + t.id = o.id
				full join Thing u on 1 + o.id = u.id
				full join Thing v on 1 + u.id = v.id
				full join Thing w on 1 + v.id = w.id
				""";
		assertBoundedSubqueryCount( scope, hql, 4 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void subtractionPreservesOperandOrderInMatchCheck(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select x.id, y.id, z.id from Thing x full join Thing y on y.id = x.id
						full join Thing z on z.id = 3 - y.id
						""",
				new Object[] { 1L, 1L, 2L },
				new Object[] { 2L, 2L, 1L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void coalescePrefersJoinedAliasWhenBothIdsArePresent(EntityManagerFactoryScope scope) {
		// The matched pair has different ids. Reversing the arguments would select 1 instead of 2.
		assertJoinRows(
				scope,
				"""
						select t.id, o.id, u.id from Thing t full join Thing o on t.id + 1 = o.id
						full join Thing u on coalesce(o.id, t.id) = u.id
						""",
				new Object[] { 1L, 2L, 2L },
				new Object[] { 2L, null, 2L },
				new Object[] { null, 1L, 1L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void coalescedLeftJoinDoesNotCoverEveryRootId(EntityManagerFactoryScope scope) {
		// Both left rows yield 2. There must still be a right-only row for 1.
		assertJoinRows(
				scope,
				"""
						select t.id, o.id, u.id from Thing t left join Thing o on t.id + 1 = o.id
						full join Thing u on coalesce(o.id, t.id) = u.id
						""",
				new Object[] { 1L, 2L, 2L },
				new Object[] { 2L, null, 2L },
				new Object[] { null, null, 1L }
		);
	}

	private void assertBoundedSubqueryCount(EntityManagerFactoryScope scope, String hql, int unmatchedRows) {
		scope.inTransaction( session -> {
			final var query = session.createQuery( hql, Long.class ).setParameter( "matchedId", LINKED_THING_ID );
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			final var expected = new ArrayList<>( List.of( LINKED_THING_ID, UNLINKED_THING_ID ) );
			for ( int i = 0; i < unmatchedRows; i++ ) {
				expected.add( null );
			}
			assertThat( query.getResultList() ).containsExactlyInAnyOrderElementsOf( expected );
			inspector.assertExecutedCount( 1 );
			final var selects = Pattern.compile( "(?i)\\bselect\\b" )
					.matcher( inspector.getLastQuery() )
					.results()
					.count();
			// Five partitions plus at most one match check per pair of right-only partitions.
			assertTrue( selects <= 5 + 6, "Unexpected number of SELECT clauses: " + selects );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void countChainedFullJoinsFollowedByLeftJoin(EntityManagerFactoryScope scope) {
		final var fromClause = """
				from Thing t full join t.otherThing o
				full join Thing u on t.id = u.id
				left join Thing v on u.id = v.id
				where t.id is not null
				""";
		assertCountAndResultCount( scope, fromClause, 2L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void countChainedFullJoinsWithSecondRoot(EntityManagerFactoryScope scope) {
		final var fromClause = """
				from Thing t full join t.otherThing o
				full join Thing u on t.id = u.id, Thing v
				""";
		assertCountAndResultCount( scope, fromClause, 6L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void countFullJoinFollowedByRightJoin(EntityManagerFactoryScope scope) {
		final var fromClause = """
				from Thing t full join t.otherThing o
				right join Thing u on t.id = u.id
				""";
		assertCountAndResultCount( scope, fromClause, 2L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void rightJoinAfterFullJoinRetainsUnmatchedRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select u.id from Thing t full join t.otherThing o
					right join Thing u on t.id = u.id and t.id = :matchedId
					where t.id is null
					""";
			final var query = session.unwrap( Session.class ).createSelectionQuery( hql, Long.class );
			query.setParameter( "matchedId", LINKED_THING_ID );
			assertEquals( 1L, query.getResultCount() );
			assertEquals( List.of( UNLINKED_THING_ID ), query.getResultList() );
		} );
	}

	private void assertCountAndResultCount(EntityManagerFactoryScope scope, String fromClause, long expected) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var count = session.createSelectionQuery( "select count(*) " + fromClause, Long.class );
			final var selection = session.createSelectionQuery( "select t.id " + fromClause, Long.class );
			assertAll(
					() -> assertEquals( List.of( expected ), count.getResultList() ),
					() -> assertEquals( expected, selection.getResultCount() )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWithTies.class)
	void fetchWithTiesPreservesTotalCount(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select count(*) from Thing t full join t.otherThing o
					order by count(*) fetch first 1 row with ties
					""";
			assertEquals( List.of( 3L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({ "1 = 0, 0", "1 = 1, 3" })
	void derivedCountPreservesAggregateRow(String restriction, long expected, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select d.n from (
						select count(*) as n from Thing t full join t.otherThing o where %s
					) d
					""".formatted( restriction );
			assertEquals( List.of( expected ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void orderedCountReturnsOneRowEvenForEmptyInput(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var hql = """
					select count(*) from Thing t full join t.otherThing o
					where t.id = :id order by max(t.id)
					""";
			final var query = session.createSelectionQuery( hql, Long.class );
			assertEquals( List.of( 1L ), query.setParameter( "id", LINKED_THING_ID ).list() );
			assertEquals( 1L, query.getResultCount() );
			assertEquals( List.of( 0L ), query.setParameter( "id", 0L ).list() );
			assertEquals( 1L, query.getResultCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void groupedAggregatePreservesOrder(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select max(t.id) from Thing t group by t.id order by max(t.id) desc";
			assertEquals( List.of( 2L, 1L ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({
			"count(*), '', 3",
			"count(distinct t.id), '', 2",
			"count(*), where 1 = 0, 0"
	})
	void orderingByMaxPreservesCount(
			String aggregate,
			String restriction,
			long expected,
			EntityManagerFactoryScope scope
	) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var hql = "select %s from Thing t full join t.otherThing o %s order by max(t.id)"
					.formatted( aggregate, restriction );
			final var query = session.createSelectionQuery( hql, Long.class );
			assertAll(
					() -> assertEquals( List.of( expected ), query.list() ),
					() -> assertEquals( 1L, query.getResultCount() )
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "*", "distinct t.id" })
	void correlatedCountReturnsZeroForUnlinkedRows(String argument, EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select x.id, (select count(%s) from Thing t full join t.otherThing o
								where t.id = x.id and o.id is not null)
						from Thing x
						""".formatted( argument ),
				new Object[] { LINKED_THING_ID, 1L },
				new Object[] { UNLINKED_THING_ID, 0L }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "t.id", "t.id + 1" })
	void distinctCountWithCorrelatedDisjunction(String argument, EntityManagerFactoryScope scope) {
		// The linked Thing always qualifies, and the unlinked Thing qualifies for itself.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(distinct %s) from Thing t full join t.otherThing o
								where t.id = x.id or exists (
									select 1 from Thing u where u.id = t.id and u.otherThing is not null
								))
						from Thing x
						""".formatted( argument ),
				List.of( 1L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void distinctCountWithNestedCorrelation(EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(distinct t.id) from Thing t full join t.otherThing o
								where exists (
									select 1 from Thing u where u.id = t.id and u.id = x.id and u.otherThing is not null
								))
						from Thing x
						""",
				List.of( 0L, 1L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = TiDBDialect.class, reason = TIDB_CORRELATED_AGGREGATE_BUG)
	void outerIdIsAddedOnceToCount(EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(*) + x.id from Thing t full join t.otherThing o)
						from Thing x
						""",
				List.of( 4L, 5L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = TiDBDialect.class, reason = TIDB_CORRELATED_AGGREGATE_BUG)
	void subtractingEmptyCountPreservesOuterId(EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select x.id - count(*) from Thing t full join t.otherThing o where t.id < 0)
						from Thing x
						""",
				List.of( LINKED_THING_ID, UNLINKED_THING_ID )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = ORACLE_CORRELATED_COUNT_BUG
	)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void distinctCountWithNullExtendedOuterArgument(EntityManagerFactoryScope scope) {
		assertNullExtendedOuterArgument( scope, null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialect(
			value = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			matchSubTypes = false
	)
	void hintedDistinctCountWithNullExtendedOuterArgument(EntityManagerFactoryScope scope) {
		assertNullExtendedOuterArgument( scope, NO_QUERY_TRANSFORMATION );
	}

	private void assertNullExtendedOuterArgument(EntityManagerFactoryScope scope, String hint) {
		// The unlinked Thing has no outer OtherThing, so both ids qualify.
		assertCorrelatedCounts(
				scope,
				hint,
				"""
						select (select count(distinct case when x.id is null or o.id = x.id then o.id end)
								from Thing t full join t.otherThing o)
						from Thing a left join a.otherThing x
						""",
				List.of( 1L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = ORACLE_CORRELATED_COUNT_BUG
	)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void distinctCountUsesFallbackFromOuterRow(EntityManagerFactoryScope scope) {
		assertFallbackFromOuterRow( scope, null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialect(
			value = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			matchSubTypes = false
	)
	void hintedDistinctCountUsesFallbackFromOuterRow(EntityManagerFactoryScope scope) {
		assertFallbackFromOuterRow( scope, NO_QUERY_TRANSFORMATION );
	}

	private void assertFallbackFromOuterRow(EntityManagerFactoryScope scope, String hint) {
		// The fallback is already present for x=1 and adds a distinct value for x=2.
		assertJoinRowsWithHint(
				scope,
				hint,
				"""
						select x.id, (select count(distinct coalesce(t.id, x.id + 1))
								from Thing t full join t.otherThing o)
						from Thing x
						""",
				new Object[] { 1L, 2L },
				new Object[] { 2L, 3L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(
			dialectClass = TiDBDialect.class,
			reason = "TiDB cannot resolve the outer id in WHERE when it also appears inside and outside count()"
	)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void outerIdInsideAndOutsideAggregate(EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select x.id + count(t.id + x.id)
								from Thing t full join t.otherThing o where t.id = x.id and t.id = 2)
						from Thing x
						""",
				List.of( 1L, 3L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = ORACLE_CORRELATED_COUNT_BUG
	)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void distinctCountWithCorrelatedArgument(EntityManagerFactoryScope scope) {
		assertCorrelatedArgument( scope, null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialect(
			value = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			matchSubTypes = false
	)
	void hintedDistinctCountWithCorrelatedArgument(EntityManagerFactoryScope scope) {
		assertCorrelatedArgument( scope, NO_QUERY_TRANSFORMATION );
	}

	private void assertCorrelatedArgument(EntityManagerFactoryScope scope, String hint) {
		assertCorrelatedCounts(
				scope,
				hint,
				"""
						select (select count(distinct case when t.id = x.id then o.id else null end)
								from Thing t full join t.otherThing o)
						from Thing x
						""",
				List.of( 0L, 1L )
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "o.id", "2 * (o.id + 1)" })
	void distinctCountWithCorrelatedOnClause(String argument, EntityManagerFactoryScope scope) {
		assertDistinctCountWithCorrelatedOnClause( argument, scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void distinctCountWithCorrelatedArgumentAndOnClause(EntityManagerFactoryScope scope) {
		assertDistinctCountWithCorrelatedOnClause( "o.id + x.id", scope );
	}

	private void assertDistinctCountWithCorrelatedOnClause(String argument, EntityManagerFactoryScope scope) {
		// Only the linked Thing can match an OtherThing, leaving one or both unmatched.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(distinct %s) from Thing t full join t.otherThing o on t.id = x.id
								where t.id is null)
						from Thing x
						""".formatted( argument ),
				List.of( 1L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinOnClauseReferencesOutermostQuery(EntityManagerFactoryScope scope) {
		// For x.id = 1, id 2 is unmatched on both sides. For x.id = 2, both pairs match.
		assertCorrelatedCounts(
				scope,
				"""
						select (select (select count(*) from Thing a
								full join Thing b on abs(a.id) = b.id and a.id <= x.id)
							from Thing t where t.id = x.id)
						from Thing x
						""",
				List.of( 3L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinOnClauseReferencesUpdateTarget(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			// One matching pair leaves two unmatched rows. A null foreign key leaves all four unmatched.
			final var update = session.createMutationQuery( """
					update Thing t set t.name = (
						select case when count(*) = 3 then 'linked' when count(*) = 4 then 'unlinked' end
						from OtherThing a full join OtherThing b on abs(a.id) = b.id and a.id = fk(t.otherThing)
					)
					""" );
			assertEquals( 2, update.execute() );
			assertEquals( "linked", session.find( Thing.class, LINKED_THING_ID ).name );
			assertEquals( "unlinked", session.find( Thing.class, UNLINKED_THING_ID ).name );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinOnClauseReferencesDeleteTarget(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var session = entityManager.unwrap( Session.class );
			final var delete = session.createMutationQuery( """
					delete from Thing t where (
						select count(*) from OtherThing a
						full join OtherThing b on abs(a.id) = b.id and a.id = fk(t.otherThing)
					) = 4
					""" );
			assertEquals( 1, delete.execute() );
			final var remainingIds = session.createSelectionQuery( "select t.id from Thing t", Long.class ).list();
			assertEquals( List.of( LINKED_THING_ID ), remainingIds );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "10 / (o.id - :excluded)", "10 / coalesce(o.id, 0)" })
	void distinctCountSkipsFilteredRows(String argument, EntityManagerFactoryScope scope) {
		assertSingleQualifyingDistinctValue( scope, argument );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	void correlatedDistinctCountEvaluatesVolatileArgumentOnce(EntityManagerFactoryScope scope) {
		assertSingleQualifyingDistinctValue( scope, "o.id * 10 + rand()" );
	}

	private void assertSingleQualifyingDistinctValue(EntityManagerFactoryScope scope, String argument) {
		scope.inTransaction( session -> {
			// The full join preserves both OtherThings. Excluding one id also removes all null-extended ids.
			final var hql = """
					select (select count(distinct %s) from Thing t full join t.otherThing o on t.id = x.id
							where o.id <> :excluded)
					from Thing x
					""".formatted( argument );
			final var counts = session.createQuery( hql, Long.class )
					.setParameter( "excluded", LINKED_OTHER_THING_ID )
					.getResultList();
			assertEquals( List.of( 1L, 1L ), counts );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void correlatedCountOfUnmatchedOtherThings(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select (select count(o.id) from Thing t full join t.otherThing o
							on t.id = x.id and :enabled = 1 where t.id is null)
					from Thing x order by fk(x.otherThing) nulls last
					""";
			final var query = session.createQuery( hql, Long.class );
			// Only the linked outer Thing can remove an OtherThing from the unmatched rows.
			assertEquals( List.of( 1L, 2L ), query.setParameter( "enabled", 1 ).getResultList() );
			assertEquals( List.of( 2L, 2L ), query.setParameter( "enabled", 0 ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void arithmeticOnCountWithCorrelatedOnClause(EntityManagerFactoryScope scope) {
		// One match gives three rows. Without a match, both sides contribute two rows each.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(*) + 1 from Thing t full join t.otherThing o on t.id = x.id)
						from Thing x
						""",
				List.of( 4L, 5L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void distinctCountOfBothSidesWithCorrelatedOnClause(EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(distinct coalesce(t.id, -o.id))
								from Thing t full join t.otherThing o on t.id = x.id)
						from Thing x
						""",
				List.of( 3L, 4L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void distinctCountOfUnmatchedElementsWithNestedCorrelation(EntityManagerFactoryScope scope) {
		// Only the unlinked outer Thing admits the single unmatched OtherThing.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(distinct o.id) from Thing t full join t.otherThing o
								where t.id is null and exists (
									select 1 from Thing u where u.id = x.id and u.otherThing is null
								))
						from Thing x
						""",
				List.of( 0L, 1L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void correlatedDistinctCountIncludesNullExtendedValue(EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(distinct coalesce(o.id, -1))
								from Thing t full join t.otherThing o on t.id = x.id)
						from Thing x
						""",
				List.of( 3L, 3L )
		);
	}

	private void assertCorrelatedCounts(EntityManagerFactoryScope scope, String hql, List<Long> expected) {
		assertCorrelatedCounts( scope, null, hql, expected );
	}

	private void assertCorrelatedCounts(EntityManagerFactoryScope scope, String hint, String hql, List<Long> expected) {
		scope.inTransaction( session -> {
			final var counts = queryWithHint( session, hql, Long.class, hint );
			assertThat( counts ).containsExactlyInAnyOrderElementsOf( expected );
		} );
	}

	private static <T> List<T> queryWithHint(EntityManager session, String hql, Class<T> type, String hint) {
		if ( hint == null ) {
			return session.createQuery( hql, type ).getResultList();
		}
		return session.unwrap( Session.class ).createQuery( hql, type ).addQueryHint( hint ).getResultList();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void bothAssociationDirectionsReturnThreeRows(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			var result1 =
					session.createQuery( "select t, o from Thing t full join t.otherThing o", Object[].class )
							.getResultList();
			assertEquals( 3, result1.size() );
			var result2 =
					session.createQuery( "select t, o from OtherThing o full join o.things t", Object[].class )
							.getResultList();
			assertEquals( 3, result2.size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void nullRootIdsSortLastWhenSelectingBothIds(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var result =
					session.createQuery(
							"select t.id, o.id from Thing t full join t.otherThing o order by t.id nulls last, o.id",
							Object[].class
					).getResultList();
			assertThat( result ).containsExactly(
					new Object[] { LINKED_THING_ID, LINKED_OTHER_THING_ID },
					new Object[] { UNLINKED_THING_ID, null },
					new Object[] { null, UNLINKED_OTHER_THING_ID }
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void nullRootIdsSortLastWhenSelectingOnlyRootId(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var result =
					session.createQuery(
							"select t.id from Thing t full join t.otherThing o order by t.id nulls last",
							Long.class
					).getResultList();
			assertThat( result ).containsExactly( LINKED_THING_ID, UNLINKED_THING_ID, null );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void existsFindsUnmatchedRowsInNestedFullJoin(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var result =
					session.createQuery(
							"""
									select t.id from Thing t
										full join t.otherThing o
										where exists (select 1 from Thing t2 full join t2.otherThing o2 where o2.id is null)
									""",
							Long.class
					).getResultList();
			assertEquals( 3, result.size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void outerOrderingPreservesScalarSubqueryResult(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var result =
					session.createQuery(
							"""
									select t.id from Thing t full join t.otherThing o
										where t.id = (select max(t2.id) from Thing t2)
										order by o.id
									""",
							Long.class
					).getResultList();
			assertEquals( List.of( UNLINKED_THING_ID ), result );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void correlatedDistinctCountOfUnmatchedRows(EntityManagerFactoryScope scope) {
		final var hql = """
				select (select count(distinct b.id)
						from Thing a full join Thing b on a.id = b.id and a.id = x.id
						where a.id is null)
				from Thing x
				""";
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			final var counts = session.createQuery( hql, Long.class ).getResultList();
			assertThat( counts ).containsExactly( 1L, 1L );
			inspector.assertExecutedCount( 1 );
			if ( !new DialectFeatureChecks.SupportsUnionInSubquery().apply( scope.getDialect() ) ) {
				assertThat( inspector.getLastQuery() ).doesNotContainPattern( "(?i)\\bunion\\b" );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			majorVersion = 18,
			reason = "Oracle 18 loses the outer correlation even with NO_QUERY_TRANSFORMATION"
	)
	void leftJoinPreservesCorrelationToOuterId(EntityManagerFactoryScope scope) {
		// Only x.id = 1 permits a match. The trailing join needs the original outer scope.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(*) from Thing a full join Thing b on a.id + x.id = b.id
								left join Thing c on b.id + 1 = c.id)
						from Thing x
						""",
				List.of( 3L, 4L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void havingFiltersByCorrelatedDistinctCount(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// All names are null. Only x.id = 2 adds a third distinct value to the group.
			final var hql = """
					select x.id from Thing x where exists (
						select 1 from Thing t full join t.otherThing o
						group by t.name
						having count(distinct coalesce(t.id, x.id + 1)) = 3
					)
					""";
			assertEquals( List.of( UNLINKED_THING_ID ), session.createQuery( hql, Long.class ).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = ORACLE_CORRELATED_COUNT_BUG
	)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void distinctCountUsesOuterCollectionElement(EntityManagerFactoryScope scope) {
		assertOuterCollectionElement( scope, null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialect(
			value = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			matchSubTypes = false
	)
	void hintedDistinctCountUsesOuterCollectionElement(EntityManagerFactoryScope scope) {
		assertOuterCollectionElement( scope, NO_QUERY_TRANSFORMATION );
	}

	private void assertOuterCollectionElement(EntityManagerFactoryScope scope, String hint) {
		// Only the linked owner has an element to supply a third distinct value.
		assertCorrelatedCounts(
				scope,
				hint,
				"""
						select (select count(distinct coalesce(t.id, x.id + 2))
								from Thing t full join t.otherThing o)
						from OtherThing y left join y.associatedThings x
						""",
				List.of( 2L, 3L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			reason = ORACLE_CORRELATED_COUNT_BUG
	)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void distinctCountUsesIdFromDerivedRoot(EntityManagerFactoryScope scope) {
		assertIdFromDerivedRoot( scope, null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialect(
			value = OracleDialect.class,
			majorVersion = 23,
			versionMatchMode = VersionMatchMode.OLDER,
			matchSubTypes = false
	)
	void hintedDistinctCountUsesIdFromDerivedRoot(EntityManagerFactoryScope scope) {
		assertIdFromDerivedRoot( scope, NO_QUERY_TRANSFORMATION );
	}

	private void assertIdFromDerivedRoot(EntityManagerFactoryScope scope, String hint) {
		assertCorrelatedCounts(
				scope,
				hint,
				"""
						select (select count(distinct coalesce(t.id, x.id + 1))
								from Thing t full join t.otherThing o)
						from (select y.id as id from Thing y) x
						""",
				List.of( 2L, 3L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedAggregateIgnoresUnusedVolatileProjection(EntityManagerFactoryScope scope) {
		// Only the two rows with a non-null Thing id contribute, regardless of the outer random value.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(x.id + t.id) from Thing t full join t.otherThing o)
						from (select y.id as id, rand() as unused from Thing y) x
						""",
				List.of( 2L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedAggregatePreservesDuplicateNullDerivedRows(EntityManagerFactoryScope scope) {
		// Both outer rows have a null name. Each must count the two Things exactly once.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(case when x.name is null then t.id end)
								from Thing t full join t.otherThing o)
						from (select y.name as name from Thing y) x
						""",
				List.of( 2L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedCountUsesOuterRandomValue(EntityManagerFactoryScope scope) {
		assertCorrelatedAggregateWithVolatileProjection( scope, "rand()" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsUuidGeneration.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedCountUsesOuterUuid(EntityManagerFactoryScope scope) {
		// Rejoining a second copy of the derived table cannot recover the original UUID.
		final var function = SupportsUuidGeneration.functionName( scope.getDialect() );
		assertCorrelatedAggregateWithVolatileProjection( scope, "function(" + function + " as String)" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsUuidGeneration.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedCountUsesOuterUuidAsCaseResult(EntityManagerFactoryScope scope) {
		assertOuterUuidCaseCount( scope, "case when a.id = 1 then x.r end" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsUuidGeneration.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(
			dialectClass = MySQLDialect.class,
			reason = "MySQL counts two distinct UUIDs for a single outer row in the correlated CASE expression"
	)
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			reason = "ORA-00979: Oracle rejects the local id in COUNT(DISTINCT CASE ...) returning an outer SYS_GUID()"
	)
	void correlatedDistinctCountUsesOuterUuidAsCaseResult(EntityManagerFactoryScope scope) {
		assertOuterUuidCaseCount( scope, "distinct case when a.id > 0 then x.r end" );
	}

	private void assertOuterUuidCaseCount(EntityManagerFactoryScope scope, String argument) {
		final var function = SupportsUuidGeneration.functionName( scope.getDialect() );
		final var hql = """
				select (select count(%s)
						from Thing a full join Thing b on a.id = b.id)
				from (select function(%s as String) as r from Thing t) x
				""".formatted( argument, function );
		assertCorrelatedCounts( scope, hql, List.of( 1L, 1L ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(
			dialectClass = SybaseASEDialect.class,
			reason = "ASE error 146: aggregate argument references a column from the outer query"
	)
	void distinctCaseCountsOnlyNonNullOuterValues(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select x.id,
							(select count(distinct case when a.id > 0 then x.r end) from Thing a),
							(select count(distinct case when a.id > 0 then x.r end) from Thing a where a.id < 0),
							(select count(distinct case when a.id > 0 then a.id end) from Thing a)
						from (select t.id as id, nullif(t.id, 1L) as r from Thing t) x
						""",
				new Object[] { 1L, 0L, 0L, 2L },
				new Object[] { 2L, 1L, 0L, 2L }
		);
	}

	private void assertCorrelatedAggregateWithVolatileProjection(EntityManagerFactoryScope scope, String expression) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(case when x.r is not null then t.id end)
								from Thing t full join t.otherThing o)
						from (select %s as r from Thing y) x
						""".formatted( expression ),
				List.of( 2L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void correlatedAggregatePreservesNullAndEmptyInput(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select x.id, (select max(case when t.id = 1 then x.r end)
								from Thing t full join t.otherThing o where t.id = x.id and t.id = 1)
						from (select y.id as id, nullif(y.id, 1L) as r from Thing y) x
						""",
				new Object[] { 1L, null },
				new Object[] { 2L, null }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@CsvSource({ "'', 2", "where t.id = 1, 1", "where t.id < 0, 0" })
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void correlatedCountWithNullableDerivedOperand(String restriction, long expected, EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(x.r + t.id) from Thing t full join t.otherThing o %s)
						from (select nullif(y.id, 1L) as r from Thing y) x
						""".formatted( restriction ),
				List.of( 0L, expected )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@SkipForDialect(dialectClass = HANADialect.class, reason = HANA_CORRELATED_AGGREGATE)
	void correlatedAggregatePreservesDerivedValue(EntityManagerFactoryScope scope) {
		assertJoinRows(
				scope,
				"""
						select x.r, (select max(case when t.id = 1 then x.r end)
								from Thing t full join t.otherThing o)
						from (select y.id + 10L as r from Thing y) x
						""",
				new Object[] { 11L, 11L },
				new Object[] { 12L, 12L }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@ValueSource(strings = {
			"count(case when x.r is not null then t.id else null end)",
			"count(case when x.r is not null then t.id end) + 0",
			"count(case when x.r is not null and t.id is not null then 1 end)",
			"count(case when x.r >= 0 then t.id end)",
			"count(t.id) filter(where x.r is not null)",
			"count(t.id - x.r)",
			"count(x.r * t.id)",
			"count(x.r + t.id) + 0"
	})
	void correlatedCountVariations(String aggregate, EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select %s from Thing t full join t.otherThing o)
						from (select rand() as r from Thing y) x
						""".formatted( aggregate ),
				List.of( 2L, 2L )
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInCorrelatedSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportLimitCheck.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@CsvSource({ "count(*), 1", "count(x.id + t.id), 0" })
	void correlatedAggregateInSortExpression(String selection, long expected, EntityManagerFactoryScope scope) {
		assertCorrelatedCounts(
				scope,
				"""
						select (select %s from Thing t full join t.otherThing o
								group by o.id order by count(x.id + t.id) fetch first 1 row only)
						from Thing x
						""".formatted( selection ),
				List.of( expected, expected )
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "count(x.r + t.id)", "count(case when x.r is not null then t.id else null end)" })
	@RequiresDialectFeature(feature = SupportsRand.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInCorrelatedSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportLimitCheck.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedAggregateWithGroupingAndOrdering(String aggregate, EntityManagerFactoryScope scope) {
		// All names are null, so the two Things and the unmatched owner form a single group.
		assertCorrelatedCounts(
				scope,
				"""
						select (select %1$s from Thing t full join t.otherThing o
								group by t.name having %1$s > 1
								order by max(t.id) fetch first 1 row only)
						from (select rand() as r from Thing y) x
						""".formatted( aggregate ),
				List.of( 2L, 2L )
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSubqueryInSelect.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@CsvSource({
			"sum(floor(t.id + x.r)), 3",
			"max(case when t.id = 1 then floor(x.r) end), 0"
	})
	void scalarAggregateWithLocalAndOuterColumns(String expression, int expected, EntityManagerFactoryScope scope) {
		assertScalarAggregate( scope, expression, expected );
	}

	private static void assertScalarAggregate(EntityManagerFactoryScope scope, String expression, int expected) {
		scope.inTransaction( session -> {
			// A non-null fraction strictly between zero and one, independent of the random draw.
			final var hql = """
					select (select %s from Thing t full join Thing u on t.id = u.id)
					from (select 0.25 + 0.5 * rand() as r from Thing y) x
					""".formatted( expression );
			assertThat( session.createQuery( hql, Object.class ).getResultList() ).hasSize( 2 ).allSatisfy( value ->
					assertThat( ( (Number) value ).doubleValue() ).isEqualTo( expected ) );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportLimitCheck.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	@CsvSource({
			"sum(x.r + t.id), 2, 3",
			"avg(t.id + x.r), 1, 1.5",
			"max(x.r + t.id), 1, 2",
			"min(t.id + x.r), 1, 1"
	})
	void aggregateUsesSameOuterOperand(
			String aggregate,
			double factor,
			double constant,
			EntityManagerFactoryScope scope
	) {
		scope.inTransaction( session -> {
			final var hql = """
					select x.r, (select %s from Thing t full join t.otherThing o)
					from (select rand() as r from Thing y order by y.id fetch first 2 rows only) x
					""".formatted( aggregate );
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).hasSize( 2 ).allSatisfy( row -> {
				final var outer = (Number) row[0];
				assertThat( ( (Number) row[1] ).doubleValue() )
						.isCloseTo( factor * outer.doubleValue() + constant, offset( 0.000001 ) );
			} );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = {
			"max(case when t.id = 1 then x.r end)",
			"min(case when t.id = 1 then x.r else null end)",
			"max(case when t.id = 1 then x.r else null end)",
			"max(case when t.id = 1 then x.r end) + 0",
			"max(case when t.id = 1 then x.r + 0 end)",
			"min(x.r) filter(where t.id = 1)",
			"max(case when t.id = 1 then x.r when t.id = 2 then x.r end)"
	})
	@RequiresDialectFeature(feature = SupportsRand.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSubqueryInSelect.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportLimitCheck.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedAggregateReturnsExactOuterValue(String aggregate, EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			// Keep both rows and prevent inlining rand() at each reference.
			final var hql = """
					select x.r, (select %s
							from Thing t full join t.otherThing o)
					from (select rand() as r from Thing y order by y.id fetch first 2 rows only) x
					""".formatted( aggregate );
			final var rows = session.createQuery( hql, Object[].class ).getResultList();
			assertThat( rows ).hasSize( 2 ).allSatisfy( row ->
					assertThat( row[1] ).isNotNull().isEqualTo( row[0] ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@RequiresDialectFeature(feature = SupportsRand.class)
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = HSQL_CORRELATED_AGGREGATE_BUG)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = SQL_SERVER_CORRELATED_AGGREGATE)
	void correlatedAggregateUsesCurrentDerivedRow(EntityManagerFactoryScope scope) {
		// Both values must come from the same outer row.
		assertCorrelatedCounts(
				scope,
				"""
						select (select count(x.id + x.r + t.id) from Thing t full join t.otherThing o)
						from (select y.id as id, rand() as r from Thing y) x
						""",
				List.of( 2L, 2L )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void arithmeticFullJoinFollowedByLeftJoin(EntityManagerFactoryScope scope) {
		assertChainedJoinRows(
				scope,
				"left join Thing c on b.id + 1 = c.id",
				new Object[] { LINKED_THING_ID, UNLINKED_THING_ID, null },
				new Object[] { UNLINKED_THING_ID, null, null },
				new Object[] { null, LINKED_THING_ID, UNLINKED_THING_ID }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void arithmeticFullJoinFollowedByRightJoin(EntityManagerFactoryScope scope) {
		assertChainedJoinRows(
				scope,
				"right join Thing c on b.id = c.id",
				new Object[] { LINKED_THING_ID, UNLINKED_THING_ID, UNLINKED_THING_ID },
				new Object[] { null, LINKED_THING_ID, LINKED_THING_ID }
		);
	}

	private void assertChainedJoinRows(EntityManagerFactoryScope scope, String join, Object[]... expected) {
		// The first ON requires a match check that must not leak into the next ON on TiDB.
		final var hql = "select a.id, b.id, c.id from Thing a full join Thing b on a.id + 1 = b.id " + join;
		assertJoinRows( scope, hql, expected );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { false, true })
	void derivedFullJoinFollowedByRightJoin(boolean cte, EntityManagerFactoryScope scope) {
		final var source = "(select x.id as id from Thing x)";
		final var hql = ( cte ? "with D as " + source + " " : "" )
						+ "select a.id, b.id, c.id from Thing a full join " + ( cte ? "D" : source )
						+ " b on a.id + 1 = b.id right join Thing c on b.id = c.id";
		assertJoinRows(
				scope,
				hql,
				new Object[] { LINKED_THING_ID, UNLINKED_THING_ID, UNLINKED_THING_ID },
				new Object[] { null, LINKED_THING_ID, LINKED_THING_ID }
		);
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(booleans = { false, true })
	void leftJoinPreservesDuplicateNullMatches(boolean cte, EntityManagerFactoryScope scope) {
		// Both all-null rows match both Things. Neither is an unmatched right row.
		final var source = "(select x.name as name from Thing x)";
		final var hql = ( cte ? "with D as " + source + " " : "" )
						+ "select a.id, b.name, c.id from Thing a full join " + ( cte ? "D" : source )
						+ " b on coalesce(a.name, 'x') = coalesce(b.name, 'x')"
						+ " left join Thing c on a.id + 1 = c.id";
		assertJoinRows(
				scope,
				hql,
				new Object[] { LINKED_THING_ID, null, UNLINKED_THING_ID },
				new Object[] { LINKED_THING_ID, null, UNLINKED_THING_ID },
				new Object[] { UNLINKED_THING_ID, null, null },
				new Object[] { UNLINKED_THING_ID, null, null }
		);
	}

	private static void prepareItems(EntityManagerFactoryScope scope) {
		scope.inTransaction( session -> {
			final var first = new SpecialItem();
			first.id = 1L;
			first.label = "first";
			session.persist( first );

			final var second = new Item();
			second.id = 2L;
			second.label = "second";
			second.info = new Info();
			second.info.related = first;
			session.persist( second );

			final var detail = new Detail();
			detail.id = 1L;
			detail.description = "detail";
			session.persist( detail );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "a.id = b.id", "abs(a.id) = b.id" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void inheritedAttributePreservesUnmatchedItems(String predicate, EntityManagerFactoryScope scope) {
		prepareItems( scope );
		assertJoinRows(
				scope,
				"select a.label, b.label from SpecialItem a full join Item b on " + predicate,
				new Object[] { "first", "first" },
				new Object[] { null, "second" }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void secondaryTablePreservesUnmatchedItems(EntityManagerFactoryScope scope) {
		prepareItems( scope );
		assertJoinRows(
				scope,
				"select d.description, i.id from Detail d full join Item i on d.id = i.id",
				new Object[] { "detail", 1L },
				new Object[] { null, 2L }
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void fullJoinThroughEmbeddable(EntityManagerFactoryScope scope) {
		prepareItems( scope );
		assertJoinRows(
				scope,
				"select a.id, b.id from Item a full join a.info.related b",
				new Object[] { 1L, null },
				new Object[] { 2L, 1L },
				new Object[] { null, 2L }
		);
	}

	private void assertJoinRows(EntityManagerFactoryScope scope, String hql, Object[]... expected) {
		assertJoinRowsWithHint( scope, null, hql, expected );
	}

	private void assertJoinRowsWithHint(EntityManagerFactoryScope scope, String hint, String hql, Object[]... expected) {
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			final var rows = queryWithHint( session, hql, Object[].class, hint );
			assertThat( rows ).containsExactlyInAnyOrder( expected );
			inspector.assertExecutedCount( 1 );
			if ( !new DialectFeatureChecks.SupportsSubqueryInOnClause().apply( scope.getDialect() ) ) {
				assertNoSubqueryInOnClause( inspector.getLastQuery() );
			}
		} );
	}

	private static void assertNoSubqueryInOnClause(String sql) {
		assertThat( sql ).doesNotContainPattern( "(?is)\\bon\\b(?:(?!\\b(?:join|where|union)\\b).)*\\(\\s*select\\b" );
	}

	@Entity(name = "Item")
	@Inheritance(strategy = JOINED)
	static class Item {
		@Id
		Long id;
		String label;
		@Embedded
		Info info;
	}

	@Embeddable
	static class Info {
		@ManyToOne
		Item related;
	}

	@Entity(name = "SpecialItem")
	static class SpecialItem extends Item {
	}

	@Entity(name = "Detail")
	@SecondaryTable(name = "detail_text")
	@SecondaryRow(table = "detail_text", optional = false)
	static class Detail {
		@Id
		Long id;
		@Column(table = "detail_text")
		String description;
	}

	@Entity(name = "Thing")
	static class Thing {
		@Id
		Long id;
		String name;
		@ManyToOne
		OtherThing otherThing;

		Thing() {
		}

		Thing(long id) {
			this.id = id;
		}
	}

	// Keep the formula out of entity projections that legitimately null-extend Thing.
	@Entity(name = "FormulaThing")
	@Table(name = "Thing")
	static class FormulaThing {
		@Id
		Long id;
		@Formula("2 / coalesce(id, 0)")
		Long quotient;
		@Formula("id + 1")
		Long nextId;
		@Formula("nextval('" + SEQUENCE_NAME + "')")
		Long sequenceValue;
		@Column(name = "num")
		@ColumnTransformer(read = "coalesce(num, 0) + nextval('" + SEQUENCE_NAME + "')")
		Long transformedValue;
	}

	// Let schema export and scope.dropData() manage the sequence without consuming values during setup.
	@Entity(name = "SequenceHolder")
	static class SequenceHolder {
		@Id
		@GeneratedValue(strategy = SEQUENCE, generator = SEQUENCE_NAME)
		@SequenceGenerator(name = SEQUENCE_NAME, sequenceName = SEQUENCE_NAME, allocationSize = 1)
		Long id;
	}

	@Entity(name = "OtherThing")
	static class OtherThing {
		@Id
		Long id;
		@ElementCollection
		List<Long> numbers = new ArrayList<>();
		@OneToMany
		Set<Thing> things = new HashSet<>();

		@OneToMany(mappedBy = "otherThing")
		Set<Thing> associatedThings = new HashSet<>();

		@ManyToMany
		@Bag
		@JoinTable(name = "duplicate_links")
		List<Thing> bag = new ArrayList<>();

		@ManyToMany
		@OrderColumn(name = "link_position")
		@JoinTable(name = "indexed_links")
		List<Thing> indexedThings = new ArrayList<>();

		@ManyToMany
		@Bag
		@JoinTable(
				name = "indexed_links",
				joinColumns = @JoinColumn(name = "OtherThing_id", insertable = false, updatable = false),
				inverseJoinColumns = @JoinColumn(name = "indexedThings_id", insertable = false, updatable = false)
		)
		@SQLJoinTableRestriction("link_position < 2")
		List<Thing> restrictedBag = new ArrayList<>();

		@ManyToMany
		@JoinTable(
				name = "OtherThing_Thing",
				joinColumns = @JoinColumn(name = "OtherThing_id", insertable = false, updatable = false),
				inverseJoinColumns = @JoinColumn(name = "things_id", insertable = false, updatable = false)
		)
		@SQLJoinTableRestriction("OtherThing_id < 0")
		Set<Thing> restrictedThings = new HashSet<>();

		OtherThing() {
		}

		OtherThing(long id) {
			this.id = id;
		}
	}

	public static class SupportsOrderedSequenceInQueryExpressions implements DialectFeatureCheck {
		static boolean supportsFormula(Dialect dialect) {
			return dialect instanceof H2Dialect || dialect.getSequenceSupport()
					.getSelectSequenceNextValString( SEQUENCE_NAME ).equals( "nextval('" + SEQUENCE_NAME + "')" );
		}

		static String sequenceFunction(Dialect dialect, String nextValue) {
			if ( dialect instanceof HSQLDialect ) {
				return """
						create function full_join_next_id() returns bigint
						not deterministic reads sql data return %s
						""".formatted( nextValue );
			}
			if ( dialect instanceof InformixDialect ) {
				// Informix permits NEXTVAL in a SELECT inside SPL, but not in a subquery.
				return """
						create function full_join_next_id() returning bigint;
							define next_id bigint;
							select %s into next_id from informix.systables where tabid = 1;
							return next_id;
						end function
						""".formatted( nextValue );
			}
			return null;
		}

		@Override
		public boolean apply(Dialect dialect) {
			// Spanner returns bit-reversed values unless the dialect reverses them back.
			if ( dialect instanceof SpannerDialect spanner ) {
				return spanner.useIntegerForPrimaryKey();
			}
			if ( dialect instanceof SpannerPostgreSQLDialect spanner ) {
				return spanner.useIntegerForPrimaryKey();
			}
			// NEXT VALUE FOR (or NEXTVAL) in a derived table or a join predicate.
			return dialect.getSequenceSupport().supportsSequences()
					&& !( dialect instanceof DB2Dialect || dialect instanceof HANADialect
						|| dialect instanceof OracleDialect || dialect instanceof SQLServerDialect );
		}
	}

	public static class SupportsSequenceReadExpression implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return new SupportsOrderedSequenceInQueryExpressions().apply( dialect )
					&& SupportsOrderedSequenceInQueryExpressions.supportsFormula( dialect );
		}
	}

	public static class SupportsRand implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return DialectFeatureChecks.definesFunction( dialect, "rand" );
		}
	}
}
