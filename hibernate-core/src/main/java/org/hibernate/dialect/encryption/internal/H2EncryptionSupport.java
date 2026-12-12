package org.hibernate.dialect.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.ExportableProducer;
import org.hibernate.boot.model.relational.NamedAuxiliaryDatabaseObject;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;

/// H2's built-in ENCRYPT only supports AES-128 without chaining. Instead,
/// register Java methods as SQL functions to implement the same format as
/// [NativeEncryptionSupport#COCKROACHDB] using the JDK.
public enum H2EncryptionSupport implements EncryptionSupport, ExportableProducer {
	INSTANCE;

	@Override
	public void registerExportables(Database database) {
		for ( var method : List.of( "encrypt", "decrypt", "hmac" ) ) {
			final var name = "hibernate_" + method;
			database.addAuxiliaryDatabaseObject( new NamedAuxiliaryDatabaseObject(
					name,
					database.getDefaultNamespace(),
					"create alias if not exists " + name + " for '" + H2EncryptionSupport.class.getName() + "." + method + "'",
					"drop alias if exists " + name,
					Set.of()
			) );
		}
	}

	@Override
	public List<KeyMaterial> getKeyMaterial() {
		return List.of( KEY, MAC_KEY );
	}

	private static String bytes(boolean binary) {
		return binary ? "?1" : "stringtoutf8(?1)";
	}

	@Override
	public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
		return "hibernate_encrypt(" + bytes( binary ) + ",?2,?3," + keyVersion + ")";
	}

	@Override
	public String decryptPattern(boolean binary, int keyVersion) {
		final var value = "hibernate_decrypt(?1,?2,?3," + keyVersion + ")";
		return binary ? value : "utf8tostring(" + value + ")";
	}

	@Override
	public String indexPattern(boolean binary) {
		return "hibernate_hmac(" + bytes( binary ) + ",?2)";
	}

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int HEADER_SIZE = 2;
	private static final int BLOCK_SIZE = 16;
	private static final int TAG_SIZE = 32;
	private static final int DATA_OFFSET = HEADER_SIZE + BLOCK_SIZE;

	/// The first ciphertext block in the native format acts as the IV.
	/// We can generate it directly instead of encrypting a random block.
	public static @Nullable byte[] encrypt(
			@Nullable byte[] value,
			byte[] key,
			byte[] macKey,
			int keyVersion
	) throws GeneralSecurityException {
		if ( value == null ) {
			return null;
		}
		final var iv = new byte[BLOCK_SIZE];
		RANDOM.nextBytes( iv );
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init( Cipher.ENCRYPT_MODE, new SecretKeySpec( key, "AES" ), new IvParameterSpec( iv ) );
		final var result = new byte[DATA_OFFSET + cipher.getOutputSize( value.length ) + TAG_SIZE];
		result[0] = FORMAT_VERSION;
		result[1] = (byte) keyVersion;
		System.arraycopy( iv, 0, result, HEADER_SIZE, BLOCK_SIZE );
		final int length = DATA_OFFSET + cipher.doFinal( value, 0, value.length, result, DATA_OFFSET );
		final var mac = mac( macKey );
		mac.update( result, 0, length );
		mac.doFinal( result, length );
		return result;
	}

	public static @Nullable byte[] decrypt(
			@Nullable byte[] stored,
			byte[] key,
			byte[] macKey,
			int keyVersion
	) throws GeneralSecurityException {
		if ( stored == null ) {
			return null;
		}
		final int length = stored.length - TAG_SIZE;
		if ( length < DATA_OFFSET + BLOCK_SIZE || stored[0] != FORMAT_VERSION || stored[1] != (byte) keyVersion ) {
			throw new GeneralSecurityException( "Invalid encrypted value" );
		}
		final var mac = mac( macKey );
		mac.update( stored, 0, length );
		if ( !MessageDigest.isEqual( mac.doFinal(), Arrays.copyOfRange( stored, length, stored.length ) ) ) {
			throw new GeneralSecurityException( "Invalid encrypted value" );
		}
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init(
				Cipher.DECRYPT_MODE,
				new SecretKeySpec( key, "AES" ),
				new IvParameterSpec( stored, HEADER_SIZE, BLOCK_SIZE )
		);
		return cipher.doFinal( stored, DATA_OFFSET, length - DATA_OFFSET );
	}

	public static @Nullable byte[] hmac(@Nullable byte[] value, byte[] key) throws GeneralSecurityException {
		return value == null ? null : mac( key ).doFinal( value );
	}

	private static Mac mac(byte[] key) throws GeneralSecurityException {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
		return mac;
	}
}
