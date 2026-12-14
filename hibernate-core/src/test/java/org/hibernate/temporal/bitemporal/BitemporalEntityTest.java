package org.hibernate.temporal.bitemporal;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.Session;
import org.hibernate.SessionCreationOption.EffectiveAt;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;

/// Tests [bitemporal][Bitemporal] entities, implemented purely using the
/// state management SPI, with the system time and the business time of a
/// session specified by [EffectiveAt] and [BusinessTime].
///
/// Without EffectiveAt, reads use the current system state, even when
/// BusinessTime selects a past business period. Without BusinessTime, reads
/// select the period effective now. Each stateful time selection uses a new
/// session whose persistence context contains only instances for that selection.
@DomainModel(annotatedClasses = BitemporalEntityTest.Contract.class)
@SessionFactory(useCollectingStatementObserver = true)
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
		@Setting(name = FLUSH_QUEUE_TYPE, value = "graph")
})
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class BitemporalEntityTest {
	private static final Instant Y2019 = Instant.parse( "2019-06-01T00:00:00Z" );
	private static final Instant Y2020_START = Instant.parse( "2020-01-01T00:00:00Z" );
	private static final Instant Y2020 = Instant.parse( "2020-06-01T00:00:00Z" );
	private static final Instant Y2021_START = Instant.parse( "2021-01-01T00:00:00Z" );
	private static final Instant Y2021 = Instant.parse( "2021-06-01T00:00:00Z" );
	private static final Instant Y2022_START = Instant.parse( "2022-01-01T00:00:00Z" );
	private static final Instant Y2022 = Instant.parse( "2022-06-01T00:00:00Z" );

	/// An instant in system time after the initial business periods were recorded.
	private Instant recorded;

	/// Each test starts with two business periods of contract 1, both at system revision 0.
	/// The recorded system instant precedes every change made by the test.
	@BeforeEach
	void createBusinessPeriods(SessionFactoryScope scope) {
		// Record business version 1 with terms v1, valid during [2020, 2021).
		scope.inTransaction( session -> session.persist( new Contract( 1L, 1, Y2020_START, Y2021_START, "v1" ) ) );

		// In a new session, record business version 2 with terms v2, valid from 2021 onward.
		// Separate sessions allow both instances to use the same entity identifier.
		scope.inTransaction( session -> session.persist( new Contract( 1L, 2, Y2021_START, null, "v2" ) ) );

		// Keep the initial commits, recorded, and later writes on distinct database timestamp ticks.
		awaitTimestampTick();
		recorded = Instant.now();
		awaitTimestampTick();
		scope.getCollectingStatementObserver().clear();
	}

	/// Remove all test data, including historical rows, so the next test starts independently.
	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	/// Inspect the mapping to verify that the physical primary key distinguishes both
	/// business periods and their system revisions, even though they share an entity id.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void businessVersionIsPartOfPrimaryKey(DomainModelScope scope) {
		final var primaryKey =
				scope.getEntityBinding( Contract.class ).getRootTable().getPrimaryKey();
		assertThat( primaryKey.getColumns() )
				.extracting( column -> column.getName() )
				.containsExactlyInAnyOrder( "id", "version", "businessVersion" );
	}

	/// Changes to the non-updateable business start and version alone must be ignored
	/// by dirty checking, leaving the stored fields and system revision unchanged.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void nonUpdateableBusinessFieldsDoNotTriggerRevision(SessionFactoryScope scope) {
		// At current business and system time, load business version 2 and change only
		// the two non-updateable fields in memory before committing.
		scope.inTransaction( session -> {
			final var contract = session.find( Contract.class, 1L );
			contract.validFrom = Y2022_START;
			contract.businessVersion = 3;
		} );

		// Reload in a fresh current session to check the stored values and verify that
		// the system revision number is still zero.
		scope.inTransaction( session -> {
			final var contract = session.find( Contract.class, 1L );
			assertThat( contract.validFrom ).isEqualTo( Y2021_START );
			assertThat( contract.businessVersion ).isEqualTo( 2 );
			assertThat( contract.version ).isZero();
		} );
	}

	/// Identifier lookup must select the business period effective at the requested
	/// business time, using the latest system revision of that period.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void findAtBusinessTime(SessionFactoryScope scope) {
		// Read at business time 2019: contract 1 has no effective business period yet.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2019 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ) ).isNull();
			} );
		}

		// Read at business time 2020: find the first period, with terms v1.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v1" );
			} );
		}

		// Read at business time 2021: find the second period, with terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v2" );
			} );
		}

		// Omit both time options: the currently effective period has terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager() ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v2" );
			} );
		}
	}

	/// HQL projections and criteria queries must apply the same business-time restriction
	/// as identifier lookup, returning only the effective period at current system time.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void queryAtBusinessTime(SessionFactoryScope scope) {
		// Query terms at business time 2019: neither stored period is effective.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2019 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( terms( session ) ).isEmpty();
			} );
		}

		// Run the same HQL at business time 2020: only terms v1 are visible.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( terms( session ) ).containsExactly( "v1" );
			} );
		}

		// Run the same HQL at business time 2021: only terms v2 are visible.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( terms( session ) ).containsExactly( "v2" );
			} );
		}

		// Run the HQL without time options: the current period supplies terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager() ) {
			session.inTransaction( transaction -> {
				assertThat( terms( session ) ).containsExactly( "v2" );
			} );
		}

		// Use a criteria query in a new 2020 business-time session and check that
		// loading entities applies the same restriction as the HQL projection.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				final var criteriaBuilder = session.getCriteriaBuilder();
				final var query = criteriaBuilder.createQuery( Contract.class );
				query.from( Contract.class );
				assertThat( session.createQuery( query ).getResultList() )
						.extracting( contract -> contract.terms )
						.containsExactly( "v1" );
			} );
		}
	}

	/// A stateless session must honor BusinessTime for both identifier lookup and HQL.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void getAtBusinessTimeInStatelessSession(SessionFactoryScope scope) {
		// At business time 2020 and current system time, read terms v1 through both
		// stateless get() and an HQL projection.
		try ( var session = scope.getSessionFactory().createEntityAgent( new BusinessTime( Y2020 ) ) ) {
			assertThat( session.get( Contract.class, 1L ).terms ).isEqualTo( "v1" );
			assertThat( session.createSelectionQuery( "select terms from Contract", String.class ).getResultList() )
					.containsExactly( "v1" );
		}
	}

	/// Correct the terms of a historical business period at current system time.
	/// Only that period gets a new system revision; its earlier terms remain readable
	/// at the recorded system instant and the other business period is unchanged.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void updateAtBusinessTime(SessionFactoryScope scope) {
		// Select the 2020 business period and record amended terms now, keeping its
		// business validity range unchanged.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				session.find( Contract.class, 1L ).terms = "v1 amended";
			} );
		}

		// The SQL ending the old system revision must identify its business version.
		assertThat( scope.getCollectingStatementObserver().getSqlQueries() )
				.filteredOn( sql -> sql.startsWith( "update " ) && sql.contains( "superseded" ) )
				.isNotEmpty()
				.allMatch( sql -> sql.contains( "businessVersion=?" ) && !sql.contains( "validFrom" ) );
		awaitTimestampTick();

		// Read the latest system revision of the 2020 period: it contains the
		// amended terms and its system revision number has advanced to 1.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				assertThat( contract.terms ).isEqualTo( "v1 amended" );
				assertThat( contract.version ).isEqualTo( 1 );
			} );
		}

		// Read the 2021 period at current system time: its terms and revision
		// number must be unaffected by the correction to the 2020 period.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				assertThat( contract.terms ).isEqualTo( "v2" );
				assertThat( contract.version ).isZero();
			} );
		}

		// Find the 2020 period as known at recorded, before the correction: terms are v1.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2020 )
		) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v1" );
			} );
		}

		// In a separate session at the same two instants, check that HQL also reads
		// the original terms v1.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2020 )
		) ) {
			session.inTransaction( transaction -> {
				assertThat( terms( session ) ).containsExactly( "v1" );
			} );
		}
	}

	/// Close the current business period and create its successor. Current system-time
	/// reads must see the new division, while earlier system-time reads retain the
	/// original open end of the second period.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void splitBusinessPeriod(SessionFactoryScope scope) {
		// Use a normal current session to close the open business version 2 at
		// the start of 2022. This records a new system revision of that period.
		scope.inTransaction( session -> {
			final var contract = session.find( Contract.class, 1L );
			assertThat( contract.businessVersion ).isEqualTo( 2 );
			assertThat( contract.validTo ).isNull();
			contract.validTo = Y2022_START;
		} );

		// In a new current session, insert business version 3 with terms v3 from 2022.
		// The new session can manage the successor under the same entity identifier.
		try ( var session = scope.getSessionFactory().createEntityManager() ) {
			session.inTransaction( transaction -> {
				session.persist( new Contract( 1L, 3, Y2022_START, null, "v3" ) );
			} );
		}
		awaitTimestampTick();

		// At current system time, read business time 2020: the first period is unchanged.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v1" );
			} );
		}

		// At current system time, read business time 2021: the second period still
		// has terms v2, and its stored business end is now the start of 2022.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				assertThat( contract.terms ).isEqualTo( "v2" );
				assertThat( contract.validTo ).isEqualTo( Y2022_START );
			} );
		}

		// At current system time, read business time 2022: the successor supplies terms v3.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2022 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v3" );
			} );
		}

		// Without time options, verify that the successor is also the current business period.
		try ( var session = scope.getSessionFactory().createEntityManager() ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v3" );
			} );
		}

		// Read business time 2022 as known at recorded, before the split: business
		// version 2 still has terms v2 and no business end.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2022 )
		) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				assertThat( contract.terms ).isEqualTo( "v2" );
				assertThat( contract.validTo ).isNull();
			} );
		}
	}

	/// Removing one business period ends its current system revision. That period
	/// disappears from current system-time reads, but its earlier system history and
	/// the other business period remain readable.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void removeAtBusinessTime(SessionFactoryScope scope) {
		// At current system time, select and remove the 2020 business period.
		// Removal ends its system validity; it does not change its business dates.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				session.remove( session.find( Contract.class, 1L ) );
			} );
		}
		awaitTimestampTick();

		// Read business time 2020 using the latest system state: that period is now absent.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ) ).isNull();
			} );
		}

		// Read business time 2021 using the latest system state: the other period
		// still exists with terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v2" );
			} );
		}

		// Read the 2020 period at recorded, before removal: the historical row
		// still supplies terms v1.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2020 )
		) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms ).isEqualTo( "v1" );
			} );
		}
	}

	/// Two flushes in one transaction must leave the final terms on the selected
	/// business period while preserving the other period.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	@SkipForDialect(dialectClass = SpannerDialect.class, reason = "Spanner does not allow updating primary key columns")
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class, reason = "Spanner does not allow updating primary key columns")
	void repeatedFlushAtBusinessTime(SessionFactoryScope scope) {
		// Select the 2020 business period at current system time and amend it twice
		// in one transaction, flushing between the two changes.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				contract.terms = "v1 amended";
				// Write the first amendment before making the second change in this transaction.
				session.flush();
				// Commit flushes the second amendment to the revision created by the first flush.
				contract.terms = "v1 amended again";
			} );
		}

		// In a fresh session, read the 2020 period and verify that the second
		// amendment was saved at commit.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms )
						.isEqualTo( "v1 amended again" );
			} );
		}

		// Read the 2021 period in its own session to verify that neither flush
		// changed its terms.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Contract.class, 1L ).terms )
						.isEqualTo( "v2" );
			} );
		}
	}

	private static List<String> terms(Session session) {
		return session.createSelectionQuery( "select terms from Contract", String.class ).getResultList();
	}

	@Entity(name = "Contract")
	@Table(name = "bitemporal_contract")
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
		String terms;

		Contract() {
		}

		Contract(Long id, int businessVersion, Instant validFrom, Instant validTo, String terms) {
			this.id = id;
			this.businessVersion = businessVersion;
			this.validFrom = validFrom;
			this.validTo = validTo;
			this.terms = terms;
		}
	}
}
