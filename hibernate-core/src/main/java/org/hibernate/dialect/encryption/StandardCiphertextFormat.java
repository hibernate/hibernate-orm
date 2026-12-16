package org.hibernate.dialect.encryption;

import java.nio.charset.Charset;

import org.hibernate.Incubating;

import static java.nio.charset.StandardCharsets.UTF_8;

/// The common ciphertext format with UTF-8 character data.
///
/// @since 8.1
@Incubating(since = "8.1")
public final class StandardCiphertextFormat extends CiphertextFormat {
	public static final StandardCiphertextFormat INSTANCE = new StandardCiphertextFormat();

	private StandardCiphertextFormat() {
	}

	@Override
	public Charset charset() {
		return UTF_8;
	}
}
