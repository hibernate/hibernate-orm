package org.hibernate.temporal.audit.collection;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

@ServiceRegistry(settings = @Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"))
class AuditCollectionMultipleFlushLegacyTest extends AuditCollectionMultipleFlushTest {
}
