package org.hibernate.orm.test.mapping.encrypted;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class EncryptionTestSupport {
	private EncryptionTestSupport() {
	}

	static void prepare(SessionFactoryScope scope) {
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		if ( dialect instanceof PostgreSQLDialect ) {
			scope.inTransaction( session -> session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "create extension if not exists pgcrypto" );
				}
			} ) );
		}
		else if ( dialect instanceof OracleDialect ) {
			scope.inSession( session -> session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "select dbms_crypto.randombytes(1) from dual" );
				}
				catch (SQLException e) {
					// Test Pilot provisions users without this grant and exposes no admin connection.
					// The container database grants it in db.sh, so these tests run there.
					assumeTrue( e.getErrorCode() != 904 && e.getErrorCode() != 1031,
							"Oracle encryption tests require GRANT EXECUTE ON SYS.DBMS_CRYPTO to the test user" );
					throw e;
				}
			} ) );
		}
	}

	static byte[] encryptionKey() throws Exception {
		final var masterKey = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		return hmacSha256( masterKey, "org.hibernate.encryption.enc".getBytes( US_ASCII ) );
	}

	/// Independently decrypts the authenticated CBC format of MySQL, MariaDB,
	/// and Oracle with the JDK, verifies the version of the key and the MAC,
	/// and returns the value.
	static byte[] decryptAuthenticated(byte[] stored) throws Exception {
		verifyMac( stored );
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init(
				Cipher.DECRYPT_MODE,
				new SecretKeySpec( encryptionKey(), "AES" ),
				new IvParameterSpec( new byte[16] )
		);
		final var plaintext = cipher.doFinal( stored, 1, stored.length - 33 );
		return Arrays.copyOfRange( plaintext, 16, plaintext.length );
	}

	static void verifyMac(byte[] stored) throws Exception {
		assertThat( stored[0] ).isEqualTo( (byte) 1 );
		final var key = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		final var macKey = hmacSha256( key, "org.hibernate.encryption.mac".getBytes( US_ASCII ) );
		final var tag = Arrays.copyOfRange( stored, stored.length - 32, stored.length );
		assertThat( tag ).isEqualTo( hmacSha256( macKey, Arrays.copyOf( stored, stored.length - 32 ) ) );
	}

	private static byte[] hmacSha256(byte[] key, byte[] message) throws Exception {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
		return mac.doFinal( message );
	}

	/// The blind index of the given value of the given column, computed independently of Hibernate
	static byte[] blindIndex(String table, String column, byte[] value) throws Exception {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ), "HmacSHA256" ) );
		final byte[] indexKey = mac.doFinal(
				( "org.hibernate.encryption.index:" + table + ":" + column ).getBytes( UTF_8 ) );
		mac.init( new SecretKeySpec( indexKey, "HmacSHA256" ) );
		return mac.doFinal( value );
	}
}
