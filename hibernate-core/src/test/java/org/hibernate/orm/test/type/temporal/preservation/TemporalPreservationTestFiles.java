package org.hibernate.orm.test.type.temporal.preservation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/// Private transport files and bounded, case-owned public evidence.
///
/// @author Steve Ebersole
final class TemporalPreservationTestFiles {
	static final String CLASSPATH = "hibernate.test.temporal.process.classpath_file";
	static final String REPORTS = "hibernate.test.temporal.process.report_directory";

	static Path classpath(String value) throws IOException {
		try {
			if ( value != null && !value.isBlank() ) {
				var path = Path.of( value );
				if ( Files.isRegularFile( path ) && Files.isReadable( path ) && !Files.readString( path ).isBlank() ) {
					return path.toRealPath();
				}
			}
		}
		catch (RuntimeException | IOException failure) {
			throw new IOException( diagnostic(), failure );
		}
		throw new IOException( diagnostic() );
	}

	private static String diagnostic() {
		return "Set " + CLASSPATH + " to the file written by :hibernate-core:writeTemporalPreservationRuntimeClasspath; "
				+ "run these tests using :hibernate-core:test";
	}

	static void requirePosix(Set<String> views) throws IOException {
		if ( !views.contains( "posix" ) ) {
			throw new IOException( "Temporal process credentials require POSIX owner-only file permissions; unsupported filesystem" );
		}
	}

	private static void requirePosix(Path directory) throws IOException {
		requirePosix( directory.getFileSystem().supportedFileAttributeViews() );
		var store = Files.getFileStore( directory );
		if ( !store.supportsFileAttributeView( "posix" ) ) {
			throw new IOException( "Temporal process credentials require POSIX owner-only permissions; unsupported filesystem " + store.type() );
		}
	}

	static Path privateDirectory() throws IOException {
		requirePosix( Path.of( System.getProperty( "java.io.tmpdir" ) ) );
		var path = Files.createTempDirectory(
				"temporal handoff ",
				PosixFilePermissions.asFileAttribute( PosixFilePermissions.fromString( "rwx------" ) )
		);
		try {
			verifyPermissions( path, "rwx------" );
			return path;
		}
		catch (IOException failure) {
			Files.deleteIfExists( path );
			throw failure;
		}
	}

	static Path privateFile(Path path) throws IOException {
		requirePosix( path.getParent() );
		Files.createFile( path, PosixFilePermissions.asFileAttribute( PosixFilePermissions.fromString( "rw-------" ) ) );
		try {
			verifyPermissions( path, "rw-------" );
			return path;
		}
		catch (IOException failure) {
			Files.deleteIfExists( path );
			throw failure;
		}
	}

	private static void verifyPermissions(Path path, String permissions) throws IOException {
		if ( !Files.getPosixFilePermissions( path ).equals( PosixFilePermissions.fromString( permissions ) ) ) {
			throw new IOException( "POSIX owner-only permissions could not be enforced for private temporal transport" );
		}
	}

	static String caseLabel() {
		return StackWalker.getInstance( StackWalker.Option.RETAIN_CLASS_REFERENCE ).walk( frames -> frames
				.filter( frame -> frame.getClassName().startsWith( "org.hibernate.orm.test.type.temporal.preservation." ) )
				.filter( frame -> {
					for ( var method : frame.getDeclaringClass().getDeclaredMethods() ) {
						if ( method.getName().equals( frame.getMethodName() )
								&& (method.isAnnotationPresent( Test.class ) || method.isAnnotationPresent( ParameterizedTest.class )) ) {
							return true;
						}
					}
					return false;
				} )
				.findFirst().map( frame -> frame.getDeclaringClass().getSimpleName() + "." + frame.getMethodName() )
				.orElseThrow( () -> new IllegalStateException( "Missing temporal test case identity" ) ) );
	}

	static Path report(String category, String variant) {
		var root = Path.of( System.getProperty( REPORTS, "target/reports/temporal-preservation/standalone" ) );
		return casePath( root.resolve( category ), caseLabel() + "-" + variant );
	}

	static Path casePath(Path root, String label) {
		if ( !label.matches( "[A-Za-z0-9._-]+" ) || label.equals( "." ) || label.equals( ".." ) ) {
			throw new IllegalArgumentException( "Invalid temporal evidence case identity" );
		}
		return root.resolve( label );
	}

	static void prepareCase(Path directory) throws IOException {
		if ( Files.exists( directory ) ) {
			try ( var paths = Files.walk( directory ) ) {
				for ( var path : paths.sorted( Comparator.reverseOrder() ).toList() ) {
					Files.delete( path );
				}
			}
		}
		Files.createDirectories( directory );
	}

	static String sanitized(String text, Properties config) {
		var url = config.getProperty( "hibernate.connection.url", "" );
		if ( !url.isEmpty() ) {
			text = text.replace( url, "[redacted-url]" );
		}
		for ( var key : new String[] { "username", "password" } ) {
			var value = config.getProperty( "hibernate.connection." + key, "" );
			if ( !value.isEmpty() ) {
				var names = key.equals( "username" ) ? "(?:user|username)" : "password";
				var pattern = Pattern.compile(
						"(?i)((?:hibernate\\.connection\\.)?" + names
								+ "[\\\"']?\\s*[=:]\\s*[\\\"']?)" + Pattern.quote( value ) + "(?=[\\\"'\\s,;}\\]]|$)"
				);
				text = pattern.matcher( text ).replaceAll( "$1[redacted-" + key + "]" );
			}
		}
		return text;
	}
}
