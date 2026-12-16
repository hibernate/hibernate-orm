package org.hibernate.dialect.encryption.internal;

import org.hibernate.dialect.encryption.spi.KeyRotationSupport;

public class PostgreSQLKeyRotationSupport implements KeyRotationSupport {
	public static final PostgreSQLKeyRotationSupport INSTANCE = new PostgreSQLKeyRotationSupport();

	protected PostgreSQLKeyRotationSupport() {
	}

	@Override
	public String headerMatches(String column, String headerHex, boolean lob) {
		return "substr(" + column + ",1,2)=decode('" + headerHex + "','hex')";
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
