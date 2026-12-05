package org.hibernate.temporal.audit;

import org.hibernate.FlushMode;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.orm.test.resource.transaction.jta.JtaPlatformStandardTestingImpl;
import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingConfiguration;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.hibernate.cfg.TransactionSettings.TRANSACTION_COORDINATOR_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertEquals;

@ServiceRegistry(settings = @Setting(name = TRANSACTION_COORDINATOR_STRATEGY, value = "jta"),
		settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class))
class AuditSharedTransactionJtaTest extends AuditSharedTransactionTest {
	@Test
	void externalTransactionFlushesChild(SessionFactoryScope scope) throws Exception {
		var tm = JtaPlatformStandardTestingImpl.INSTANCE.transactionManager();
		tm.begin();
		try (var parent = scope.getSessionFactory().openSession()) {
			parent.setHibernateFlushMode( FlushMode.MANUAL );
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.setHibernateFlushMode( FlushMode.AUTO );
				var entity = new SharedEntity();
				entity.id = 10L;
				entity.name = "external";
				child.persist( entity );
				tm.commit();
			}
		}
		finally {
			if ( tm.getStatus() != jakarta.transaction.Status.STATUS_NO_TRANSACTION ) {
				tm.rollback();
			}
		}
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( 1, auditLog.getHistory( SharedEntity.class, 10L ).size() );
		}
	}
}
