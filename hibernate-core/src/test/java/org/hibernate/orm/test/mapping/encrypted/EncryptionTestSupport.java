package org.hibernate.orm.test.mapping.encrypted;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

final class EncryptionTestSupport {
	private EncryptionTestSupport() {
	}

	/// Store the same test key used by the other key managers.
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
				new IvParameterSpec( stored, 2, 16 )
		);
		return cipher.doFinal( stored, 18, stored.length - 50 );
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
