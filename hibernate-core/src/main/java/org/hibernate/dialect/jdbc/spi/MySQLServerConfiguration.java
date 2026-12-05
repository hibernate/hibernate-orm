package org.hibernate.dialect.jdbc.spi;

import java.sql.SQLException;

import jakarta.annotation.Nullable;

import org.hibernate.SPI;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.internal.util.config.ConfigurationHelper;

import static org.hibernate.cfg.DialectSpecificSettings.MYSQL_BYTES_PER_CHARACTER;
import static org.hibernate.cfg.DialectSpecificSettings.MYSQL_NO_BACKSLASH_ESCAPES;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.SchemaToolingSettings.STORAGE_ENGINE;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;
import static org.hibernate.internal.util.config.ConfigurationHelper.getInt;

/**
 * Utility class that extract some initial configuration from the database
 * for {@link org.hibernate.dialect.MySQLDialect} and related dialects.
 *
 * @author Marco Belladelli
 */
@SPI
public class MySQLServerConfiguration {
	private final int bytesPerCharacter;
	private final boolean noBackslashEscapesEnabled;
	private final String storageEngine;
	private final @Nullable String blockEncryptionMode;

	public MySQLServerConfiguration(int bytesPerCharacter, boolean noBackslashEscapesEnabled, String storageEngine) {
		this( bytesPerCharacter, noBackslashEscapesEnabled, storageEngine, null );
	}

	public MySQLServerConfiguration(
			int bytesPerCharacter,
			boolean noBackslashEscapesEnabled,
			String storageEngine,
			@Nullable String blockEncryptionMode) {
		this.bytesPerCharacter = bytesPerCharacter;
		this.noBackslashEscapesEnabled = noBackslashEscapesEnabled;
		this.storageEngine = storageEngine;
		this.blockEncryptionMode = blockEncryptionMode;
	}

	public int getBytesPerCharacter() {
		return bytesPerCharacter;
	}

	public boolean isNoBackslashEscapesEnabled() {
		return noBackslashEscapesEnabled;
	}

	public String getConfiguredStorageEngine() {
		return storageEngine;
	}

	/**
	 * The {@code block_encryption_mode} of the connection used at startup,
	 * or {@code null} if no encryption key is configured or the mode could
	 * not be determined.
	 */
	public @Nullable String getBlockEncryptionMode() {
		return blockEncryptionMode;
	}

	static Integer getBytesPerCharacter(String characterSet) {
		final int collationIndex = characterSet.indexOf( '_' );
		// According to https://dev.mysql.com/doc/refman/8.0/en/charset-charsets.html
		return switch ( collationIndex == -1 ? characterSet : characterSet.substring( 0, collationIndex ) ) {
			case "utf16", "utf16le", "utf32", "utf8mb4", "gb18030" -> 4;
			case "utf8", "utf8mb3", "eucjpms", "ujis" -> 3;
			case "ucs2", "cp932", "big5", "euckr", "gb2312", "gbk", "sjis" -> 2;
			default -> 1;
		};
	}

	public static MySQLServerConfiguration fromDialectResolutionInfo(DialectResolutionInfo info) {
		Integer bytesPerCharacter = null;
		Boolean noBackslashEscapes = null;
		final var databaseMetaData = info.getDatabaseMetadata();
		if ( databaseMetaData != null ) {
			try ( var statement = databaseMetaData.getConnection().createStatement();
					var resultSet = statement.executeQuery( "SELECT @@character_set_database, @@sql_mode" ) ) {
				if ( resultSet.next() ) {
					final String characterSet = resultSet.getString( 1 );
					bytesPerCharacter = getBytesPerCharacter( characterSet );
					// NO_BACKSLASH_ESCAPES
					final String sqlMode = resultSet.getString( 2 );
					noBackslashEscapes = sqlMode.toLowerCase().contains( "no_backslash_escapes" );
				}
			}
			catch (SQLException ex) {
				// Ignore
			}
		}
		// Only @Encrypted depends on the mode. Use a separate query, since
		// older MariaDB versions do not have this variable.
		String blockEncryptionMode = null;
		if ( databaseMetaData != null && info.getConfigurationValues().containsKey( ENCRYPTION_KEY ) ) {
			try ( var statement = databaseMetaData.getConnection().createStatement();
					var resultSet = statement.executeQuery( "SELECT @@session.block_encryption_mode" ) ) {
				if ( resultSet.next() ) {
					blockEncryptionMode = resultSet.getString( 1 );
				}
			}
			catch (SQLException ex) {
				// Ignore
			}
		}
		// default to the dialect-specific configuration settings
		if ( bytesPerCharacter == null ) {
			bytesPerCharacter = getInt( MYSQL_BYTES_PER_CHARACTER, info.getConfigurationValues(), 4 );
		}
		if ( noBackslashEscapes == null ) {
			noBackslashEscapes = getBoolean( MYSQL_NO_BACKSLASH_ESCAPES, info.getConfigurationValues() );
		}

		return new MySQLServerConfiguration(
				bytesPerCharacter,
				noBackslashEscapes,
				ConfigurationHelper.getString( STORAGE_ENGINE, info.getConfigurationValues() ),
				blockEncryptionMode );
	}

}
