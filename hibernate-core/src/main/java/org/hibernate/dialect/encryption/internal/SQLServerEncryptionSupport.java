package org.hibernate.dialect.encryption.internal;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static java.util.stream.Collectors.joining;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.header;

public final class SQLServerEncryptionSupport implements EncryptionSupport {
	public static final SQLServerEncryptionSupport INSTANCE = new SQLServerEncryptionSupport();

	private SQLServerEncryptionSupport() {
	}

	@Override
	public String headerMatches(String column, int keyVersion) {
		return "substring(" + column + ",1,2)=0x" + header( keyVersion );
	}

	private static String alias(String target, String preferred, String alternate) {
		final var name = Identifier.isQuoted( target ) ? Identifier.unQuote( target ) : target;
		return name.equalsIgnoreCase( preferred ) ? alternate : preferred;
	}

	@Override
	public String keyRotationUpdate(KeyRotationBatch batch) {
		// SQL Server does not support row constructors in an IN predicate.
		final var target = batch.qualifier();
		final var alias = alias( target, "batch_", "page_" );
		final var match = batch.keys().stream().map( key -> alias + "." + key + "=" + target + "." + key )
				.collect( joining( " and " ) );
		return batch.update() + batch.where() + " and exists (select 1 from (select top (" + batch.size()
				+ ") " + batch.columns() + " from " + batch.table() + batch.where() + batch.seek()
				+ batch.orderBy() + ") " + alias + " where " + match + ")";
	}
}
