package org.hibernate.orm.test.type.temporal.preservation;

import java.time.ZoneId;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Automated database handoff between terminated writer and independent reader JVMs.
///
/// @author Steve Ebersole
@RequiresDialect(value = H2Dialect.class, matchSubTypes = false)
@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
@ResourceLock("temporal-preservation-child-process")
class TemporalPreservationProcessTests {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void handoff(boolean reverse) throws Exception {
		var parentZone = ZoneId.systemDefault();
		try ( var harness = new TemporalPreservationProcessHarness( reverse, "none" ) ) {
			harness.success();
		}
		assertThat( ZoneId.systemDefault() ).isEqualTo( parentZone );
	}
}
