package org.hibernate.orm.test.mapping.collections;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

/// Runs [ListIndexBaseCustomSqlTest] with the legacy action queue, which
/// binds the rows of a collection in the collection persister itself.
@ServiceRegistry(settings = @Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"))
class ListIndexBaseCustomSqlLegacyQueueTest extends ListIndexBaseCustomSqlTest {
}
