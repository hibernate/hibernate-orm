package org.hibernate.orm.test.procedure;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.SecondaryTable;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@RequiresDialect(OracleDialect.class)
@ServiceRegistry(settings = @Setting(name = MappingSettings.PREFERRED_BOOLEAN_JDBC_TYPE, value = "BIT"))
@DomainModel(annotatedClasses = OracleBooleanParameterTest.Account.class)
@SessionFactory
class OracleBooleanParameterTest {
	@Entity(name = "Account")
	@SecondaryTable(name = "AccountDetails")
	@FilterDef(name = "activeAccounts", parameters = @ParamDef(name = "active", type = Boolean.class))
	@Filter(name = "activeAccounts", condition = "active = :active")
	static class Account {
		@Id
		long id = 1L;
		boolean active = true;
		@Column(table = "AccountDetails")
		String description = "old";
	}

	@BeforeAll
	static void createProcedure(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Account() ) );
		scope.inSession( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute( """
						create procedure hhh21514_bool(p in boolean, answer out number) as
						begin
							answer := case when p then 1 else 0 end;
						end;""" );
			}
		} ) );
	}

	@AfterAll
	static void dropProcedure(SessionFactoryScope scope) {
		scope.dropData();
		scope.inSession( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute( "drop procedure hhh21514_bool" );
			}
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	void cursorParameters(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "activeAccounts" ).setParameter( "active", true );
			final var count = session.createMutationQuery( "update Account set description = 'changed' where active = :flag" )
					.setParameter( "flag", true )
					.executeUpdate();
			assertEquals( 1, count );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	void booleanArgument(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var query = session.createStoredProcedureQuery( "hhh21514_bool" );
			query.registerStoredProcedureParameter( 1, Boolean.class, ParameterMode.IN );
			query.registerStoredProcedureParameter( 2, Integer.class, ParameterMode.OUT );
			query.setParameter( 1, true );
			query.execute();
			assertEquals( 1, query.getOutputParameterValue( 2 ) );
		} );
	}
}
