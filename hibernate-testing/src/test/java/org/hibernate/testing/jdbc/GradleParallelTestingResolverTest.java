package org.hibernate.testing.jdbc;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.hibernate.testing.orm.junit.Jira;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Worker allocation must remain stable when a test changes the default locale.
///
/// @author Steve Ebersole
@Isolated
class GradleParallelTestingResolverTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void workerAllocationSurvivesLocaleChanges(@TempDir Path directory) throws Exception {
		var originalLocale = Locale.getDefault();
		var originalDirectory = System.getProperty( "user.dir" );
		var originalForks = System.getProperty( "maxParallelForks" );
		var originalWorker = System.getProperty( "org.gradle.test.worker" );
		var target = Files.createDirectory( directory.resolve( "target" ) );
		var sequence = target.resolve( ProcessHandle.current().parent().orElseThrow().pid() + ".sequence" );
		// Seed two workers so a new, locale-dependent file would incorrectly select worker 1.
		Files.write( sequence, ByteBuffer.allocate( 2 * Long.BYTES ).putLong( 99 ).putLong( 17 ).array() );
		try {
			System.setProperty( "user.dir", directory.toString() );
			System.setProperty( "maxParallelForks", "2" );
			System.setProperty( "org.gradle.test.worker", "17" );
			for ( var locale : List.of( Locale.ROOT, Locale.forLanguageTag( "th-TH-u-nu-thai" ), Locale.forLanguageTag( "ar-SA" ) ) ) {
				Locale.setDefault( locale );
				assertEquals( "tenant_2", GradleParallelTestingResolver.resolveUrl( "tenant_$worker" ), locale.toLanguageTag() );
			}
			try ( var files = Files.list( target ) ) {
				assertEquals( List.of( sequence ), files.toList() );
			}
		}
		finally {
			Locale.setDefault( originalLocale );
			restoreProperty( "user.dir", originalDirectory );
			restoreProperty( "maxParallelForks", originalForks );
			restoreProperty( "org.gradle.test.worker", originalWorker );
		}
	}

	private static void restoreProperty(String name, String value) {
		if ( value == null ) {
			System.clearProperty( name );
		}
		else {
			System.setProperty( name, value );
		}
	}
}
