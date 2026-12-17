package org.hibernate.orm.test.version;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;

@Jpa(
		annotatedClasses = SecondaryTableVersionJpaTest.Customer.class,
		integrationSettings = {
				@Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "0"),
				@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "legacy")
		}
)
class SecondaryTableVersionJpaLegacyNoBatchingTest extends SecondaryTableVersionJpaTest {
}
