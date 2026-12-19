package org.hibernate.temporal.audit;

import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingConfiguration;

import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.TransactionSettings.TRANSACTION_COORDINATOR_STRATEGY;

@ServiceRegistry(settings = {
		@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"),
		@Setting(name = TRANSACTION_COORDINATOR_STRATEGY, value = "jta")
}, settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class))
class AuditSharedTransactionCallbackJtaLegacyTest extends AuditSharedTransactionCallbackJtaTest {
}
