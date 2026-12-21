package org.hibernate.testing.orm.junit;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.testing.orm.junit.RetryOnFailureExtension.matchesDialect;

/// Checks retry eligibility independently of the database running the suite.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-21520")
class RetryDialectTest {
	@Test
	void matchesOracleThroughAllOfVersion21() {
		final var rule = OracleRule.class.getAnnotation( RetryOnFailure.class );
		assertThat( matchesDialect( rule, new OracleDialect( DatabaseVersion.make( 19 ) ) ) ).isTrue();
		assertThat( matchesDialect( rule, new OracleDialect( DatabaseVersion.make( 21, 3 ) ) ) ).isTrue();
		assertThat( matchesDialect( rule, new OracleDialect( DatabaseVersion.make( 22 ) ) ) ).isFalse();
		assertThat( matchesDialect( rule, new OracleDialect( DatabaseVersion.make( 23 ) ) ) ).isFalse();
		assertThat( matchesDialect( rule, new H2Dialect() ) ).isFalse();
	}

	@RetryOnFailure(
			dialect = OracleDialect.class,
			majorVersion = 21,
			versionMatchMode = VersionMatchMode.SAME_OR_OLDER,
			condition = OracleTableUnavailable.class,
			reason = "fixture"
	)
	private static class OracleRule {
	}
}
