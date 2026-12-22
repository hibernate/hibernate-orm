package org.hibernate.community.dialect;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.dialect.DatabaseVersion;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.community.dialect.internal.CommunityDialectLogging.COMMUNITY_DIALECT_LOGGER;

/// Verifies the version condition of the warning about temporary table creation
/// committing the current transaction on old versions of H2.
///
/// @author Steve Ebersole
public class H2LegacyTemporaryTableWarningTest {
	private final List<String> messages = new ArrayList<>();

	@BeforeEach
	public void listen() {
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> messages.add( renderedMessage ),
				COMMUNITY_DIALECT_LOGGER
		);
	}

	@AfterEach
	public void release() {
		LogInspectionHelper.clearAllListeners( COMMUNITY_DIALECT_LOGGER );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void warnsBeforeTheVersionWhichFixedIt() {
		new H2LegacyDialect( DatabaseVersion.make( 1, 2, 138 ) );

		assertThat( messages ).containsExactly(
				"ORM410101: The 1.2.138 version of H2 implements temporary table creation such that it commits current "
						+ "transaction;multi-table, bulk HQL/JPQL will not work properly"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void doesNotWarnFromTheVersionWhichFixedIt() {
		new H2LegacyDialect( DatabaseVersion.make( 1, 2, 139 ) );

		assertThat( messages ).isEmpty();
	}
}
