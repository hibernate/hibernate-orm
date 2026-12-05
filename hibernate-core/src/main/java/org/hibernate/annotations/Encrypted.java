package org.hibernate.annotations;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import org.hibernate.Incubating;
import org.hibernate.binder.internal.EncryptedBinder;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Encrypts a basic {@link String} or {@code byte[]} attribute using database
 * functions. The column contains binary ciphertext; Hibernate expressions
 * referring to the attribute operate on plaintext.
 * <p>
 * Requires {@link org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY}, a
 * Base64-encoded, randomly generated 256-bit key, or an
 * {@link org.hibernate.encryption.spi.EncryptionKeyProvider} supplying
 * the key. Keys are JDBC parameters, never SQL literals. Changing the key does
 * not migrate existing data.
 * <p>
 * Supported by PostgreSQL with {@code pgcrypto}, MySQL, MariaDB 11.2+,
 * Oracle, and SQL Server 2017+. MySQL, MariaDB, and Oracle use AES-256-CBC
 * with an HMAC-SHA256 of the value, so reading a modified ciphertext, or a
 * ciphertext encrypted with a different key, fails with an error, as it does
 * with PostgreSQL. Ciphertext is not bound to its row or column, so copying a
 * ciphertext from one encrypted column or row to another is not detected. MySQL
 * connections must use {@code block_encryption_mode='aes-256-cbc'}. SQL Server
 * limits the size of the encrypted value to 8000 bytes.
 * <p>
 * Oracle requires permission to execute {@code SYS.DBMS_CRYPTO}, but no custom
 * database functions or packages. Ciphertext is stored in {@code RAW(2000)},
 * or {@code RAW(32767)} when {@code MAX_STRING_SIZE=EXTENDED}. The maximum
 * plaintext size is respectively 1951 or 32703 bytes (UTF-8 bytes for strings),
 * allowing for a random prefix, the MAC, and padding. Empty values become null
 * on Oracle.
 * <p>
 * Encryption applies to database storage, not to entity state, caches,
 * application logs, or native SQL. Transport encryption is still necessary.
 * Encrypted attributes must not be identifiers or versions, and may be unique
 * or natural ids only if they have an {@linkplain #indexColumn index column}.
 *
 * @since 8.1
 */
@Incubating(since = "8.1")
@AttributeBinderType(binder = EncryptedBinder.class)
@Target({ FIELD, METHOD })
@Retention(RUNTIME)
public @interface Encrypted {
	/**
	 * The name of a column holding a <em>blind index</em> of the attribute,
	 * an HMAC-SHA256 of the value with a key derived for the column holding the
	 * ciphertext. If specified, the attribute may be compared for equality
	 * without decrypting every row: an equality or {@code in} predicate compares
	 * the blind index instead of the decrypted value, and so may use a database
	 * index.
	 * <p>
	 * The blind index reveals which rows hold equal values, and how often each
	 * value occurs, to anyone who can read the table, and should therefore be
	 * used only for attributes whose values are mostly distinct, such as
	 * identifiers or email addresses. Comparison is exact: the database collation
	 * does not apply. An attribute with a blind index may be
	 * {@linkplain jakarta.persistence.Column#unique unique} or a
	 * {@linkplain NaturalId natural id}, in which case the unique constraint
	 * applies to the blind index.
	 */
	String indexColumn() default "";
}
