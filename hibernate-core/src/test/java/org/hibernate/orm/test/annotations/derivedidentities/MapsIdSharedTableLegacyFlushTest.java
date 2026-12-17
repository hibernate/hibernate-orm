package org.hibernate.orm.test.annotations.derivedidentities;

import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

/**
 * {@link MapsIdSharedTableTest} with the legacy flush queue.
 */
@JiraKey("HHH-20382")
@ServiceRegistry(settings = @Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"))
public class MapsIdSharedTableLegacyFlushTest extends MapsIdSharedTableTest {
}
