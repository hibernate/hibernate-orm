package org.hibernate.temporal.bitemporal;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.assertj.core.api.SoftAssertions;
import org.hibernate.Hibernate;
import org.hibernate.ObjectNotFoundException;
import org.hibernate.SessionCreationOption.EffectiveAt;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;

/// Reads a [bitemporal][Bitemporal] history at every combination of a system
/// time and a business time, and checks each against the expected state.
///
/// The history of the contract, in system time:
///
/// | System time | Change                                                  |
/// |-------------|---------------------------------------------------------|
/// | `t0`        | nothing recorded                                        |
/// | `t1`        | terms `A` recorded for business time `[2020, -)`        |
/// | `t2`        | period split: `A` for `[2020, 2021)`, `B` for `[2021, -)` |
/// | `t3`        | `A` retroactively corrected to `A'`                     |
/// | `t4`        | `B` removed                                             |
///
/// A `null` instant in [EffectiveAt] or [BusinessTime] means the current instant.
/// EffectiveAt selects what was recorded at that system instant; BusinessTime
/// selects the period valid at that business instant within the recorded state.
/// Each pair uses a new session. For stateful reads, this prevents an instance
/// loaded at one pair of instants from being reused at another pair.
@DomainModel(annotatedClasses = {
		BitemporalHistoryTest.Contract.class,
		BitemporalHistoryTest.Invoice.class
})
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
		@Setting(name = FLUSH_QUEUE_TYPE, value = "graph")
})
@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class BitemporalHistoryTest {
	private static final Instant Y2020_START = Instant.parse( "2020-01-01T00:00:00Z" );
	private static final Instant Y2021_START = Instant.parse( "2021-01-01T00:00:00Z" );

	/// Business times at which the history is read, where `null` means now.
	private static final Instant[] BUSINESS_TIMES = {
			Instant.parse( "2019-06-01T00:00:00Z" ),
			Instant.parse( "2020-06-01T00:00:00Z" ),
			Instant.parse( "2021-02-01T00:00:00Z" ),
			Instant.parse( "2021-06-01T00:00:00Z" ),
			null
	};

	/// The terms of the contract, indexed by system time `t0`...`t4`, then
	/// now, and by business time, in the order of [#BUSINESS_TIMES].
	private static final String[][] EXPECTED_TERMS = {
			// 2019  2020  2021-02 2021-06 now
			{ null, null, null, null, null }, // t0
			{ null, "A", "A", "A", "A" }, // t1
			{ null, "A", "B", "B", "B" }, // t2
			{ null, "A'", "B", "B", "B" }, // t3
			{ null, "A'", null, null, null }, // t4
			{ null, "A'", null, null, null } // now
	};

	/// System times `t0`...`t4`, then `null`, meaning now.
	private static final Instant[] systemTimes = new Instant[EXPECTED_TERMS.length];

	/// Build the contract history described above. Each record() captures a system
	/// instant after the preceding transactions have committed.
	@BeforeAll
	static void recordHistory(SessionFactoryScope scope) {
		// Capture a system instant before the contract exists in any business period.
		record( 0 );

		// Record business version 1 with terms A, valid from 2020 with no end.
		scope.inTransaction( session -> session.persist( new Contract( 1L, 1, Y2020_START, null, "A" ) ) );

		// In a new normal session, create the ordinary invoice pointing to contract 1.
		// The invoice is not temporal; only its contract target is filtered by time.
		scope.inTransaction( session -> session.persist( new Invoice( 100L, session.getReference( Contract.class, 1L ) ) ) );
		record( 1 );

		// In a normal current session, close the currently open A period at 2021.
		// The original open-ended row remains in system history.
		scope.inTransaction( session -> session.find( Contract.class, 1L ).endDate = Y2021_START );

		// In another normal session, create business version 2 with terms B from 2021.
		// The next recorded instant is after both parts of the split have committed.
		scope.inTransaction( session -> session.persist( new Contract( 1L, 2, Y2021_START, null, "B" ) ) );
		record( 2 );

		// Select the closed 2020 business period and correct its terms to A' now.
		// Its business dates stay fixed; the correction creates a system revision.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020_START ) ) ) {
			session.inTransaction( transaction -> {
				session.find( Contract.class, 1L ).terms = "A'";
			} );
		}
		record( 3 );

		// In a normal current session, remove the currently effective B period.
		// This ends B's system validity and retains its row for historical reads.
		scope.inTransaction( session -> session.remove( session.find( Contract.class, 1L ) ) );
		record( 4 );
	}

	/// Separate each captured system instant from preceding and following writes,
	/// allowing for the database's timestamp precision.
	private static void record(int index) {
		awaitTimestampTick();
		systemTimes[index] = Instant.now();
		awaitTimestampTick();
	}

	/// Remove the ordinary invoice and every contract revision after all history reads.
	@AfterAll
	static void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	/// Identifier lookup must reproduce EXPECTED_TERMS at every pair of system and
	/// business times, including null results before creation or after withdrawal.
	@Test
	void find(SessionFactoryScope scope) {
		final var softly = new SoftAssertions();
		for ( var system = 0; system < systemTimes.length; system++ ) {
			for ( var business = 0; business < BUSINESS_TIMES.length; business++ ) {
				final var expectedTerms = EXPECTED_TERMS[system][business];
				final var point = describe( system, business );
				// In a fresh session at this pair of instants, find contract 1 and compare
				// its terms, or absence, with the corresponding entry in EXPECTED_TERMS.
				try ( var session = scope.getSessionFactory().createEntityManager(
						new EffectiveAt( systemTimes[system] ),
						new BusinessTime( BUSINESS_TIMES[business] )
				) ) {
					session.inTransaction( transaction -> {
						final var contract = session.find( Contract.class, 1L );
						softly.assertThat( contract == null ? null : contract.terms )
								.as( "terms at %s", point )
								.isEqualTo( expectedTerms );
					} );
				}
			}
		}
		softly.assertAll();
	}

	/// An HQL scalar projection must reproduce the same history matrix as identifier
	/// lookup, including an empty result whenever no contract period is visible.
	@Test
	void query(SessionFactoryScope scope) {
		final var softly = new SoftAssertions();
		for ( var system = 0; system < systemTimes.length; system++ ) {
			for ( var business = 0; business < BUSINESS_TIMES.length; business++ ) {
				final var expectedTerms = EXPECTED_TERMS[system][business];
				final var point = describe( system, business );
				// At this pair of instants, query the terms directly and compare them
				// with the expected value, using null when no period is visible.
				try ( var session = scope.getSessionFactory().createEntityManager(
						new EffectiveAt( systemTimes[system] ),
						new BusinessTime( BUSINESS_TIMES[business] )
				) ) {
					session.inTransaction( transaction -> {
						final var terms = session.createSelectionQuery( "select terms from Contract where id = 1", String.class )
								.getSingleResultOrNull();
						softly.assertThat( terms )
								.as( "terms at %s", point )
								.isEqualTo( expectedTerms );
					} );
				}
			}
		}
		softly.assertAll();
	}

	/// Across the history matrix, temporal restrictions must expose exactly one
	/// contract row when a period is effective, and zero otherwise. Older system
	/// revisions and other business periods must not inflate the count.
	@Test
	void queryCountsOneRowPerBusinessPeriod(SessionFactoryScope scope) {
		final var softly = new SoftAssertions();
		for ( var system = 0; system < systemTimes.length; system++ ) {
			for ( var business = 0; business < BUSINESS_TIMES.length; business++ ) {
				final var expectedTerms = EXPECTED_TERMS[system][business];
				final var point = describe( system, business );
				// At this pair of instants, count the rows visible to HQL and compare
				// with one or zero according to the expected presence of a contract.
				try ( var session = scope.getSessionFactory().createEntityManager(
						new EffectiveAt( systemTimes[system] ),
						new BusinessTime( BUSINESS_TIMES[business] )
				) ) {
					session.inTransaction( transaction -> {
						final var count = session.createSelectionQuery( "select count(*) from Contract", Long.class )
								.getSingleResult();
						softly.assertThat( count )
								.as( "count at %s", point )
								.isEqualTo( expectedTerms == null ? 0L : 1L );
					} );
				}
			}
		}
		softly.assertAll();
	}

	/// An implicit join from the ordinary invoice must reproduce the contract
	/// history matrix. The join returns no row when its temporal target is absent.
	@Test
	void associationJoin(SessionFactoryScope scope) {
		final var softly = new SoftAssertions();
		for ( var system = 0; system < systemTimes.length; system++ ) {
			for ( var business = 0; business < BUSINESS_TIMES.length; business++ ) {
				final var expectedTerms = EXPECTED_TERMS[system][business];
				final var point = describe( system, business );
				// At this pair of instants, project the contract terms through the invoice.
				// The target's temporal restrictions determine the result of the inner join.
				try ( var session = scope.getSessionFactory().createEntityManager(
						new EffectiveAt( systemTimes[system] ),
						new BusinessTime( BUSINESS_TIMES[business] )
				) ) {
					session.inTransaction( transaction -> {
						final var terms = session.createSelectionQuery( "select i.contract.terms from Invoice i", String.class )
								.getSingleResultOrNull();
						softly.assertThat( terms )
								.as( "terms at %s", point )
								.isEqualTo( expectedTerms );
					} );
				}
			}
		}
		softly.assertAll();
	}

	/// Initializing the ordinary invoice's lazy contract proxy must reproduce the
	/// history matrix using both session times. An absent target is represented
	/// as null terms when proxy initialization throws ObjectNotFoundException.
	@Test
	void lazyAssociation(SessionFactoryScope scope) {
		final var softly = new SoftAssertions();
		for ( var system = 0; system < systemTimes.length; system++ ) {
			for ( var business = 0; business < BUSINESS_TIMES.length; business++ ) {
				final var expectedTerms = EXPECTED_TERMS[system][business];
				final var point = describe( system, business );
				// At this pair of instants, load the ordinary invoice and initialize its
				// contract proxy. Compare the selected revision, or missing target, with
				// the same expected terms used by direct lookup and HQL.
				try ( var session = scope.getSessionFactory().createEntityManager(
						new EffectiveAt( systemTimes[system] ),
						new BusinessTime( BUSINESS_TIMES[business] )
				) ) {
					session.inTransaction( transaction -> {
						final var invoice = session.find( Invoice.class, 100L );
						String terms;
						if ( invoice == null ) {
							terms = null;
						}
						else {
							try {
								terms = ( (Contract) Hibernate.unproxy( invoice.contract ) ).terms;
							}
							catch (ObjectNotFoundException e) {
								terms = null;
							}
						}
						softly.assertThat( terms )
								.as( "terms at %s", point )
								.isEqualTo( expectedTerms );
					} );
				}
			}
		}
		softly.assertAll();
	}

	/// Stateless identifier lookup must reproduce the entire history matrix,
	/// honoring both EffectiveAt and the custom BusinessTime option.
	@Test
	void statelessFind(SessionFactoryScope scope) {
		final var softly = new SoftAssertions();
		for ( var system = 0; system < systemTimes.length; system++ ) {
			for ( var business = 0; business < BUSINESS_TIMES.length; business++ ) {
				final var expectedTerms = EXPECTED_TERMS[system][business];
				final var point = describe( system, business );
				// Open a stateless session at this pair of instants and find contract 1.
				// Compare its terms or absence with the same expectation as stateful find().
				try ( var session = scope.getSessionFactory().createEntityAgent(
						new EffectiveAt( systemTimes[system] ),
						new BusinessTime( BUSINESS_TIMES[business] )
				) ) {
					final var contract = session.find( Contract.class, 1L );
					softly.assertThat( contract == null ? null : contract.terms )
							.as( "terms at %s", point )
							.isEqualTo( expectedTerms );
				}
			}
		}
		softly.assertAll();
	}

	/// The physical table must retain all four contract rows: the original A,
	/// A with its business end set, B, and the correction A'. Removing B ends
	/// its system validity without inserting or deleting a physical row.
	@Test
	void rowsAreNeverDeleted(SessionFactoryScope scope) {
		// Use native SQL in a normal session to count every physical row, bypassing
		// the system-time and business-time restrictions applied to entity queries.
		scope.inTransaction( session -> assertThat(
				session.createNativeQuery( "select count(*) from bitemporal_history_contract", Integer.class )
						.getSingleResult() ).isEqualTo( 4 ) );
	}

	private static String describe(int system, int business) {
		final var systemTime = systemTimes[system];
		final var businessTime = BUSINESS_TIMES[business];
		return "system time " + ( systemTime == null ? "now" : "t" + system )
				+ ", business time " + ( businessTime == null ? "now" : businessTime );
	}

	@Entity(name = "Contract")
	@Table(name = "bitemporal_history_contract")
	@Bitemporal
	static class Contract {
		@Id
		Long id;
		@Version
		int version;
		@Bitemporal.Version
		int businessPeriod;
		@Bitemporal.Effective
		Instant startDate;
		@Bitemporal.Superseded
		Instant endDate;
		String terms;

		Contract() {
		}

		Contract(Long id, int businessPeriod, Instant startDate, Instant endDate, String terms) {
			this.id = id;
			this.businessPeriod = businessPeriod;
			this.startDate = startDate;
			this.endDate = endDate;
			this.terms = terms;
		}
	}

	@Entity(name = "Invoice")
	@Table(name = "bitemporal_history_invoice")
	static class Invoice {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Contract contract;

		Invoice() {
		}

		Invoice(Long id, Contract contract) {
			this.id = id;
			this.contract = contract;
		}
	}
}
