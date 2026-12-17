package org.hibernate.orm.test.bulkid;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.query.sqm.mutation.internal.temptable.PersistentTableInsertStrategy;
import org.hibernate.query.sqm.mutation.internal.temptable.PersistentTableMutationStrategy;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@ServiceRegistry(
		settingProviders = {
				@SettingProvider(
						settingName = AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY,
						provider = PersistentTableMutationStrategyIdTest.QueryMultyTableMutationStrategyProvider.class
				),
				@SettingProvider(
						settingName = AvailableSettings.QUERY_MULTI_TABLE_INSERT_STRATEGY,
						provider = PersistentTableMutationStrategyIdTest.QueryMultyTableInsertStrategyProvider.class
				)
		}
)
public class PersistentTableMutationStrategyIdTest extends AbstractMutationStrategyIdTest {

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21367")
	void testSessionIsolation(boolean delete, SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Engineer.class );
		var table = ((PersistentTableMutationStrategy) persister.getSqmMultiTableMutationStrategy()).getTemporaryTable();
		var uidColumn = table.getSessionUidColumn();
		var hql = delete
				? "delete from Engineer where id = :id"
				: "update Engineer set name = 'Updated', fellow = true where id = :id";
		int firstId = entityCount() + 1;
		try {
			scope.inTransaction( session -> {
				assertThat( session.createMutationQuery( hql ).setParameter( "id", firstId ).executeUpdate() )
						.isEqualTo( 1 );
				// Leave a staging row owned by the session which populated the query plan cache.
				session.doWork( connection -> {
					try ( var statement = connection.prepareStatement(
							"insert into " + table.getTableExpression() + " ("
									+ table.getColumns().get( 0 ).getColumnName() + ", " + uidColumn.getColumnName()
									+ ") values (?, ?)"
					) ) {
						statement.setInt( 1, firstId + 1 );
						uidColumn.getJdbcMapping().getJdbcValueBinder()
								.bind( statement, session.getSessionIdentifier(), 2, session );
						assertThat( statement.executeUpdate() ).isEqualTo( 1 );
					}
				} );
			} );
			scope.inTransaction( session -> {
				assertThat( session.createMutationQuery( hql ).setParameter( "id", firstId + 2 ).executeUpdate() )
						.isEqualTo( 1 );
				assertThat( session.find( Engineer.class, firstId + 1 ) ).isNotNull()
						.extracting( Engineer::getName ).isNull();
				var changed = session.find( Engineer.class, firstId + 2 );
				if ( delete ) {
					assertThat( changed ).isNull();
				}
				else {
					assertThat( changed.getName() ).isEqualTo( "Updated" );
					assertThat( changed.isFellow() ).isTrue();
				}
				session.doWork( connection -> {
					try ( var statement = connection.createStatement();
							var rows = statement.executeQuery( "select count(*) from " + table.getTableExpression() ) ) {
						assertThat( rows.next() ).isTrue();
						assertThat( rows.getLong( 1 ) ).isEqualTo( 1 );
					}
				} );
			} );
		}
		finally {
			scope.inTransaction( session -> session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.executeUpdate( "delete from " + table.getTableExpression() + " where 1=1" );
				}
			} ) );
		}
	}

	public static class QueryMultyTableMutationStrategyProvider
			implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return PersistentTableMutationStrategy.class.getName();
		}
	}

	public static class QueryMultyTableInsertStrategyProvider
			implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return PersistentTableInsertStrategy.class.getName();
		}
	}
}
