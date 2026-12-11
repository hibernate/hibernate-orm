package org.hibernate.temporal.audit;

import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingConfiguration;

import static org.hibernate.cfg.TransactionSettings.TRANSACTION_COORDINATOR_STRATEGY;

@ServiceRegistry(settings = @Setting(name = TRANSACTION_COORDINATOR_STRATEGY, value = "jta"),
		settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class))
class AuditSharedTransactionCallbackJtaTest extends AuditSharedTransactionCallbackTest {
}
