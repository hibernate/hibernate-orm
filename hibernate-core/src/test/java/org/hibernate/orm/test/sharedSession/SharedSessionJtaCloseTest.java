package org.hibernate.orm.test.sharedSession;

import org.hibernate.IrrelevantEntity;
import org.hibernate.orm.test.resource.transaction.jta.JtaPlatformStandardTestingImpl;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.hibernate.cfg.TransactionSettings.TRANSACTION_COORDINATOR_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertFalse;

@ServiceRegistry(settings = @Setting(name = TRANSACTION_COORDINATOR_STRATEGY, value = "jta"),
		settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class))
@DomainModel(annotatedClasses = IrrelevantEntity.class)
@SessionFactory
@JiraKey("HHH-21303")
class SharedSessionJtaCloseTest {
	@ParameterizedTest
	@CsvSource({"false,false", "false,true", "true,false", "true,true"})
	void closingChildDoesNotInvalidateParentTransaction(boolean stateless, boolean rollback, SessionFactoryScope scope) throws Exception {
		try (var parent = scope.getSessionFactory().openSession()) {
			var transaction = parent.beginTransaction();
			try {
				if ( stateless ) {
					parent.statelessWithOptions().connection().open().close();
				}
				else {
					parent.sessionWithOptions().connection().openSession().close();
				}
				if ( rollback ) {
					transaction.rollback();
				}
				else {
					transaction.commit();
				}
				assertFalse( transaction.isActive() );
				parent.beginTransaction().commit();
			}
			finally {
				// Use the transaction manager so cleanup also works with an invalidated delegate.
				var tm = JtaPlatformStandardTestingImpl.INSTANCE.transactionManager();
				if ( tm.getStatus() != jakarta.transaction.Status.STATUS_NO_TRANSACTION ) {
					tm.rollback();
				}
			}
		}
	}
}
