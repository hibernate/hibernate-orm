package org.hibernate.orm.test.generator.batch;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

/**
 * {@link InsertMultipleMapsIdOrderTest} with {@code hibernate.id.batch_generation} disabled,
 * so that the generators run while the entities are inserted.
 */
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ID_BATCH_GENERATION, value = "false"))
class InsertMultipleMapsIdOrderBatchDisabledTest extends InsertMultipleMapsIdOrderTest {
}
