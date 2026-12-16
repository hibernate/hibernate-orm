package org.hibernate.dialect.encryption.internal;

import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.header;

public final class MySQLEncryptionSupport implements EncryptionSupport {
	public static final MySQLEncryptionSupport INSTANCE = new MySQLEncryptionSupport();

	private MySQLEncryptionSupport() {
	}

	@Override
	public String headerMatches(String column, int keyVersion) {
		return "left(" + column + ",2)=unhex('" + header( keyVersion ) + "')";
	}

	@Override
	public String keyRotationUpdate(KeyRotationBatch batch) {
		return batch.update() + batch.where() + batch.seek() + batch.orderBy() + " limit " + batch.size();
	}
}
