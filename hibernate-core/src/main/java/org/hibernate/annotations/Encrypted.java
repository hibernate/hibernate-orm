package org.hibernate.annotations;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import org.hibernate.Incubating;
import org.hibernate.binder.internal.EncryptedBinder;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Specifies that the annotated persistent field or property of type
 * {@link String} or {@code byte[]} must be encrypted using AES-256
 * with a random IV and an HMAC-SHA256 tag authenticating the format
 * version, key version, and ciphertext.
 * <p>
 * Encryption protects confidentiality and detects tampering. Encryption
 * is preserved when data is replicated in an {@linkplain Audited audit log}
 * or {@linkplain Temporal.HistoryTable history table}. Reading a modified
 * ciphertext, or a ciphertext encrypted with a different key or context,
 * fails with an error. Copying ciphertext between rows or columns sharing
 * a key and context is not detected.
 * <p>
 * <p>
 * Two encryption modes are defined, and the encrypted data format is
 * compatible between the modes:
 * <ul>
 * <li>By default, encryption is performed on the database server using
 *     database-native functions. This allows encrypted columns to be
 *     queried normally using HQL or criteria queries, and allows for
 *     much more efficient re-encryption during key rotation, but risks
 *     exposure of derived keys and plaintext values via database
 *     statement logging. In this mode, it's very important to ensure
 *     that such logging is disabled by the database configuration.
 * <li>On the other hand, if
 *     {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_EXECUTION}
 *     is set to {@code jvm}, then derived keys and plaintext values never
 *     leave the JVM. In this mode, an {@code Encrypted} field can occur
 *     in a {@code =}, {@code <>}, {@code in} comparison predicate only
 *     if it has a {@linkplain #indexColumn blind index}, and cannot
 *     occur in any other sort of comparison. Furthermore, bulk operations
 *     cannot assign an encrypted field.
 * </ul>
 * <p>
 * A randomly generated 256-bit master key must be supplied by the
 * application program via:
 * <ul>
 * <li>a Base64-encoded string specified via
 *     {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY},
 * <li>a {@linkplain org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_STORE
 *     Java key store}, or
 * <li>a custom
 *     {@linkplain org.hibernate.encryption.spi.KeyManagementService
 *     key management service}.
 * </ul>
 * <p>
 * In a {@linkplain org.hibernate.cfg.MultiTenancySettings multi-tenant}
 * database, each tenant can have its own master key. The master key or
 * keys should always be stored in a {@link java.security.KeyStore} or
 * in an external secret manager; master keys should never be kept in
 * Java code, nor in {@code persistence.xml}. A master keys is never
 * exposed to the database server.
 * <p>
 * Hibernate derives separate keys for encryption, authentication, and
 * blind indexing for each {@linkplain #context encryption context}.
 * With a separate database or schema per tenant, Hibernate derives
 * distinct keys for each tenant. With discriminator-based multitenancy,
 * it does so for entities with a {@link TenantId} attribute. When
 * encryption is performed in Java, the derived keys never leave the
 * JVM; when encryption is performed on the database server, only
 * derived key material is passed to the database.
 * <p>
 * The database column mapped by the persistent attribute contains
 * binary ciphertext, but the Java attribute itself holds decrypted
 * plaintext. By default, the database encrypts and decrypts the
 * value, so the JDBC connection must use TLS. It's also important
 * to disable logging of bound SQL statement parameter values,
 * since logging can expose both plaintext values and derived keys.
 * When encryption is performed on the database server, Hibernate
 * validates that certain database logging settings known to be
 * unsafe are disabled at startup, but cannot detect every way that
 * parameter values might be recorded by the database server.
 * <p>
 * When encryption is performed on the database server:
 * <ul>
 * <li>A PostgreSQL server must have {@code pgcrypto} installed.
 *     Leave statement logging disabled, including logging on error,
 *     in execution plans, and by {@code pgAudit}, or set
 *     {@code log_parameter_max_length=0}.
 * <li>On MySQL, every JDBC connection must use
 *     {@code block_encryption_mode='aes-256-cbc'}.
 *     Leave general and slow query logging disabled. Use row-based
 *     binary logging without statement annotations. Leave auditing
 *     of application DML disabled.
 * <li>On Oracle, permission to execute {@code SYS.DBMS_CRYPTO} is
 *     required. Disable SQL tracing with binds and automatic cursor
 *     bind capture ({@code cursor_bind_capture_destination=off}).
 * <li>On SQL Server, leave
 *     {@code FORCE_SHOWPLAN_RUNTIME_PARAMETER_COLLECTION} and trace
 *     flag 2446 disabled.
 * <li>On CockroachDB, the license must permit use of {@code encrypt()}
 *     and {@code decrypt()}. Leave statement logging, slow query logging,
 *     failed query logging, and statement tracing disabled.
 * <li>On H2, schema export registers three Java aliases for encryption,
 *     decryption, and blind indexing. H2 must be able to load classes
 *     from Hibernate Core.
 * </ul>
 * When encryption is performed in Java, none of these settings is
 * required.
 * <p>
 * Some databases limit the length of an encrypted column:
 * <ul>
 * <li>On Oracle, ciphertext is stored as {@code RAW(2000)}, or
 *     {@code RAW(32767)} when {@code MAX_STRING_SIZE=EXTENDED},
 *     allowing a maximum UTF-8 plaintext length of 1935 or 32703
 *     bytes respectively, after accounting for both version bytes,
 *     random prefix, MAC, and padding.
 * <li>On SQL Server, ciphertext is stored as {@code varbinary(8000)},
 *     allowing a maximum plaintext length of 7911 bytes, where a
 *     string is encoded as UTF-16LE.
 * </ul>
 * <p>
 * Indexes on an encrypted column are not useful, since the column
 * must be decrypted before use in a comparison expression. Therefore,
 * the table may be augmented with a <em>blind index</em> by explicitly
 * specifying an {@link #indexColumn}.
 *
 * @since 8.1
 *
 * @author Gavin King
 */
@Incubating(since = "8.1")
@AttributeBinderType(binder = EncryptedBinder.class)
@Target({ FIELD, METHOD })
@Retention(RUNTIME)
public @interface Encrypted {
	/**
	 * A stable name used to derive keys for this attribute. By default,
	 * the context is the physical table name and column name separated
	 * by a period, for example, {@code customer.email}. Unquoted names
	 * are lowercased. A period or backslash within a name is escaped
	 * with a backslash. The catalog and schema are omitted.
	 * <p>
	 * An explicit context is used verbatim. When renaming a table or
	 * column, specify the previous context to keep existing ciphertext
	 * and blind indexes readable.
	 * <p>
	 * Attributes sharing a context and master key accept each other's
	 * ciphertext and reveal equal values via their blind indexes.
	 */
	String context() default "";

	/**
	 * A column holding the <em>blind index</em> of the attribute, an
	 * HMAC-SHA256 hash of the value with a key derived for the
	 * {@link #context}. The blind index is used in {@code =},
	 * {@code <>}, {@code in}, and {@code is distinct from} comparisons
	 * without the need to decrypt the ciphertext.
	 * <p>
	 * When an {@code indexColumn} is not explicitly specified, there
	 * is no blind index, and use of the ciphertext column in query
	 * comparison expressions requires decryption on the database.
	 * <p>
	 * An encrypted attribute with a blind index may be mapped as
	 * {@linkplain jakarta.persistence.Column#unique unique} or as a
	 * {@linkplain NaturalId natural id}, in which case the unique
	 * constraint applies to the blind index and not to the column
	 * holding the ciphertext. During online key rotation a unique
	 * blind index needs a temporary column and unique index. See
	 * {@link org.hibernate.relational.SchemaManager#beginKeyRotation()}.
	 * <p>
	 * A blind index reveals statistical correlations between values:
	 * which rows hold equal values, and how often each value occurs.
	 * It is relatively safe for attributes whose values are mostly
	 * distinct, such as identifiers or email addresses. It is unsafe
	 * for strings representing encoded values of enumerated types,
	 * for example, country codes or statuses.
	 */
	String indexColumn() default "";
}
