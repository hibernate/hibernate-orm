package org.hibernate.orm.test.version;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.BatchSettings.STATEMENT_BATCH_SIZE;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

@ServiceRegistry(settings = {
		@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"),
		@Setting(name = STATEMENT_BATCH_SIZE, value = "0")
})
class SecondaryTableVersionLegacyNoBatchingTest extends SecondaryTableVersionTest {
}
