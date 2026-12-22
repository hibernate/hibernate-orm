package org.hibernate.orm.test.bulkid;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import org.hibernate.SessionEventListener;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HANADialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * @author Vlad Mihalcea
 */
@SessionFactory(useCollectingStatementObserver = true)
public class DefaultMutationStrategyIdTest extends AbstractMutationStrategyIdTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCteInsertStrategy.class)
	void insertJoinedSubclassWithRenamedKey(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			// The same identifier is stored in Person.id and Engineer.person_id.
			observer.clear();
			assertThat( session.createMutationQuery(
					"insert into Engineer (id, name, employed, fellow) values (-1, 'first', true, false)"
			).executeUpdate() ).isOne();
			observer.assertQueries().hasSize( 1 );

			observer.clear();
			assertThat( session.createMutationQuery(
					"insert into Engineer (id, name, employed, fellow) select -2, 'second', true, true from Doctor where id = 1"
			).executeUpdate() ).isOne();
			observer.assertQueries().hasSize( 1 );
		} );
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select name from Engineer where id < 0 order by id desc",
				String.class
		).getResultList() ).containsExactly( "first", "second" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialect(H2Dialect.class)
	void concurrentPrimaryTableUpdate(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var otherCount = new AtomicInteger( -1 );
		final var statements = new ArrayList<String>();
		final UnaryOperator<String> inspector = sql -> {
			statements.add( sql );
			if ( sql.toLowerCase( Locale.ROOT ).contains( "update clinic " ) && otherCount.get() < 0 ) {
				otherCount.set( factory.fromTransaction( other -> other.createNativeMutationQuery(
						"update Clinic set name = 'other' where id = 2 and name = 'Clinic'"
				).executeUpdate() ) );
			}
			return sql;
		};
		try (var session = factory.withOptions().statementInspector( inspector ).openSession()) {
			final int count = session.fromTransaction( tx -> session.createMutationQuery(
					"update Clinic set name = :name where id = 2 and name = :oldName"
			).setParameter( "name", "mine" ).setParameter( "oldName", "Clinic" ).executeUpdate() );
			assertThat( otherCount.get() ).isOne();
			assertThat( count ).isZero();
			assertThat( statements ).hasSize( 1 );
		}
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select name from Clinic where id = 2",
				String.class
		).getSingleResult() ).isEqualTo( "other" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	void nullableSecondaryTablePredicate(SessionFactoryScope scope) {
		// Clinic 1 has no secondary row and must still match the disjunction.
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update Clinic set name = 'Hospital' where city = 'Berlin' or city is null"
		).executeUpdate() ).isEqualTo( 2 ) );
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select name from Clinic",
				String.class
		).getResultList() ).containsExactly( "Hospital", "Hospital" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void lockNullableSecondaryTable(SessionFactoryScope scope) {
		checkMutationLock(
				scope,
				"update Clinic set name = 'Hospital' where id = 2 and (city = :value or city is null)",
				"Berlin",
				"ClinicAddress",
				"city",
				"clinic_id = 2"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void lockTablePerClassRow(SessionFactoryScope scope) {
		checkMutationLock(
				scope,
				"update Animal set chip = chip where chip = :value",
				2,
				"Dog",
				"chip",
				"id = 1"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void recheckSecondaryRowAfterWaiting(SessionFactoryScope scope) throws Exception {
		assertAfterWaiting(
				scope,
				"update ClinicAddress set city = 'London' where clinic_id = 2",
				"update Clinic set name = 'Hospital', city = 'Paris' where id = 2 and (city = :value or city is null)",
				"Berlin",
				0
		);
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select name, city from Clinic where id = 2",
				Object[].class
		).getSingleResult() ).containsExactly( "Clinic", "London" ) );

		// A change which still satisfies the predicate must not exclude the row.
		assertAfterWaiting(
				scope,
				"update ClinicAddress set city = 'Rome' where clinic_id = 2",
				"update Clinic set city = 'Paris' where id = 2 and (city <> :value or city is null)",
				"Berlin",
				1
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void recheckTablePerClassRowAfterWaiting(SessionFactoryScope scope) throws Exception {
		assertAfterWaiting(
				scope,
				"update Dog set chip = 33 where id = 1",
				"update Animal set chip = 44 where chip = :value",
				2,
				0
		);
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select chip from Dog where id = 1",
				Integer.class
		).getSingleResult() ).isEqualTo( 33 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void recheckJoinedDeleteAfterWaiting(SessionFactoryScope scope) throws Exception {
		assertAfterWaiting(
				scope,
				"update ClinicAddress set city = 'London' where clinic_id = 2",
				"delete from Clinic c join c.phones p where p in ('222','333') and c.city = :value",
				"Berlin",
				0
		);
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select p from Clinic c join c.phones p where c.id = 2",
				String.class
		).getResultList() ).containsExactlyInAnyOrder( "222", "333" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialect(HANADialect.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void stageLockedRowsInSqlScript(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var update = session.createMutationQuery(
					"update Clinic set name = 'Hospital', city = 'Paris' where id = :id and city = :city"
			).setParameter( "id", 2 ).setParameter( "city", "Berlin" );
			observer.clear();
			assertThat( update.executeUpdate() ).isOne();
			observer.assertQueries().filteredOn( sql -> sql.contains( "declare cursor" ) )
					.singleElement().asString()
					.containsPattern( "(?i)for update of [^;]*\\.clinic_id" )
					.containsPattern( "(?i)for update of [^;]*\\.id" )
					.containsIgnoringCase( "insert into" )
					.containsOnlyOnce( "out n_ integer => ?" );
			assertThat( update.executeUpdate() ).isZero();
		} );
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select name, city from Clinic where id = 2",
				Object[].class
		).getSingleResult() ).containsExactly( "Hospital", "Paris" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialect(SpannerDialect.class)
	@RequiresDialect(SpannerPostgreSQLDialect.class)
	void lockScannedRangesWhenStaging(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			observer.clear();
			assertThat( session.createMutationQuery(
					"update Clinic set name = 'Hospital' where city = :city"
			).setParameter( "city", "Berlin" ).executeUpdate() ).isOne();
			assertStagingHint( scope );

			observer.clear();
			assertThat( session.createMutationQuery(
					"delete from Clinic where city = 'Berlin'"
			).executeUpdate() ).isOne();
			assertStagingHint( scope );
		} );
	}

	private static void assertStagingHint(SessionFactoryScope scope) {
		scope.getCollectingStatementObserver().assertQueries()
				.filteredOn( sql -> sql.contains( "LOCK_SCANNED_RANGES" ) )
				.singleElement().asString()
				.containsIgnoringCase( "insert into" )
				.containsIgnoringCase( "select" )
				.doesNotContainIgnoringCase( "for update" );
	}

	private static void assertAfterWaiting(
			SessionFactoryScope scope,
			String sql,
			String hql,
			Object value,
			int expectedCount
	) throws Exception {
		final var factory = scope.getSessionFactory();
		final var started = new CountDownLatch( 1 );
		final var listener = new SessionEventListener() {
			@Override
			public void jdbcExecuteStatementStart() {
				started.countDown();
			}
		};
		final var executor = Executors.newSingleThreadExecutor();
		try ( var owner = factory.openSession() ) {
			final var transaction = owner.beginTransaction();
			try {
				assertThat( owner.createNativeMutationQuery( sql ).executeUpdate() ).isOne();
				final var contender = executor.submit( () -> {
					try ( var session = factory.withOptions().eventListeners( listener ).openSession() ) {
						return session.fromTransaction( tx -> session.createMutationQuery( hql )
								.setParameter( "value", value )
								.executeUpdate() );
					}
				} );
				assertThat( started.await( 10, SECONDS ) ).isTrue();
				assertThrows( TimeoutException.class, () -> contender.get( 200, MILLISECONDS ) );
				transaction.commit();
				assertThat( contender.get( 30, SECONDS ) ).isEqualTo( expectedCount );
			}
			finally {
				if ( transaction.isActive() ) {
					transaction.rollback();
				}
			}
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	void deleteWithMultipleMatchingCollectionRows(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"delete from Clinic c join c.phones p where p in ('222','333')"
		).executeUpdate() ).isOne() );
		observer.assertQueries().filteredOn( sql -> sql.toLowerCase( Locale.ROOT ).contains( "for update" ) )
				.singleElement().asString()
				.satisfiesAnyOf(
						sql -> assertThat( sql ).containsIgnoringCase( "select distinct" ),
						sql -> assertThat( sql ).containsIgnoringCase( "exists(" )
				)
				.doesNotStartWithIgnoringCase( "select" );
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select id from Clinic",
				Integer.class
		).getResultList() ).containsExactly( 1 ) );
	}
}
