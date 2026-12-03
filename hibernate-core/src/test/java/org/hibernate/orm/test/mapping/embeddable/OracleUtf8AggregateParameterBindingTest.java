package org.hibernate.orm.test.mapping.embeddable;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

/// Verify aggregate parameters with Oracle's fallback codec and positional markers.
///
/// @author Steve Ebersole
@RequiresDialect(OracleDialect.class)
@ServiceRegistry(settings = {
		@Setting(name = DialectSpecificSettings.ORACLE_OSON_DISABLED, value = "true"),
		@Setting(name = AvailableSettings.DIALECT_NATIVE_PARAM_MARKERS, value = "false"),
		@Setting(name = AvailableSettings.IN_CLAUSE_PARAMETER_PADDING, value = "true")
})
class OracleUtf8AggregateParameterBindingTest extends AggregateParameterBindingTest {
}
