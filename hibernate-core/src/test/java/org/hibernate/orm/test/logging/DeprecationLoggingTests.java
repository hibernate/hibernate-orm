package org.hibernate.orm.test.logging;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.internal.log.DeprecationLogging.DEPRECATION_LOGGER;

/// Verifies that the overloads of a deprecation message share its code.
///
/// @author Steve Ebersole
public class DeprecationLoggingTests {
	private final List<String> messages = new ArrayList<>();

	@BeforeEach
	public void listen() {
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> messages.add( renderedMessage ),
				DEPRECATION_LOGGER
		);
	}

	@AfterEach
	public void release() {
		LogInspectionHelper.clearAllListeners( DEPRECATION_LOGGER );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void settingOverloadsShareOneCode() {
		DEPRECATION_LOGGER.deprecatedSetting( "old.setting" );
		DEPRECATION_LOGGER.deprecatedSetting( "old.setting", "new.setting" );

		assertThat( messages ).containsExactly(
				"ORM850015: Encountered deprecated setting [old.setting]",
				"ORM850015: Encountered deprecated setting [old.setting], use [new.setting] instead"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void hintOverloadsShareOneCode() {
		DEPRECATION_LOGGER.deprecatedHint( "old.hint" );
		DEPRECATION_LOGGER.deprecatedHint( "old.hint", "new.hint" );

		assertThat( messages ).containsExactly(
				"ORM850006: Encountered deprecated hint [old.hint]",
				"ORM850006: Encountered deprecated hint [old.hint], use [new.hint] instead"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void settingForRemovalOverloadsShareOneCode() {
		DEPRECATION_LOGGER.deprecatedSettingForRemoval( "old.setting" );
		DEPRECATION_LOGGER.deprecatedSettingForRemoval( "old.setting", "true" );

		assertThat( messages ).containsExactly(
				"ORM850016: The [old.setting] configuration is deprecated and will be removed.",
				"ORM850016: The [old.setting] configuration is deprecated and will be removed."
						+ " Set the value to [true] to get rid of this warning"
		);
	}
}
