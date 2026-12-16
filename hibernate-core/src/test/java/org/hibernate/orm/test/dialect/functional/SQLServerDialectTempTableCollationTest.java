/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.dialect.functional;

import java.sql.SQLException;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;

import org.hibernate.boot.MetadataSources;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Environment;
import org.hibernate.dialect.SQLServerDialect;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.transaction.TransactionUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Uses its own database, because the collation of a database can only be changed
 * while nothing else is connected to it. The database of the other tests is shared.
 *
 * @author Nathan Xu
 */
@RequiresDialect( SQLServerDialect.class )
@JiraKey( value = "HHH-3326" )
@ServiceRegistry
public class SQLServerDialectTempTableCollationTest {

	private static final String DATABASE_NAME = "hibernate_orm_test_temp_table";
	private static final String DATABASE_COLLATION = "SQL_Latin1_General_CP437_BIN";

	@BeforeEach
	void createDatabase(ServiceRegistryScope scope) throws SQLException {
		executeInAutoCommit(
				scope,
				"DROP DATABASE IF EXISTS " + DATABASE_NAME,
				"CREATE DATABASE " + DATABASE_NAME + " COLLATE " + DATABASE_COLLATION
		);
	}

	@AfterEach
	void dropDatabase(ServiceRegistryScope scope) throws SQLException {
		executeInAutoCommit( scope, "DROP DATABASE IF EXISTS " + DATABASE_NAME );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21473" )
	public void testTemporaryTableCreateWithoutCollationConflict() {
		final String url = ( (String) Environment.getProperties().get( AvailableSettings.URL ) )
				.replaceAll( "(?i);databaseName=[^;]*", "" ) + ";databaseName=" + DATABASE_NAME;
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.URL, url )
				// Do not use the shared connection pool, which is connected to the shared database
				.applySetting( AvailableSettings.CONNECTION_PROVIDER, "" )
				.applySetting( AvailableSettings.KEYWORD_AUTO_QUOTING_ENABLED, true )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create" )
				.build();
				var sessionFactory = new MetadataSources( registry )
						.addAnnotatedClasses( Human.class, Woman.class )
						.buildMetadata()
						.buildSessionFactory() ) {
			sessionFactory.inTransaction( session -> {
				// Temporary tables get the collation of tempdb by default, so there is only
				// something to test when it differs from the collation of the database
				assertNotEquals(
						DATABASE_COLLATION,
						session.createNativeQuery(
								"select convert(varchar(256), databasepropertyex('tempdb','collation'))",
								String.class
						).getSingleResult()
				);

				// without fixing "HHH-3326", the following exception will be thrown:
				// Cannot resolve the collation conflict between "SQL_Latin1_General_CP1_CI_AS" and "SQL_Latin1_General_CP437_BIN" in the equal to operation.
				session.createMutationQuery( "update Woman w set w.description = :description where w.age > :age" )
						.setParameter( "description", "your are old" )
						.setParameter( "age", 30 )
						.executeUpdate();
			} );
		}
	}

	private static void executeInAutoCommit(ServiceRegistryScope scope, String... statements) throws SQLException {
		TransactionUtil.doWithJDBC( scope.getRegistry(), connection -> {
			final boolean autoCommit = connection.getAutoCommit();
			connection.setAutoCommit( true );
			try ( var statement = connection.createStatement() ) {
				for ( String sql : statements ) {
					statement.execute( sql );
				}
			}
			finally {
				connection.setAutoCommit( autoCommit );
			}
		} );
	}

	@Entity(name = "Human")
	@Table(name = "Human")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static abstract class Human {
		@Id
		String id;

		int age;
	}

	@Entity(name = "Woman")
	@Table(name = "Woman")
	public static class Woman extends Human {
		String description;
	}
}
