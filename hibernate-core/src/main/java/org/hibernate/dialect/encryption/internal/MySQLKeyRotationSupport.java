package org.hibernate.dialect.encryption.internal;

import org.hibernate.dialect.encryption.spi.KeyRotationSupport;

public final class MySQLKeyRotationSupport implements KeyRotationSupport {
	public static final MySQLKeyRotationSupport INSTANCE = new MySQLKeyRotationSupport();

	private MySQLKeyRotationSupport() {
	}

	@Override
	public String headerMatches(String column, String headerHex, boolean lob) {
		return "left(" + column + ",2)=unhex('" + headerHex + "')";
	}

	@Override
	public String keyRotationUpdate(KeyRotationBatch batch) {
		return batch.update() + batch.where() + batch.seek() + batch.orderBy() + " limit " + batch.size();
	}
}
