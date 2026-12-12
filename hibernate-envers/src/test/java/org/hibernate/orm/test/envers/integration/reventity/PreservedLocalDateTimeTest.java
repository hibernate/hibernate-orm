package org.hibernate.orm.test.envers.integration.reventity;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Table;
import org.hibernate.Session;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.PostgresPlusDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.Audited;
import org.hibernate.envers.RevisionEntity;
import org.hibernate.envers.RevisionListener;
import org.hibernate.envers.RevisionNumber;
import org.hibernate.envers.RevisionTimestamp;
import org.hibernate.envers.exception.RevisionDoesNotExistException;
import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Enabled revision generation, independent database reads and bounded lookup.
///
/// @author Steve Ebersole
@EnversTest
@RequiresDialect(H2Dialect.class)
@RequiresDialect(HSQLDialect.class)
@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
@RequiresDialect(PostgresPlusDialect.class)
@RequiresDialect(CockroachDialect.class)
@RequiresDialect(MySQLDialect.class)
@RequiresDialect(SQLServerDialect.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(value = DB2Dialect.class, matchSubTypes = false)
@Jpa(
		annotatedClasses = { PreservedLocalDateTimeTest.Item.class, PreservedLocalDateTimeTest.Revision.class },
		useCollectingStatementInspector = true,
		integrationSettings = {
				@Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"),
				@Setting(name = "hibernate.cache.use_second_level_cache", value = "false"),
				@Setting(name = "hibernate.cache.use_query_cache", value = "false")
		}
)
public class PreservedLocalDateTimeTest {
	// The revision column declares six fractional digits; permit either rounding or truncation.
	private static final Duration QUANTUM = Duration.ofNanos( 1_000 );
	private static final ThreadLocal<List<Capture>> CAPTURES = ThreadLocal.withInitial( ArrayList::new );
	private List<Capture> captures;
	private LocalDateTime before;
	private LocalDateTime after;
	private ZoneId zone;

	@BeforeClassTemplate
	void createRevisions(EntityManagerFactoryScope scope) {
		CAPTURES.get().clear();
		zone = ZoneId.systemDefault();
		before = LocalDateTime.now();
		scope.inTransaction( em -> {
			var item = new Item();
			item.id = 1;
			item.text = "first";
			em.persist( item );
		} );
		scope.inTransaction( em -> em.find( Item.class, 1 ).text = "second" );
		after = LocalDateTime.now();
		captures = List.copyOf( CAPTURES.get() );
		CAPTURES.remove();
	}

	@AfterClassTemplate
	void cleanUp(EntityManagerFactoryScope scope) {
		try {
			scope.dropData();
		}
		finally {
			CAPTURES.remove();
			captures = null;
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void generatedFieldsSurviveDatabaseRead(EntityManagerFactoryScope scope) {
		var factory = scope.getEntityManagerFactory().unwrap( SessionFactoryImplementor.class );
		assertThat( factory.getSessionFactoryOptions().isTemporalPreservationEnabled() ).isTrue();
		assertThat( ZoneId.systemDefault() ).isEqualTo( zone );
		assertThat( captures ).hasSize( 2 );
		assertThat( captures.get( 0 ).revision.id ).isNotEqualTo( captures.get( 1 ).revision.id );
		for ( int i = 0; i < captures.size(); i++ ) {
			var capture = captures.get( i );
			var expectedText = i == 0 ? "first" : "second";
			assertThat( capture.generated ).isNotNull().isBetween( before, after );
			scope.getCollectingStatementInspector().clear();
			scope.inEntityManager( em -> {
				var reader = AuditReaderFactory.get( em );
				var loaded = reader.findRevision( Revision.class, capture.revision.id );
				assertThat( reader.find( Item.class, 1, capture.revision.id ).text ).isEqualTo( expectedText );
				var stored = em.unwrap( Session.class ).doReturningWork( connection -> {
					try ( var statement = connection.prepareStatement( "select revision_time from preserved_revision where id=?" ) ) {
						statement.setInt( 1, capture.revision.id );
						try ( var result = statement.executeQuery() ) {
							assertThat( result.next() ).isTrue();
							return result.getObject( 1, LocalDateTime.class );
						}
					}
				} );
				assertThat( loaded.timestamp ).isEqualTo( stored );
				assertThat( Duration.between( capture.generated, stored ).abs() ).isLessThanOrEqualTo( QUANTUM );
				assertThat( stored ).isBetween( before.minus( QUANTUM ), after.plus( QUANTUM ) );
			} );
			assertThat( scope.getCollectingStatementInspector().getSqlQueries() )
					.anyMatch( sql -> sql.startsWith( "select " ) && sql.contains( "preserved_revision" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void committedRevisionsCanBeLookedUp(EntityManagerFactoryScope scope) {
		var early = before.minusSeconds( 2 );
		var late = after.plusSeconds( 2 );
		scope.inEntityManager( em -> {
			var reader = AuditReaderFactory.get( em );
			var revisions = reader.getRevisions( Item.class, 1 );
			assertThat( revisions ).containsExactly( captures.get( 0 ).revision.id, captures.get( 1 ).revision.id );
			assertThat( reader.getRevisionNumberForDate( late ) ).isEqualTo( revisions.get( 1 ) );
			assertThat( reader.getRevisionNumberForDate( Date.from( late.atZone( zone ).toInstant() ) ) )
					.isEqualTo( revisions.get( 1 ) );
			assertThatThrownBy( () -> reader.getRevisionNumberForDate( early ) )
					.isInstanceOf( RevisionDoesNotExistException.class );
			assertThatThrownBy( () -> reader.getRevisionNumberForDate( Date.from( early.atZone( zone ).toInstant() ) ) )
					.isInstanceOf( RevisionDoesNotExistException.class );
		} );
	}

	@Entity(name = "PreservedRevisionItem")
	@Audited
	public static class Item {
		@Id
		int id;
		String text;
	}

	@Entity(name = "PreservedRevision")
	@Table(name = "preserved_revision")
	@RevisionEntity(CaptureListener.class)
	public static class Revision {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE)
		@RevisionNumber
		int id;
		@RevisionTimestamp
		@Column(name = "revision_time", secondPrecision = 6)
		LocalDateTime timestamp;
	}

	public static class CaptureListener implements RevisionListener {
		@Override
		public void newRevision(Object revisionEntity) {
			var revision = (Revision) revisionEntity;
			CAPTURES.get().add( new Capture( revision, revision.timestamp ) );
		}
	}

	private record Capture(Revision revision, LocalDateTime generated) {
	}
}
