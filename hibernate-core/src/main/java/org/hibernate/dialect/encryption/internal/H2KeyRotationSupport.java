package org.hibernate.dialect.encryption.internal;

import org.hibernate.dialect.encryption.spi.KeyRotationSupport;

public final class H2KeyRotationSupport implements KeyRotationSupport {
	public static final H2KeyRotationSupport INSTANCE = new H2KeyRotationSupport();

	private H2KeyRotationSupport() {
	}

	@Override
	public String headerMatches(String column, String headerHex, boolean lob) {
		return "substring(" + column + ",1,2)=X'" + headerHex + "'";
	}
}
