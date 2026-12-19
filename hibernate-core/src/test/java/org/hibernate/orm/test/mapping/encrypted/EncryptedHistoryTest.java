package org.hibernate.orm.test.mapping.encrypted;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.Temporal;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedAuditTest.storedText;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;

/// A revision in the history table is a copy of the ciphertext held by the
/// current row, both when it is opened and when it is refreshed by a change
/// to an excluded attribute, and reading at an instant decrypts it.
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = StateManagementSettings.TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
})
@DomainModel(annotatedClasses = EncryptedHistoryTest.TemporalSecret.class)
@SessionFactory
@SkipForDialect(dialectClass = InformixDialect.class,
		reason = "Blind index uses `byte` type which fails with: Blobs are not allowed in this expression")
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class EncryptedHistoryTest {
	private static final String CURRENT = "select %s from encrypted_temporal_secret";
	private static final String OPEN_REVISION = "select %s from encrypted_temporal_secret_history where superseded is null";
	private static final String CLOSED_REVISION = "select %s from encrypted_temporal_secret_history where superseded is not null";

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void executeKeyRotation(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new TemporalSecret( 1, "first", "a" ) ) );
		awaitTimestampTick();
		scope.inTransaction( session -> session.find( TemporalSecret.class, 1 ).text = "second" );
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		final var settings = EncryptedKeyRotationTest.rotation()
				.applySetting( StateManagementSettings.TEMPORAL_TABLE_STRATEGY, "HISTORY_TABLE" );
		try ( var factory = EncryptedKeyRotationTest.factory( settings, TemporalSecret.class ) ) {
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			for ( var query : new String[] { OPEN_REVISION, CLOSED_REVISION, CURRENT } ) {
				assertThat( storedText( scope, query.formatted( "secret_text" ) )[1] ).isEqualTo( (byte) 2 );
			}
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void revisionsHoldCiphertext(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new TemporalSecret( 1, "first", "a" ) ) );
		awaitTimestampTick();
		final var first = Instant.now();
		awaitTimestampTick();
		scope.inTransaction( session -> session.find( TemporalSecret.class, 1 ).text = "second" );
		assertThat( storedText( scope, CLOSED_REVISION.formatted( "secret_text" ) ) )
				.isNotEqualTo( "first".getBytes( UTF_8 ) );
		// a new revision is a copy of the ciphertext, not encrypted again
		assertThat( storedText( scope, OPEN_REVISION.formatted( "secret_text" ) ) )
				.isEqualTo( storedText( scope, CURRENT.formatted( "secret_text" ) ) );
		assertThat( storedText( scope, OPEN_REVISION.formatted( "secret_text_hmac" ) ) )
				.isEqualTo( storedText( scope, CURRENT.formatted( "secret_text_hmac" ) ) );

		// a change to an excluded attribute refreshes the open revision
		scope.inTransaction( session -> session.find( TemporalSecret.class, 1 ).note = "b" );
		awaitTimestampTick();
		final var second = Instant.now();
		assertThat( storedText( scope, OPEN_REVISION.formatted( "secret_note" ) ) )
				.isEqualTo( storedText( scope, CURRENT.formatted( "secret_note" ) ) );

		try ( var session = scope.getSessionFactory().withOptions().asOf( first ).open() ) {
			final var secret = session.find( TemporalSecret.class, 1 );
			assertThat( secret.text ).isEqualTo( "first" );
			assertThat( secret.note ).isEqualTo( "a" );
			assertThat( session.createSelectionQuery( "select id from TemporalSecret where text = :text", Integer.class )
					.setParameter( "text", "first" ).getResultList() ).containsExactly( 1 );
		}
		try ( var session = scope.getSessionFactory().withOptions().asOf( second ).open() ) {
			final var secret = session.find( TemporalSecret.class, 1 );
			assertThat( secret.text ).isEqualTo( "second" );
			assertThat( secret.note ).isEqualTo( "b" );
		}
	}

	@Entity(name = "TemporalSecret")
	@Table(name = "encrypted_temporal_secret")
	@Temporal
	@Temporal.HistoryTable(name = "encrypted_temporal_secret_history")
	static class TemporalSecret {
		@Id
		int id;
		@Encrypted(indexColumn = "secret_text_hmac")
		@Column(name = "secret_text")
		String text;
		@Encrypted
		@Temporal.Excluded
		@Column(name = "secret_note")
		String note;

		TemporalSecret() {
		}

		TemporalSecret(int id, String text, String note) {
			this.id = id;
			this.text = text;
			this.note = note;
		}
	}
}
