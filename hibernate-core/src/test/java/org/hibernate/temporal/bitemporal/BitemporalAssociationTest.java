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

import org.hibernate.Hibernate;
import org.hibernate.Session;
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

/// Tests associations targeting [bitemporal][Bitemporal] entities, which are
/// read as of the system time and business time of the session.
///
/// The invoice is an ordinary entity. Contracts and customers each have two
/// business periods, and the 2020 contract terms have a later system correction.
/// Association foreign keys hold entity identifiers; the session's time options
/// select the target period and revision. Omitting EffectiveAt reads the latest
/// system state. Each time selection gets a fresh persistence context.
@DomainModel(annotatedClasses = {
		BitemporalAssociationTest.Customer.class,
		BitemporalAssociationTest.Contract.class,
		BitemporalAssociationTest.Invoice.class
})
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
		@Setting(name = FLUSH_QUEUE_TYPE, value = "graph")
})
@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class BitemporalAssociationTest {
	private static final Instant Y2019_START = Instant.parse( "2019-01-01T00:00:00Z" );
	private static final Instant Y2019 = Instant.parse( "2019-06-01T00:00:00Z" );
	private static final Instant Y2020_START = Instant.parse( "2020-01-01T00:00:00Z" );
	private static final Instant Y2020 = Instant.parse( "2020-06-01T00:00:00Z" );
	private static final Instant Y2021_START = Instant.parse( "2021-01-01T00:00:00Z" );
	private static final Instant Y2021 = Instant.parse( "2021-06-01T00:00:00Z" );

	/// An instant in system time after the data was first recorded.
	private static Instant recorded;

	/// Record customer and contract periods, then correct only the 2020 contract terms.
	/// The recorded system instant separates the original terms from that correction.
	@BeforeAll
	static void createData(SessionFactoryScope scope) {
		// Record customer 10 as ACME for business time [2019, 2021).
		scope.inTransaction( session -> session.persist( new Customer( 10L, 1, Y2019_START, Y2021_START, "ACME" ) ) );

		// In another session, record the same customer as ACME Corp from 2021 onward.
		scope.inTransaction( session -> session.persist( new Customer( 10L, 2, Y2021_START, null, "ACME Corp" ) ) );

		// Record contract 1 with terms v1 for [2020, 2021), referring to customer id 10.
		// The foreign key identifies the customer; reads select its effective period.
		scope.inTransaction( session -> {
			final var contract = new Contract( 1L, 1, Y2020_START, Y2021_START, "v1" );
			contract.customer = session.getReference( Customer.class, 10L );
			session.persist( contract );
		} );

		// Record the successor contract period with terms v2 from 2021 onward,
		// referring to the same customer identifier.
		scope.inTransaction( session -> {
			final var contract = new Contract( 1L, 2, Y2021_START, null, "v2" );
			contract.customer = session.getReference( Customer.class, 10L );
			session.persist( contract );
		} );

		// Create the ordinary, non-temporal invoice referring to contract id 1.
		// Its target will be resolved using the reading session's time options.
		scope.inTransaction( session -> {
			final var invoice = new Invoice( 100L );
			invoice.contract = session.getReference( Contract.class, 1L );
			session.persist( invoice );
		} );

		// Put recorded between the original commits and the correction, with distinct timestamp ticks.
		awaitTimestampTick();
		recorded = Instant.now();
		awaitTimestampTick();
		// After recorded, select the 2020 contract period and correct its terms
		// to v1 amended at current system time, leaving its business dates unchanged.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				session.find( Contract.class, 1L ).terms = "v1 amended";
			} );
		}
	}

	/// Remove the invoice and all customer and contract history after the read tests.
	@AfterAll
	static void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	/// A lazy association from an ordinary invoice must initialize the contract
	/// period and system revision selected by the session's two time coordinates.
	@Test
	void lazyToOneTarget(SessionFactoryScope scope) {
		// At business time 2020 and current system time, check that the invoice
		// holds an uninitialized proxy, then initialize it and read the amended terms.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Invoice.class, 100L ).contract;
				assertThat( Hibernate.isInitialized( contract ) ).isFalse();
				assertThat( unproxy( contract ).terms ).isEqualTo( "v1 amended" );
			} );
		}

		// At business time 2021 and current system time, initialize the same
		// association in a fresh session and read terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( unproxy( session.find( Invoice.class, 100L ).contract ).terms )
						.isEqualTo( "v2" );
			} );
		}

		// At business time 2020 and system time recorded, initialize the target
		// from before the correction and read the original terms v1.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2020 )
		) ) {
			session.inTransaction( transaction -> {
				assertThat( unproxy( session.find( Invoice.class, 100L ).contract ).terms )
						.isEqualTo( "v1" );
			} );
		}
	}

	/// Fetch joins must select the contract using both session times. A left fetch
	/// join must preserve the invoice when no contract period is effective.
	@Test
	void fetchJoinedToOneTarget(SessionFactoryScope scope) {
		// Fetch the invoice and its contract at business time 2020 and current
		// system time: the joined contract has the amended terms.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( invoiceContractTerms( session ) ).containsExactly( "v1 amended" );
			} );
		}

		// Fetch at business time 2021 and current system time: the target has terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( invoiceContractTerms( session ) ).containsExactly( "v2" );
			} );
		}

		// Fetch at business time 2020 and system time recorded: the target has
		// the original terms v1 from before the correction.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2020 )
		) ) {
			session.inTransaction( transaction -> {
				assertThat( invoiceContractTerms( session ) ).containsExactly( "v1" );
			} );
		}

		// Left-fetch at business time 2019 and current system time. The ordinary
		// invoice remains in the result, but the contract has no period effective in 2019.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2019 ) ) ) {
			session.inTransaction( transaction -> {
				final var invoice =
						session.createSelectionQuery( "from Invoice i left join fetch i.contract", Invoice.class )
								.getSingleResult();
				assertThat( invoice.contract ).isNull();
			} );
		}
	}

	/// Navigating an association in an HQL projection must apply the business-time
	/// restriction to the implicit join, even without loading the target entity.
	@Test
	void implicitJoinToTarget(SessionFactoryScope scope) {
		// Project the contract terms through the invoice at business time 2020
		// and current system time: the implicit join returns v1 amended.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat(
						session.createSelectionQuery( "select i.contract.terms from Invoice i", String.class )
								.getResultList()
				).containsExactly( "v1 amended" );
			} );
		}

		// Repeat the projection in a 2021 business-time session: it returns v2.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat(
						session.createSelectionQuery( "select i.contract.terms from Invoice i", String.class )
								.getResultList()
				).containsExactly( "v2" );
			} );
		}
	}

	/// When both contract and customer are bitemporal, association loading and HQL
	/// joins must select the business period of each at the session's business time.
	@Test
	void toOneBetweenBitemporalEntities(SessionFactoryScope scope) {
		// At business time 2020 and current system time, load the amended contract
		// and initialize its customer as ACME.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				assertThat( contract.terms ).isEqualTo( "v1 amended" );
				assertThat( unproxy( contract.customer ).name ).isEqualTo( "ACME" );
			} );
		}

		// At business time 2021 and current system time, load terms v2 and
		// initialize the successor customer period as ACME Corp.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				final var contract = session.find( Contract.class, 1L );
				assertThat( contract.terms ).isEqualTo( "v2" );
				assertThat( unproxy( contract.customer ).name ).isEqualTo( "ACME Corp" );
			} );
		}

		// In a separate 2021 session, project both values through an implicit join
		// and verify the same contract/customer combination.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat(
						session.createSelectionQuery( "select c.terms, c.customer.name from Contract c", Object[].class )
								.getSingleResult()
				).containsExactly( "v2", "ACME Corp" );
			} );
		}
	}

	/// An inverse collection must contain only the contract period effective at
	/// the session's business and system times, despite multiple physical rows
	/// sharing the same contract identifier and customer foreign key.
	@Test
	void oneToManyOfBitemporalElements(SessionFactoryScope scope) {
		// At business time 2020 and current system time, initialize ACME's
		// contracts collection: it contains only the amended first period.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2020 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Customer.class, 10L ).contracts )
						.extracting( contract -> contract.terms )
						.containsExactly( "v1 amended" );
			} );
		}

		// At business time 2021 and current system time, initialize ACME Corp's
		// collection: it contains only the second period, with terms v2.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2021 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Customer.class, 10L ).contracts )
						.extracting( contract -> contract.terms )
						.containsExactly( "v2" );
			} );
		}

		// At business time 2019 and current system time, the customer exists
		// but its collection is empty because the contract starts in 2020.
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( Y2019 ) ) ) {
			session.inTransaction( transaction -> {
				assertThat( session.find( Customer.class, 10L ).contracts )
						.isEmpty();
			} );
		}

		// Fetch the collection at business time 2020 and system time recorded:
		// it contains only the original terms v1 for the first period.
		try ( var session = scope.getSessionFactory().createEntityManager(
				new EffectiveAt( recorded ),
				new BusinessTime( Y2020 )
		) ) {
			session.inTransaction( transaction -> {
				assertThat(
						session.createSelectionQuery( "from Customer c join fetch c.contracts", Customer.class )
								.getSingleResult().contracts
				)
						.extracting( contract -> contract.terms )
						.containsExactly( "v1" );
			} );
		}
	}

	private static List<String> invoiceContractTerms(Session session) {
		return session.createSelectionQuery( "from Invoice i join fetch i.contract", Invoice.class )
				.getResultList()
				.stream()
				.map( invoice -> invoice.contract.terms )
				.toList();
	}

	@SuppressWarnings("unchecked")
	private static <T> T unproxy(T proxy) {
		return (T) Hibernate.unproxy( proxy );
	}

	@Entity(name = "Customer")
	@Table(name = "bitemporal_customer")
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
	@Table(name = "bitemporal_assoc_contract")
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
		@ManyToOne(fetch = FetchType.LAZY)
		Customer customer;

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

	@Entity(name = "Invoice")
	@Table(name = "bitemporal_invoice")
	static class Invoice {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Contract contract;

		Invoice() {
		}

		Invoice(Long id) {
			this.id = id;
		}
	}
}
