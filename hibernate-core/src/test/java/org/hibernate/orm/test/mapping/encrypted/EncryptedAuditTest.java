package org.hibernate.orm.test.mapping.encrypted;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Encrypted;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/// An audit row is a copy of the ciphertext held by the current row, and
/// reading an audited entity at a changeset decrypts it.
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@AuditedTest
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
				value = "org.hibernate.orm.test.mapping.encrypted.EncryptedAuditTest$Changesets")
})
@DomainModel(annotatedClasses = EncryptedAuditTest.AuditedSecret.class)
@SessionFactory
@SkipForDialect(dialectClass = InformixDialect.class,
		reason = "Blind index uses `byte` type which fails with: Blobs are not allowed in this expression")
class EncryptedAuditTest {
	private static final byte[] FIRST_DATA = { 0, 1, -1, 0, 42 };
	private static final byte[] SECOND_DATA = { 7, 0, 7 };

	private static int changeset;

	public static class Changesets implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++changeset;
		}
	}

	@BeforeEach
	void prepare() {
		changeset = 0;
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void executeKeyRotation(SessionFactoryScope scope) {
		// Exercise seeking by the composite primary key of the audit table.
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 50 );
			for ( int i = 1; i <= 501; i++ ) {
				session.persist( new AuditedSecret( i, "first", FIRST_DATA ) );
			}
		} );
		scope.inTransaction( session -> session.find( AuditedSecret.class, 1 ).text = "second" );
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		final var settings = EncryptedKeyRotationTest.rotation()
				.applySetting( StateManagementSettings.CHANGESET_ID_SUPPLIER, Changesets.class.getName() );
		try ( var factory = EncryptedKeyRotationTest.factory( settings, AuditedSecret.class ) ) {
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			factory.inTransaction( session -> {
				final var revisions = session.createNativeQuery(
						"select secret_text from encrypted_audited_secret_log", byte[].class ).getResultList();
				assertThat( revisions ).hasSize( 502 ).allSatisfy( bytes -> assertThat( bytes[1] ).isEqualTo( (byte) 2 ) );
			} );
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void auditRowsHoldCiphertext(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new AuditedSecret( 1, "first", FIRST_DATA ) ) );
		scope.inTransaction( session -> {
			final var secret = session.find( AuditedSecret.class, 1 );
			secret.text = "second";
			secret.data = SECOND_DATA;
		} );
		final byte[] currentText = storedText( scope, "select secret_text from encrypted_audited_secret" );
		final byte[] currentIndex = storedText( scope, "select secret_text_hmac from encrypted_audited_secret" );
		scope.inTransaction( session -> session.remove( session.find( AuditedSecret.class, 1 ) ) );

		scope.inSession( session -> {
			final List<byte[]> texts = session.createNativeQuery(
					"select secret_text from encrypted_audited_secret_log order by REV", byte[].class )
					.getResultList();
			assertThat( texts ).hasSize( 3 );
			assertThat( texts.get( 0 ) ).isNotEqualTo( "first".getBytes( UTF_8 ) );
			// the rows are copies of the ciphertext, not encrypted again
			assertThat( texts.get( 1 ) ).isEqualTo( currentText );
			assertThat( texts.get( 2 ) ).isEqualTo( currentText );
			// and so are the blind indexes
			final List<byte[]> indexes = session.createNativeQuery(
					"select secret_text_hmac from encrypted_audited_secret_log order by REV", byte[].class )
					.getResultList();
			assertThat( indexes.get( 2 ) ).isEqualTo( currentIndex );
		} );

		try ( var session = scope.getSessionFactory().withOptions().atChangeset( 1 ).open() ) {
			final var secret = session.find( AuditedSecret.class, 1 );
			assertThat( secret.text ).isEqualTo( "first" );
			assertThat( secret.data ).isEqualTo( FIRST_DATA );
			assertThat( session.createSelectionQuery( "select id from AuditedSecret where text = :text", Integer.class )
					.setParameter( "text", "first" ).getResultList() ).containsExactly( 1 );
		}
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( 2 ).open() ) {
			final var secret = session.find( AuditedSecret.class, 1 );
			assertThat( secret.text ).isEqualTo( "second" );
			assertThat( secret.data ).isEqualTo( SECOND_DATA );
		}
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( 3 ).open() ) {
			assertThat( session.find( AuditedSecret.class, 1 ) ).isNull();
		}
	}

	static byte[] storedText(SessionFactoryScope scope, String sql) {
		return scope.fromSession( session -> session.createNativeQuery( sql, byte[].class ).getSingleResult() );
	}

	@Entity(name = "AuditedSecret")
	@Table(name = "encrypted_audited_secret")
	@Audited
	@Audited.Table(name = "encrypted_audited_secret_log")
	static class AuditedSecret {
		@Id
		int id;
		@Encrypted(indexColumn = "secret_text_hmac")
		@Column(name = "secret_text")
		String text;
		@Encrypted
		@Column(name = "secret_data")
		byte[] data;

		AuditedSecret() {
		}

		AuditedSecret(int id, String text, byte[] data) {
			this.id = id;
			this.text = text;
			this.data = data;
		}
	}
}
