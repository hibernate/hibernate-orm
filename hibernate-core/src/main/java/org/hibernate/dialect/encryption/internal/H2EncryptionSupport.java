package org.hibernate.dialect.encryption.internal;

import java.util.List;
import java.util.Set;

import jakarta.annotation.Nonnull;

import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.ExportableProducer;
import org.hibernate.boot.model.relational.NamedAuxiliaryDatabaseObject;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.H2EncryptionFunctions;
import org.hibernate.dialect.encryption.StandardCiphertextFormat;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.internal.AbstractEncryptionSupport.header;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;

/// H2's built-in ENCRYPT only supports AES-128 without chaining. Instead,
/// register Java methods as SQL functions to implement the same format as
/// [PostgreSQLEncryptionSupport] using the JDK.
public final class H2EncryptionSupport implements EncryptionSupport, ExportableProducer {
	public static final H2EncryptionSupport INSTANCE = new H2EncryptionSupport();

	private H2EncryptionSupport() {
	}

	@Override
	public CiphertextFormat getCiphertextFormat() {
		return StandardCiphertextFormat.INSTANCE;
	}

	@Override
	public void registerExportables(Database database) {
		// The database collects one object per name, even for multiple encrypted attributes.
		for ( var method : List.of( "encrypt", "decrypt", "hmac" ) ) {
			final var name = "hibernate_" + method;
			database.addAuxiliaryDatabaseObject( new NamedAuxiliaryDatabaseObject(
					name,
					database.getDefaultNamespace(),
					"create alias if not exists " + name + " for '" + H2EncryptionFunctions.class.getName() + "." + method + "'",
					"drop alias if exists " + name,
					Set.of()
			) );
		}
	}

	@Override
	public List<KeyMaterial> getKeyMaterial() {
		return List.of( KEY, MAC_KEY );
	}

	private static String version(int keyVersion) {
		return keyVersion == 0 ? "?version" : Integer.toString( keyVersion );
	}

	@Override
	public String headerMatchesPattern(int keyVersion) {
		return "substring(?1,1,2)=" + header( keyVersion, "X'", "'" );
	}

	private static String bytes(boolean binary) {
		return binary ? "?1" : "stringtoutf8(?1)";
	}

	@Override
	public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
		return "hibernate_encrypt(" + bytes( binary ) + ",?2,?3," + version( keyVersion ) + ")";
	}

	@Override
	public String decryptPattern(boolean binary, int keyVersion) {
		final var value = "hibernate_decrypt(?1,?2,?3," + version( keyVersion ) + ")";
		return binary ? value : "utf8tostring(" + value + ")";
	}

	@Override
	public String indexPattern(boolean binary) {
		return "hibernate_hmac(" + bytes( binary ) + ",?2)";
	}
}
