package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.SQLServerCiphertextFormat;
import org.hibernate.jdbc.Work;

import static java.util.stream.Collectors.joining;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.BASE64_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_OUTER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_OUTER_KEY;

/// Encryption using SQL Server ENCRYPTBYPASSPHRASE and DECRYPTBYPASSPHRASE.
public final class SQLServerEncryptionSupport extends AbstractEncryptionSupport {
	public static final SQLServerEncryptionSupport INSTANCE = new SQLServerEncryptionSupport();

	private SQLServerEncryptionSupport() {
	}

	@Override
	public Work getConnectionCheck() {
		return SQLServerEncryptionSupport::checkConnection;
	}

	@Override
	public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
		// NEWID prevents SQL Server from evaluating encryption of a constant
		// just once for a whole bulk statement. CRYPT_GEN_RANDOM supplies the
		// prefix; the GUID is only an additional seed, not an encryption key.
		final var body = "cast(" + header( keyVersion, "0x", "" ) + " as varbinary(max))+c_";
		return "(select " + body + "+" + mac( body )
				+ " from (select encryptbypassphrase(cast(?2 as nvarchar(44)),"
				+ "crypt_gen_random(16,convert(varbinary(16),newid()))+" + value( binary )
				+ ") c_) cipher_)";
	}

	@Override
	public String decryptPattern(boolean binary) {
		final var mac = mac( "substring(?1,1,datalength(?1)-32)" );
		final var ciphertext = "case when " + mac + "=substring(?1,datalength(?1)-31,32)"
				+ " then substring(?1,3,datalength(?1)-34) else " + failurePattern( true ) + " end";
		return "convert(" + type( binary ) + ",substring(decryptbypassphrase("
				+ "cast(?2 as nvarchar(44))," + ciphertext + "),17,8000))";
	}

	@Override
	public @Nonnull String failurePattern(boolean binary) {
		// The failed conversion is an error naming the given text. Its type
		// must not change the type of the value.
		return "convert(" + type( binary ) + ",cast(concat('invalid ciphertext',left(?1,0)) as int))";
	}

	@Override
	public @Nonnull String headerMatchesPattern(int keyVersion) {
		return "substring(?1,1,2)=" + header( keyVersion, "0x", "" );
	}

	@Override
	public List<KeyMaterial> getKeyMaterial() {
		return List.of( BASE64_KEY, MAC_INNER_KEY, MAC_OUTER_KEY );
	}

	@Override
	public String indexPattern(boolean binary) {
		return hmac( value( binary ), "?2", "?3" );
	}

	@Override
	public List<KeyMaterial> getIndexKeyMaterial() {
		return List.of( INDEX_INNER_KEY, INDEX_OUTER_KEY );
	}

	@Override
	public CiphertextFormat getCiphertextFormat() {
		return SQLServerCiphertextFormat.INSTANCE;
	}

	@Override
	public String keyRotationAssignments(
			String column,
			@Nullable String indexColumn,
			KeyRotationExpressions expressions
	) {
		if ( indexColumn == null ) {
			return super.keyRotationAssignments( column, null, expressions );
		}
		// A plain CROSS APPLY is inlined, duplicating the decryption.
		// Aggregate a single value per target row to share the result.
		// Reuse the index column name so no key or tenant column is shadowed.
		final var alias = alias( expressions.qualifier(), "p_", "plain_" );
		final Supplier<String> plaintext = () -> alias + "." + indexColumn;
		return indexColumn + "=" + expressions.index( plaintext ) + "," + column + "=" + expressions.encrypt( plaintext )
				+ " from " + expressions.table() + " cross apply (select max(v_) as " + indexColumn
				+ " from (values (" + expressions.decrypt() + ")) d_(v_)) " + alias;
	}

	private static String alias(String target, String preferred, String alternate) {
		final var name = Identifier.isQuoted( target ) ? Identifier.unQuote( target ) : target;
		return name.equalsIgnoreCase( preferred ) ? alternate : preferred;
	}

	@Override
	public KeyRotationUpdate keyRotationUpdate(KeyRotationBatch batch) {
		// SQL Server does not support row constructors in an IN predicate.
		final var target = batch.qualifier();
		final var alias = alias( target, "batch_", "page_" );
		final var match = batch.keys().stream().map( key -> alias + "." + key + "=" + target + "." + key )
				.collect( joining( " and " ) );
		return new KeyRotationUpdate(
				batch.update() + batch.where() + " and exists (select 1 from (select top (" + batch.size()
						+ ") " + batch.columns() + " from " + batch.table() + batch.where() + batch.seek()
						+ batch.orderBy() + ") " + alias + " where " + match + ")",
				2
		);
	}

	private static @Nonnull String type(boolean binary) {
		return binary ? "varbinary(max)" : "nvarchar(max)";
	}

	private static String value(boolean binary) {
		return "convert(varbinary(max)," + (binary ? "?1" : "cast(?1 as nvarchar(max))") + ")";
	}

	// Include the full ciphertext even when adding the key pad exceeds 8000 bytes.
	private static String mac(String body) {
		return hmac( body, "cast(?3 as varbinary(max))", "cast(?4 as varbinary(max))" );
	}

	/// HMAC-SHA256 computed from padded keys, since SQL Server has no HMAC function
	private static String hmac(String value, String innerKey, String outerKey) {
		return "hashbytes('SHA2_256'," + outerKey + "+hashbytes('SHA2_256'," + innerKey + "+" + value + "))";
	}

	private static void checkConnection(Connection connection) throws SQLException {
		// The database option was added in SQL Server 2022. Earlier releases
		// may still collect runtime parameter values via trace flag 2446.
		final var configuration = settings( connection, """
				select name, cast(value as int) from sys.database_scoped_configurations
				where name = 'FORCE_SHOWPLAN_RUNTIME_PARAMETER_COLLECTION'
				union all select 'EngineEdition', cast(serverproperty('EngineEdition') as int)
				""" );
		final String option = "FORCE_SHOWPLAN_RUNTIME_PARAMETER_COLLECTION";
		if ( "1".equals( configuration.get( option ) ) ) {
			throw unsafe( option, option + "=OFF" );
		}
		// Azure SQL Database does not support DBCC TRACESTATUS.
		if ( !"5".equals( configuration.get( "EngineEdition" ) ) ) {
			// The first two columns are TraceFlag and Status.
			final var flags = settings( connection, "dbcc tracestatus (2446, -1) with no_infomsgs" );
			if ( "1".equals( flags.get( "2446" ) ) ) {
				throw new MappingException( "@Encrypted requires SQL Server trace flag 2446 to be disabled" );
			}
		}
	}
}
