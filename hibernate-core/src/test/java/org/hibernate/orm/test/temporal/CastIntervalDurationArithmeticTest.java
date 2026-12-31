package org.hibernate.orm.test.temporal;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.Setting;

@RequiresDialect(H2Dialect.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.PREFERRED_DURATION_JDBC_TYPE, value = "INTERVAL_SECOND"))
@DomainModel(annotatedClasses = CastDurationArithmeticTest.Event.class)
@SessionFactory
class CastIntervalDurationArithmeticTest extends CastDurationArithmeticTest {
}
