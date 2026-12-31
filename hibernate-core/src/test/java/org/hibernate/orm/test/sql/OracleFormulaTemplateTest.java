package org.hibernate.orm.test.sql;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.sql.Template;
import org.hibernate.type.spi.TypeConfiguration;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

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

	@Test
	void keepsBareFunctionRecognitionSeparateFromColumnNames() {
		final var oracle = new OracleDialect();
		assertFalse( oracle.getKeywords().contains( "systimestamp" ) );
		assertEquals( "{@}.SYSTIMESTAMP",
				Template.renderTransformerReadFragment( "SYSTIMESTAMP", oracle, "SYSTIMESTAMP" ) );
		assertEquals( "{@}.systimestamp", Template.renderWhereStringTemplate(
				"systimestamp", new PostgreSQLDialect(), new TypeConfiguration() ) );
	}

	private static void assertTemplate(String sql, String expected) {
		assertEquals( expected, Template.renderWhereStringTemplate( sql, new OracleDialect(), new TypeConfiguration() ) );
	}
}
