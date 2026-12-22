package org.hibernate.temporal;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;

import org.hibernate.Batch;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Temporal;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = {
		AbstractTemporalBulkMutationTest.Thing.class,
		AbstractTemporalBulkMutationTest.Book.class,
		AbstractTemporalBulkMutationTest.Holder.class,
		AbstractTemporalBulkMutationTest.Animal.class,
		AbstractTemporalBulkMutationTest.Dog.class,
		TemporalBulkMutationTest.Account.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"))
class TemporalBulkMutationTest extends AbstractTemporalBulkMutationTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void insertBatchThenSessionUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch(
					"insert into Thing (id, name) values (:id, 'initial')",
					new Batch.Size( 2 )
			);
			batch.add( row -> row.setParameter( "id", 3 ) );
			batch.add( row -> row.setParameter( "id", 4 ) );
			batch.execute();
			session.find( Thing.class, 3 ).name = "final";
		} );
		scope.inSession( session -> assertEquals(
				List.of( "final", "initial" ),
				session.createNativeQuery( "select name from Thing where id > 2 order by id", String.class ).list()
		) );
	}

	@Embeddable
	record AccountId(int branchNo, int accountNo) {
	}

	@Entity(name = "TemporalAccount")
	@Temporal
	static class Account {
		@EmbeddedId
		AccountId id;

		@Column(name = "stored_amount")
		@ColumnTransformer(read = "stored_amount - 10", write = "? + 10")
		int amount;

		Account() {
		}

		Account(int branch, int number, int amount) {
			id = new AccountId( branch, number );
			this.amount = amount;
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void compositeKeyAndTransformedAssignment(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Account( 1, 1, 2 ) );
			session.persist( new Account( 2, 1, 4 ) );
		} );
		scope.inTransaction( session -> {
			session.persist( new Account( 1, 2, 6 ) );
			session.flush();
			final var update = session.createMutationQuery(
					"update TemporalAccount set amount = amount + :step where id.branchNo = 1"
			);
			assertEquals( 2, update.setParameter( "step", 3 ).executeUpdate() );
		} );
		scope.inSession( session -> {
			assertEquals( 5, session.find( Account.class, new AccountId( 1, 1 ) ).amount );
			assertEquals( 9, session.find( Account.class, new AccountId( 1, 2 ) ).amount );
			assertEquals( 4, session.find( Account.class, new AccountId( 2, 1 ) ).amount );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void checkCompositeIdentifiersTogether(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Account( 1, 2, 4 ) );
			session.persist( new Account( 2, 1, 5 ) );
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.createMutationQuery( "update TemporalAccount set amount = 8 where id.branchNo = 2" ).executeUpdate();
			session.find( Account.class, new AccountId( 1, 2 ) ).amount = 6;
			session.find( Account.class, new AccountId( 2, 1 ) ).amount = 7;
			observer.clear();
			session.flush();
			observer.assertQueries().filteredOn( sql -> sql.startsWith( "select " ) ).hasSize( 1 );
		} );
		scope.inSession( session -> assertEquals(
				List.of( 14, 16, 15, 17 ),
				session.createNativeQuery(
						"select stored_amount from TemporalAccount order by branchNo, effective",
						Integer.class
				).list()
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateWithSubqueryReadingNewRevision(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Dog( 2, "z" ) );
			session.flush();
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var query = session.createMutationQuery(
					"update Animal a set a.name = (select o.name from Animal o where o.id = 2) || :suffix"
			);
			assertEquals( 2, query.setParameter( "suffix", "x" ).executeUpdate() );
			observer.assertQueries().filteredOn( sql -> sql.startsWith( "update " ) ).hasSize( 1 );
			// The staging insert may be inside a locking cursor block.
			observer.assertQueries().filteredOn( sql -> sql.contains( "insert into " ) ).hasSize( 2 );
		} );
		scope.inSession( session -> {
			assertEquals( "zx", session.find( Dog.class, 1 ).name );
			assertEquals( "zx", session.find( Dog.class, 2 ).name );
			assertEquals( 1, session.find( Dog.class, 1 ).version );
			assertEquals( 0, session.find( Dog.class, 2 ).version );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void repeatedBulkUpdatesOfMixedRevisions(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Dog( 2, "z" ) );
			session.flush();
			final var query = session.createMutationQuery( "update Animal set name = name || :suffix" );
			assertEquals( 2, query.setParameter( "suffix", "x" ).executeUpdate() );
			assertEquals( 2, query.setParameter( "suffix", "y" ).executeUpdate() );
		} );
		scope.inSession( session -> {
			assertEquals( "rexxy", session.find( Dog.class, 1 ).name );
			assertEquals( 1, session.find( Dog.class, 1 ).version );
			assertEquals( "zxy", session.find( Dog.class, 2 ).name );
			assertEquals( 0, session.find( Dog.class, 2 ).version );
			assertEquals(
					List.of( "rex", "rexxy", "zxy" ),
					session.createNativeQuery( "select name from Animal order by id, version", String.class ).list()
			);
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsPrimaryKeyUpdate.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void versionedUpdateOfNewRevision(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Dog( 2, "z" ) );
			session.flush();
			final var query = session.createMutationQuery( "update versioned Animal set name = 'updated'" );
			assertEquals( 2, query.executeUpdate() );
		} );
		scope.inSession( session -> {
			assertEquals( 1, session.find( Dog.class, 1 ).version );
			assertEquals( 1, session.find( Dog.class, 2 ).version );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateWithoutVersion(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 3, "c", "n" ) );
			session.flush();
			final var query = session.createMutationQuery(
					"update Thing set name = name || :suffix, note = name where id <> 2"
			);
			assertEquals( 2, query.setParameter( "suffix", "x" ).executeUpdate() );
			assertEquals( 2, query.setParameter( "suffix", "y" ).executeUpdate() );
		} );
		scope.inSession( session -> {
			assertEquals( "axy", session.find( Thing.class, 1 ).name );
			assertEquals( "ax", session.find( Thing.class, 1 ).note );
			assertEquals( "b", session.find( Thing.class, 2 ).name );
			assertEquals( "cxy", session.find( Thing.class, 3 ).name );
			assertEquals( "cx", session.find( Thing.class, 3 ).note );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void deleteOnlyOlderRevisions(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			observer.clear();
			assertEquals( 2, session.createMutationQuery( "delete from Thing" ).executeUpdate() );
			observer.assertQueries().noneMatch( sql -> sql.startsWith( "delete " ) && sql.contains( "superseded" ) );
		} );
		scope.inSession( session -> assertEquals(
				2L,
				session.createNativeQuery( "select count(*) from Thing where superseded is not null", Long.class )
						.getSingleResult()
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void deleteMixedRevisions(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 3, "c", "n" ) );
			session.flush();
			assertEquals( 3, session.createMutationQuery( "delete from Thing" ).executeUpdate() );
		} );
		scope.inSession( session -> {
			assertEquals(
					List.of( "a", "b" ),
					session.createNativeQuery( "select name from Thing order by id", String.class ).list()
			);
			assertEquals( 0L, session.createSelectionQuery( "select count(*) from Thing", Long.class ).getSingleResult() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkDeleteRemovesNewTags(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.find( Holder.class, 1 ).tags.add( "z" );
			session.flush();
			session.createMutationQuery( "delete from Holder" ).executeUpdate();
		} );
		scope.inTransaction( session -> {
			final var openTags = session.createNativeQuery(
					"select count(*) from Holder_tags where superseded is null",
					Long.class
			).getSingleResult();
			assertEquals( 0L, openTags );
		} );
	}
}
