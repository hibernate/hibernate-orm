package org.hibernate.temporal.audit;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.SequenceGenerator;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.audit.AuditEntry;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.audit.ModificationType;
import org.hibernate.dialect.sql.ast.spi.SubquerySupport;
import org.hibernate.id.OptimizableGenerator;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.audit.ModificationType.ADD;
import static org.hibernate.audit.ModificationType.DEL;
import static org.hibernate.audit.ModificationType.MOD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Audit logging of HQL mutation statements.
@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
@AuditedTest
@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = {
		AuditBulkMutationTest.Thing.class,
		AuditBulkMutationTest.Book.class,
		AuditBulkMutationTest.GeneratedThing.class,
		AuditBulkMutationTest.SequencedThing.class,
		AuditBulkMutationTest.Base.class,
		AuditBulkMutationTest.Sub.class,
		AuditBulkMutationTest.Shape.class,
		AuditBulkMutationTest.Circle.class,
		AuditBulkMutationTest.Located.class,
		AuditBulkMutationTest.Animal.class,
		AuditBulkMutationTest.Dog.class,
		AuditBulkMutationTest.Cat.class,
		AuditBulkMutationTest.Rabbit.class
})
class AuditBulkMutationTest {

	@Audited
	@Entity(name = "AuditedBook")
	static class Book {
		@Id
		@Column(name = "code")
		@ColumnTransformer(read = "code - 10", write = "? + 10")
		int id;
		String name;
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 2 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void mixedInsertsWithTransformedIdentifier(int batchSize, SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( batchSize );
			session.createMutationQuery( "insert into AuditedBook (id,name) values (1,'first')" ).executeUpdate();
			observer.clear();
			for ( int id = 2; id <= 4; id++ ) {
				final var book = new Book();
				book.id = id;
				book.name = "book " + id;
				session.persist( book );
			}
		} );
		if ( scope.getSessionFactory().getJdbcServices().getJdbcMetadata().supportsBatchUpdates() ) {
			observer.assertStatements().filteredOn( entry -> {
				final var sql = entry.sql().toLowerCase( Locale.ROOT );
				return entry.batchPosition() > 0 && sql.startsWith( "insert " ) && sql.contains( "htc_" );
			} )
					.extracting( entry -> entry.batchPosition() )
					.containsExactlyElementsOf( batchSize == 0 ? List.of( 1, 2, 3 ) : List.of( 1, 2, 1 ) );
		}
		scope.inSession( session -> assertEquals( List.of( 11, 12, 13, 14 ), session.createNativeQuery(
				"select code from AuditedBook_AUD order by code",
				Integer.class
		).list() ) );
	}

	@Audited
	@Entity(name = "SequencedThing")
	static class SequencedThing {
		@Id
		@GeneratedValue
		@SequenceGenerator(allocationSize = 1)
		Long id;
		String name;
	}

	@Audited
	@Entity(name = "GeneratedThing")
	static class GeneratedThing {
		@Id
		@GeneratedValue
		Long id;
		String name;
	}

	@Audited
	@Entity(name = "Thing")
	static class Thing {
		@Id
		long id;
		String name;
		@Audited.Excluded
		String note;

		Thing() {
		}

		Thing(long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Audited
	@Entity(name = "Base")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Base {
		@Id
		long id;
		String name;
	}

	@Entity(name = "Sub")
	static class Sub extends Base {
		String extra;
		@Audited.Excluded String note;
	}

	@Audited
	@Entity(name = "Shape")
	static class Shape {
		@Id
		long id;
		String name;
	}

	@Entity(name = "Circle")
	static class Circle extends Shape {
		int radius;
	}

	@Audited
	@Entity(name = "Located")
	@SecondaryTable(name = "Location")
	static class Located {
		@Id
		long id;
		String name;
		@Column(table = "Location")
		String city;
	}

	@Audited
	@Entity(name = "Animal")
	@DiscriminatorValue("A")
	static class Animal {
		@Id
		long id;
		String name;
	}

	@Entity(name = "Dog")
	@DiscriminatorValue("not null")
	@SecondaryTable(name = "DogDetails")
	static class Dog extends Animal {
		@Column(table = "DogDetails")
		String breed;
	}

	@Entity(name = "Cat")
	@DiscriminatorValue("K")
	static class Cat extends Animal {
	}

	@Entity(name = "Rabbit")
	@DiscriminatorValue("null")
	@SecondaryTable(name = "RabbitDetails")
	static class Rabbit extends Animal {
		@Column(table = "RabbitDetails")
		String color;
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static void createThings(SessionFactoryScope scope, long... ids) {
		scope.inTransaction( session -> {
			for ( long id : ids ) {
				session.persist( new Thing( id, "a" ) );
			}
		} );
	}

	private static <T> List<AuditEntry<T>> history(SessionFactoryScope scope, Class<T> type, long id) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			return auditLog.getHistory( type, id );
		}
	}

	private static List<ModificationType> types(List<? extends AuditEntry<?>> history) {
		return history.stream().map( AuditEntry::modificationType ).toList();
	}

	private static List<String> thingNames(List<AuditEntry<Thing>> history) {
		return history.stream().map( entry -> entry.entity().name ).toList();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertValuesThenUpdateAndDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into Thing (id, name) values (:id, 'initial')" );
			assertEquals( 1, insert.setParameter( "id", 1L ).executeUpdate() );
			assertEquals( 1, insert.setParameter( "id", 2L ).executeUpdate() );
			session.find( Thing.class, 1L ).name = "final";
			session.createMutationQuery( "delete from Thing where id = 2" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD ), types( history ) );
		assertEquals( List.of( "final" ), thingNames( history ) );
		assertEquals( List.of(), history( scope, Thing.class, 2 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertSelect(SessionFactoryScope scope) {
		createThings( scope, 1 );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery(
					"insert into Thing (id, name) select 3L, name from Thing union all select 4L, name from Thing"
			);
			assertEquals( 2, insert.executeUpdate() );
			observer.clear();
		} );
		observer.assertQueries().filteredOn( sql -> sql.contains( "insert into " ) )
				.singleElement().asString().doesNotContainIgnoringCase( "exists" );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 3 ) ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 4 ) ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertAfterEarlierDeletion(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> session.createMutationQuery( "delete from Thing" ).executeUpdate() );
		scope.inTransaction( session -> {
			session.createMutationQuery( "insert into Thing (id, name) values (1L, 'new')" ).executeUpdate();
			session.persist( new Thing( 2, "other" ) );
		} );
		assertEquals( List.of( ADD, DEL, ADD ), types( history( scope, Thing.class, 1 ) ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 2 ) ) );
		assertOneOpenAuditRow( scope, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertAndSessionUpdate(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "insert into Thing (id, name) values (2L, 'new')" ).executeUpdate();
			session.find( Thing.class, 1L ).name = "changed";
		} );
		assertEquals( List.of( ADD, MOD ), types( history( scope, Thing.class, 1 ) ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 2 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void addModifyAndRemove(SessionFactoryScope scope) {
		createThings( scope, 1, 2, 3 );
		scope.inTransaction( session ->
				session.createMutationQuery( "delete from Thing where id = 3" ).executeUpdate() );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.createMutationQuery( "insert into Thing (id, name) values (3L, 'new')" ).executeUpdate();
			session.createMutationQuery( "update Thing set name = 'updated'" ).executeUpdate();
			session.createMutationQuery( "delete from Thing where id = 2" ).executeUpdate();
			observer.clear();
		} );
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		final boolean validity = scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy()
				== AuditStrategy.VALIDITY;
		final var statements = observer.assertQueries()
				.filteredOn( sql -> sql.toLowerCase( Locale.ROOT ).contains( "thing_aud" ) );
		if ( new DialectFeatureChecks.SupportsCombinedMutations().apply( dialect ) ) {
			final var combined = statements.singleElement().asString().startsWith( "with " )
					.containsIgnoringCase( "case" ).containsIgnoringCase( "insert into Thing_AUD" );
			if ( validity ) {
				combined.containsIgnoringCase( "returning" );
			}
		}
		else {
			final var local = dialect.getLocalTemporaryTableStrategy();
			final boolean singleInsert = dialect.getSubquerySupport().supports( SubquerySupport.Feature.EXISTS_IN_SELECT )
					&& ( dialect.getGlobalTemporaryTableStrategy() != null
							|| local == null || local.supportsMultipleReferences() );
			// A DEL plus either a single conditional insert or separate ADD and MOD inserts.
			statements.hasSize( ( validity ? 1 : 0 ) + ( singleInsert ? 2 : 3 ) );
		}
		assertEquals( List.of( ADD, MOD ), types( history( scope, Thing.class, 1 ) ) );
		assertEquals( List.of( ADD, DEL ), types( history( scope, Thing.class, 2 ) ) );
		assertEquals( List.of( ADD, DEL, ADD ), types( history( scope, Thing.class, 3 ) ) );
		assertOneOpenAuditRow( scope, 3 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertWithConflict(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var query = session.createMutationQuery(
					"insert into Thing (id, name) values (1L, 'ignored') on conflict(id) do nothing"
			);
			observer.clear();
			assertThrows( IllegalArgumentException.class, query::executeUpdate );
			observer.assertQueries().isEmpty();
		} );
		scope.inSession( session -> assertNull( session.find( Thing.class, 1L ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertSubclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into Sub (id, name, extra) values (1L, 'a', 'b')" );
			assertEquals( 1, insert.executeUpdate() );
		} );
		final var history = history( scope, Sub.class, 1 );
		assertEquals( List.of( ADD ), types( history ) );
		assertEquals( "a", history.get( 0 ).entity().name );
		assertEquals( "b", history.get( 0 ).entity().extra );
	}

	/// Whether identifiers of [GeneratedThing] are produced by the staging insert itself,
	/// e.g. through an unpooled sequence, so that no update of the staged rows is needed.
	private static boolean generatesIdentifiersInline(SessionFactoryScope scope) {
		final var generator = scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( GeneratedThing.class ).getGenerator();
		return generator instanceof OptimizableGenerator optimizable
			&& optimizable.getOptimizer() != null
			&& optimizable.getOptimizer().getIncrementSize() == 1;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertWithGeneratedIdentifiers(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 0 );
			session.createMutationQuery( "insert into GeneratedThing (name) values ('original')" ).executeUpdate();
			final var copy = session.createMutationQuery(
					"insert into GeneratedThing (name) select name from GeneratedThing"
							+ " union all select name from GeneratedThing"
			);
			observer.clear();
			assertEquals( 2, copy.executeUpdate() );
			final var positions = observer.assertStatements().filteredOn( entry -> {
				final var sql = entry.sql().toLowerCase( Locale.ROOT );
				return sql.startsWith( "update " ) && sql.contains( "hte_" );
			} )
					.extracting( entry -> entry.batchPosition() );
			if ( generatesIdentifiersInline( scope ) ) {
				positions.isEmpty();
			}
			else {
				positions.containsExactly( -1, -1 );
			}
		} );
		final var ids = scope.fromSession( session ->
				session.createSelectionQuery( "select id from GeneratedThing", Long.class ).list() );
		assertEquals( 3, ids.size() );
		for ( var id : ids ) {
			assertEquals( List.of( ADD ), types( history( scope, GeneratedThing.class, id ) ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void batchGeneratedIdentifiers(SessionFactoryScope scope) {
		createThings( scope, 1, 2, 3, 4, 5 );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 4 );
			// A compound source forces staging also on dialects with pooled CTE inserts.
			final var insert = session.createMutationQuery(
					"insert into GeneratedThing (name) select name from Thing"
							+ " union all select name from Thing"
			);
			observer.clear();
			assertEquals( 10, insert.executeUpdate() );
			final var positions = observer.assertStatements().filteredOn( entry -> {
				final var sql = entry.sql().toLowerCase( Locale.ROOT );
				return sql.startsWith( "update " ) && sql.contains( "hte_" );
			} )
					.extracting( entry -> entry.batchPosition() );
			if ( generatesIdentifiersInline( scope ) ) {
				positions.isEmpty();
			}
			else {
				positions.containsExactly( 1, 2, 3, 4, 1, 2, 3, 4, 1, 2 );
			}
		} );
		scope.inSession( session -> assertEquals(
				10L,
				session.createNativeQuery( "select count(distinct id) from GeneratedThing_AUD", Long.class ).getSingleResult()
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertSelectWithUnpooledSequence(SessionFactoryScope scope) {
		createThings( scope, 1, 2 );
		scope.inStatelessTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into SequencedThing (name) select name from Thing" );
			assertEquals( 2, insert.executeUpdate() );
		} );
		final var ids = scope.fromSession( session ->
				session.createSelectionQuery( "select id from SequencedThing", Long.class ).list() );
		assertEquals( 2, ids.size() );
		for ( var id : ids ) {
			assertEquals( List.of( ADD ), types( history( scope, SequencedThing.class, id ) ) );
		}
	}

	@Test
	void update(SessionFactoryScope scope) {
		createThings( scope, 1, 2 );
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "update Thing set name = 'b' where id = 1" ).executeUpdate() ) );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "b" ), thingNames( history ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 2 ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsReturningIntoInsert.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void repeatedConditionalUpdate(SessionFactoryScope scope) {
		createThings( scope, 1 );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var update = session.createMutationQuery(
					"update Thing set name = :next where id = 1 and name = :previous"
			);
			observer.clear();
			assertEquals( 1, update.setParameter( "next", "b" ).setParameter( "previous", "a" ).executeUpdate() );
			assertEquals( 0, update.setParameter( "next", "c" ).executeUpdate() );
			assertEquals( 1, update.setParameter( "previous", "b" ).executeUpdate() );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "create " ) )
					.hasSize( 3 ).allSatisfy( sql -> assertThat( sql )
							.containsIgnoringCase( "returning" )
							.containsIgnoringCase( "insert into HTC_" ) );
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "c" ), thingNames( history ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtomicUpdateLogging.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void predicateStillAppliesAtUpdate(SessionFactoryScope scope) {
		createThings( scope, 1 );
		final var factory = scope.getSessionFactory();
		final var update = "update Thing set name = :name where id = 1 and name = 'a'";
		final var competed = new AtomicBoolean();
		// Commit a competing write immediately before executing the UPDATE.
		// An earlier selection of matching identifiers would now be stale.
		final UnaryOperator<String> inspector = sql -> {
			final var statement = sql.toLowerCase( Locale.ROOT );
			if ( statement.contains( "update " ) && statement.contains( "thing " )
					&& competed.compareAndSet( false, true ) ) {
				factory.inTransaction( other -> assertEquals( 1,
						other.createMutationQuery( update ).setParameter( "name", "other" ).executeUpdate() ) );
			}
			return sql;
		};
		try ( var session = factory.withOptions().statementInspector( inspector ).openSession() ) {
			session.inTransaction( tx -> assertEquals( 0,
					session.createMutationQuery( update ).setParameter( "name", "mine" ).executeUpdate() ) );
		}
		assertTrue( competed.get() );
		assertEquals( List.of( "a", "other" ), thingNames( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void delete(SessionFactoryScope scope) {
		createThings( scope, 1, 2 );
		scope.inTransaction( session ->
				session.createMutationQuery( "update Thing set name = 'b' where id = 1" ).executeUpdate() );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate() );
			observer.clear();
		} );
		final var deletion = observer.assertQueries().filteredOn( sql -> sql.contains( "insert into " ) )
				.singleElement().asString();
		if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
			deletion.containsIgnoringCase( "revend" ).doesNotContainIgnoringCase( "exists" );
			final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
			if ( new DialectFeatureChecks.SupportsCombinedMutations().apply( dialect ) ) {
				deletion.startsWith( "with " ).containsIgnoringCase( "returning" );
				observer.assertQueries().noneMatch( sql -> sql.startsWith( "update " ) );
			}
			else {
				observer.assertQueries().filteredOn( sql -> sql.startsWith( "update " ) )
						.singleElement().asString().doesNotContainIgnoringCase( "exists" );
			}
		}
		else {
			// Only the check for a later revision needs a subquery against the audit table.
			deletion.containsOnlyOnce( "exists" );
		}
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD, DEL ), types( history ) );
		assertEquals( List.of( "a", "b", "b" ), thingNames( history ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 2 ) ) );
	}

	@Test
	void statelessUpdate(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inStatelessTransaction( session -> session
				.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate() );
		assertEquals( List.of( "a", "b" ), thingNames( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void excludedAttributeOnly(SessionFactoryScope scope) {
		createThings( scope, 1 );
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> session
				.createMutationQuery( "update Thing set note = 'n'" ).executeUpdate() );
		observer.assertQueries().singleElement().asString().startsWithIgnoringCase( "update " );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	void twoUpdatesInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
			session.createMutationQuery( "update Thing set name = 'c'" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "c" ), thingNames( history ) );
	}

	@Test
	void updateThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, DEL ), types( history ) );
		assertEquals( List.of( "a", "a" ), thingNames( history ) );
	}

	@Test
	void persistThenUpdateInOneTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 1, "a" ) );
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD ), types( history ) );
		assertEquals( List.of( "b" ), thingNames( history ) );
	}

	@Test
	void persistThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 2 );
		scope.inTransaction( session -> {
			session.persist( new Thing( 1, "a" ) );
			session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate();
		} );
		assertEquals( List.of(), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void recreateThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> session.createMutationQuery( "delete from Thing" ).executeUpdate() );
		scope.inTransaction( session -> {
			session.persist( new Thing( 1, "temporary" ) );
			session.flush();
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
		} );
		// The previous deletion is still the last change.
		assertEquals( List.of( ADD, DEL ), types( history( scope, Thing.class, 1 ) ) );
		assertOneOpenAuditRow( scope, 1 );
	}

	private static void assertOneOpenAuditRow(SessionFactoryScope scope, long id) {
		if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
			scope.inSession( session -> assertEquals(
					1L,
					session.createNativeQuery(
							"select count(*) from Thing_AUD where id = :id and REVEND is null",
							Long.class
					).setParameter( "id", id ).getSingleResult()
			) );
		}
	}

	@Test
	void sessionChangeThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.find( Thing.class, 1L ).name = "b";
			session.flush();
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
		} );
		assertEquals( List.of( ADD, DEL ), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	void deleteThenPersistInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
			session.persist( new Thing( 1, "b" ) );
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "b" ), thingNames( history ) );
	}

	@Test
	void updateThenSessionChangeInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
			session.find( Thing.class, 1L ).name = "c";
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "c" ), thingNames( history ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsReturningIntoCte.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void logJoinedMutationOncePerEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 3; id++ ) {
				final var sub = new Sub();
				sub.id = id;
				sub.name = "a";
				sub.extra = "x";
				session.persist( sub );
			}
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var update = session.createMutationQuery(
					"update Sub set name = :name, extra = 'y' where extra = :old and id < 3"
			);
			observer.clear();
			assertEquals( 2, update.setParameter( "name", "b" ).setParameter( "old", "x" ).executeUpdate() );
			assertEquals( 0, update.executeUpdate() );
			assertEquals( 1, session.createMutationQuery( "delete from Sub where id = 3" ).executeUpdate() );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "create " ) )
					.hasSize( 3 ).allSatisfy( sql -> assertThat( sql )
							.containsIgnoringCase( "HTC_" )
							.containsIgnoringCase( "hib_logged" ) );
			observer.clear();
		} );
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		if ( new DialectFeatureChecks.SupportsCombinedMutations().apply( dialect ) ) {
			observer.assertQueries().filteredOn( sql -> sql.contains( "insert into " ) )
					.singleElement().asString().containsIgnoringCase( "Base_AUD" ).containsIgnoringCase( "Sub_AUD" );
		}
		scope.inTransaction( session -> {
			observer.clear();
			final var excluded = session.createMutationQuery( "update Sub set note = 'ignored'" );
			assertEquals( 2, excluded.executeUpdate() );
			observer.assertQueries().singleElement().asString().doesNotContainIgnoringCase( "HTC_" );
		} );
		for ( long id = 1; id <= 2; id++ ) {
			final var history = history( scope, Base.class, id );
			assertEquals( List.of( ADD, MOD ), types( history ) );
			final var changed = (Sub) history.get( 1 ).entity();
			assertEquals( "b", changed.name );
			assertEquals( "y", changed.extra );
		}
		assertEquals( List.of( ADD, DEL ), types( history( scope, Base.class, 3 ) ) );
	}

	@Test
	void joinedUpdateAndDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 3; id++ ) {
				final var sub = new Sub();
				sub.id = id;
				sub.name = "a";
				sub.extra = "x";
				session.persist( sub );
			}
			final var base = new Base();
			base.id = 4;
			base.name = "a";
			session.persist( base );
		} );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Sub set extra = 'y' where id = 1" ).executeUpdate();
			session.createMutationQuery( "update Base set name = 'b' where id in (2, 4)" ).executeUpdate();
			session.createMutationQuery( "delete from Base where id = 3" ).executeUpdate();
		} );
		final var history1 = history( scope, Base.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history1 ) );
		assertEquals( "y", ( (Sub) history1.get( 1 ).entity() ).extra );
		final var history2 = history( scope, Base.class, 2 );
		assertEquals( List.of( ADD, MOD ), types( history2 ) );
		assertEquals( "b", history2.get( 1 ).entity().name );
		assertEquals( "x", ( (Sub) history2.get( 1 ).entity() ).extra );
		assertEquals( List.of( ADD, DEL ), types( history( scope, Base.class, 3 ) ) );
		final var history4 = history( scope, Base.class, 4 );
		assertEquals( List.of( ADD, MOD ), types( history4 ) );
		assertEquals( "b", history4.get( 1 ).entity().name );
	}

	@Test
	void singleTableSubclassUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var circle = new Circle();
			circle.id = 1;
			circle.name = "a";
			circle.radius = 1;
			session.persist( circle );
			final var shape = new Shape();
			shape.id = 2;
			shape.name = "a";
			session.persist( shape );
		} );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Circle set radius = 2" ).executeUpdate() );
		final var history = history( scope, Shape.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( 2, ( (Circle) history.get( 1 ).entity() ).radius );
		assertEquals( List.of( ADD ), types( history( scope, Shape.class, 2 ) ) );
	}

	@Test
	void historyAcrossBulkChangesets(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Thing set name = 'c'" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "delete from Thing" ).executeUpdate() );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD, MOD, DEL ), types( history ) );
		assertEquals( List.of( "a", "b", "c", "c" ), thingNames( history ) );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( "b", auditLog.find( Thing.class, 1L, history.get( 1 ).changeset() ).name );
			assertEquals( "c", auditLog.find( Thing.class, 1L, history.get( 2 ).changeset() ).name );
		}
	}

	@Test
	void secondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var withCity = new Located();
			withCity.id = 1;
			withCity.name = "a";
			withCity.city = "Paris";
			session.persist( withCity );
			final var withoutCity = new Located();
			withoutCity.id = 2;
			withoutCity.name = "a";
			session.persist( withoutCity );
		} );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Located set name = 'b'" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Located set city = 'Rome' where id = 2" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "delete from Located where id = 1" ).executeUpdate() );
		final var history1 = history( scope, Located.class, 1 );
		assertEquals( List.of( ADD, MOD, DEL ), types( history1 ) );
		assertEquals( "b", history1.get( 1 ).entity().name );
		assertEquals( "Paris", history1.get( 1 ).entity().city );
		final var history2 = history( scope, Located.class, 2 );
		assertEquals( List.of( ADD, MOD, MOD ), types( history2 ) );
		assertEquals( "b", history2.get( 1 ).entity().name );
		assertNull( history2.get( 1 ).entity().city );
		assertEquals( "Rome", history2.get( 2 ).entity().city );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsReturningIntoCte.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void updateExistingAndMissingSecondaryRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 2; id++ ) {
				final var located = new Located();
				located.id = id;
				located.name = "original";
				located.city = id == 1 ? "Paris" : null;
				session.persist( located );
			}
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var update = session.createMutationQuery(
					"update Located set name = 'updated', city = :city"
			);
			observer.clear();
			assertEquals( 2, update.setParameter( "city", "Rome" ).executeUpdate() );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "create " ) )
					.singleElement().asString().containsIgnoringCase( "HTC_" );
		} );
		for ( long id = 1; id <= 2; id++ ) {
			final var history = history( scope, Located.class, id );
			assertEquals( List.of( ADD, MOD ), types( history ) );
			assertEquals( "updated", history.get( 1 ).entity().name );
			assertEquals( "Rome", history.get( 1 ).entity().city );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void secondaryTablesOfNullAndNotNullDiscriminatedSubclasses(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the "not null" subclass is identified by any discriminator value of no other type
			session.createNativeMutationQuery( "insert into Animal (id, name, DTYPE) values (1, 'a', 'D')" )
					.executeUpdate();
			session.createNativeMutationQuery( "insert into DogDetails (id, breed) values (1, 'Collie')" )
					.executeUpdate();
			final var rabbit = new Rabbit();
			rabbit.id = 4;
			rabbit.name = "a";
			rabbit.color = "white";
			session.persist( rabbit );
			final var cat = new Cat();
			cat.id = 2;
			cat.name = "a";
			session.persist( cat );
			final var animal = new Animal();
			animal.id = 3;
			animal.name = "a";
			session.persist( animal );
		} );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Animal set name = 'b'" ).executeUpdate() );
		scope.inTransaction( session -> assertEquals(
				List.of( 1L ),
				session.createNativeQuery( "select id from DogDetails_AUD order by id", Long.class )
						.getResultList()
		) );
		scope.inTransaction( session -> {
			final var ids = session.createNativeQuery(
					"select id from RabbitDetails_AUD order by id",
					Long.class
			).getResultList();
			assertEquals( List.of( 4L, 4L ), ids );
		} );
	}
}
