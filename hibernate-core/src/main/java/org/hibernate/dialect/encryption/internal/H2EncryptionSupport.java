package org.hibernate.dialect.encryption.internal;

import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.header;

public final class H2EncryptionSupport implements EncryptionSupport {
	public static final H2EncryptionSupport INSTANCE = new H2EncryptionSupport();

	private H2EncryptionSupport() {
	}

	@Override
	public String headerMatches(String column, int keyVersion) {
		return "substring(" + column + ",1,2)=X'" + header( keyVersion ) + "'";
	}
}
