package org.hibernate.orm.test.softdelete.inheritance;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.query.sqm.mutation.internal.temptable.PersistentTableMutationStrategy;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SettingProvider;

@ServiceRegistry(settingProviders = @SettingProvider(
		settingName = AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY,
		provider = SoftDeleteTablePerClassPersistentTest.MutationStrategyProvider.class
))
@Jira("https://hibernate.atlassian.net/browse/HHH-21367")
public class SoftDeleteTablePerClassPersistentTest extends SoftDeleteTablePerClassTest {
	public static class MutationStrategyProvider implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return PersistentTableMutationStrategy.class.getName();
		}
	}
}
