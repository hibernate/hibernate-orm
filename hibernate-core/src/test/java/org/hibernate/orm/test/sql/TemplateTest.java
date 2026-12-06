package org.hibernate.orm.test.sql;


import org.hibernate.community.dialect.CUBRIDDialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.Template;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SessionFactory
@DomainModel
public class TemplateTest {

	@Test
	@JiraKey("HHH-18256")
	@SkipForDialect(dialectClass = CUBRIDDialect.class, reason = "CUBRID reserves 'zone', so Template treats it as a keyword instead of the column reference this test expects")
	public void templateLiterals(SessionFactoryScope scope) {
		SessionFactoryImplementor factory = scope.getSessionFactory();
		Dialect dialect = factory.getJdbcServices().getDialect();
		assertWhereStringTemplate( "'Knock, knock! Who''s there?'",
				"'Knock, knock! Who''s there?'", factory );
		assertWhereStringTemplate( "1e-5 + 2 * 3.0",
				"1e-5 + 2 * 3.0", factory );
		assertWhereStringTemplate( "hello",
				"{@}.hello", factory );
		assertWhereStringTemplate( "`hello`",
				"{@}." + dialect.quote("`hello`"), factory );
		assertWhereStringTemplate( dialect.openQuote() + "hello" + dialect.closeQuote(),
				"{@}." + dialect.quote("`hello`"), factory );
		assertWhereStringTemplate( "hello.world",
				"hello.world", factory );
		assertWhereStringTemplate( "'hello there' || ' ' || 'world'",
				"'hello there' || ' ' || 'world'", factory );
		assertWhereStringTemplate( "hello + world",
				"{@}.hello + {@}.world", factory );
		assertWhereStringTemplate( "upper(hello) || lower(world)",
				"upper({@}.hello) || lower({@}.world)", factory );
		assertWhereStringTemplate( "extract(hour from time)",
				"extract(hour from {@}.time)", factory );
		assertWhereStringTemplate( "extract(day from date)",
				"extract(day from {@}.date)", factory );
		assertWhereStringTemplate( "left(hello,4) || right(world,5)",
				"left({@}.hello,4) || right({@}.world,5)", factory );
		assertWhereStringTemplate( "N'a'", factory );
		assertWhereStringTemplate( "X'a'", factory );
		assertWhereStringTemplate( "BX'a'", factory);
		assertWhereStringTemplate( "VARBYTE'a'", factory );
		assertWhereStringTemplate( "bytea 'a'", factory );
		assertWhereStringTemplate( "bytea  'a'", factory );
		assertWhereStringTemplate( "date 'a'", factory );
		assertWhereStringTemplate( "time 'a'", factory );
		assertWhereStringTemplate( "timestamp 'a'", factory );
		assertWhereStringTemplate( "timestamp with time zone 'a'", factory );
		assertWhereStringTemplate( "time with time zone 'a'", factory );
		assertWhereStringTemplate( "date", "{@}.date", factory );
		assertWhereStringTemplate( "time", "{@}.time", factory );
		assertWhereStringTemplate( "zone", "{@}.zone", factory );
		assertWhereStringTemplate("select date from thetable",
				"select {@}.date from thetable", factory );
		assertWhereStringTemplate("select date '2000-12-1' from thetable",
				"select date '2000-12-1' from thetable", factory );
		assertWhereStringTemplate("where date between date '2000-12-1' and date '2002-12-2'",
				"where {@}.date between date '2000-12-1' and date '2002-12-2'", factory );
		assertWhereStringTemplate("where foo>10 and bar is not null",
				"where {@}.foo>10 and {@}.bar is not null", factory );
		assertWhereStringTemplate("select t.foo, o.bar from table as t left join other as o on t.id = o.id where t.foo>10 and o.bar is not null order by o.bar",
				"select t.foo, o.bar from table as t left join other as o on t.id = o.id where t.foo>10 and o.bar is not null order by o.bar", factory );
		assertWhereStringTemplate( "CAST(foo AS unsigned)",
				"CAST({@}.foo AS unsigned)", factory );
		assertWhereStringTemplate( "CAST(foo AS signed)",
				"CAST({@}.foo AS signed)", factory );
	}

	@Test
	@JiraKey("HHH-19695")
	@SkipForDialect(dialectClass = CUBRIDDialect.class, reason = "CUBRID reserves 'first' and 'next', so Template treats them as keywords instead of the column references this test expects")
	public void testFetchGrammarVsColumnNames(SessionFactoryScope scope) {
		SessionFactoryImplementor factory = scope.getSessionFactory();

		// Test that "first" and "next" are treated as keywords when part of FETCH grammar
		assertWhereStringTemplate( "fetch first 10 rows only", "fetch first 10 rows only", factory );
		assertWhereStringTemplate( "fetch next 5 rows only", "fetch next 5 rows only", factory );
		assertWhereStringTemplate( "select * from table fetch first 1 row only",
				"select * from table fetch first 1 row only", factory );

		// Mixed scenarios: ensure identifiers around FETCH grammar are still qualified
		assertWhereStringTemplate( "select first_name from users fetch first 10 rows only",
				"select {@}.first_name from users fetch first 10 rows only", factory );
		assertWhereStringTemplate( "where fetch_count > 5 and fetch next 1 row only",
				"where {@}.fetch_count > 5 and fetch next 1 row only", factory );
		assertWhereStringTemplate( "select first from users fetch first 10 rows only",
				"select {@}.first from users fetch first 10 rows only", factory );
		assertWhereStringTemplate( "select next from users fetch next 10 rows only",
				"select {@}.next from users fetch next 10 rows only", factory );
	}

	@Test
	@JiraKey("HHH-19695")
	@SkipForDialect(dialectClass = CUBRIDDialect.class, reason = "CUBRID reserves 'next', so Template treats it as a keyword instead of the column reference this test expects")
	public void testFetchGrammarVariants(SessionFactoryScope scope) {
		SessionFactoryImplementor factory = scope.getSessionFactory();
		Dialect dialect = factory.getJdbcServices().getDialect();

		// Variants of FETCH FIRST/NEXT
		assertWhereStringTemplate( "fetch first 1 row only", "fetch first 1 row only", factory );
		assertWhereStringTemplate( "fetch next 10 rows only", "fetch next 10 rows only", factory );

		// Parameterized row count
		assertWhereStringTemplate( "fetch next ? rows only", "fetch next ? rows only", factory );

		// Casing variants
		assertWhereStringTemplate( "FETCH First 10 ROWS ONLY", "FETCH First 10 ROWS ONLY", factory );

		// Extra whitespace and newlines
		assertWhereStringTemplate( "fetch    first   10   rows   only", "fetch    first   10   rows   only", factory );
		assertWhereStringTemplate( "fetch\nfirst 3 rows only", "fetch\nfirst 3 rows only", factory );

		// State reset after ONLY: trailing 'next' should be qualified
		assertWhereStringTemplate( "fetch next 1 rows only and next > 5",
				"fetch next 1 rows only and {@}.next > 5", factory );

		// Qualified identifier should remain as-is
		assertWhereStringTemplate( "select u.first from users u fetch first 1 row only",
				"select u.first from users u fetch first 1 row only", factory );

		// Quoted identifier should be qualified, while FETCH clause remains unqualified
		assertWhereStringTemplate( "select `first` from users fetch first 1 row only",
				"select {@}." + dialect.quote("`first`") + " from users fetch first 1 row only", factory );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12859")
	@Jira("https://hibernate.atlassian.net/browse/HHH-15081")
	public void testTransformerReadFragment(SessionFactoryScope scope) {
		final Dialect dialect = scope.getSessionFactory().getJdbcServices().getDialect();

		// References to the column are qualified
		assertReadFragment( "upper(name)",
				"upper({@}.name)", dialect, "name" );
		assertReadFragment( "name || name",
				"{@}.name || {@}.name", dialect, "name" );
		assertReadFragment( "size_in_cm / 2.54E0",
				"{@}.size_in_cm / 2.54E0", dialect, "size_in_cm" );
		assertReadFragment( "cast( kooky as VARCHAR(255) )",
				"cast( {@}.kooky as VARCHAR(255) )", dialect, "kooky" );
		assertReadFragment( "substring(name from length(name) - 3)",
				"substring({@}.name from length({@}.name) - 3)", dialect, "name" );
		assertReadFragment( "pgp_sym_decrypt(name::bytea, 'key')",
				"pgp_sym_decrypt({@}.name::bytea, 'key')", dialect, "name" );

		// Nothing else is qualified
		assertReadFragment( "XMLSerialize(DOCUMENT binary_value as CLOB)",
				"XMLSerialize(DOCUMENT {@}.binary_value as CLOB)", dialect, "binary_value" );
		assertReadFragment( "decrypt('AES', '00', pswd)",
				"decrypt('AES', '00', {@}.pswd)", dialect, "pswd" );
		assertReadFragment( "name is not null and true",
				"{@}.name is not null and true", dialect, "name" );

		// The name of the column in a quoted string
		assertReadFragment( "pgp_sym_decrypt(access_token, current_setting('encrypt.access_token_key'))",
				"pgp_sym_decrypt({@}.access_token, current_setting('encrypt.access_token_key'))",
				dialect, "access_token" );
		assertReadFragment( "coalesce(name, 'no name')",
				"coalesce({@}.name, 'no name')", dialect, "name" );
		assertReadFragment( "coalesce(name, 'what''s my name?')",
				"coalesce({@}.name, 'what''s my name?')", dialect, "name" );

		// The name of the column as part of a longer identifier
		assertReadFragment( "case object_type_to when 'SERVER' then '' else create_instance_label(p_instance_label, id, packet_id) end",
				"case object_type_to when 'SERVER' then '' else create_instance_label(p_instance_label, id, packet_id) end",
				dialect, "instance_label" );
		assertReadFragment( "json_value(value, '$.value')",
				"json_value({@}.value, '$.value')", dialect, "value" );
		assertReadFragment( "lower(low)",
				"lower({@}.low)", dialect, "low" );
		assertReadFragment( "name_1 + name + name$2 + name3",
				"name_1 + {@}.name + name$2 + name3", dialect, "name" );

		// The name of the column as the name of a function
		assertReadFragment( "left(left, 2)",
				"left({@}.left, 2)", dialect, "left" );
		assertReadFragment( "left (left, 2)",
				"left ({@}.left, 2)", dialect, "left" );

		// The name of the column as part of a qualified name
		assertReadFragment( "(select max(d.name) from names d where d.code = name)",
				"(select max(d.name) from names d where d.code = {@}.name)", dialect, "name" );
		assertReadFragment( "upper({@}.name)",
				"upper({@}.name)", dialect, "name" );

		// The name of the column next to an operator or subscript
		assertReadFragment( "name%2 + 2%name",
				"{@}.name%2 + 2%{@}.name", dialect, "name" );
		assertReadFragment( "names[1] || name[1]",
				"names[1] || {@}.name[1]", dialect, "name" );

		// Quoted identifiers
		final String quotedName = dialect.openQuote() + "my name" + dialect.closeQuote();
		final String otherName = dialect.openQuote() + "other name" + dialect.closeQuote();
		assertReadFragment( "upper(" + quotedName + ") || " + otherName,
				"upper({@}." + quotedName + ") || " + otherName, dialect, quotedName );
		assertReadFragment( "upper(`my name`) || `other name`",
				"upper({@}." + quotedName + ") || " + otherName, dialect, quotedName );
		assertReadFragment( "upper(" + quotedName + ")",
				"upper(" + quotedName + ")", dialect, "name" );
	}

	private static void assertReadFragment(String fragment, String result, Dialect dialect, String columnName) {
		assertEquals( result, Template.renderTransformerReadFragment( fragment, dialect, columnName ) );
	}

	private static void assertWhereStringTemplate(String sql, SessionFactoryImplementor sf) {
		assertEquals( sql,
				Template.renderWhereStringTemplate(
						sql,
						sf.getJdbcServices().getDialect(),
						sf.getTypeConfiguration()
				));
	}

	private static void assertWhereStringTemplate(String sql, String result, SessionFactoryImplementor factory) {
		assertEquals( result,
				Template.renderWhereStringTemplate(
						sql,
						factory.getJdbcServices().getDialect(),
						factory.getTypeConfiguration()
				) );
	}

}
