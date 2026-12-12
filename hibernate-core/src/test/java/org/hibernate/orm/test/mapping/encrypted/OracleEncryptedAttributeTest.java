package org.hibernate.orm.test.mapping.encrypted;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import jakarta.persistence.PersistenceException;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@RequiresDialect(OracleDialect.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = EncryptedAttributeTest.Secret.class)
@SessionFactory
class OracleEncryptedAttributeTest {
	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "delete from Secret" ).executeUpdate() );
	}

	@Test
	void cbcFormatAndBlockBoundaries(SessionFactoryScope scope) throws Exception {
		final String text = "日本語 🔐\u0000";
		for ( int length : new int[] { 1, 15, 16, 17, 31, 32, 33 } ) {
			final byte[] data = new byte[length];
			Arrays.fill( data, (byte) 0xff );
			data[length - 1] = 0;
			scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( length, text, data ) ) );
			scope.inTransaction( session -> {
				final var secret = session.find( EncryptedAttributeTest.Secret.class, length );
				assertThat( secret.text ).isEqualTo( text );
				assertThat( secret.data ).isEqualTo( data );
			} );
			final byte[][] ciphertext = scope.fromTransaction( session -> session.doReturningWork( connection -> {
				try ( var statement = connection.prepareStatement(
						"select secret_text, secret_data from encrypted_secret where id=?" ) ) {
					statement.setInt( 1, length );
					try ( var rows = statement.executeQuery() ) {
						assertThat( rows.next() ).isTrue();
						return new byte[][] { rows.getBytes( 1 ), rows.getBytes( 2 ) };
					}
				}
			} ) );
			// Independently verify the algorithm, all 32 key bytes, UTF-8 conversion,
			// padding, the random prefix, and the MAC with the JDK's implementation.
			assertThat( EncryptionTestSupport.decryptAuthenticated( "encrypted_secret.secret_text", ciphertext[0] ) )
					.isEqualTo( text.getBytes( StandardCharsets.UTF_8 ) );
			assertThat( EncryptionTestSupport.decryptAuthenticated( "Secret.données", ciphertext[1] ) )
					.isEqualTo( data );
		}
	}

	@Test
	void maximumRawValue(SessionFactoryScope scope) {
		final int capacity = scope.getSessionFactory().getJdbcServices().getDialect()
				.getTypeSizingProfile().maxVarbinaryLength();
		// allowing for the version of the key, the random prefix, the MAC, and
		// at least one byte of padding
		final int maximumPlaintext = ( capacity - 1 ) / 16 * 16 - 49;
		final byte[] data = new byte[maximumPlaintext];
		Arrays.fill( data, (byte) 0xff );
		// Exercise the byte limit with multibyte text too.
		final String text = "界".repeat( maximumPlaintext / 3 ) + "a".repeat( maximumPlaintext % 3 );
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, text, data ) ) );
		scope.inTransaction( session -> {
			final var secret = session.find( EncryptedAttributeTest.Secret.class, 1 );
			assertThat( secret.text ).isEqualTo( text );
			assertThat( secret.data ).isEqualTo( data );
		} );
		// Values exceeding RAW capacity must fail, never silently truncate.
		assertThatThrownBy( () -> scope.inTransaction( session -> session.persist(
				new EncryptedAttributeTest.Secret( 2, null, new byte[maximumPlaintext + 1] ) ) ) )
				.isInstanceOf( PersistenceException.class );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.persist(
				new EncryptedAttributeTest.Secret( 3, text + "a", null ) ) ) )
				.isInstanceOf( PersistenceException.class );
	}

	@Test
	void nullCiphertext(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, null, null ) ) );
		scope.inTransaction( session -> {
			final Object[] row = session.createNativeQuery(
					"select secret_text, secret_data from encrypted_secret where id=1", Object[].class ).getSingleResult();
			assertThat( row ).containsExactly( null, null );
		} );
	}
}
