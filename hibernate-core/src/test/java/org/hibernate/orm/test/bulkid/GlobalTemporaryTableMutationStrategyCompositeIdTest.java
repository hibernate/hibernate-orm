package org.hibernate.orm.test.bulkid;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.query.sqm.mutation.internal.temptable.GlobalTemporaryTableInsertStrategy;
import org.hibernate.query.sqm.mutation.internal.temptable.GlobalTemporaryTableMutationStrategy;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsGlobalTemporaryTable.class)
@ServiceRegistry(
		settingProviders = {
				@SettingProvider(
						settingName = AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY,
						provider = GlobalTemporaryTableMutationStrategyCompositeIdTest.QueryMultyTableMutationStrategyProvider.class
				),
				@SettingProvider(
						settingName = AvailableSettings.QUERY_MULTI_TABLE_INSERT_STRATEGY,
						provider = GlobalTemporaryTableMutationStrategyCompositeIdTest.QueryMultyTableInsertStrategyProvider.class
				)
		}
)
@SessionFactory(useCollectingStatementObserver = true)
public class GlobalTemporaryTableMutationStrategyCompositeIdTest extends AbstractMutationStrategyCompositeIdTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-17945")
	public void testDeleteWithSecondaryTableCorrelation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final int deleted = session.createMutationQuery(
					"""
					delete from Clinic c
					where exists (
						select 1 from Supplier s where s.id = c.id and c.city = 'Berlin'
					)
					"""
			).executeUpdate();
			assertThat( deleted ).isEqualTo( 1 );
			assertThat( session.createSelectionQuery( "select id from Clinic", Integer.class )
					.getResultList() ).containsExactly( 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-17945")
	public void testDeleteWithCollectionSubquery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final int deleted = session.createMutationQuery(
					"delete from Pharmacy p where :phone in elements(p.phones)"
			).setParameter( "phone", "111" ).executeUpdate();
			assertThat( deleted ).isEqualTo( 1 );
			assertThat( session.createSelectionQuery( "select id.licence from Pharmacy", Integer.class )
					.getResultList() ).containsExactly( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-17945")
	public void testDeleteWithNoMatchingIds(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		final int deleted = scope.fromTransaction( session -> session.createMutationQuery(
				"delete from Engineer e where e.id = -1"
		).executeUpdate() );
		assertThat( deleted ).isZero();
		observer.assertQueries().isNotEmpty().noneMatch( sql -> sql.startsWith( "delete " )
				&& ( sql.contains( "from Engineer " ) || sql.contains( "from Person " ) ) );
	}

	public static class QueryMultyTableMutationStrategyProvider
			implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return GlobalTemporaryTableMutationStrategy.class.getName();
		}
	}

	public static class QueryMultyTableInsertStrategyProvider
			implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return GlobalTemporaryTableInsertStrategy.class.getName();
		}
	}
}
