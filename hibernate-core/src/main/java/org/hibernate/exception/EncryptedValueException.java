package org.hibernate.exception;

import org.hibernate.HibernateException;
import org.hibernate.annotations.Encrypted;

/// Indicates that the stored value of an [Encrypted] attribute is malformed
/// or could not be authenticated or decrypted. This may indicate tampering,
/// or use of an incorrect encryption key or context.
///
/// @since 8.1
public class EncryptedValueException extends HibernateException {
	/// Constructs an exception with the given message.
	public EncryptedValueException(String message) {
		super( message );
	}

	/// Constructs an exception with the given message and underlying cause.
	public EncryptedValueException(String message, Throwable cause) {
		super( message, cause );
	}
}
