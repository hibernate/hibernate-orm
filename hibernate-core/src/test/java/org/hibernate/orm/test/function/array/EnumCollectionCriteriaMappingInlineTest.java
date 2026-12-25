package org.hibernate.orm.test.function.array;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.QuerySettings.CRITERIA_VALUE_HANDLING_MODE;

@ServiceRegistry(settings = @Setting(name = CRITERIA_VALUE_HANDLING_MODE, value = "inline"))
class EnumCollectionCriteriaMappingInlineTest extends EnumCollectionCriteriaMappingTest {
}
