package org.hibernate.orm.test.dialect.function;

import java.util.List;

import org.hibernate.dialect.function.json.HANAJsonPathHelper;
import org.hibernate.dialect.function.json.JsonPathHelper;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class JsonPathHelperTest {

	@Test
	public void testRoot() {
		assertEquals(
				List.of(),
				JsonPathHelper.parseJsonPathElements( "$" )
		);
	}

	@Test
	public void testRootArray() {
		assertEquals(
				List.of( new JsonPathHelper.JsonIndexAccess( 0 ) ),
				JsonPathHelper.parseJsonPathElements( "$[0]" )
		);
	}

	@Test
	public void testDeReferenceRootArray() {
		assertEquals(
				List.of( new JsonPathHelper.JsonIndexAccess( 0 ), new JsonPathHelper.JsonAttribute( "attribute" ) ),
				JsonPathHelper.parseJsonPathElements( "$[0].attribute" )
		);
	}

	@Test
	public void testSimplePath() {
		assertEquals(
				List.of( new JsonPathHelper.JsonAttribute( "attribute" ) ),
				JsonPathHelper.parseJsonPathElements( "$.attribute" )
		);
	}

	@Test
	public void testArrayPath() {
		assertEquals(
				List.of( new JsonPathHelper.JsonAttribute( "attribute" ), new JsonPathHelper.JsonIndexAccess( 0 ) ),
				JsonPathHelper.parseJsonPathElements( "$.attribute[0]" )
		);
	}

	@Test
	public void testDeepArrayPath() {
		assertEquals(
				List.of(
						new JsonPathHelper.JsonAttribute( "attribute" ),
						new JsonPathHelper.JsonIndexAccess( 0 ),
						new JsonPathHelper.JsonAttribute( "subAttribute" )
				),
				JsonPathHelper.parseJsonPathElements( "$.attribute[0].subAttribute" )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21467")
	public void testHANAPathWithoutQuotedMember() {
		assertHANAPath( "$", "$" );
		assertHANAPath( "$.a.b[0]", "$.a.b[0]" );
		assertHANAPath( "$[\"a.b\"]", "$[\"a.b\"]" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21467")
	public void testHANAPathWithQuotedMember() {
		assertHANAPath( "$[\"a'b\"]", "$.\"a'b\"" );
		assertHANAPath( "$[\"a\\\\b\"]", "$.\"a\\\\b\"" );
		assertHANAPath( "$[\"a\\\"b\"]", "$.\"a\\\"b\"" );
		assertHANAPath( "strict $.a[\"b.c\"][0][\"d\"].e", "strict $.a.\"b.c\"[0].\"d\".e" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21467")
	public void testHANAPathKeepsDotQuoteInsideName() {
		assertHANAPath( "$['a.\"b\"'][\"c\"]", "$['a.\"b\"'].\"c\"" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21467")
	public void testHANAPathWithUnterminatedQuote() {
		assertHANAPath( "$.\"a", "$.\"a" );
		assertHANAPath( "$.\"a\\\"", "$.\"a\\\"" );
	}

	private static void assertHANAPath(String expected, String jsonPath) {
		assertEquals( expected, HANAJsonPathHelper.toHANAJsonPath( jsonPath ) );
	}
}
