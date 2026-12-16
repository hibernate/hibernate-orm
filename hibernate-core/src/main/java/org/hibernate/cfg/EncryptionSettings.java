package org.hibernate.cfg;

import org.hibernate.Incubating;
import org.hibernate.encryption.spi.KeyManagementService;

/**
 * Settings related to encryption of
 * {@link org.hibernate.annotations.Encrypted} attributes.
 *
 * @since 8.1
 *
 * @author Gavin King
 */
@Incubating(since = "8.1")
public interface EncryptionSettings {

	/**
	 * Where Hibernate encrypts and decrypts {@code Encrypted} attributes and
	 * computes blind indexes.
	 * <ul>
	 * <li>For the default setting, {@code database}, encryption is performed
	 *     on the database server, allowing encrypted columns to be queried
	 *     as normal using HQL or criteria queries, but risking exposure of
	 *     derived keys and plaintext values when statement logging is
	 *     enabled on the database server.
	 * <li>For {@code jvm}, encryption is performed in Java, but use of
	 *     encrypted attributes in queries is limited, and re-encryption
	 *     during key rotation is much more expensive.
	 * </ul>
	 * For a given database, the stored encrypted format is identical for
	 * both settings, allowing interoperation or migration between the two
	 * options.
	 *
	 * @see org.hibernate.annotations.Encrypted
	 */
	String ENCRYPTION_EXECUTION = "hibernate.encryption.execution";

	/**
	 * A Base64-encoded, randomly generated 32-byte master key from which
	 * Hibernate derives keys for encryption, authentication, and blind
	 * indexes. This is a secret, not a human-chosen password. Supply it
	 * from a secret store and retain it for as long as the encrypted data
	 * must remain readable.
	 * <p>
	 * To rotate this key, first {@linkplain org.hibernate.relational.SchemaManager#beginKeyRotation()
	 * prepare the schema}, then supply {@link #ENCRYPTION_NEXT_KEY} as well.
	 * See {@link org.hibernate.relational.SchemaManager#executeKeyRotation()}.
	 * <p>
	 * An alternative to {@link #ENCRYPTION_KEY_STORE}.
	 * Ignored if {@link #ENCRYPTION_KEY_MANAGEMENT_SERVICE} is specified.
	 */
	String ENCRYPTION_KEY = "hibernate.encryption.key";

	/**
	 * New Base64-encoded master key to use after key rotation.
	 */
	String ENCRYPTION_NEXT_KEY = "hibernate.encryption.next_key";

	/**
	 * The fixed key store alias of the new master key to use after
	 * key rotation. For an alias containing {@code {tenant}}, use
	 * {@link #ENCRYPTION_NEXT_TENANT_KEY_ALIAS}.
	 */
	String ENCRYPTION_NEXT_KEY_ALIAS = "hibernate.encryption.next_key_alias";

	/**
	 * The key store alias pattern for the new master key to use for
	 * tenant-specific data after key rotation. Hibernate replaces the
	 * optional placeholder {@code {tenant}} with the tenant identifier.
	 * <p>
	 * Defaults to {@value #ENCRYPTION_NEXT_KEY_ALIAS}.
	 */
	String ENCRYPTION_NEXT_TENANT_KEY_ALIAS = "hibernate.encryption.next_tenant_key_alias";

	/**
	 * Version of the current key, from 1 to 255. Defaults to 1.
	 * The next version is one greater, wrapping from 255 to 1.
	 * Ignored when a custom {@link KeyManagementService} supplies
	 * the versions via {@link KeyManagementService#getCurrentVersion()}
	 * and {@link KeyManagementService#getNextVersion()}.
	 */
	String ENCRYPTION_KEY_VERSION = "hibernate.encryption.key_version";

	/**
	 * The path to a Java {@link java.security.KeyStore} file or an
	 * instance of {@link java.security.KeyStore.Builder}. For a file,
	 * specify {@link #ENCRYPTION_KEY_STORE_PASSWORD}. The JDK detects
	 * the file format. A builder supplies its own protection parameters.
	 * <p>
	 * Specify at least one of {@link #ENCRYPTION_KEY_ALIAS} and
	 * {@link #ENCRYPTION_TENANT_KEY_ALIAS}.
	 */
	String ENCRYPTION_KEY_STORE = "hibernate.encryption.key_store";

	/**
	 * The password used to open the {@linkplain #ENCRYPTION_KEY_STORE
	 * key store} and recover the secret key. Supply a string or a
	 * {@code char[]} at bootstrap. Ignored when {@value #ENCRYPTION_KEY_STORE}
	 * is a {@link java.security.KeyStore.Builder}.
	 */
	String ENCRYPTION_KEY_STORE_PASSWORD = "hibernate.encryption.key_store_password";

	/**
	 * The fixed alias of a {@link java.security.KeyStore.SecretKeyEntry}
	 * holding an extractable 32-byte master key in the
	 * {@link #ENCRYPTION_KEY_STORE}.
	 * <p>
	 * Required for shared encrypted data. Otherwise, this setting is
	 * optional when {@link #ENCRYPTION_TENANT_KEY_ALIAS} is specified.
	 * For an alias containing {@code {tenant}}, use
	 * {@link #ENCRYPTION_TENANT_KEY_ALIAS}.
	 */
	String ENCRYPTION_KEY_ALIAS = "hibernate.encryption.key_alias";

	/**
	 * The key store alias pattern for the current master key for
	 * tenant-specific data. Hibernate replaces the optional placeholder
	 * {@code {tenant}} with the tenant identifier.
	 * <p>
	 * Defaults to {@value #ENCRYPTION_KEY_ALIAS}. This setting alone
	 * suffices when all encrypted attributes are tenant-specific.
	 */
	String ENCRYPTION_TENANT_KEY_ALIAS = "hibernate.encryption.tenant_key_alias";

	/**
	 * A {@link KeyManagementService} supplying the master key,
	 * specified as an instance, a {@link Class}, or the name of a class.
	 * <p>
	 * Takes precedence over {@link #ENCRYPTION_KEY} and {@link #ENCRYPTION_KEY_STORE}.
	 */
	String ENCRYPTION_KEY_MANAGEMENT_SERVICE = "hibernate.encryption.key_management_service";
}
