package org.hibernate.orm.test.sql;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.sql.Template;
import org.hibernate.type.spi.TypeConfiguration;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey( "HHH-21107" )
class OracleFormulaTemplateTest {
	@Test
	void preservesParameterlessSystimestamp() {
		assertTemplate( "(SELECT SYSTIMESTAMP FROM DUAL)", "(SELECT SYSTIMESTAMP FROM DUAL)" );
		assertTemplate( "(select systimestamp from dual)", "(select systimestamp from dual)" );
	}

	@Test
	void preservesColumnQualificationAndFunctionCalls() {
		assertTemplate( "my_timestamp", "{@}.my_timestamp" );
		final String quoted = new OracleDialect().quote( "`SYSTIMESTAMP`" );
		assertTemplate( quoted, "{@}." + quoted );
		assertTemplate( "t.systimestamp", "t.systimestamp" );
		assertTemplate( "SYSTIMESTAMP(6)", "SYSTIMESTAMP(6)" );
		assertTemplate( "upper(name)", "upper({@}.name)" );
	}

	private static void assertTemplate(String sql, String expected) {
		assertEquals( expected, Template.renderWhereStringTemplate( sql, new OracleDialect(), new TypeConfiguration() ) );
	}
}
