package org.hibernate.orm.test.dialect;

import org.hibernate.dialect.type.internal.OracleClobJdbcType;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-20835")
public class OracleClobJdbcTypeTest {

	@Test
	void singleByte() {
		assertFalse( OracleClobJdbcType.exceedsStringBindLimit( "" ) );
		assertFalse( OracleClobJdbcType.exceedsStringBindLimit( "x".repeat( 32767 ) ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "x".repeat( 32768 ) ) );
	}

	@Test
	void multiByte() {
		// 2 bytes
		assertFalse( OracleClobJdbcType.exceedsStringBindLimit( "ä".repeat( 16383 ) + "x" ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "ä".repeat( 16384 ) ) );
		// 3 bytes
		assertFalse( OracleClobJdbcType.exceedsStringBindLimit( "€".repeat( 10922 ) + "x" ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "€".repeat( 10922 ) + "xx" ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "€".repeat( 10923 ) ) );
		// 2 chars, 4 bytes in AL32UTF8, but 6 bytes in UTF8, which is what counts
		assertFalse( OracleClobJdbcType.exceedsStringBindLimit( "😀".repeat( 5461 ) + "x" ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "😀".repeat( 5461 ) + "xx" ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "😀".repeat( 5462 ) ) );
	}

	@Test
	void matchesConservativeLength() {
		final String[] units = {"x", "ä", "€", "😀"};
		for ( int length = 8000; length < 33000; length += 37 ) {
			final StringBuilder sb = new StringBuilder();
			for ( int i = 0; sb.length() < length; i++ ) {
				sb.append( units[( i * 7 + length ) % units.length] );
			}
			final String string = sb.toString();
			// Every surrogate needs 3 bytes in the UTF8 character set of Oracle,
			// i.e. a supplementary character needs 2 bytes more than in UTF-8
			final int supplementaryCharacters = string.length() - string.codePointCount( 0, string.length() );
			final int bytes = string.getBytes( StandardCharsets.UTF_8 ).length + supplementaryCharacters * 2;
			assertEquals(
					bytes > OracleClobJdbcType.MAX_STRING_BIND_BYTES,
					OracleClobJdbcType.exceedsStringBindLimit( string ),
					"length " + string.length()
			);
		}
	}
}
