package org.hibernate.orm.test.actionqueue;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

/// Runs [MultiTablePostExecutionOrderingTest] with the legacy action queue.
@ServiceRegistry(settings = @Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"))
class MultiTablePostExecutionOrderingLegacyTest extends MultiTablePostExecutionOrderingTest {
}
