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
		// 4 bytes, 2 chars
		assertFalse( OracleClobJdbcType.exceedsStringBindLimit( "😀".repeat( 8191 ) + "xxx" ) );
		assertTrue( OracleClobJdbcType.exceedsStringBindLimit( "😀".repeat( 8192 ) ) );
	}

	@Test
	void matchesUtf8Length() {
		final String[] units = {"x", "ä", "€", "😀"};
		for ( int length = 8000; length < 33000; length += 37 ) {
			final StringBuilder sb = new StringBuilder();
			for ( int i = 0; sb.length() < length; i++ ) {
				sb.append( units[( i * 7 + length ) % units.length] );
			}
			final String string = sb.toString();
			assertEquals(
					string.getBytes( StandardCharsets.UTF_8 ).length > OracleClobJdbcType.MAX_STRING_BIND_BYTES,
					OracleClobJdbcType.exceedsStringBindLimit( string ),
					"length " + string.length()
			);
		}
	}
}
