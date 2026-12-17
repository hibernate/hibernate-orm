package org.hibernate.temporal.audit;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.Audited;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.audit.AuditLog.ALL_CHANGESETS;

/// Tests the kinds of join of an `@Audited` entity or collection at a changeset.
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditJoinTest.Person.class,
		AuditJoinTest.Client.class,
		AuditJoinTest.Purchase.class,
		AuditJoinTest.Tag.class,
		AuditJoinTest.Campaign.class,
		AuditJoinTest.Payment.class,
		AuditJoinTest.CardPayment.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditJoinTest$TxIdSupplier"))
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Jira("https://hibernate.atlassian.net/browse/HHH-21457")
class AuditJoinTest {
	private static int currentTxId;

	public static class TxIdSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++currentTxId;
		}
	}

	private int revCreate;
	private int revUpdate;
	private int revLater;

	@BeforeClassTemplate
	void initData(SessionFactoryScope scope) {
		currentTxId = 0;

		scope.inTransaction( session -> {
			final var client = new Client( 1L, "Ann", "123", "retail" );
			session.persist( client );
			final var fragile = new Tag( 1L, "fragile" );
			final var urgent = new Tag( 2L, "urgent" );
			session.persist( fragile );
			session.persist( urgent );
			final var purchase = new Purchase( 1L, client, "open" );
			purchase.tags.addAll( List.of( fragile, urgent ) );
			purchase.notes.addAll( List.of( "call", "ring" ) );
			purchase.quantities.put( fragile, 1 );
			purchase.subject = fragile;
			session.persist( purchase );
			session.persist( new Purchase( 2L, client, "draft" ) );
			session.persist( new CardPayment( 1L, "pending" ) );
		} );
		revCreate = currentTxId;

		scope.inTransaction( session -> {
			final var client = session.find( Client.class, 1L );
			client.name = "Anna";
			client.segment = "wholesale";
			final var fragile = session.find( Tag.class, 1L );
			fragile.label = "glass";
			final var purchase = session.find( Purchase.class, 1L );
			purchase.status = "paid";
			purchase.tags.remove( session.find( Tag.class, 2L ) );
			purchase.notes.remove( "ring" );
			purchase.quantities.put( fragile, 2 );
			session.remove( session.find( Purchase.class, 2L ) );
			session.find( Payment.class, 1L ).status = "settled";
		} );
		revUpdate = currentTxId;

		scope.inTransaction( session -> {
			final var client = new Client( 2L, "Ben", "456", "retail" );
			session.persist( client );
			session.persist( new Campaign( 1L, client ) );
			session.persist( new Campaign( 2L, session.find( Client.class, 1L ) ) );
		} );
		revLater = currentTxId;
	}

	@AfterClassTemplate
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncateMappedObjects();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void innerAndLeftJoin(SessionFactoryScope scope) {
		for ( String join : List.of( "join", "left join" ) ) {
			final String query = "select c.segment from Purchase p " + join + " p.client c where p.id = 1";
			assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "retail" );
			assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "wholesale" );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSubqueryInOnClause.class)
	void rightJoin(SessionFactoryScope scope) {
		for ( String join : List.of( "right join p.client c", "right join Client c on c.id = 1" ) ) {
			final String query = "select distinct c.segment from Purchase p " + join;
			assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "retail" );
			assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "wholesale" );
		}
	}

	@Test
	void subqueryOverAssociation(SessionFactoryScope scope) {
		final String query =
				"select p.id from Purchase p where p.id = 1 and exists (select 1 from p.client c where c.segment = 'retail')";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( 1L );
		assertThat( resultsAt( revUpdate, query, scope ) ).isEmpty();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void conditionOnSuperclassColumn(SessionFactoryScope scope) {
		final String query = "select c.segment from Purchase p left join p.client c on c.name = 'Ann' where p.id = 1";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "retail" );
		assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( (Object) null );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void conditionOnSubclassColumn(SessionFactoryScope scope) {
		final String query =
				"select p.id from Purchase p join Person x on treat(x as Client).segment = 'retail' order by p.id";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( 1L, 2L );
		assertThat( resultsAt( revUpdate, query, scope ) ).isEmpty();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void foreignKeyToSuperclassColumn(SessionFactoryScope scope) {
		final String query = "select c.segment from Purchase p left join p.clientBySsn c where p.id = 1";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "retail" );
		assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "wholesale" );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void manyToManyJoin(SessionFactoryScope scope) {
		final String query = "select t.label from Purchase p join p.tags t order by changesetId(p), t.label";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "fragile", "urgent" );
		assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "glass" );
		assertThat( resultsAt( ALL_CHANGESETS, query, scope ) ).containsExactly( "fragile", "urgent", "glass" );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void oneToManyJoin(SessionFactoryScope scope) {
		final String query = "select p.status from Client c join c.purchases p order by changesetId(c), p.status";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "draft", "open" );
		assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "paid" );
		assertThat( resultsAt( ALL_CHANGESETS, query, scope ) ).containsExactly( "draft", "open", "paid" );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void elementCollectionJoin(SessionFactoryScope scope) {
		for ( String join : List.of( "join", "left join" ) ) {
			final String query =
					"select n from Purchase p " + join + " p.notes n where p.id = 1 order by changesetId(p), n";
			assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "call", "ring" );
			assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "call" );
			assertThat( resultsAt( ALL_CHANGESETS, query, scope ) ).containsExactly( "call", "ring", "call" );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void mapWithEntityKeyJoin(SessionFactoryScope scope) {
		final String query =
				"select key(q).label || ' ' || cast(value(q) as String) from Purchase p join p.quantities q order by changesetId(p)";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "fragile 1" );
		assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "glass 2" );
		assertThat( resultsAt( ALL_CHANGESETS, query, scope ) ).containsExactly( "fragile 1", "glass 2" );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void subqueryOverCollection(SessionFactoryScope scope) {
		final String query =
				"select p.id from Purchase p where exists (select 1 from p.tags t where t.label = 'urgent')";
		assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( 1L );
		assertThat( resultsAt( revUpdate, query, scope ) ).isEmpty();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void paginatedFetchJoin(SessionFactoryScope scope) {
		final String query = "select p from Purchase p join fetch p.notes order by p.id";
		try (var session = scope.getSessionFactory().withOptions().atChangeset( revCreate ).openSession()) {
			final var purchase = session.createSelectionQuery( query, Purchase.class ).setMaxResults( 1 ).getSingleResult();
			assertThat( purchase.notes ).containsExactlyInAnyOrder( "call", "ring" );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void paginatedFetchJoinFromUnauditedEntity(SessionFactoryScope scope) {
		final String query = "select c from Campaign c join fetch c.clients order by c.id";
		// the client of the first campaign was created after revUpdate
		try (var session = scope.getSessionFactory().withOptions().atChangeset( revUpdate ).openSession()) {
			final var campaign = session.createSelectionQuery( query, Campaign.class ).setMaxResults( 1 ).getSingleResult();
			assertThat( campaign.id ).isEqualTo( 2L );
			assertThat( campaign.clients ).extracting( "name" ).containsExactly( "Anna" );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( revLater ).openSession()) {
			final var campaign = session.createSelectionQuery( query, Campaign.class ).setMaxResults( 1 ).getSingleResult();
			assertThat( campaign.id ).isEqualTo( 1L );
			assertThat( campaign.clients ).extracting( "name" ).containsExactly( "Ben" );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void entityJoin(SessionFactoryScope scope) {
		for ( String join : List.of( "join Client c on c.id = 1", "left join Client c on c.id = 1", "cross join Client c" ) ) {
			final String query = "select c.segment from Purchase p " + join + " where p.id = 1";
			assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "retail" );
			assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "wholesale" );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void tablePerClassEntityJoin(SessionFactoryScope scope) {
		for ( String join : List.of( "join Payment x on x.id = 1", "left join Payment x on x.id = 1", "cross join Payment x" ) ) {
			final String query = "select x.status from Purchase p " + join + " where p.id = 1";
			assertThat( resultsAt( revCreate, query, scope ) ).containsExactly( "pending" );
			assertThat( resultsAt( revUpdate, query, scope ) ).containsExactly( "settled" );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void anyJoin(SessionFactoryScope scope) {
		for ( String join : List.of( "join", "left join" ) ) {
			final String query = "select s from Purchase p " + join + " p.subject s where p.id = 1";
			assertThat( resultsAt( revCreate, query, scope ) ).extracting( "label" ).containsExactly( "fragile" );
			assertThat( resultsAt( revUpdate, query, scope ) ).extracting( "label" ).containsExactly( "glass" );
		}
	}

	static List<Object> resultsAt(Object changeset, String query, SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			return session.createSelectionQuery( query, Object.class ).getResultList();
		}
	}

	@Audited
	@Entity(name = "Person")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Person {
		@Id
		long id;
		@Column(name = "name_col")
		String name;
		@Column(unique = true)
		String ssn;

		Person() {
		}

		Person(long id, String name, String ssn) {
			this.id = id;
			this.name = name;
			this.ssn = ssn;
		}
	}

	@Entity(name = "Client")
	static class Client extends Person {
		String segment;
		@OneToMany(mappedBy = "client")
		Set<Purchase> purchases = new HashSet<>();

		Client() {
		}

		Client(long id, String name, String ssn, String segment) {
			super( id, name, ssn );
			this.segment = segment;
		}
	}

	@Audited
	@Entity(name = "Purchase")
	static class Purchase {
		@Id
		long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Client client;
		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "client_ssn", referencedColumnName = "ssn")
		Client clientBySsn;
		String status;
		@ManyToMany
		Set<Tag> tags = new HashSet<>();
		@ElementCollection
		Set<String> notes = new HashSet<>();
		@ElementCollection
		Map<Tag, Integer> quantities = new HashMap<>();
		@Any(fetch = FetchType.LAZY)
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "T", entity = Tag.class)
		@Column(name = "subject_type")
		@JoinColumn(name = "subject_id")
		Object subject;

		Purchase() {
		}

		Purchase(long id, Client client, String status) {
			this.id = id;
			this.client = client;
			this.clientBySsn = client;
			this.status = status;
		}
	}

	@Audited
	@Entity(name = "Tag")
	static class Tag {
		@Id
		long id;
		String label;

		Tag() {
		}

		Tag(long id, String label) {
			this.id = id;
			this.label = label;
		}
	}

	@Entity(name = "Campaign")
	static class Campaign {
		@Id
		long id;
		@ManyToMany
		Set<Client> clients = new HashSet<>();

		Campaign() {
		}

		Campaign(long id, Client client) {
			this.id = id;
			clients.add( client );
		}
	}

	@Audited
	@Entity(name = "Payment")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	static class Payment {
		@Id
		long id;
		String status;

		Payment() {
		}

		Payment(long id, String status) {
			this.id = id;
			this.status = status;
		}
	}

	@Entity(name = "CardPayment")
	static class CardPayment extends Payment {
		CardPayment() {
		}

		CardPayment(long id, String status) {
			super( id, status );
		}
	}
}
