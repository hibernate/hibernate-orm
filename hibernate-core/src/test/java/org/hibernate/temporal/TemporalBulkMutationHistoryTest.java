package org.hibernate.temporal;

import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.Setting;

@SessionFactory
@DomainModel(annotatedClasses = {
		AbstractTemporalBulkMutationTest.Thing.class,
		AbstractTemporalBulkMutationTest.Holder.class,
		AbstractTemporalBulkMutationTest.Animal.class,
		AbstractTemporalBulkMutationTest.Dog.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"))
class TemporalBulkMutationHistoryTest extends AbstractTemporalBulkMutationTest {
}
