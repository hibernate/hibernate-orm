package org.hibernate.temporal;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.cfg.StateManagementSettings.USE_SERVER_TRANSACTION_TIMESTAMPS;

@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = {
		AbstractTemporalBulkMutationTest.Thing.class,
		AbstractTemporalBulkMutationTest.Book.class,
		AbstractTemporalBulkMutationTest.Holder.class,
		AbstractTemporalBulkMutationTest.Animal.class,
		AbstractTemporalBulkMutationTest.Dog.class
})
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = USE_SERVER_TRANSACTION_TIMESTAMPS, value = "true")
})
class TemporalBulkMutationHistoryServerSideTest extends AbstractTemporalBulkMutationTest {
}
