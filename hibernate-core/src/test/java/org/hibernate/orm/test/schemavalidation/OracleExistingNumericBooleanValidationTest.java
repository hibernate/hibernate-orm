package org.hibernate.orm.test.schemavalidation;

import org.hibernate.boot.MetadataSources;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.tool.hbm2ddl.SchemaValidator;

import org.hibernate.testing.jdbc.JdbcUtils;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-19135")
@RequiresDialect(value = OracleDialect.class, majorVersion = 23)
class OracleExistingNumericBooleanValidationTest {
	@Test
	void validatesExistingNumericBooleanColumn() {
		try (var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.disableAutoClose()
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "validate" )
				.applySetting( MappingSettings.PREFERRED_BOOLEAN_JDBC_TYPE, "BOOLEAN" )
				.build()) {
			JdbcUtils.withConnection( registry, connection -> {
				try (var statement = connection.createStatement()) {
					statement.execute( "DROP TABLE IF EXISTS hhh19135_legacy_boolean" );
					statement.execute( "CREATE TABLE hhh19135_legacy_boolean (id NUMBER(10,0) NOT NULL PRIMARY KEY, active NUMBER(1,0) NOT NULL)" );
				}
			} );
			try {
				final var metadata = new MetadataSources( registry ).addAnnotatedClass( LegacyBoolean.class ).buildMetadata();
				new SchemaValidator().validate( metadata );
				try (var factory = metadata.buildSessionFactory()) {
					factory.inTransaction( session -> {
						session.persist( new LegacyBoolean( 1, true ) );
						session.persist( new LegacyBoolean( 2, false ) );
					} );
					factory.inTransaction( session -> {
						assertTrue( session.find( LegacyBoolean.class, 1 ).active );
						assertFalse( session.find( LegacyBoolean.class, 2 ).active );
					} );
				}
			}
			finally {
				JdbcUtils.withConnection( registry, connection -> {
					try (var statement = connection.createStatement()) {
						statement.execute( "DROP TABLE hhh19135_legacy_boolean" );
					}
				} );
			}
		}
	}

	@Entity(name = "LegacyBoolean")
	@Table(name = "hhh19135_legacy_boolean")
	static class LegacyBoolean {
		@Id
		Integer id;
		@Column(nullable = false)
		boolean active;

		LegacyBoolean() {
		}

		LegacyBoolean(Integer id, boolean active) {
			this.id = id;
			this.active = active;
		}
	}
}
