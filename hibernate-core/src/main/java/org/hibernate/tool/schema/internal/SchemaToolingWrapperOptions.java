package org.hibernate.tool.schema.internal;

import java.time.ZoneId;
import java.util.Map;
import java.util.TimeZone;

import org.hibernate.boot.model.relational.Database;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.util.config.ConfigurationHelper;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.format.FormatMapper;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.cfg.JdbcSettings.JDBC_TIME_ZONE;
import static org.hibernate.cfg.MappingSettings.PREFER_LOCALE_LANGUAGE_TAG;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/// Options for binding basic values using the boot model.
record SchemaToolingWrapperOptions(Database database, Map<String, Object> settings) implements WrapperOptions {
	@Override
	public Dialect getDialect() {
		return database.getDialect();
	}

	@Override
	public TypeConfiguration getTypeConfiguration() {
		return database.getTypeConfiguration();
	}

	@Override
	public int getPreferredSqlTypeCodeForBoolean() {
		return ConfigurationHelper.getPreferredSqlTypeCodeForBoolean( database.getServiceRegistry() );
	}

	@Override
	public boolean useLanguageTagForLocale() {
		return getBoolean( PREFER_LOCALE_LANGUAGE_TAG, settings, false );
	}

	@Override
	public TimeZone getJdbcTimeZone() {
		final var zone = settings.get( JDBC_TIME_ZONE );
		return zone instanceof TimeZone timeZone ? timeZone
				: zone instanceof ZoneId id ? TimeZone.getTimeZone( id )
				: zone instanceof String name ? TimeZone.getTimeZone( ZoneId.of( name ) )
				: null;
	}

	@Override
	public SharedSessionContractImplementor getSession() {
		throw new UnsupportedOperationException( "Schema management has no session" );
	}

	@Override
	public FormatMapper getXmlFormatMapper() {
		throw new UnsupportedOperationException( "XML tenant identifiers are not supported" );
	}

	@Override
	public FormatMapper getJsonFormatMapper() {
		throw new UnsupportedOperationException( "JSON tenant identifiers are not supported" );
	}
}
