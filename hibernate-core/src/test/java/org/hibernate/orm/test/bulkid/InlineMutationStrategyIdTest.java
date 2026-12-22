package org.hibernate.orm.test.bulkid;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.query.sqm.mutation.internal.inline.InlineMutationStrategy;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Vlad Mihalcea
 */
@SessionFactory(useCollectingStatementObserver = true)
@ServiceRegistry(
		settingProviders = {
				@SettingProvider(
						settingName = AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY,
						provider = InlineMutationStrategyIdTest.QueryMultyTableMutationStrategyProvider.class
				)
		}
)
public class InlineMutationStrategyIdTest extends AbstractMutationStrategyIdTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	void insertMissingSecondaryRow(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			observer.clear();
			assertThat( session.createMutationQuery(
					"update Clinic set city = 'Paris' where id = 1"
			).executeUpdate() ).isOne();
			// The identifier selection already established that an INSERT is needed.
			observer.assertQueries().hasSize( 2 );
		} );
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select city from Clinic where id = 1",
				String.class
		).getSingleResult() ).isEqualTo( "Paris" ) );
	}

	public static class QueryMultyTableMutationStrategyProvider
			implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return InlineMutationStrategy.class.getName();
		}
	}
}
