package org.hibernate.temporal.bitemporal;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.assertj.core.groups.Tuple;
import org.hibernate.Hibernate;
import org.hibernate.SessionCreationOption.EffectiveAt;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;

/// HQL restrictions must apply to every occurrence of a bitemporal entity,
/// including joined tables, subqueries, CTEs, and branches of a set operation.
/// Every query runs against four views of the same data:
///
/// | View | System time | Business time |
/// |------|-------------|---------------|
/// | CURRENT | now | now |
/// | SYSTEM_TIME | recorded, before corrections | now |
/// | BUSINESS_TIME | now | June 2020 |
/// | BOTH | recorded, before corrections | June 2020 |
///
/// A null instant in either creation option selects the current time. Thus,
/// selecting only one historical axis leaves the other axis at its default.
/// Each invocation opens a fresh session and uses literal expected results.
///
/// The initial contract amounts are 10, 20, 30, 40 in 2020, and 100, 200, 300
/// from 2021 onward. Later corrections change these to 11, 21, 31, 40 and
/// 110, 210, 310, respectively. A new current contract with amount 400 is then
/// recorded. Alpha's name is also corrected independently in both periods.
/// Customer 3 exists in every business view, but its contract 301 exists only
/// in 2020. Customer 4 has no contracts; customer 5 is recorded later and also
/// has no contracts. These cases expose missing restrictions on either side
/// of joins and incorrect outer joins.
@DomainModel(annotatedClasses = {
		BitemporalQueryTest.Customer.class,
		BitemporalQueryTest.Contract.class
})
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
		@Setting(name = FLUSH_QUEUE_TYPE, value = "graph")
})
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class BitemporalQueryTest {
	private static final Instant Y2020_START = Instant.parse( "2020-01-01T00:00:00Z" );
	private static final Instant Y2020 = Instant.parse( "2020-06-01T00:00:00Z" );
	private static final Instant Y2021_START = Instant.parse( "2021-01-01T00:00:00Z" );
	private static Instant recorded;

	/// Record both business periods, capture the initial system state, then correct
	/// names and amounts and introduce rows absent from the earlier system state.
	@BeforeAll
	static void createHistory(SessionFactoryScope scope) {
		// Record the customers, including one whose only contract ends in 2021 and one with none.
		scope.inTransaction( session -> {
			session.persist( new Customer( 1L, 1, Y2020_START, Y2021_START, "Alpha 2020" ) );
			session.persist( new Customer( 2L, 1, Y2020_START, Y2021_START, "Beta 2020" ) );
			session.persist( new Customer( 3L, 1, Y2020_START, null, "Former" ) );
			session.persist( new Customer( 4L, 1, Y2020_START, null, "Empty" ) );
		} );

		// Record the current customer periods in a new session, reusing their entity ids.
		scope.inTransaction( session -> {
			session.persist( new Customer( 1L, 2, Y2021_START, null, "Alpha 2021" ) );
			session.persist( new Customer( 2L, 2, Y2021_START, null, "Beta 2021" ) );
		} );

		// Select 2020 while recording the old contracts and references to their customers.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				final var alpha = session.getReference( Customer.class, 1L );
				final var beta = session.getReference( Customer.class, 2L );
				final var past = session.getReference( Customer.class, 3L );
				session.persist( new Contract( 101L, 1, Y2020_START, Y2021_START, 10, alpha ) );
				session.persist( new Contract( 102L, 1, Y2020_START, Y2021_START, 20, alpha ) );
				session.persist( new Contract( 201L, 1, Y2020_START, Y2021_START, 30, beta ) );
				session.persist( new Contract( 301L, 1, Y2020_START, Y2021_START, 40, past ) );
			} );
		}

		// Record the current contracts, with two contracts belonging to Alpha and one to Beta.
		scope.inTransaction( session -> {
			final var alpha = session.getReference( Customer.class, 1L );
			final var beta = session.getReference( Customer.class, 2L );
			session.persist( new Contract( 101L, 2, Y2021_START, null, 100, alpha ) );
			session.persist( new Contract( 102L, 2, Y2021_START, null, 200, alpha ) );
			session.persist( new Contract( 201L, 2, Y2021_START, null, 300, beta ) );
		} );

		// Keep the initial commits, recorded, and subsequent corrections on distinct timestamp ticks.
		awaitTimestampTick();
		recorded = Instant.now();
		awaitTimestampTick();

		// Correct the current periods and add a contract and an empty customer absent at recorded.
		scope.inTransaction( session -> {
			session.find( Customer.class, 1L ).name = "Alpha 2021 corrected";
			session.find( Contract.class, 101L ).amount = 110;
			session.find( Contract.class, 102L ).amount = 210;
			session.find( Contract.class, 201L ).amount = 310;
			session.persist( new Customer( 5L, 1, Y2021_START, null, "Late" ) );
			session.persist( new Contract(
					202L,
					1,
					Y2021_START,
					null,
					400,
					session.getReference( Customer.class, 2L )
			) );
		} );

		// Correct only the 2020 names and amounts; the closed business validity ranges stay fixed.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				session.find( Customer.class, 1L ).name = "Alpha 2020 corrected";
				session.find( Contract.class, 101L ).amount = 11;
				session.find( Contract.class, 102L ).amount = 21;
				session.find( Contract.class, 201L ).amount = 31;
			} );
		}
	}

	/// Remove every business period and system revision after the read-only tests.
	@AfterAll
	static void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	/// Entity results and parameterized predicates must use the selected versions of both
	/// the contract and its implicitly joined customer. Ordering must use the selected amount.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void entityQueryWithPredicates(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 102L, 210 ),
					tuple( 101L, 110 )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 102L, 200 ),
					tuple( 101L, 100 )
			);
			case BUSINESS_TIME -> List.of( tuple( 102L, 21 ) );
			case BOTH -> List.of( tuple( 102L, 20 ) );
		};

		// Open the selected view and find Alpha contracts worth at least 15.
		// Only contract 102 qualifies in 2020; both Alpha contracts qualify now.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c from Contract c
					where c.amount >= :minimum and c.customer.name like :name
					order by c.amount desc, c.id
					""",
					Contract.class
			)
					.setParameter( "minimum", 15 )
					.setParameter( "name", "Alpha%" )
					.getResultList();
			assertThat( results )
					.extracting( contract -> contract.id, contract -> contract.amount )
					.containsExactlyElementsOf( expected );
		}
	}

	/// An explicit association join must apply both time restrictions to both aliases.
	/// Exact scalar tuples expose incorrect name/amount combinations and duplicate joins.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void associationJoin(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 101L, "Alpha 2021 corrected", 110 ),
					tuple( 102L, "Alpha 2021 corrected", 210 ),
					tuple( 201L, "Beta 2021", 310 ),
					tuple( 202L, "Beta 2021", 400 )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 101L, "Alpha 2021", 100 ),
					tuple( 102L, "Alpha 2021", 200 ),
					tuple( 201L, "Beta 2021", 300 )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 101L, "Alpha 2020 corrected", 11 ),
					tuple( 102L, "Alpha 2020 corrected", 21 ),
					tuple( 201L, "Beta 2020", 31 ),
					tuple( 301L, "Former", 40 )
			);
			case BOTH -> List.of(
					tuple( 101L, "Alpha 2020", 10 ),
					tuple( 102L, "Alpha 2020", 20 ),
					tuple( 201L, "Beta 2020", 30 ),
					tuple( 301L, "Former", 40 )
			);
		};

		// Join contracts to customers in the selected view. The customer names
		// and contract amounts must come from the same pair of time coordinates.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c.id, o.name, c.amount
					from Contract c join c.customer o
					order by c.id
					""",
					Object[].class
			)
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1],
							row -> row[2]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// An explicit join between entity roots must restrict each root independently,
	/// while also honoring the foreign-key comparison and amount predicate in ON.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rootJoinWithOnClause(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 101L, "Alpha 2021 corrected", 110 ),
					tuple( 102L, "Alpha 2021 corrected", 210 ),
					tuple( 201L, "Beta 2021", 310 ),
					tuple( 202L, "Beta 2021", 400 )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 101L, "Alpha 2021", 100 ),
					tuple( 102L, "Alpha 2021", 200 ),
					tuple( 201L, "Beta 2021", 300 )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 102L, "Alpha 2020 corrected", 21 ),
					tuple( 201L, "Beta 2020", 31 ),
					tuple( 301L, "Former", 40 )
			);
			case BOTH -> List.of(
					tuple( 102L, "Alpha 2020", 20 ),
					tuple( 201L, "Beta 2020", 30 ),
					tuple( 301L, "Former", 40 )
			);
		};

		// Join two bitemporal roots in the selected view, requiring an amount
		// of at least 20. The first 2020 contract is excluded by the ON predicate.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c.id, o.name, c.amount
					from Customer o join Contract c on c.customer.id = o.id and c.amount >= :minimum
					order by c.id
					""",
					Object[].class
			)
					.setParameter( "minimum", 20 )
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1],
							row -> row[2]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// Restrictions on the right side of a left join must preserve customers without
	/// matching contracts. ON predicates must not turn the join into an inner join,
	/// and the customer root must itself obey both time restrictions.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void leftJoinWithOnClause(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 1L, "Alpha 2021 corrected", 102L ),
					tuple( 2L, "Beta 2021", 201L ),
					tuple( 2L, "Beta 2021", 202L ),
					tuple( 3L, "Former", null ),
					tuple( 4L, "Empty", null ),
					tuple( 5L, "Late", null )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 1L, "Alpha 2021", 102L ),
					tuple( 2L, "Beta 2021", 201L ),
					tuple( 3L, "Former", null ),
					tuple( 4L, "Empty", null )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 1L, "Alpha 2020 corrected", null ),
					tuple( 2L, "Beta 2020", null ),
					tuple( 3L, "Former", null ),
					tuple( 4L, "Empty", null )
			);
			case BOTH -> List.of(
					tuple( 1L, "Alpha 2020", null ),
					tuple( 2L, "Beta 2020", null ),
					tuple( 3L, "Former", null ),
					tuple( 4L, "Empty", null )
			);
		};

		// Left-join contracts worth at least 200 in the selected view. In 2020,
		// all customers survive with null targets; later views retain empty customers too.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select o.id, o.name, c.id
					from Customer o left join o.contracts c on c.amount >= :minimum
					order by o.id, c.id
					""",
					Object[].class
			)
					.setParameter( "minimum", 200 )
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1],
							row -> row[2]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// A fetch join must hydrate the contract and its customer from the selected
	/// business periods and system revisions, with no deferred customer lookup.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void toOneFetchJoin(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 101L, "Alpha 2021 corrected", 110 ),
					tuple( 102L, "Alpha 2021 corrected", 210 ),
					tuple( 201L, "Beta 2021", 310 ),
					tuple( 202L, "Beta 2021", 400 )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 101L, "Alpha 2021", 100 ),
					tuple( 102L, "Alpha 2021", 200 ),
					tuple( 201L, "Beta 2021", 300 )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 101L, "Alpha 2020 corrected", 11 ),
					tuple( 102L, "Alpha 2020 corrected", 21 ),
					tuple( 201L, "Beta 2020", 31 ),
					tuple( 301L, "Former", 40 )
			);
			case BOTH -> List.of(
					tuple( 101L, "Alpha 2020", 10 ),
					tuple( 102L, "Alpha 2020", 20 ),
					tuple( 201L, "Beta 2020", 30 ),
					tuple( 301L, "Former", 40 )
			);
		};

		// Fetch contracts and customers together in the selected view, then check
		// initialization and the complete ordered set of ids, names, and amounts.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c from Contract c join fetch c.customer order by c.id
					""",
					Contract.class
			)
					.getResultList();
			assertThat( results ).allSatisfy(
					contract -> assertThat( Hibernate.isInitialized( contract.customer ) ).isTrue()
			);
			assertThat( results )
					.extracting(
							contract -> contract.id,
							contract -> contract.customer.name,
							contract -> contract.amount
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// A left collection fetch join must initialize only the visible contract versions,
	/// return each customer once, and retain customers whose collections are empty.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void collectionFetchJoin(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 1L, "Alpha 2021 corrected", List.of( 110, 210 ) ),
					tuple( 2L, "Beta 2021", List.of( 310, 400 ) ),
					tuple( 3L, "Former", List.of() ),
					tuple( 4L, "Empty", List.of() ),
					tuple( 5L, "Late", List.of() )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 1L, "Alpha 2021", List.of( 100, 200 ) ),
					tuple( 2L, "Beta 2021", List.of( 300 ) ),
					tuple( 3L, "Former", List.of() ),
					tuple( 4L, "Empty", List.of() )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 1L, "Alpha 2020 corrected", List.of( 11, 21 ) ),
					tuple( 2L, "Beta 2020", List.of( 31 ) ),
					tuple( 3L, "Former", List.of( 40 ) ),
					tuple( 4L, "Empty", List.of() )
			);
			case BOTH -> List.of(
					tuple( 1L, "Alpha 2020", List.of( 10, 20 ) ),
					tuple( 2L, "Beta 2020", List.of( 30 ) ),
					tuple( 3L, "Former", List.of( 40 ) ),
					tuple( 4L, "Empty", List.of() )
			);
		};

		// Fetch customers and their collections in the selected view. Compare every
		// collection including empty ones; sorting amounts avoids assuming bag order.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select o from Customer o left join fetch o.contracts c order by o.id
					""",
					Customer.class
			)
					.getResultList();
			assertThat( results ).allSatisfy(
					customer -> assertThat( Hibernate.isInitialized( customer.contracts ) ).isTrue()
			);
			assertThat( results )
					.extracting(
							customer -> customer.id,
							customer -> customer.name,
							customer -> customer.contracts.stream().map( contract -> contract.amount ).sorted().toList()
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// Each alias of the same bitemporal entity must receive its own temporal restrictions.
	/// A self join must return each pair of distinct contracts for one customer exactly once.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void multipleRoots(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 101L, 102L ),
					tuple( 201L, 202L )
			);
			case SYSTEM_TIME -> List.of( tuple( 101L, 102L ) );
			case BUSINESS_TIME -> List.of( tuple( 101L, 102L ) );
			case BOTH -> List.of( tuple( 101L, 102L ) );
		};

		// Find pairs of contracts in the selected view. Alpha always has one pair;
		// Beta gains a pair only after the later contract is recorded for the current period.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select a.id, b.id from Contract a, Contract b
					where a.customer.id = b.customer.id and a.id < b.id
					order by a.id, b.id
					""",
					Object[].class
			)
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// An EXISTS subquery correlated through a collection must restrict the customer
	/// root and the contracts inside the subquery using the same two time coordinates.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void correlatedExists(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT, SYSTEM_TIME -> List.<Tuple>of();
			case BUSINESS_TIME -> List.of( tuple( 1L, "Alpha 2020 corrected" ) );
			case BOTH -> List.of( tuple( 1L, "Alpha 2020" ), tuple( 2L, "Beta 2020" ) );
		};

		// Find customers with a contract worth between 20 and 30 in this view. Only
		// 2020 contracts qualify, and Beta stops qualifying after its correction to 31.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select o.id, o.name from Customer o
					where exists (select 1 from o.contracts c where c.amount between :minimum and :maximum)
					order by o.id
					""",
					Object[].class
			)
					.setParameter( "minimum", 20 )
					.setParameter( "maximum", 30 )
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// NOT EXISTS and IS EMPTY must test only contracts visible in the selected view.
	/// The later empty customer must itself be excluded by historical system or business time.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void notExistsAndEmptyCollection(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					3L,
					4L,
					5L
			);
			case SYSTEM_TIME -> List.of( 3L, 4L );
			case BUSINESS_TIME -> List.of( 4L );
			case BOTH -> List.of( 4L );
		};

		// Open the selected view and find customers with no visible contracts through
		// both forms of absence test. Customer 3 is empty only in current business time;
		// customer 4 always qualifies, and customer 5 exists only in the latest current view.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select o.id from Customer o
					where not exists (select 1 from Contract c where c.customer.id = o.id)
					order by o.id
					""",
					Long.class
			)
					.getResultList();
			assertThat( results ).containsExactlyElementsOf( expected );
			// In the same view, the collection emptiness predicate must agree with NOT EXISTS.
			assertThat( session.createSelectionQuery(
					"select o.id from Customer o where o.contracts is empty order by o.id",
					Long.class
			).getResultList() ).containsExactlyElementsOf( expected );
		}
	}

	/// Grouping must aggregate visible contract versions exactly once, using the visible
	/// customer name as a grouping key. HAVING must operate on those filtered sums.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void groupByAndHaving(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 1L, "Alpha 2021 corrected", 2L, 320L ),
					tuple( 2L, "Beta 2021", 2L, 710L )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 1L, "Alpha 2021", 2L, 300L ),
					tuple( 2L, "Beta 2021", 1L, 300L )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 1L, "Alpha 2020 corrected", 2L, 32L ),
					tuple( 2L, "Beta 2020", 1L, 31L ),
					tuple( 3L, "Former", 1L, 40L )
			);
			case BOTH -> List.of( tuple( 3L, "Former", 1L, 40L ) );
		};

		// Group contracts by customer in the selected view and require a total of 31.
		// The 2020 corrections make Alpha and Beta newly qualify for HAVING.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select o.id, o.name, count(c), sum(c.amount)
					from Customer o join o.contracts c
					group by o.id, o.name
					having sum(c.amount) >= :minimum
					order by o.id
					""",
					Object[].class
			)
					.setParameter( "minimum", 31L )
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1],
							row -> row[2],
							row -> row[3]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// COUNT, SUM, and COUNT DISTINCT must see only effective rows, without including
	/// older system revisions or other business periods of the same logical contracts.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void countSumAndDistinct(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of( tuple( 4L, 1030L, 2L ) );
			case SYSTEM_TIME -> List.of( tuple( 3L, 600L, 2L ) );
			case BUSINESS_TIME -> List.of( tuple( 4L, 103L, 3L ) );
			case BOTH -> List.of( tuple( 4L, 100L, 3L ) );
		};

		// Aggregate all contracts in the selected view. Exact counts and sums expose
		// duplicate revisions, while the distinct count checks the visible customer set.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select count(c), sum(c.amount), count(distinct c.customer.id) from Contract c
					""",
					Object[].class
			)
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1],
							row -> row[2]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// An uncorrelated scalar subquery must calculate its average from the same
	/// temporal view as the outer query that compares each contract to that average.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void scalarSubquery(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					201L,
					202L
			);
			case SYSTEM_TIME -> List.of( 201L );
			case BUSINESS_TIME -> List.of(
					201L,
					301L
			);
			case BOTH -> List.of(
					201L,
					301L
			);
		};

		// Find contracts above the selected view's average. The average is 257.5
		// currently, 200 at past system time, 25.75 at past business time, and 25 for both.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c.id from Contract c
					where c.amount > (select avg(other.amount) from Contract other)
					order by c.id
					""",
					Long.class
			)
					.getResultList();
			assertThat( results ).containsExactlyElementsOf( expected );
		}
	}

	/// Ordering and pagination must apply after temporal filtering. Hidden revisions
	/// must neither occupy result positions nor change the amounts used for sorting.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void orderingAndPagination(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 201L, 310 ),
					tuple( 102L, 210 )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 102L, 200 ),
					tuple( 101L, 100 )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 201L, 31 ),
					tuple( 102L, 21 )
			);
			case BOTH -> List.of(
					tuple( 201L, 30 ),
					tuple( 102L, 20 )
			);
		};

		// In the selected view, skip the most valuable contract and read the next
		// two. The expected ids change when the later current contract is visible.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c.id, c.amount from Contract c order by c.amount desc, c.id
					""",
					Object[].class
			)
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// A CTE must filter the bitemporal rows it aggregates, and the outer query must
	/// independently filter the bitemporal customers joined to those CTE results.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void commonTableExpression(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					tuple( 1L, "Alpha 2021 corrected", 320L ),
					tuple( 2L, "Beta 2021", 710L )
			);
			case SYSTEM_TIME -> List.of(
					tuple( 1L, "Alpha 2021", 300L ),
					tuple( 2L, "Beta 2021", 300L )
			);
			case BUSINESS_TIME -> List.of(
					tuple( 1L, "Alpha 2020 corrected", 32L ),
					tuple( 2L, "Beta 2020", 31L ),
					tuple( 3L, "Former", 40L )
			);
			case BOTH -> List.of( tuple( 3L, "Former", 40L ) );
		};

		// Compute customer totals inside a CTE in the selected view, then join
		// those totals to the customer revisions visible in the same view.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					with totals as (
						select c.customer.id as customerId, sum(c.amount) as total
						from Contract c group by c.customer.id
					)
					select o.id, o.name, t.total from Customer o join totals t on t.customerId = o.id
					where t.total >= :minimum order by o.id
					""",
					Object[].class
			)
					.setParameter( "minimum", 31L )
					.getResultList();
			assertThat( results )
					.extracting(
							row -> row[0],
							row -> row[1],
							row -> row[2]
					)
					.containsExactlyElementsOf( expected );
		}
	}

	/// Each branch of UNION ALL must receive the temporal restrictions. Disjoint
	/// amount predicates partition the visible contracts, so every id must occur once.
	@ParameterizedTest(name = "{displayName} [{0}]")
	@EnumSource(TimeSelection.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	void unionAll(TimeSelection times, SessionFactoryScope scope) {
		final var expected = switch ( times ) {
			case CURRENT -> List.of(
					101L,
					102L,
					201L,
					202L
			);
			case SYSTEM_TIME -> List.of(
					101L,
					102L,
					201L
			);
			case BUSINESS_TIME -> List.of(
					101L,
					102L,
					201L,
					301L
			);
			case BOTH -> List.of(
					101L,
					102L,
					201L,
					301L
			);
		};

		// Read both branches in the selected view. UNION ALL preserves duplicates,
		// so missing temporal restrictions cannot be concealed by set deduplication.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( times.pastSystemTime ? recorded : null ),
				new BusinessTime( times.pastBusinessTime ? Y2020 : null )
		) ) {
			final var results = session.createSelectionQuery(
					"""
					select c.id from Contract c where c.amount < :split
					union all
					select d.id from Contract d where d.amount >= :split
					""",
					Long.class
			)
					.setParameter( "split", 25 )
					.getResultList();
			// the order of the rows of a union is unspecified, but not their multiplicity
			assertThat( results ).containsExactlyInAnyOrderElementsOf( expected );
		}
	}

	/// The two flags select a historical instant independently on each axis.
	enum TimeSelection {
		CURRENT( false, false ),
		SYSTEM_TIME( true, false ),
		BUSINESS_TIME( false, true ),
		BOTH( true, true );

		final boolean pastSystemTime;
		final boolean pastBusinessTime;

		TimeSelection(boolean pastSystemTime, boolean pastBusinessTime) {
			this.pastSystemTime = pastSystemTime;
			this.pastBusinessTime = pastBusinessTime;
		}
	}

	@Entity(name = "Customer")
	@Table(name = "bitemporal_query_customer")
	@Bitemporal
	static class Customer {
		@Id
		Long id;
		@Version
		int version;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		String name;
		@OneToMany(mappedBy = "customer")
		List<Contract> contracts;

		Customer() {
		}

		Customer(Long id, int businessVersion, Instant validFrom, Instant validTo, String name) {
			this.id = id;
			this.businessVersion = businessVersion;
			this.validFrom = validFrom;
			this.validTo = validTo;
			this.name = name;
		}
	}

	@Entity(name = "Contract")
	@Table(name = "bitemporal_query_contract")
	@Bitemporal
	static class Contract {
		@Id
		Long id;
		@Version
		int version;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		int amount;
		@ManyToOne(fetch = FetchType.LAZY)
		Customer customer;

		Contract() {
		}

		Contract(
				Long id,
				int businessVersion,
				Instant validFrom,
				Instant validTo,
				int amount,
				Customer customer
		) {
			this.id = id;
			this.businessVersion = businessVersion;
			this.validFrom = validFrom;
			this.validTo = validTo;
			this.amount = amount;
			this.customer = customer;
		}
	}
}
