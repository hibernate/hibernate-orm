package org.hibernate.orm.test.batch.api;

import org.hibernate.Batch;
import org.hibernate.cfg.BatchSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.orm.test.batch.api.StatementBatchSizeTests.executionsForTenRows;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// Tests for resolution of the size of a [Batch] when a JDBC batch size is
/// configured for the session factory.
///
/// @author Steve Ebersole
@ServiceRegistry(settings = @Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "5"))
@DomainModel(annotatedClasses = StatementBatchSizeTests.Thing.class)
@SessionFactory
public class StatementBatchFactorySizeTests {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void factory(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( 2, executionsForTenRows( session ) );
			// an option which specifies no size falls through to the factory
			assertEquals( 2, executionsForTenRows( session, new Batch.Size( 1 ) ) );
			assertEquals( 2, executionsForTenRows( session, new Batch.Size( 0 ) ) );
			assertEquals( 2, executionsForTenRows( session, new Batch.Size( -1 ) ) );
			// as does a session which specifies no size
			session.setJdbcBatchSize( 1 );
			assertEquals( 2, executionsForTenRows( session ) );
			session.setJdbcBatchSize( 0 );
			assertEquals( 2, executionsForTenRows( session ) );
			// the session takes precedence over the factory
			session.setJdbcBatchSize( 10 );
			assertEquals( 1, executionsForTenRows( session ) );
			// and the option over both
			assertEquals( 4, executionsForTenRows( session, new Batch.Size( 3 ) ) );
		} );
	}
}
