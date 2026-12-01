package org.hibernate.orm.test.mapping.basic;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Nationalized;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl;
import org.hibernate.type.BasicType;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.cfg.JdbcSettings.ALLOW_METADATA_ON_BOOT;
import static org.hibernate.cfg.JdbcSettings.CONNECTION_PROVIDER;
import static org.hibernate.cfg.JdbcSettings.DIALECT;
import static org.hibernate.cfg.MappingSettings.USE_NATIONALIZED_CHARACTER_DATA;
import static org.hibernate.type.SqlTypes.JSON;
import static org.hibernate.type.SqlTypes.LONG32NVARCHAR;
import static org.hibernate.type.SqlTypes.NVARCHAR;
import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey("HHH-20092")
class SQLServerJsonMappingTest {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void testMapping(boolean nationalized) {
		try (var registry = new StandardServiceRegistryBuilder()
				.applySetting( DIALECT, "org.hibernate.dialect.SQLServerDialect" )
				.applySetting( ALLOW_METADATA_ON_BOOT, false )
				.applySetting( CONNECTION_PROVIDER, UserSuppliedConnectionProviderImpl.class )
				.applySetting( USE_NATIONALIZED_CHARACTER_DATA, nationalized )
				.build()) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( JsonEntity.class )
					.buildMetadata();
			final var entity = metadata.getEntityBinding( JsonEntity.class.getName() );
			for ( String attributeName : new String[] { "jsonData", "nationalizedJsonData" } ) {
				final var type = (BasicType<?>) entity.getProperty( attributeName ).getType();
				assertEquals( NVARCHAR, type.getJdbcType().getJdbcTypeCode(), attributeName );
				assertEquals( LONG32NVARCHAR, type.getJdbcType().getDdlTypeCode(), attributeName );
			}
		}
	}

	@Entity(name = "JsonEntity")
	static class JsonEntity {
		@Id
		Integer id;

		@JdbcTypeCode(JSON)
		String jsonData;

		@JdbcTypeCode(JSON)
		@Nationalized
		String nationalizedJsonData;
	}
}
