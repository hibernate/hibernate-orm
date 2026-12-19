package org.hibernate.orm.test.action.queue;

import org.hibernate.action.queue.internal.plan.UnbreakableUniqueCycleException;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelProducer;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@JiraKey("HHH-21354")
@RequiresDialect(H2Dialect.class)
@ServiceRegistry(settings = {
		@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "graph"),
		@Setting(name = FlushSettings.ORDER_BY_UNIQUE_KEY, value = "true")
})
@DomainModel
@SessionFactory
class SingleTableCompositeUniqueNullsNotDistinctSwapTest implements DomainModelProducer {
	@Override
	public MetadataImplementor produceModel(StandardServiceRegistry serviceRegistry) {
		final var metadata = (MetadataImplementor) new MetadataSources( serviceRegistry )
				.addAnnotatedClass( SingleTableCompositeUniqueNullSwapTest.Job.class )
				.addAnnotatedClass( SingleTableCompositeUniqueNullSwapTest.ParserJob.class )
				.addAnnotatedClass( SingleTableCompositeUniqueNullSwapTest.OtherJob.class )
				.addAnnotatedClass( SingleTableCompositeUniqueNullSwapTest.JobFile.class )
				.buildMetadata();
		final var keys = metadata.getEntityBinding( SingleTableCompositeUniqueNullSwapTest.Job.class.getName() ).getTable().getUniqueKeys();
		assertThat( keys ).hasSize( 1 );
		keys.values().iterator().next().setNullsNotDistinct( true );
		return metadata;
	}

	@Test
	void retainsRealCycleWhenTheCompositeKeyTreatsNullsAsEqual(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery( """
					select nulls_distinct
					from information_schema.table_constraints
					where table_schema = current_schema
					and upper(table_name) = 'COMPOSITE_SWAP_JOB'
					and constraint_type = 'UNIQUE'
					""", String.class ).getSingleResult() ).isEqualTo( "NO" );
			final var file = new SingleTableCompositeUniqueNullSwapTest.JobFile( 1 );
			session.persist( file );
			session.persist( new SingleTableCompositeUniqueNullSwapTest.ParserJob( 1, file, 1 ) );
			session.persist( new SingleTableCompositeUniqueNullSwapTest.ParserJob( 2, file, null ) );
		} );

		assertThatThrownBy( () -> scope.inTransaction( session -> {
			final var first = session.find( SingleTableCompositeUniqueNullSwapTest.ParserJob.class, 1 );
			final var second = session.find( SingleTableCompositeUniqueNullSwapTest.ParserJob.class, 2 );
			first.code = null;
			second.code = 1;
			session.flush();
		} ) ).isInstanceOf( UnbreakableUniqueCycleException.class );
	}
}
