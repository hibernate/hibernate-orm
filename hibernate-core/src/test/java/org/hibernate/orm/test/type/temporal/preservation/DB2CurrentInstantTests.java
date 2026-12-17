package org.hibernate.orm.test.type.temporal.preservation;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.CurrentTimestamp;
import org.hibernate.annotations.SourceType;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.type.internal.DB2LocalDateTimeAsTextJdbcType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies Db2's UTC basis, including the dedicated non-UTC server's
/// precondition. JVM-zone variation cannot replace that server environment.
///
/// @author Steve Ebersole
@RequiresDialect(value = DB2Dialect.class, matchSubTypes = false)
@ServiceRegistry(settings = @Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"))
@DomainModel(annotatedClasses = DB2CurrentInstantTests.CurrentInstantRow.class)
@SessionFactory
class DB2CurrentInstantTests {

	@BeforeEach
	void validateServerEnvironment(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement(); var result = statement.executeQuery( "values int(current timezone)" ) ) {
				assertThat( result.next() ).isTrue();
				final int offset = result.getInt( 1 );
				final var metadata = connection.getMetaData();
				final String environment = "Db2 " + metadata.getDatabaseProductVersion() + ", driver "
						+ metadata.getDriverVersion() + ", current timezone=" + offset;
				System.out.println( environment );
				requireNonUtc( offset, Boolean.getBoolean( "hibernate.test.db2.require_non_utc" ), environment );
			}
		} ) );
	}

	static void requireNonUtc(int offset, boolean required, String environment) {
		if ( required ) {
			assertThat( offset ).as( "Non-UTC Db2 environment required: %s", environment ).isNotZero();
		}
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void currentInstantUsesUtcFields(SessionFactoryScope scope) {
		final Instant before = Instant.now();
		final Instant actual = scope.fromTransaction( session -> session.createSelectionQuery( "select instant", Instant.class ).getSingleResult() );
		final Instant after = Instant.now();
		assertThat( actual ).isBetween( before.minus( Duration.ofMinutes( 5 ) ), after.plus( Duration.ofMinutes( 5 ) ) );
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement(); var result = statement.executeQuery(
					"values (varchar_format(current timestamp,'YYYY-MM-DD HH24:MI:SS.FF9'), int(current timezone), "
							+ "varchar_format(current timestamp - current timezone,'YYYY-MM-DD HH24:MI:SS.FF9'))" ) ) {
				assertThat( result.next() ).isTrue();
				final var local = DB2LocalDateTimeAsTextJdbcType.parse( result.getString( 1 ) );
				final int offset = result.getInt( 2 );
				final var utc = DB2LocalDateTimeAsTextJdbcType.parse( result.getString( 3 ) );
				final int absolute = Math.abs( offset );
				final int seconds = Integer.signum( offset ) * ( absolute / 10000 * 3600 + absolute / 100 % 100 * 60 + absolute % 100 );
				assertThat( Duration.between( utc, local ).getSeconds() ).isEqualTo( seconds );
				assertThat( utc.toInstant( ZoneOffset.UTC ) ).isBetween( before.minusSeconds( 300 ), Instant.now().plusSeconds( 300 ) );
				assertThat( Duration.between( actual, utc.toInstant( ZoneOffset.UTC ) ).abs() ).isLessThan( Duration.ofMinutes( 5 ) );
			}
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void generatedAndBoundInstantsShareTheSameBasis(SessionFactoryScope scope) {
		final Instant before = Instant.now();
		scope.inTransaction( session -> session.persist( new CurrentInstantRow( 1, before ) ) );
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"insert into tp_db2_current (id,bound_at,recorded_at) values (2,timestamp '2000-01-01 00:00:00',timestamp '2000-01-01 00:00:00')" ).executeUpdate() );
		final Instant after = Instant.now();
		scope.inTransaction( session -> {
			final var row = session.find( CurrentInstantRow.class, 1 );
			assertThat( row.bound ).isBetween( before.minusSeconds( 300 ), after.plusSeconds( 300 ) );
			assertThat( row.generated ).isBetween( before.minusSeconds( 300 ), after.plusSeconds( 300 ) );
			for ( String attribute : new String[] { "bound", "generated" } ) {
				assertThat( session.createSelectionQuery( "select r.id from CurrentInstantRow r where r." + attribute
						+ " between current_timestamp - 1 hour and current_timestamp + 1 hour", Integer.class ).getResultList() ).containsExactly( 1 );
			}
		} );
	}

	@Entity(name = "CurrentInstantRow")
	@Table(name = "tp_db2_current")
	static class CurrentInstantRow {
		@Id
		Integer id;
		@Column(name = "bound_at", secondPrecision = 9)
		Instant bound;
		@CurrentTimestamp(source = SourceType.DB)
		@Column(name = "recorded_at", secondPrecision = 9)
		Instant generated;

		CurrentInstantRow() {
		}

		CurrentInstantRow(Integer id, Instant bound) {
			this.id = id;
			this.bound = bound;
		}
	}
}
