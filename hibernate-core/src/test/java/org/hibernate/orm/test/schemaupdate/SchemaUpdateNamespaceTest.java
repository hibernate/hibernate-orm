package org.hibernate.orm.test.schemaupdate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.tool.hbm2ddl.SchemaValidator;
import org.hibernate.tool.schema.JdbcMetadataAccessStrategy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

@JiraKey("HHH-21462")
@RequiresDialect(H2Dialect.class)
class SchemaUpdateNamespaceTest {

	private static final String TABLE_NAME = "HHH21462_ITEM";
	private static final String OTHER_SCHEMA = "HHH21462_OTHER";

	@Test
	void validatesTableVisibleThroughSchemaSearchPath() throws SQLException {
		final String url = "jdbc:h2:mem:hhh21462_search_path";
		try ( Connection connection = DriverManager.getConnection( url, "sa", "" );
				Statement statement = connection.createStatement() ) {
			statement.execute( "create schema " + OTHER_SCHEMA );
			statement.execute( "create table " + OTHER_SCHEMA + "." + TABLE_NAME + " (id bigint not null primary key)" );
			statement.execute( "set schema_search_path PUBLIC, " + OTHER_SCHEMA );
			assertFalse( tableExists( connection, connection.getSchema() ) );
			try ( ResultSet rows = statement.executeQuery( "select id from " + TABLE_NAME ) ) {
				assertFalse( rows.next() );
			}

			try ( StandardServiceRegistry registry = ServiceRegistryUtil.serviceRegistryBuilder()
					.applySetting( AvailableSettings.URL, url )
					.applySetting( AvailableSettings.USER, "sa" )
					.applySetting( AvailableSettings.PASS, "" )
					.applySetting( AvailableSettings.JAKARTA_HBM2DDL_CONNECTION, connection )
					.applySetting( AvailableSettings.HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY,
							JdbcMetadataAccessStrategy.INDIVIDUALLY )
					.build() ) {
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( Item.class )
						.buildMetadata();
				new SchemaValidator().validate( metadata );
			}
		}
	}

	private boolean tableExists(Connection connection, String schema) throws SQLException {
		try ( ResultSet tables = connection.getMetaData().getTables( connection.getCatalog(), schema, TABLE_NAME, null ) ) {
			while ( tables.next() ) {
				if ( TABLE_NAME.equals( tables.getString( "TABLE_NAME" ) ) && schema.equals( tables.getString( "TABLE_SCHEM" ) ) ) {
					return true;
				}
			}
			return false;
		}
	}

	@Entity
	@Table(name = TABLE_NAME)
	static class Item {
		@Id
		Long id;
	}
}
