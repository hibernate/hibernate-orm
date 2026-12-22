package org.hibernate.temporal.audit;

import java.sql.PreparedStatement;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.BatchSettings;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.dialect.jdbc.spi.InsertSelectExecution;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistryFunctionalTesting;
import org.hibernate.testing.orm.junit.ServiceRegistryProducer;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest(strategies = AuditStrategy.DEFAULT)
@ServiceRegistryFunctionalTesting
@DomainModel(annotatedClasses = AuditCollectionBatchingTest.Owner.class)
@SessionFactory
class AuditCollectionBatchingTest implements ServiceRegistryProducer {
	private final PreparedStatementSpyConnectionProvider provider = new PreparedStatementSpyConnectionProvider();

	@Override
	public StandardServiceRegistry produceServiceRegistry(StandardServiceRegistryBuilder builder) {
		builder.applySetting( BatchSettings.STATEMENT_BATCH_SIZE, 5 );
		builder.applySetting( JdbcSettings.DIALECT_NATIVE_PARAM_MARKERS, false );
		if ( builder.getSettings().get( JdbcSettings.CONNECTION_PROVIDER ) instanceof ConnectionProvider delegate ) {
			provider.setConnectionProvider( delegate );
		}
		return builder.applySetting( JdbcSettings.CONNECTION_PROVIDER, provider ).build();
	}

	@Audited
	@Entity(name = "BatchAuditOwner")
	static class Owner {
		@Id long id;
		@ElementCollection Set<String> tags = new HashSet<>();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
		provider.clear();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void batchAcrossCollectionOwners(SessionFactoryScope scope) throws Exception {
		provider.clear();
		scope.inTransaction( session -> {
			for (long id = 1; id <= 12; id++) {
				var owner = new Owner();
				owner.id = id;
				owner.tags.add( "tag" );
				session.persist( owner );
			}
		} );
		assertCollectionBatches( scope, 12L, 1L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void batchRemovalsAcrossCollectionOwners(SessionFactoryScope scope) throws Exception {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 12; id++ ) {
				var owner = new Owner();
				owner.id = id;
				owner.tags.add( "tag" );
				session.persist( owner );
			}
		} );
		provider.clear();
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 12; id++ ) {
				session.remove( session.find( Owner.class, id ) );
			}
		} );
		assertCollectionBatches( scope, 24L, 2L );
	}

	private void assertCollectionBatches(
			SessionFactoryScope scope,
			long expectedRows,
			long expectedRevisions
	) throws Exception {
		final var statements = statementsInsertingInto( "batchauditowner_tags_aud" );
		var addBatch = PreparedStatement.class.getMethod( "addBatch" );
		var executeBatch = PreparedStatement.class.getMethod( "executeBatch" );
		assertEquals( 12, statements.stream().mapToInt( s -> provider.spyContext.getCalls( addBatch, s ).size() ).sum() );
		assertEquals( 3, statements.stream().mapToInt( s -> provider.spyContext.getCalls( executeBatch, s ).size() ).sum() );
		// The owner rows are copied by INSERT SELECT. Even when the driver cannot
		// batch that statement, each group of 5, 5 and 2 owners needs just one execution.
		final var copies = statementsInsertingInto( "batchauditowner_aud" );
		final var executeUpdate = PreparedStatement.class.getMethod( "executeUpdate" );
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		final boolean batch = dialect.supports( InsertSelectExecution.BATCH );
		assertEquals( batch ? 3 : 0, copies.stream()
				.mapToInt( s -> provider.spyContext.getCalls( executeBatch, s ).size() ).sum() );
		assertEquals( batch ? 0 : 3, copies.stream()
				.mapToInt( s -> provider.spyContext.getCalls( executeUpdate, s ).size() ).sum() );
		// Reuse the statement for the partial batch as well.
		assertEquals( 1, copies.size() );
		scope.inTransaction( session -> {
			assertEquals( expectedRows, session.createNativeQuery(
					"select count(*) from BatchAuditOwner_tags_AUD", Long.class ).getSingleResult() );
			assertEquals( expectedRows, session.createNativeQuery(
					"select count(*) from BatchAuditOwner_AUD", Long.class ).getSingleResult() );
			assertEquals( expectedRevisions, session.createNativeQuery(
					"select count(distinct REV) from BatchAuditOwner_AUD", Long.class ).getSingleResult() );
		} );
	}

	private List<PreparedStatement> statementsInsertingInto(String table) {
		return provider.getPreparedStatementsAndSql().entrySet().stream()
				.filter( entry -> entry.getValue().toLowerCase( Locale.ROOT ).startsWith( "insert into " + table ) )
				.map( Map.Entry::getKey )
				.toList();
	}
}
