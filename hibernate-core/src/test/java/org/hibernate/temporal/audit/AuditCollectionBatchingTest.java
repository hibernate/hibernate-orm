package org.hibernate.temporal.audit;

import java.sql.PreparedStatement;
import java.util.HashSet;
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
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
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
		assertCollectionBatches( scope, 12L );
	}

	@Test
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
		assertCollectionBatches( scope, 24L );
	}

	private void assertCollectionBatches(SessionFactoryScope scope, long expectedRows) throws Exception {
		var statements = provider.getPreparedStatementsAndSql().entrySet().stream()
				.filter( entry -> entry.getValue().toLowerCase(java.util.Locale.ROOT).startsWith( "insert into batchauditowner_tags_aud" ) )
				.map( java.util.Map.Entry::getKey ).toList();
		var addBatch = PreparedStatement.class.getMethod( "addBatch" );
		var executeBatch = PreparedStatement.class.getMethod( "executeBatch" );
		assertEquals( 12, statements.stream().mapToInt( s -> provider.spyContext.getCalls( addBatch, s ).size() ).sum() );
		assertEquals( 3, statements.stream().mapToInt( s -> provider.spyContext.getCalls( executeBatch, s ).size() ).sum() );
		scope.inTransaction( session -> assertEquals( expectedRows, session.createNativeQuery(
				"select count(*) from BatchAuditOwner_tags_AUD", Long.class ).getSingleResult() ) );
	}
}
