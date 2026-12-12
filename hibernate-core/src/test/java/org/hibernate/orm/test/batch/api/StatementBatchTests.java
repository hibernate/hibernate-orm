package org.hibernate.orm.test.batch.api;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Timeout;
import jakarta.persistence.Version;
import org.hibernate.Batch;
import org.hibernate.BatchResult;
import org.hibernate.FlushMode;
import org.hibernate.Hibernate;
import org.hibernate.SessionEventListener;
import org.hibernate.batch.BatchExecutionException;
import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.query.IllegalMutationQueryException;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests of [Batch] for statements which translate to a single JDBC statement.
///
/// The number of JDBC batch executions is observed with a
/// [SessionEventListener], and the number of statements prepared with the
/// collecting statement inspector.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = {
		StatementBatchTests.Item.class,
		StatementBatchTests.UpsertItem.class,
		StatementBatchTests.Document.class,
		StatementBatchTests.Account.class,
		StatementBatchTests.Entry.class,
		StatementBatchTests.MatchDemoEntity.class
})
@SessionFactory(useCollectingStatementInspector = true)
public class StatementBatchTests {
	private static final String INSERT_ITEM =
			"insert into Item (id, name, quantity, total) values (:id, :name, :quantity, :total)";
	private static final String UPDATE_QUANTITY =
			"update Item set quantity = :quantity where id = :id";

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	void upsert(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new UpsertItem( 1, "one", 100 ) );
			session.persist( new UpsertItem( 2, "two", 200 ) );
		} );
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			inspector.clear();
			final var batch = session.createBatch(
					"insert into UpsertItem (id, name, quantity) values (:id, :name, :quantity)"
							+ " on conflict (id) do update set quantity = excluded.quantity",
					new Batch.Size( 3 )
			);
			for ( int i = 1; i <= 7; i++ ) {
				final int id = i;
				batch.add( row -> row.setParameter( "id", id )
						.setParameter( "name", "name" + id )
						.setParameter( "quantity", id ) );
			}
			final var result = batch.execute();
			assertEquals( 7, result.getRowsExecuted() );
			inspector.assertExecutedCount( 1 );
			assertEquals( 3, executions.size() );
		} );
		scope.inTransaction( session -> {
			assertEquals(
					7L,
					session.createSelectionQuery( "select count(*) from UpsertItem", Long.class ).getSingleResult()
			);
			final var one = session.find( UpsertItem.class, 1 );
			// updated
			assertEquals( 1, one.quantity );
			assertEquals( "one", one.name );
			// inserted
			final var seven = session.find( UpsertItem.class, 7 );
			assertEquals( 7, seven.quantity );
			assertEquals( "name7", seven.name );
		} );
	}

	/// The use case which motivated the API: matching rows from two sources
	/// by a composite key, where each source supplies one of two nullable
	/// keys, and each parameter is used both in the values list and in the
	/// conflict action.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	void upsertMatching(SessionFactoryScope scope) {
		final var hql = "insert into MatchDemoEntity (matchingDate, matchingCategory, foreignKey1, foreignKey2, isMatched)"
				+ " values (:matchingDate, :matchingCategory, :foreignKey1, :foreignKey2, 0)"
				+ " on conflict (matchingDate, matchingCategory)"
				+ " do update set foreignKey1 = coalesce(foreignKey1, :foreignKey1),"
				+ " foreignKey2 = coalesce(foreignKey2, :foreignKey2),"
				+ " isMatched = 1";
		final var firstDay = LocalDate.of( 2026, 1, 1 );
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			inspector.clear();
			// the first source supplies the first key for days 0 to 6
			final var batch = session.createBatch( hql, new Batch.Size( 3 ) );
			for ( int i = 0; i < 7; i++ ) {
				final int day = i;
				batch.add( row -> row.setParameter( "matchingDate", firstDay.plusDays( day ) )
						.setParameter( "matchingCategory", 1 )
						.setParameter( "foreignKey1", 100L + day )
						.setParameter( "foreignKey2", null ) );
			}
			assertEquals( 7, batch.execute().getRowsExecuted() );
			inspector.assertExecutedCount( 1 );
			assertEquals( 3, executions.size() );
		} );
		scope.inTransaction( session -> {
			// the second source supplies the second key for days 5 to 9
			final var result = session.createBatch( hql, new Batch.Size( 3 ) )
					.addAll(
							List.of( 5, 6, 7, 8, 9 ),
							(row, day) -> row.setParameter( "matchingDate", firstDay.plusDays( day ) )
									.setParameter( "matchingCategory", 1 )
									.setParameter( "foreignKey1", null )
									.setParameter( "foreignKey2", 200L + day )
					)
					.execute();
			assertEquals( 5, result.getRowsExecuted() );
		} );
		scope.inTransaction( session -> {
			final var matches = session.createSelectionQuery(
					"from MatchDemoEntity order by matchingDate",
					MatchDemoEntity.class
			).getResultList();
			assertEquals( 10, matches.size() );
			for ( int day = 0; day < 10; day++ ) {
				final var match = matches.get( day );
				assertEquals( firstDay.plusDays( day ), match.matchingDate );
				assertEquals( day < 7 ? 100L + day : null, match.foreignKey1 );
				assertEquals( day >= 5 ? 200L + day : null, match.foreignKey2 );
				assertEquals( day == 5 || day == 6 ? 1 : 0, match.isMatched );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void insertUpdateDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			final var insert = session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) );
			for ( int i = 1; i <= 5; i++ ) {
				final int id = i;
				insert.add( row -> bindItem( row, id, "name" + id, id * 10 ) );
			}
			assertResult( insert.execute(), 5, 5 );
			assertEquals( 3, executions.size() );

			final var update = session.createBatch(
					"update Item set quantity = :quantity where id = :id",
					new Batch.Size( 10 )
			);
			update.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 1000 ) );
			update.add( row -> row.setParameter( "id", 2 ).setParameter( "quantity", 2000 ) );
			// matches no row
			update.add( row -> row.setParameter( "id", 99 ).setParameter( "quantity", 9900 ) );
			assertResult( update.execute(), 3, 2 );
			assertEquals( 4, executions.size() );

			final var delete = session.createBatch( "delete from Item where id = ?1", new Batch.Size( 10 ) );
			delete.add( row -> row.setParameter( 1, 4 ) );
			delete.add( row -> row.setParameter( 1, 5 ) );
			assertResult( delete.execute(), 2, 2 );
		} );
		scope.inTransaction( session -> {
			assertEquals( 3L, count( session ) );
			assertEquals( 1000, session.find( Item.class, 1 ).quantity );
			assertEquals( 2000, session.find( Item.class, 2 ).quantity );
			assertEquals( 30, session.find( Item.class, 3 ).quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void criteria(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 100 ) );
			session.persist( new Item( 2, "two", 200 ) );
			session.persist( new Item( 3, "three", 300 ) );
		} );
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder builder = session.getCriteriaBuilder();
			final var update = builder.createCriteriaUpdate( Item.class );
			final var updateRoot = update.from( Item.class );
			update.set( updateRoot.<Integer>get( "quantity" ), builder.parameter( Integer.class, "quantity" ) );
			update.where( builder.equal( updateRoot.get( "id" ), builder.parameter( Integer.class, "id" ) ) );
			final var updateBatch = session.createBatch( update, new Batch.Size( 5 ) );
			updateBatch.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 1000 ) );
			updateBatch.add( row -> row.setParameter( "id", 2 ).setParameter( "quantity", 2000 ) );
			assertResult( updateBatch.execute(), 2, 2 );

			final var delete = builder.createCriteriaDelete( Item.class );
			final var deleteRoot = delete.from( Item.class );
			delete.where( builder.equal( deleteRoot.get( "id" ), builder.parameter( Integer.class, "id" ) ) );
			try ( var deleteBatch = session.createBatch( delete, new Batch.Size( 5 ) ) ) {
				assertResult( deleteBatch.add( row -> row.setParameter( "id", 3 ) ).execute(), 1, 1 );
			}
		} );
		scope.inTransaction( session -> {
			assertEquals( 2L, count( session ) );
			assertEquals( 1000, session.find( Item.class, 1 ).quantity );
			assertEquals( 2000, session.find( Item.class, 2 ).quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void criteriaUnnamedParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 100 ) );
			session.persist( new Item( 2, "two", 200 ) );
		} );
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder builder = session.getCriteriaBuilder();
			final var update = builder.createCriteriaUpdate( Item.class );
			final var root = update.from( Item.class );
			final var quantity = builder.parameter( Integer.class );
			final var id = builder.parameter( Integer.class, "id" );
			update.set( root.<Integer>get( "quantity" ), quantity );
			update.where( builder.equal( root.get( "id" ), id ) );
			final var batch = session.createBatch( update, new Batch.Size( 5 ) );
			batch.add( row -> row.setParameter( id, 1 ).setParameter( quantity, 1000 ) );
			batch.add( row -> row.setParameter( "id", 2 ).setParameter( quantity, null ) );
			// a parameter which does not belong to the statement
			final var unknown = builder.parameter( Integer.class );
			assertThrows(
					IllegalArgumentException.class,
					() -> batch.add( row -> row.setParameter( unknown, 3 ) )
			);
			assertResult( batch.execute(), 2, 2 );
		} );
		scope.inTransaction( session -> {
			assertEquals( 1000, session.find( Item.class, 1 ).quantity );
			assertNull( session.find( Item.class, 2 ).quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void endedByBinder(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var closed = session.createBatch( INSERT_ITEM, new Batch.Size( 5 ) );
			assertThrows(
					IllegalStateException.class,
					() -> closed.add( row -> {
						bindItem( row, 1, "one", 1 );
						closed.close();
					} )
			);
			assertThrows( IllegalStateException.class, () -> closed.add( row -> bindItem( row, 2, "two", 2 ) ) );

			final var executed = session.createBatch( INSERT_ITEM, new Batch.Size( 5 ) );
			executed.add( row -> bindItem( row, 3, "three", 3 ) );
			assertThrows(
					IllegalStateException.class,
					() -> executed.add( row -> {
						bindItem( row, 4, "four", 4 );
						executed.execute();
					} )
			);
			assertThrows( IllegalStateException.class, executed::execute );
		} );
		// only the row sent by the call to execute() made within the function
		scope.inTransaction( session -> assertEquals( 1L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void flushFailureEndsBatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Item( 1, "one", 100 ) ) );
		scope.inSession( session -> {
			session.beginTransaction();
			try {
				final var batch = session.createBatch(
						UPDATE_QUANTITY,
						new Batch.Size( 2 ),
						Batch.Flush.EVERY_CHUNK
				);
				// the flush of this entity fails, since its identifier is taken
				session.persist( new Item( 1, "duplicate", 0 ) );
				batch.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 1 ) );
				assertThrows(
						RuntimeException.class,
						() -> batch.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 2 ) )
				);
				assertThrows(
						IllegalStateException.class,
						() -> batch.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 3 ) )
				);
			}
			finally {
				session.getTransaction().rollback();
			}
		} );
		scope.inTransaction( session -> assertEquals( 100, session.find( Item.class, 1 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void criteriaValueParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 100 ) );
			session.persist( new Item( 2, "two", 200 ) );
		} );
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder builder = session.getCriteriaBuilder();
			final var update = builder.createCriteriaUpdate( Item.class );
			final var root = update.from( Item.class );
			// a value of the criteria statement, shared by every row
			update.set( root.<String>get( "name" ), "renamed" );
			update.where( builder.equal( root.get( "id" ), builder.parameter( Integer.class, "id" ) ) );
			final var batch = session.createBatch( update, new Batch.Size( 5 ) );
			batch.add( row -> row.setParameter( "id", 1 ) );
			batch.add( row -> row.setParameter( "id", 2 ) );
			assertResult( batch.execute(), 2, 2 );
		} );
		scope.inTransaction( session -> {
			assertEquals( "renamed", session.find( Item.class, 1 ).name );
			assertEquals( "renamed", session.find( Item.class, 2 ).name );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void addAll(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			final var result =
					session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) )
							.addAll(
									List.of( 1, 2, 3, 4, 5 ),
									(row, id) -> bindItem( row, id, "name" + id, id * 10 )
							)
							.execute();
			assertResult( result, 5, 5 );
			assertEquals( 3, executions.size() );
		} );
		scope.inTransaction( session -> {
			assertEquals( 5L, count( session ) );
			assertEquals( 50, session.find( Item.class, 5 ).quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void sendWhenFull(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			final var batch = session.createBatch( INSERT_ITEM, new Batch.Size( 3 ) );
			batch.add( row -> bindItem( row, 1, "one", 1 ) );
			batch.add( row -> bindItem( row, 2, "two", 2 ) );
			assertEquals( 0, executions.size() );
			assertEquals( 0L, count( session ) );
			batch.add( row -> bindItem( row, 3, "three", 3 ) );
			assertEquals( 1, executions.size() );
			assertEquals( 3L, count( session ) );
			batch.add( row -> bindItem( row, 4, "four", 4 ) );
			assertEquals( 3L, count( session ) );
			assertResult( batch.execute(), 4, 4 );
			assertEquals( 2, executions.size() );
			assertEquals( 4L, count( session ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void executeEmpty(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			inspector.clear();
			final var result = session.createBatch( INSERT_ITEM, new Batch.Size( 3 ) ).execute();
			assertEquals( 0, result.getRowsExecuted() );
			assertTrue( result.getRowsAffected().isPresent() );
			assertEquals( 0, result.getRowsAffected().getAsLong() );
			inspector.assertExecutedCount( 0 );
			assertEquals( 0, executions.size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void lifecycle(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var executed = session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) );
			executed.add( row -> bindItem( row, 1, "one", 1 ) );
			executed.execute();
			assertThrows( IllegalStateException.class, () -> executed.add( row -> bindItem( row, 2, "two", 2 ) ) );
			assertThrows( IllegalStateException.class, executed::execute );
			// harmless
			executed.close();

			final var closed = session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) );
			closed.add( row -> bindItem( row, 10, "ten", 10 ) );
			closed.add( row -> bindItem( row, 11, "eleven", 11 ) );
			// not sent, and so discarded when the batch is closed
			closed.add( row -> bindItem( row, 12, "twelve", 12 ) );
			closed.close();
			closed.close();
			assertThrows( IllegalStateException.class, () -> closed.add( row -> bindItem( row, 13, "thirteen", 13 ) ) );
			assertThrows( IllegalStateException.class, closed::execute );
		} );
		scope.inTransaction( session -> {
			assertEquals( 3L, count( session ) );
			assertNotNull( session.find( Item.class, 1 ) );
			assertNotNull( session.find( Item.class, 10 ) );
			assertNotNull( session.find( Item.class, 11 ) );
			assertNull( session.find( Item.class, 12 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void rowBinding(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch( INSERT_ITEM, new Batch.Size( 10 ) );
			batch.add( row -> bindItem( row, 1, "one", 1 ) );

			// missing parameter
			final var missing = assertThrows(
					IllegalStateException.class,
					() -> batch.add( row -> row.setParameter( "id", 2 )
							.setParameter( "name", "two" )
							.setParameter( "quantity", 2 ) )
			);
			assertTrue( missing.getMessage().contains( ":total" ), missing.getMessage() );
			// unknown parameter
			assertThrows(
					IllegalArgumentException.class,
					() -> batch.add( row -> bindItem( row, 3, "three", 3 ).setParameter( "nope", 1 ) )
			);
			assertThrows(
					IllegalArgumentException.class,
					() -> batch.add( row -> bindItem( row, 3, "three", 3 ).setParameter( 1, 1 ) )
			);
			// wrong type of value
			assertThrows(
					IllegalArgumentException.class,
					() -> batch.add( row -> bindItem( row, 4, "four", 4 ).setParameter( "quantity", "many" ) )
			);
			// multiple values
			assertThrows(
					IllegalArgumentException.class,
					() -> batch.add( row -> bindItem( row, 5, "five", 5 ).setParameter( "quantity", List.of( 1, 2 ) ) )
			);
			// failure of the function itself
			assertThrows(
					UnsupportedOperationException.class,
					() -> batch.add( row -> {
						bindItem( row, 6, "six", 6 );
						throw new UnsupportedOperationException();
					} )
			);
			// null function
			assertThrows( NullPointerException.class, () -> batch.add( null ) );

			// a row may not be used once the function returns
			final var escaped = new AtomicReference<Batch.Row>();
			batch.add( row -> escaped.set( bindItem( row, 7, "seven", 7 ) ) );
			assertThrows( IllegalStateException.class, () -> escaped.get().setParameter( "quantity", 77 ) );

			// null value, and a parameter set twice
			batch.add( row -> bindItem( row, 8, "eight", 8 )
					.setParameter( "name", null )
					.setParameter( "quantity", 80 )
					.setParameter( "quantity", 88 ) );

			assertResult( batch.execute(), 3, 3 );
		} );
		scope.inTransaction( session -> {
			assertEquals( 3L, count( session ) );
			assertEquals( 1, session.find( Item.class, 1 ).quantity );
			assertEquals( 7, session.find( Item.class, 7 ).quantity );
			final var eight = session.find( Item.class, 8 );
			assertNull( eight.name );
			assertEquals( 88, eight.quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void nullsAcrossRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch( INSERT_ITEM, new Batch.Size( 10 ) );
			batch.add( row -> bindItem( row, 1, null, null ).setParameter( "total", null ) );
			batch.add( row -> bindItem( row, 2, "two", 2 ) );
			batch.add( row -> bindItem( row, 3, null, 3 ) );
			batch.add( row -> bindItem( row, 4, "four", null ) );
			assertResult( batch.execute(), 4, 4 );
		} );
		scope.inTransaction( session -> {
			final var one = session.find( Item.class, 1 );
			assertNull( one.name );
			assertNull( one.quantity );
			assertNull( one.total );
			final var two = session.find( Item.class, 2 );
			assertEquals( "two", two.name );
			assertEquals( 2, two.quantity );
			assertEquals( 2L, two.total );
			final var three = session.find( Item.class, 3 );
			assertNull( three.name );
			assertEquals( 3, three.quantity );
			final var four = session.find( Item.class, 4 );
			assertEquals( "four", four.name );
			assertNull( four.quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void repeatedParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 100 ) );
			session.persist( new Item( 2, "two", 200 ) );
			session.persist( new Item( 3, "three", 300 ) );
		} );
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			// occurrences of the same type
			final var sameType = session.createBatch(
					"update Item set quantity = :value where id = :id and quantity <> :value",
					new Batch.Size( 10 )
			);
			sameType.add( row -> row.setParameter( "id", 1 ).setParameter( "value", 100 ) );
			sameType.add( row -> row.setParameter( "id", 2 ).setParameter( "value", 222 ) );
			assertResult( sameType.execute(), 2, 1 );
			inspector.assertExecutedCount( 1 );

			// occurrences of different types, an Integer and a Long
			final var differentTypes = session.createBatch(
					"update Item set quantity = :value, total = :value where id = :id",
					new Batch.Size( 10 )
			);
			differentTypes.add( row -> row.setParameter( "id", 3 ).setParameter( "value", 333 ) );
			differentTypes.add( row -> row.setParameter( "id", 1 ).setParameter( "value", null ) );
			assertResult( differentTypes.execute(), 2, 2 );
		} );
		scope.inTransaction( session -> {
			assertEquals( 222, session.find( Item.class, 2 ).quantity );
			final var three = session.find( Item.class, 3 );
			assertEquals( 333, three.quantity );
			assertEquals( 333L, three.total );
			final var one = session.find( Item.class, 1 );
			assertNull( one.quantity );
			assertNull( one.total );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void untypedParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 100 ) );
			session.persist( new Item( 2, "two", 200 ) );
			session.persist( new Item( 3, "three", 300 ) );
			session.persist( new Item( 4, "four", 400 ) );
		} );
		scope.inTransaction( session -> {
			final var untypable = "delete from Item where id = :id and :flag is null";
			final var exception = assertThrows(
					UnbatchableStatementException.class,
					() -> session.createBatch( untypable, new Batch.Size( 10 ) )
			);
			assertTrue( exception.getMessage().contains( ":flag" ), exception.getMessage() );
			assertEquals( untypable, exception.getStatement() );

			final var batch = session.createBatch(
					"delete from Item where id = :id and cast(:flag as Integer) is null",
					new Batch.Size( 10 )
			);
			// a null argument is bound with the target type of the cast, and any
			// other argument according to its own type, as when a query is executed
			batch.add( row -> row.setParameter( "id", 1 ).setParameter( "flag", null ) );
			batch.add( row -> row.setParameter( "id", 2 ).setParameter( "flag", 1 ) );
			batch.add( row -> row.setParameter( "id", 3 ).setParameter( "flag", "1" ) );
			batch.add( row -> row.setParameter( "id", 4 ).setParameter( "flag", null ) );
			assertResult( batch.execute(), 4, 2 );
		} );
		scope.inTransaction( session -> {
			assertNull( session.find( Item.class, 1 ) );
			assertNotNull( session.find( Item.class, 2 ) );
			assertNotNull( session.find( Item.class, 3 ) );
			assertNull( session.find( Item.class, 4 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void creation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThrows(
					IllegalMutationQueryException.class,
					() -> session.createBatch( "select i from Item i where i.id = :id", new Batch.Size( 10 ) )
			);
			assertThrows(
					IllegalArgumentException.class,
					() -> session.createBatch( INSERT_ITEM, new Batch.Size( 10 ), new Batch.Size( 20 ) )
			);
			assertThrows(
					IllegalArgumentException.class,
					() -> session.createBatch(
							INSERT_ITEM,
							new Batch.Size( 10 ),
							new Batch.JdbcStatementLimit( 2 ),
							new Batch.JdbcStatementLimit( 2 )
					)
			);
			// null options are ignored
			try ( var batch = session.createBatch( INSERT_ITEM, null, new Batch.Size( 10 ), null ) ) {
				assertResult( batch.add( row -> bindItem( row, 1, "one", 1 ) ).execute(), 1, 1 );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkFailure(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var transaction = session.beginTransaction();
			try {
				final var batch = session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) );
				batch.add( row -> bindItem( row, 1, "one", 1 ) );
				batch.add( row -> bindItem( row, 2, "two", 2 ) );
				batch.add( row -> bindItem( row, 3, "three", 3 ) );
				final var exception = assertThrows(
						BatchExecutionException.class,
						// violates the primary key constraint
						() -> batch.add( row -> bindItem( row, 1, "uno", 1 ) )
				);
				assertEquals( 2, exception.getRowsSentBeforeFailure() );
				assertNotNull( exception.getCause() );
				assertTrue( transaction.getRollbackOnly() );
				assertThrows( IllegalStateException.class, () -> batch.add( row -> bindItem( row, 5, "five", 5 ) ) );
				assertThrows( IllegalStateException.class, batch::execute );
				batch.close();
			}
			finally {
				transaction.rollback();
			}
		} );
		scope.inTransaction( session -> assertEquals( 0L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void generatedIdentifierAndVersion(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch(
					"insert into Document (title) values (:title)",
					new Batch.Size( 3 )
			);
			final List<String> titles = new ArrayList<>();
			for ( int i = 0; i < 5; i++ ) {
				titles.add( "title" + i );
			}
			assertResult( batch.addAll( titles, (row, title) -> row.setParameter( "title", title ) ).execute(), 5, 5 );
		} );
		scope.inTransaction( session -> {
			final var documents = session.createSelectionQuery( "from Document", Document.class ).getResultList();
			assertEquals( 5, documents.size() );
			final var ids = new HashSet<UUID>();
			final var titles = new HashSet<String>();
			for ( var document : documents ) {
				assertNotNull( document.id );
				ids.add( document.id );
				titles.add( document.title );
				assertEquals( 0, document.version );
			}
			assertEquals( 5, ids.size() );
			assertEquals( 5, titles.size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void twoOpenBatches(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var first = session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) );
			final var second = session.createBatch( INSERT_ITEM, new Batch.Size( 3 ) );
			for ( int i = 1; i <= 5; i++ ) {
				final int id = i;
				first.add( row -> bindItem( row, id, "first" + id, id ) );
				second.add( row -> bindItem( row, 100 + id, "second" + id, id ) );
			}
			assertResult( second.execute(), 5, 5 );
			assertResult( first.execute(), 5, 5 );
		} );
		scope.inTransaction( session -> assertEquals( 10L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void autoFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 100 ) );
			final var batch = session.createBatch(
					"update Item set quantity = :quantity where id = :id",
					new Batch.Size( 5 )
			);
			batch.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 111 ) );
			// the pending insertion of the entity is flushed first
			assertResult( batch.execute(), 1, 1 );
		} );
		scope.inTransaction( session -> assertEquals( 111, session.find( Item.class, 1 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void flushOnlyBeforeFirstChunk(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch( UPDATE_QUANTITY, new Batch.Size( 2 ) );
			// only the entities persisted before the first chunk are flushed
			assertResult( persistAndUpdate( session, batch ), 4, 2 );
		} );
		assertQuantities( scope, 101, 102, 3, 4 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void flushEveryChunk(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch(
					UPDATE_QUANTITY,
					new Batch.Size( 2 ),
					Batch.Flush.EVERY_CHUNK
			);
			assertResult( persistAndUpdate( session, batch ), 4, 4 );
		} );
		assertQuantities( scope, 101, 102, 103, 104 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void flushEveryChunkWithManualFlushMode(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setHibernateFlushMode( FlushMode.MANUAL );
			final var unflushed = session.createBatch( UPDATE_QUANTITY, new Batch.Size( 2 ) );
			// by default, the flush mode of the session is respected
			assertResult( persistAndUpdate( session, unflushed ), 4, 0 );

			final var flushed = session.createBatch(
					UPDATE_QUANTITY,
					new Batch.Size( 2 ),
					Batch.Flush.EVERY_CHUNK
			);
			for ( int i = 1; i <= 4; i++ ) {
				final int id = i;
				flushed.add( row -> row.setParameter( "id", id ).setParameter( "quantity", 200 + id ) );
			}
			assertResult( flushed.execute(), 4, 4 );
		} );
		assertQuantities( scope, 201, 202, 203, 204 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void flushEveryChunkStateless(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var batch = session.createBatch(
					INSERT_ITEM,
					new Batch.Size( 2 ),
					Batch.Flush.EVERY_CHUNK
			);
			for ( int i = 1; i <= 3; i++ ) {
				final int id = i;
				batch.add( row -> row.setParameter( "id", id )
						.setParameter( "name", "item" + id )
						.setParameter( "quantity", id )
						.setParameter( "total", null ) );
			}
			assertResult( batch.execute(), 3, 3 );
		} );
		assertQuantities( scope, 1, 2, 3 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void flushSpecifiedTwice(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThrows(
				IllegalArgumentException.class,
				() -> session.createBatch(
						UPDATE_QUANTITY,
						new Batch.Size( 2 ),
						Batch.Flush.EVERY_CHUNK,
						Batch.Flush.FIRST_CHUNK
				)
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkTimeout(SessionFactoryScope scope) {
		assertThrows( IllegalArgumentException.class, () -> new Batch.ChunkTimeout( null ) );
		scope.inTransaction( session -> {
			assertThrows(
					IllegalArgumentException.class,
					() -> session.createBatch(
							INSERT_ITEM,
							new Batch.Size( 2 ),
							new Batch.ChunkTimeout( Timeout.seconds( 30 ) ),
							new Batch.ChunkTimeout( Timeout.seconds( 60 ) )
					)
			);
			final var batch = session.createBatch(
					INSERT_ITEM,
					new Batch.Size( 2 ),
					new Batch.ChunkTimeout( Timeout.seconds( 30 ) )
			);
			for ( int i = 1; i <= 3; i++ ) {
				final int id = i;
				batch.add( row -> bindItem( row, id, "item" + id, id ) );
			}
			assertResult( batch.execute(), 3, 3 );
		} );
		scope.inTransaction( session -> assertEquals( 3L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkObserver(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 3; i++ ) {
				session.persist( new Item( i, "item" + i, i ) );
			}
		} );
		scope.inTransaction( session -> {
			final int[] ids = {1, 2, 99, 3, 98};
			final int[] expected = {1, 1, 0, 1, 0};
			final List<Long> firstRows = new ArrayList<>();
			final List<Integer> rowCounts = new ArrayList<>();
			final var observed = new AtomicReference<Batch.Chunk>();
			final var batch = session.createBatch(
					UPDATE_QUANTITY,
					new Batch.Size( 2 ),
					new Batch.ChunkObserver( chunk -> {
						observed.set( chunk );
						firstRows.add( chunk.getFirstRow() );
						rowCounts.add( chunk.getRowCount() );
						for ( int i = 0; i < chunk.getRowCount(); i++ ) {
							final int row = (int) chunk.getFirstRow() + i;
							// empty when the JDBC driver does not report a count for the row
							chunk.getRowsAffected( i )
									.ifPresent( affected -> assertEquals( expected[row], affected ) );
						}
						assertThrows( IndexOutOfBoundsException.class, () -> chunk.getRowsAffected( -1 ) );
						assertThrows(
								IndexOutOfBoundsException.class,
								() -> chunk.getRowsAffected( chunk.getRowCount() )
						);
					} )
			);
			for ( int i = 0; i < ids.length; i++ ) {
				final int id = ids[i];
				batch.add( row -> row.setParameter( "id", id ).setParameter( "quantity", 100 ) );
				// a chunk is observed as soon as it is sent
				assertEquals( ( i + 1 ) / 2, firstRows.size() );
			}
			assertResult( batch.execute(), 5, 3 );
			assertEquals( List.of( 0L, 2L, 4L ), firstRows );
			assertEquals( List.of( 2, 2, 1 ), rowCounts );
			// a chunk is not usable once it has been observed
			assertThrows( IllegalStateException.class, () -> observed.get().getRowCount() );
			assertThrows( IllegalStateException.class, () -> observed.get().getRowsAffected( 0 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkObserverFailure(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var chunks = new ArrayList<Long>();
			final var batch = session.createBatch(
					INSERT_ITEM,
					new Batch.Size( 2 ),
					new Batch.ChunkObserver( chunk -> {
						chunks.add( chunk.getFirstRow() );
						if ( chunk.getFirstRow() == 0 ) {
							throw new UnsupportedOperationException( "observer" );
						}
					} )
			);
			batch.add( row -> bindItem( row, 1, "one", 1 ) );
			assertThrows(
					UnsupportedOperationException.class,
					() -> batch.add( row -> bindItem( row, 2, "two", 2 ) )
			);
			// the chunk was sent, and the batch is still usable
			batch.add( row -> bindItem( row, 3, "three", 3 ) );
			assertResult( batch.execute(), 3, 3 );
			assertEquals( List.of( 0L, 2L ), chunks );
		} );
		scope.inTransaction( session -> assertEquals( 3L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkObserverUsingBatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var reference = new AtomicReference<Batch>();
			final var failures = new ArrayList<RuntimeException>();
			final var batch = session.createBatch(
					INSERT_ITEM,
					new Batch.Size( 2 ),
					new Batch.ChunkObserver( chunk -> {
						// a row added here by the last chunk would never be sent
						failures.add( assertThrows(
								IllegalStateException.class,
								() -> reference.get().add( row -> bindItem( row, 10, "ten", 10 ) )
						) );
						failures.add( assertThrows(
								IllegalStateException.class,
								() -> reference.get().addAll( List.of( 11 ), (row, id) -> bindItem( row, id, "more", id ) )
						) );
						failures.add( assertThrows(
								IllegalStateException.class,
								() -> reference.get().execute()
						) );
					} )
			);
			reference.set( batch );
			batch.add( row -> bindItem( row, 1, "one", 1 ) );
			batch.add( row -> bindItem( row, 2, "two", 2 ) );
			batch.add( row -> bindItem( row, 3, "three", 3 ) );
			assertResult( batch.execute(), 3, 3 );
			// three calls for each of the two chunks
			assertEquals( 6, failures.size() );
		} );
		scope.inTransaction( session -> assertEquals( 3L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkObserverClosingBatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var reference = new AtomicReference<Batch>();
			final var batch = session.createBatch(
					INSERT_ITEM,
					new Batch.Size( 2 ),
					new Batch.ChunkObserver( chunk -> reference.get().close() )
			);
			reference.set( batch );
			batch.add( row -> bindItem( row, 1, "one", 1 ) );
			batch.add( row -> bindItem( row, 2, "two", 2 ) );
			assertThrows( IllegalStateException.class, () -> batch.add( row -> bindItem( row, 3, "three", 3 ) ) );
		} );
		scope.inTransaction( session -> assertEquals( 2L, count( session ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkObserverOption(SessionFactoryScope scope) {
		assertThrows( IllegalArgumentException.class, () -> new Batch.ChunkObserver( null ) );
		scope.inTransaction( session -> assertThrows(
				IllegalArgumentException.class,
				() -> session.createBatch(
						INSERT_ITEM,
						new Batch.Size( 2 ),
						new Batch.ChunkObserver( chunk -> {
						} ),
						new Batch.ChunkObserver( chunk -> {
						} )
				)
		) );
	}

	/// Persist four items, two before each chunk of two rows, each row
	/// adding 100 to the quantity of an item.
	private static BatchResult persistAndUpdate(SessionImplementor session, Batch batch) {
		for ( int i = 1; i <= 4; i++ ) {
			final int id = i;
			if ( id % 2 == 1 ) {
				session.persist( new Item( id, "item" + id, id ) );
				session.persist( new Item( id + 1, "item" + ( id + 1 ), id + 1 ) );
			}
			batch.add( row -> row.setParameter( "id", id ).setParameter( "quantity", 100 + id ) );
		}
		return batch.execute();
	}

	private static void assertQuantities(SessionFactoryScope scope, Integer... expected) {
		scope.inTransaction( session -> assertEquals(
				List.of( expected ),
				session.createSelectionQuery( "select quantity from Item order by id", Integer.class )
						.getResultList()
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void entityValuedParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 5; i++ ) {
				session.persist( new Item( i, "item" + i, i ) );
			}
		} );
		scope.inTransaction( session -> {
			final var one = session.getReference( Item.class, 1 );
			final var two = session.find( Item.class, 2 );
			final var assign = session.createBatch(
					"update Item set parent = :parent where id = :id",
					new Batch.Size( 2 )
			);
			assign.add( row -> row.setParameter( "id", 3 ).setParameter( "parent", one ) );
			assign.add( row -> row.setParameter( "id", 4 ).setParameter( "parent", two ) );
			assign.add( row -> row.setParameter( "id", 5 ).setParameter( "parent", null ) );
			assertResult( assign.execute(), 3, 3 );

			final var delete = session.createBatch( "delete from Item where parent = :parent", new Batch.Size( 2 ) );
			delete.add( row -> row.setParameter( "parent", two ) );
			assertResult( delete.execute(), 1, 1 );
		} );
		scope.inTransaction( session -> {
			assertEquals(
					1,
					session.createSelectionQuery( "select i.parent.id from Item i where i.id = 3", Integer.class )
							.getSingleResult()
			);
			assertNull( session.find( Item.class, 4 ) );
			assertNull( session.find( Item.class, 5 ).parent );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void entityValuedParameterForUniqueKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 3; i++ ) {
				final var account = new Account();
				account.id = i;
				account.code = "account" + i;
				session.persist( account );
				final var entry = new Entry();
				entry.id = i;
				entry.account = account;
				session.persist( entry );
			}
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( Account.class, 1 );
			final var reference = session.getReference( Account.class, 2 );
			final var batch = session.createBatch(
					"delete from Entry where account = :account",
					new Batch.Size( 5 ),
					Batch.EntityArguments.INITIALIZED
			);
			batch.add( row -> row.setParameter( "account", loaded ) );
			// the unique key of the account is not available without initializing the proxy
			assertThrows(
					IllegalArgumentException.class,
					() -> batch.add( row -> row.setParameter( "account", reference ) )
			);
			Hibernate.initialize( reference );
			batch.add( row -> row.setParameter( "account", reference ) );
			batch.add( row -> row.setParameter( "account", null ) );
			assertResult( batch.execute(), 3, 2 );
		} );
		scope.inTransaction( session -> {
			assertNull( session.find( Entry.class, 1 ) );
			assertNull( session.find( Entry.class, 2 ) );
			assertNotNull( session.find( Entry.class, 3 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void entityAssignedToUniqueKeyAssociation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 2; i++ ) {
				final var account = new Account();
				account.id = i;
				account.code = "account" + i;
				session.persist( account );
			}
			for ( int i = 1; i <= 4; i++ ) {
				final var entry = new Entry();
				entry.id = i;
				session.persist( entry );
			}
		} );
		for ( var entityArguments : Batch.EntityArguments.values() ) {
			scope.inTransaction( session -> {
				final var loaded = session.find( Account.class, 1 );
				final var reference = session.getReference( Account.class, 2 );
				final int firstId = entityArguments == Batch.EntityArguments.INITIALIZED ? 1 : 3;
				final var batch = session.createBatch(
						"update Entry set account = :account where id = :id",
						new Batch.Size( 5 ),
						entityArguments
				);
				batch.add( row -> row.setParameter( "id", firstId ).setParameter( "account", loaded ) );
				batch.add( row -> row.setParameter( "id", firstId + 1 ).setParameter( "account", reference ) );
				assertResult( batch.execute(), 2, 2 );
			} );
		}
		scope.inTransaction( session -> {
			final var codes = session.createNativeQuery(
					"select account_code from batch_entry order by id",
					String.class
			).getResultList();
			assertEquals( List.of( "account1", "account2", "account1", "account2" ), codes );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void possiblyUninitializedEntityArguments(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 3; i++ ) {
				final var account = new Account();
				account.id = i;
				account.code = "account" + i;
				session.persist( account );
				final var entry = new Entry();
				entry.id = i;
				entry.account = account;
				session.persist( entry );
			}
		} );
		scope.inTransaction( session -> {
			final var hql = "delete from Entry where account = :account";
			assertThrows(
					IllegalArgumentException.class,
					() -> session.createBatch(
							hql,
							new Batch.Size( 5 ),
							Batch.EntityArguments.INITIALIZED,
							Batch.EntityArguments.POSSIBLY_UNINITIALIZED
					)
			);
			final var loaded = session.find( Account.class, 1 );
			final var reference = session.getReference( Account.class, 2 );
			final var batch = session.createBatch(
					hql,
					new Batch.Size( 5 ),
					Batch.EntityArguments.POSSIBLY_UNINITIALIZED
			);
			batch.add( row -> row.setParameter( "account", loaded ) );
			batch.add( row -> row.setParameter( "account", reference ) );
			batch.add( row -> row.setParameter( "account", null ) );
			assertResult( batch.execute(), 3, 2 );
			// the unique key was looked up in the database
			assertFalse( Hibernate.isInitialized( reference ) );
		} );
		scope.inTransaction( session -> {
			assertNull( session.find( Entry.class, 1 ) );
			assertNull( session.find( Entry.class, 2 ) );
			assertNotNull( session.find( Entry.class, 3 ) );
		} );
	}

	private static Batch.Row bindItem(Batch.Row row, int id, String name, Integer quantity) {
		return row.setParameter( "id", id )
				.setParameter( "name", name )
				.setParameter( "quantity", quantity )
				.setParameter( "total", quantity == null ? null : quantity.longValue() );
	}

	private static long count(SessionImplementor session) {
		return session.createSelectionQuery( "select count(*) from Item", Long.class ).getSingleResult();
	}

	private static void assertResult(BatchResult result, long rowsExecuted, long rowsAffected) {
		assertEquals( rowsExecuted, result.getRowsExecuted() );
		// empty when the JDBC driver does not report a count for every row
		result.getRowsAffected().ifPresent( affected -> assertEquals( rowsAffected, affected ) );
	}

	/// Collect an element for each execution of a JDBC batch by the session.
	static List<Object> countBatchExecutions(SharedSessionContractImplementor session) {
		final List<Object> executions = new ArrayList<>();
		session.getEventListenerManager().addListener( new SessionEventListener() {
			@Override
			public void jdbcExecuteBatchStart() {
				executions.add( this );
			}
		} );
		return executions;
	}

	@Entity(name = "Item")
	@Table(name = "batch_item")
	public static class Item {
		@Id
		Integer id;
		String name;
		Integer quantity;
		Long total;
		@ManyToOne(fetch = FetchType.LAZY)
		Item parent;

		Item() {
		}

		Item(Integer id, String name, Integer quantity) {
			this.id = id;
			this.name = name;
			this.quantity = quantity;
		}
	}

	@Entity(name = "UpsertItem")
	@Table(name = "batch_upsert_item")
	public static class UpsertItem {
		@Id
		Integer id;
		String name;
		Integer quantity;

		UpsertItem() {
		}

		UpsertItem(Integer id, String name, Integer quantity) {
			this.id = id;
			this.name = name;
			this.quantity = quantity;
		}
	}

	@Entity(name = "Account")
	@Table(name = "batch_account")
	public static class Account {
		@Id
		Integer id;
		@Column(unique = true)
		String code;
	}

	@Entity(name = "Entry")
	@Table(name = "batch_entry")
	public static class Entry {
		@Id
		Integer id;
		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "account_code", referencedColumnName = "code")
		Account account;
	}

	@Entity(name = "MatchDemoEntity")
	@Table(name = "batch_match")
	@IdClass(MatchId.class)
	public static class MatchDemoEntity {
		@Id
		LocalDate matchingDate;
		@Id
		Integer matchingCategory;
		Long foreignKey1;
		Long foreignKey2;
		Integer isMatched;
	}

	public record MatchId(LocalDate matchingDate, Integer matchingCategory) {
	}

	@Entity(name = "Document")
	@Table(name = "batch_document")
	public static class Document {
		@Id
		@GeneratedValue
		UUID id;
		@Version
		int version;
		String title;
	}
}
