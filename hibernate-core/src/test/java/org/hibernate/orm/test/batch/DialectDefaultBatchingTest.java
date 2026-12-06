package org.hibernate.orm.test.batch;

import java.sql.PreparedStatement;
import java.util.function.Consumer;

import org.hibernate.boot.SessionFactoryBuilder;
import org.hibernate.cfg.BatchSettings;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.engine.jdbc.mutation.internal.StandardMutationExecutorService;
import org.hibernate.engine.jdbc.mutation.spi.MutationExecutorService;
import org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = DialectDefaultBatchingTest.Item.class)
@ServiceRegistry(settings = {
		@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "legacy"),
		@Setting(name = JdbcSettings.CONNECTION_PROVIDER,
				value = "org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider")
})
@SessionFactory
@RequiresDialect(H2Dialect.class)
class DialectDefaultBatchingTest {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
		connectionProvider( scope ).clear();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	@SessionFactory
	void dialectDefault(SessionFactoryScope scope) throws Exception {
		assertThat( scope.getSessionFactory().getSessionFactoryOptions().getJdbcBatchSize() ).isEqualTo( 15 );
		verifyMutations( scope, null, 15 );
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "legacy"),
			@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "2"),
			@Setting(name = JdbcSettings.CONNECTION_PROVIDER,
					value = "org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider")
	})
	@SessionFactory
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	void configuredDefault(SessionFactoryScope scope) throws Exception {
		verifyMutations( scope, null, 2 );
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "legacy"),
			@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "0"),
			@Setting(name = JdbcSettings.CONNECTION_PROVIDER,
					value = "org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider")
	})
	@SessionFactory
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	void configuredDisabling(SessionFactoryScope scope) throws Exception {
		verifyMutations( scope, null, 0 );
	}

	@Test
	@SessionFactory(sessionFactoryConfigurer = FactoryBatchSize.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	void factoryBuilderDefault(SessionFactoryScope scope) throws Exception {
		verifyMutations( scope, null, 3 );
	}

	public static class FactoryBatchSize implements Consumer<SessionFactoryBuilder> {
		@Override
		public void accept(SessionFactoryBuilder builder) {
			builder.applyJdbcBatchSize( 3 );
		}
	}

	@Test
	@ServiceRegistry(
			settings = {
					@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "legacy"),
					@Setting(name = JdbcSettings.CONNECTION_PROVIDER,
							value = "org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider")
			},
			services = @ServiceRegistry.Service(
					role = MutationExecutorService.class,
					impl = ExplicitBatchSizeExecutor.class
			)
	)
	@SessionFactory
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	void explicitExecutorDefault(SessionFactoryScope scope) throws Exception {
		verifyMutations( scope, null, 2 );
		verifyMutations( scope, 0, 0 );
	}

	public static class ExplicitBatchSizeExecutor extends StandardMutationExecutorService {
		public ExplicitBatchSizeExecutor() {
			super( 2 );
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2, 20 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	@SessionFactory
	void sessionOverride(int batchSize, SessionFactoryScope scope) throws Exception {
		verifyMutations( scope, batchSize, batchSize );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	@SessionFactory
	void statelessSessionRemainsUnbatched(SessionFactoryScope scope) throws Exception {
		connectionProvider( scope ).clear();
		scope.inStatelessTransaction( session -> {
			for ( long id = 1; id <= 5; id++ ) {
				session.insert( new Item( id, "original" ) );
			}
		} );
		assertCalls( scope, "insert into dialect_batch_item", 0 );
		scope.inTransaction( session -> assertThat( session.createQuery(
				"select count(*) from DialectBatchItem", Long.class
		).getSingleResult() ).isEqualTo( 5L ) );
	}

	private void verifyMutations(
			SessionFactoryScope scope,
			Integer sessionBatchSize,
			int expectedBatchSize
	) throws Exception {
		connectionProvider( scope ).clear();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( sessionBatchSize );
			for ( long id = 1; id <= 5; id++ ) {
				session.persist( new Item( id, "original" ) );
			}
		} );
		assertCalls( scope, "insert into dialect_batch_item", expectedBatchSize );

		connectionProvider( scope ).clear();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( sessionBatchSize );
			var items = session.createQuery( "from DialectBatchItem", Item.class ).getResultList();
			assertThat( items ).hasSize( 5 );
			items.forEach( item -> item.name = "updated" );
		} );
		assertCalls( scope, "update dialect_batch_item", expectedBatchSize );

		connectionProvider( scope ).clear();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( sessionBatchSize );
			var items = session.createQuery( "from DialectBatchItem", Item.class ).getResultList();
			assertThat( items ).hasSize( 5 ).allSatisfy( item -> assertThat( item.name ).isEqualTo( "updated" ) );
			items.forEach( session::remove );
		} );
		assertCalls( scope, "delete from dialect_batch_item", expectedBatchSize );
		scope.inTransaction( session -> assertThat( session.createQuery( "from DialectBatchItem", Item.class )
				.getResultList() ).isEmpty() );
	}

	private void assertCalls(SessionFactoryScope scope, String sqlPrefix, int batchSize) throws Exception {
		var provider = connectionProvider( scope );
		var addBatch = PreparedStatement.class.getMethod( "addBatch" );
		var executeBatch = PreparedStatement.class.getMethod( "executeBatch" );
		var executeUpdate = PreparedStatement.class.getMethod( "executeUpdate" );
		int additions = 0;
		int batches = 0;
		int updates = 0;
		for ( var entry : provider.getPreparedStatementsAndSql().entrySet() ) {
			if ( entry.getValue().startsWith( sqlPrefix ) ) {
				additions += provider.spyContext.getCalls( addBatch, entry.getKey() ).size();
				batches += provider.spyContext.getCalls( executeBatch, entry.getKey() ).size();
				updates += provider.spyContext.getCalls( executeUpdate, entry.getKey() ).size();
			}
		}
		assertThat( additions ).isEqualTo( batchSize > 1 ? 5 : 0 );
		assertThat( batches ).isEqualTo( batchSize > 1 ? (5 + batchSize - 1) / batchSize : 0 );
		assertThat( updates ).isEqualTo( batchSize > 1 ? 0 : 5 );
	}

	private PreparedStatementSpyConnectionProvider connectionProvider(SessionFactoryScope scope) {
		return (PreparedStatementSpyConnectionProvider) scope.getSessionFactory().getServiceRegistry()
				.requireService( ConnectionProvider.class );
	}

	@Entity(name = "DialectBatchItem")
	@Table(name = "dialect_batch_item")
	static class Item {
		@Id
		Long id;
		String name;

		Item() {
		}

		Item(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
