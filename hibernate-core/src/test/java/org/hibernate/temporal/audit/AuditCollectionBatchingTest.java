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
import static org.junit.jupiter.api.Assertions.assertTrue;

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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void batchNewOwnersAlongsideConditionalChanges(SessionFactoryScope scope) throws Exception {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 2; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				owner.tags.add( "original" );
				session.persist( owner );
			}
		} );
		provider.clear();
		scope.inTransaction( session -> {
			final var unchanged = session.find( Owner.class, 1L ).tags;
			unchanged.add( "temporary" );
			unchanged.remove( "temporary" );
			session.find( Owner.class, 2L ).tags.add( "added" );
			for ( long id = 3; id <= 7; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				owner.tags.add( "new" );
				session.persist( owner );
			}
		} );
		final var statements = statementsInsertingInto( "batchauditowner_tags_aud" );
		final boolean batch = scope.getSessionFactory().getJdbcServices().getDialect().supports( InsertSelectExecution.BATCH );
		assertEquals( batch ? 5 : 0, countCalls( statements, "addBatch" ) );
		assertEquals( batch ? 2 : 7, countCalls( statements, "executeUpdate" ) );
		scope.inSession( session -> assertEquals( List.of( 1L, 2L, 2L, 3L, 4L, 5L, 6L, 7L ), session.createNativeQuery(
				"select id from BatchAuditOwner_AUD order by id",
				Long.class
		).getResultList() ) );
	}

	private void assertCollectionBatches(
			SessionFactoryScope scope,
			long expectedRows,
			long expectedRevisions
	) throws Exception {
		final var statements = statementsInsertingInto( "batchauditowner_tags_aud" );
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		final boolean batch = dialect.supports( InsertSelectExecution.BATCH );
		for ( var statement : statements ) {
			final var sql = provider.getPreparedStatementsAndSql().get( statement ).toLowerCase( Locale.ROOT );
			assertTrue( sql.contains( "select " ), sql );
		}
		assertEquals( batch ? 12 : 0, countCalls( statements, "addBatch" ) );
		assertEquals( batch ? 3 : 0, countCalls( statements, "executeBatch" ) );
		assertEquals( batch ? 0 : 12, countCalls( statements, "executeUpdate" ) );
		// The owner rows are copied in groups of 5, 5 and 2 even without driver batching.
		final var copies = statementsInsertingInto( "batchauditowner_aud" );
		assertEquals( batch ? 3 : 0, countCalls( copies, "executeBatch" ) );
		assertEquals( batch ? 0 : 3, countCalls( copies, "executeUpdate" ) );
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

	private int countCalls(List<PreparedStatement> statements, String methodName) throws NoSuchMethodException {
		final var method = PreparedStatement.class.getMethod( methodName );
		return statements.stream().mapToInt( statement -> provider.spyContext.getCalls( method, statement ).size() ).sum();
	}

	private List<PreparedStatement> statementsInsertingInto(String table) {
		return provider.getPreparedStatementsAndSql().entrySet().stream()
				.filter( entry -> entry.getValue().toLowerCase( Locale.ROOT ).startsWith( "insert into " + table ) )
				.map( Map.Entry::getKey )
				.toList();
	}
}
