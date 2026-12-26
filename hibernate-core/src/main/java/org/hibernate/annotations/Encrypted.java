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
 * {@link String} or {@code byte[]} is encrypted using AES-256-CBC
 * with a random IV and an HMAC-SHA256 tag authenticating the format
 * version, key version, IV, and ciphertext. The database column
 * mapped by the persistent attribute contains binary ciphertext,
 * while the Java attribute itself holds decrypted plaintext. The
 * ciphertext format is stronger than AES-256-GCM, at the cost of
 * additional storage overhead.
 * <p>
 * Encryption protects confidentiality and detects tampering. Reading
 * a modified ciphertext, or a ciphertext encrypted with a different
 * key or context, fails with an error. However, copying ciphertext
 * between rows or columns sharing a key and context is not detected.
 * The context depends, by default, on the mapped table and column
 * names, and, when multi-tenancy is in use, on the tenant identifier.
 * Encryption is preserved when data is replicated in an
 * {@linkplain Audited audit log} or {@linkplain Temporal.HistoryTable
 * history table}.
 * <p>
 * Hibernate encrypts the value in Java before binding it to a JDBC
 * statement or storing it in the second-level cache or query result
 * cache. A cache hit authenticates and decrypts the value. Natural-id
 * cache keys and query cache keys use blind indexes for comparisons
 * with encrypted attributes. The persistence context and the Java
 * object itself hold plaintext.
 * <p>
 * A randomly generated 256-bit master key must be supplied by the
 * application program via:
 * <ul>
 * <li>a Base64-encoded string specified via
 *     {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY},
 * <li>a Java {@link java.security.KeyStore} specified via
 *     {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_STORE},
 *     or
 * <li>a custom
 *     {@linkplain org.hibernate.encryption.spi.KeyManager key manager}.
 * </ul>
 * <p>
 * In a {@linkplain org.hibernate.cfg.MultiTenancySettings multi-tenant}
 * database, each tenant can have its own master key. The master key or
 * keys should always be stored in a {@link java.security.KeyStore} or
 * in an external secret manager; master keys should never be kept in
 * Java code, nor in {@code persistence.xml}. A master key is never
 * exposed to the database server.
 * <p>
 * Hibernate derives separate keys for encryption, authentication, and
 * blind indexing for each {@linkplain #context encryption context}.
 * The derived keys never leave the JVM. In particular, they are never
 * exposed to the database server.
 * <ul>
 * <li>With a separate database or schema per tenant, Hibernate derives
 *     distinct keys for each tenant.
 * <li>With discriminator-based multitenancy, distinct tenant keys are
 *     used only for entities with a {@link TenantId} attribute.
 * </ul>
 * <p>
 * An {@code Encrypted} field can occur in a {@code =}, {@code <>},
 * {@code in}, or {@code is distinct from} comparison predicate of a
 * query only if its table is augmented with a {@linkplain #indexColumn
 * blind index}. The encrypted field can never occur in any other sort
 * of comparison. Furthermore, bulk operations cannot assign to an
 * encrypted field. An index on a ciphertext column is not useful, so
 * indexes and unique constraints are placed on the blind index column.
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
	 * A column holding the <em>blind index</em> of the attribute,
	 * an HMAC-SHA256 hash of the value with a key derived for the
	 * {@link #context}. The blind index is used in {@code =},
	 * {@code <>}, {@code in}, and {@code is distinct from} operator
	 * expressions.
	 * <p>
	 * When an {@code indexColumn} is not explicitly specified, there
	 * is no blind index, and the encrypted field cannot be used in
	 * query comparison expressions.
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
