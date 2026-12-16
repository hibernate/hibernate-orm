package org.hibernate.orm.test.mapping.encrypted;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.hibernate.Session;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class EncryptionTestSupport {
	private EncryptionTestSupport() {
	}

	/// Store the same test key used by the other key management services.
	static Path keyStore(Path directory, char[] password) throws Exception {
		final var path = directory.resolve( "keys.p12" );
		final var store = KeyStore.getInstance( "PKCS12" );
		store.load( null, password );
		final var protection = new KeyStore.PasswordProtection( password );
		final var key = new SecretKeySpec( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ), "HmacSHA256" );
		store.setEntry( "hibernate", new KeyStore.SecretKeyEntry( key ), protection );
		store.setEntry( "hibernate:keys,old", new KeyStore.SecretKeyEntry( key ), protection );
		store.setEntry( "hibernate-acme", new KeyStore.SecretKeyEntry( key ), protection );
		store.setEntry( "next-globex", new KeyStore.SecretKeyEntry( key ), protection );
		store.setEntry( "hibernate-UTC", new KeyStore.SecretKeyEntry( key ), protection );
		store.setEntry( "hibernate-globex", new KeyStore.SecretKeyEntry( new SecretKeySpec( new byte[32], "AES" ) ), protection );
		store.setEntry( "short", new KeyStore.SecretKeyEntry( new SecretKeySpec( new byte[16], "AES" ) ), protection );
		try ( var output = Files.newOutputStream( path ) ) {
			store.store( output, password );
		}
		return path;
	}

	static void prepare(SessionFactoryScope scope) {
		scope.inTransaction( EncryptionTestSupport::prepare );
	}

	/// Prepare database prerequisites using the caller's session and transaction.
	static void prepare(Session session) {
		final var factory = session.getSessionFactory().unwrap( SessionFactoryImplementor.class );
		final var dialect = factory.getJdbcServices().getDialect();
		if ( dialect instanceof PostgreSQLDialect ) {
			session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "create extension if not exists pgcrypto" );
				}
			} );
		}
		else if ( dialect instanceof OracleDialect ) {
			session.doWork( connection -> {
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
			} );
		}
	}

	static byte[] encryptionKey(String context) throws Exception {
		final var masterKey = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		return hmacSha256( masterKey, ("org.hibernate.encryption.enc.v1:" + context).getBytes( UTF_8 ) );
	}

	/// Construct a version 1 value independently of Hibernate and the database.
	static byte[] encryptAuthenticated(String context, byte[] plaintext) throws Exception {
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init( Cipher.ENCRYPT_MODE, new SecretKeySpec( encryptionKey( context ), "AES" ) );
		final var ciphertext = cipher.doFinal( plaintext );
		final var stored = ByteBuffer.allocate( 2 + 16 + ciphertext.length + 32 );
		stored.put( (byte) 1 ).put( (byte) 1 ).put( cipher.getIV() ).put( ciphertext );
		stored.put( authenticationTag( context, stored.array() ) );
		return stored.array();
	}

	/// Verify the version bytes and MAC, then decrypt the AES-CBC ciphertext with the JDK.
	static byte[] decryptAuthenticated(String context, byte[] stored) throws Exception {
		verifyMac( context, stored );
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init(
				Cipher.DECRYPT_MODE,
				new SecretKeySpec( encryptionKey( context ), "AES" ),
				new IvParameterSpec( new byte[16] )
		);
		final var plaintext = cipher.doFinal( stored, 2, stored.length - 34 );
		return Arrays.copyOfRange( plaintext, 16, plaintext.length );
	}

	static void verifyMac(String context, byte[] stored) throws Exception {
		assertThat( stored ).startsWith( 1, 1 );
		final var tag = Arrays.copyOfRange( stored, stored.length - 32, stored.length );
		assertThat( tag ).isEqualTo( authenticationTag( context, stored ) );
	}

	static byte[] authenticationTag(String context, byte[] stored) throws Exception {
		final var key = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		final var macKey = hmacSha256( key, ("org.hibernate.encryption.mac.v1:" + context).getBytes( UTF_8 ) );
		return hmacSha256( macKey, Arrays.copyOf( stored, stored.length - 32 ) );
	}

	static byte[] hmacSha256(byte[] key, byte[] message) throws Exception {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
		return mac.doFinal( message );
	}

	/// The blind index of the given value in the given context, computed independently of Hibernate
	static byte[] blindIndex(String context, byte[] value) throws Exception {
		final var masterKey = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		final var indexKey = hmacSha256( masterKey, ("org.hibernate.encryption.index:" + context).getBytes( UTF_8 ) );
		return hmacSha256( indexKey, value );
	}
}
