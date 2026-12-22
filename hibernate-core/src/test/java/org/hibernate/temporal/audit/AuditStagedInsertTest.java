package org.hibernate.temporal.audit;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLogFactory;

import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.audit.ModificationType.ADD;
import static org.hibernate.query.sqm.mutation.internal.temptable.LocalTemporaryTableStrategy.DROP_ID_TABLES;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtomicPooledInsertLogging.class)
@ServiceRegistry(settings = @Setting(name = DROP_ID_TABLES, value = "false"))
@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = AuditStagedInsertTest.Item.class)
class AuditStagedInsertTest {
	@Audited
	@Entity(name = "Item")
	static class Item {
		@Id
		@GeneratedValue
		@SequenceGenerator(allocationSize = 2)
		Long id;
		String name;
	}

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		// Leave the first sequence allocation to the insert-select.
		scope.inTransaction( session -> session.createMutationQuery(
				"insert into Item (id, name) values (1000L, 'original')"
		).executeUpdate() );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void repeatedStagedInsert(SessionFactoryScope scope) {
		// The set operation needs a fresh staging table for each insert.
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery(
					"insert into Item (name) select name from Item union all select name from Item where name is null"
			);
			assertEquals( 1, insert.executeUpdate() );
			assertEquals( 2, insert.executeUpdate() );
		} );
		assertHistory( scope, 4 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void pooledInsertSelect(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery(
					"insert into Item (name) select :copy from Item where name = :name"
			).setParameter( "copy", "original" );
			observer.clear();
			assertEquals( 0, insert.setParameter( "name", "absent" ).executeUpdate() );
			assertEquals( 1, insert.setParameter( "name", "original" ).executeUpdate() );
			assertEquals( 2, insert.executeUpdate() );
			// Cross an allocation boundary within one execution.
			assertEquals( 4, insert.executeUpdate() );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "create " ) )
					.hasSize( 4 ).allSatisfy( sql -> assertThat( sql )
							.doesNotContainIgnoringCase( "insert into HTE_" )
							.containsIgnoringCase( "insert into HTC_" ) );
		} );
		// A regular insert must still have its own allocation.
		scope.inTransaction( session -> {
			final var item = new Item();
			item.name = "managed";
			session.persist( item );
		} );
		assertHistory( scope, 9 );
	}

	private static void assertHistory(SessionFactoryScope scope, int count) {
		final var ids = scope.fromSession( session ->
				session.createSelectionQuery( "select id from Item", Long.class ).list() );
		assertEquals( count, ids.size() );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			for ( var id : ids ) {
				assertThat( id ).isPositive();
				final var history = log.getHistory( Item.class, id );
				assertEquals( 1, history.size() );
				assertEquals( ADD, history.get( 0 ).modificationType() );
			}
		}
	}
}
