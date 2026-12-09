package org.hibernate.orm.test.batch.api;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.Batch;
import org.hibernate.batch.UndefinedBatchSizeException;
import org.hibernate.cfg.BatchSettings;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.orm.test.batch.api.StatementBatchTests.countBatchExecutions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Tests for resolution of the size of a [Batch] when no JDBC batch size is
/// configured for the session factory.
///
/// @author Steve Ebersole
@ServiceRegistry(settings = @Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "0"))
@DomainModel(annotatedClasses = StatementBatchSizeTests.Thing.class)
@SessionFactory
public class StatementBatchSizeTests {
	static final String INSERT_THING = "insert into Thing (id, name) values (:id, :name)";

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void undefined(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThrows( UndefinedBatchSizeException.class, () -> session.createBatch( INSERT_THING ) );
			assertThrows(
					UndefinedBatchSizeException.class,
					() -> session.createBatch( INSERT_THING, (Batch.Option[]) null )
			);
			// an option size of one is treated as unspecified
			assertThrows(
					UndefinedBatchSizeException.class,
					() -> session.createBatch( INSERT_THING, new Batch.Size( 1 ) )
			);
			// as is a session size of one or less
			for ( int size : new int[] {1, 0, -1, Integer.MIN_VALUE} ) {
				session.setJdbcBatchSize( size );
				assertThrows( UndefinedBatchSizeException.class, () -> session.createBatch( INSERT_THING ) );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void nonPositiveOptions() {
		for ( int value : new int[] {0, -1, -5} ) {
			assertThrows( IllegalArgumentException.class, () -> new Batch.Size( value ) );
			assertThrows( IllegalArgumentException.class, () -> new Batch.JdbcStatementLimit( value ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void option(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( 3, executionsForTenRows( session, new Batch.Size( 4 ) ) );
			// the option takes precedence over the session
			session.setJdbcBatchSize( 2 );
			assertEquals( 2, executionsForTenRows( session, new Batch.Size( 5 ) ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void session(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 5 );
			assertEquals( 2, executionsForTenRows( session ) );
			// an option which specifies no size falls through to the session
			assertEquals( 2, executionsForTenRows( session, new Batch.Size( 1 ) ) );
			// the size is resolved when the batch is created
			final var batch = session.createBatch( INSERT_THING );
			session.setJdbcBatchSize( 2 );
			final var executions = countBatchExecutions( session );
			for ( int i = 0; i < 4; i++ ) {
				final int id = 1000 + i;
				batch.add( row -> row.setParameter( "id", id ).setParameter( "name", "x" ) );
			}
			assertEquals( 0, executions.size() );
			batch.execute();
			assertEquals( 1, executions.size() );
		} );
	}

	static int nextId;

	static int executionsForTenRows(SessionImplementor session, Batch.Option... options) {
		final var executions = countBatchExecutions( session );
		final var batch = session.createBatch( INSERT_THING, options );
		for ( int i = 0; i < 10; i++ ) {
			final int id = nextId++;
			batch.add( row -> row.setParameter( "id", id ).setParameter( "name", "thing" + id ) );
		}
		assertEquals( 10, batch.execute().getRowsExecuted() );
		return executions.size();
	}

	@Entity(name = "Thing")
	@Table(name = "batch_thing")
	public static class Thing {
		@Id
		Integer id;
		String name;
	}
}
