package org.hibernate.temporal.internal;

import org.hibernate.SharedSessionContract;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.type.StandardBasicTypes;

import java.time.Instant;

/**
 * Simple implementation that queries the database current timestamp.
 */
public class CurrentTimestampChangesetIdentifierSupplier implements ChangesetIdentifierSupplier<Instant> {
	@Override
	public Instant generateIdentifier(SharedSessionContract session) {
		final var implementor = (SharedSessionContractImplementor) session;
		final var dialect = implementor.getDialect();
		final var sql = "select " + dialect.getCurrentTemporalSupport().currentTimestampWithTimeZone()
				+ dialect.getSingleRowTableSupport().getSelectOnlyFromClause();
		final var instantType = implementor.getTypeConfiguration().getBasicTypeRegistry()
				.resolve( StandardBasicTypes.INSTANT );
		return session.doReturningWork( connection -> {
			try ( var statement = connection.prepareStatement( sql );
					var result = statement.executeQuery() ) {
				result.next();
				return instantType.getJdbcValueExtractor().extract( result, 1, implementor );
			}
		} );
	}
}
