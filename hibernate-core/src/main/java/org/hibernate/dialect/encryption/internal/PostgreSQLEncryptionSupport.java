package org.hibernate.dialect.encryption.internal;

import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.header;

public class PostgreSQLEncryptionSupport implements EncryptionSupport {
	public static final PostgreSQLEncryptionSupport INSTANCE = new PostgreSQLEncryptionSupport();

	protected PostgreSQLEncryptionSupport() {
	}

	@Override
	public String headerMatches(String column, int keyVersion) {
		return "substr(" + column + ",1,2)=decode('" + header( keyVersion ) + "','hex')";
	}

	@Override
	public String keyRotationTableQuery() {
		return "select to_regclass(?) is not null";
	}

	@Override
	public String keyRotationLockQuery(boolean release) {
		// A transaction holding a row lock can itself prevent CREATE
		// INDEX CONCURRENTLY from finishing its wait for old snapshots.
		return "select pg_advisory_" + ( release ? "unlock" : "lock" )
				+ "(cast(to_regclass(?) as oid)::bigint)";
	}
}
