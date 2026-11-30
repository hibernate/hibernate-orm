package org.hibernate.orm.test.version;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.BatchSettings.STATEMENT_BATCH_SIZE;

@ServiceRegistry(settings = @Setting(name = STATEMENT_BATCH_SIZE, value = "0"))
class SecondaryTableVersionNoBatchingTest extends SecondaryTableVersionTest {
}
