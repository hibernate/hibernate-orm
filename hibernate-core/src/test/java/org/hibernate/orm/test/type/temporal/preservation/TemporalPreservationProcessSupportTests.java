package org.hibernate.orm.test.type.temporal.preservation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Database/process-free diagnostics, private-file and report-ownership checks.
///
/// @author Steve Ebersole
@BaseUnitTest
class TemporalPreservationProcessSupportTests {
	@TempDir Path directory;

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void classpathFailuresNameThePropertyAndProducer() throws Exception {
		var empty = Files.createFile( directory.resolve( "empty" ) );
		for ( var value : new String[] { null, "", " ", directory.resolve( "missing" ).toString(), directory.toString(), empty.toString(), "\u0000" } ) {
			assertThatThrownBy( () -> TemporalPreservationTestFiles.classpath( value ) )
					.hasMessageContaining( TemporalPreservationTestFiles.CLASSPATH )
					.hasMessageContaining( ":hibernate-core:writeTemporalPreservationRuntimeClasspath" );
		}
		Files.writeString( empty, "resolved runtime classpath" );
		assertThat( TemporalPreservationTestFiles.classpath( empty.toString() ) ).isEqualTo( empty.toRealPath() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void redactionMasksAssignmentsWithoutCorruptingProse() {
		var config = new Properties();
		config.setProperty( "hibernate.connection.username", "sa" );
		config.setProperty( "hibernate.connection.password", "a$\\b" );
		var text = "message transaction sa\nusername=sa\nuser: 'sa'\n\"password\": \"a$\\b\"\nhibernate.connection.password=a$\\b\n";
		var redacted = TemporalPreservationTestFiles.sanitized( text, config );
		assertThat( redacted ).startsWith( "message transaction sa\n" );
		assertThat( redacted ).doesNotContain( "username=sa", "'sa'", "a$\\b" );
		assertThat( redacted ).contains( "[redacted-username]", "[redacted-password]" );
		config.setProperty( "hibernate.connection.password", "a" );
		assertThat( TemporalPreservationTestFiles.sanitized( "transaction password=a", config ) )
				.isEqualTo( "transaction password=[redacted-password]" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void privateFilesRequirePosixOwnerOnlyPermissions() throws Exception {
		assertThatThrownBy( () -> TemporalPreservationTestFiles.requirePosix( Set.of( "basic", "acl" ) ) )
				.hasMessageContaining( "POSIX owner-only" );
		TemporalPreservationTestFiles.requirePosix( Set.of( "posix" ) );
		var temporaryRoot = Path.of( System.getProperty( "java.io.tmpdir" ) );
		if ( !temporaryRoot.getFileSystem().supportedFileAttributeViews().contains( "posix" )
				|| !Files.getFileStore( temporaryRoot ).supportsFileAttributeView( "posix" ) ) {
			assertThatThrownBy( TemporalPreservationTestFiles::privateDirectory ).hasMessageContaining( "POSIX owner-only" );
			return;
		}
		var privateDirectory = TemporalPreservationTestFiles.privateDirectory();
		try {
			var file = TemporalPreservationTestFiles.privateFile( privateDirectory.resolve( "config" ) );
			assertThat( Files.getPosixFilePermissions( privateDirectory ) ).isEqualTo( PosixFilePermissions.fromString( "rwx------" ) );
			assertThat( Files.getPosixFilePermissions( file ) ).isEqualTo( PosixFilePermissions.fromString( "rw-------" ) );
			Files.delete( file );
			assertThatThrownBy( () -> TemporalPreservationTestFiles.privateFile( privateDirectory.resolve( "missing/config" ) ) )
					.isInstanceOf( IOException.class );
		}
		finally {
			Files.delete( privateDirectory );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void reportCleanupIsLimitedToItsOwnCase() throws Exception {
		var first = TemporalPreservationTestFiles.casePath( directory, "Owner.method-MAP" );
		var second = TemporalPreservationTestFiles.casePath( directory, "Owner.method-SERIALIZED" );
		TemporalPreservationTestFiles.prepareCase( first );
		TemporalPreservationTestFiles.prepareCase( second );
		var one = CompletableFuture.runAsync( () -> write( first.resolve( "old" ), "first" ) );
		var two = CompletableFuture.runAsync( () -> write( second.resolve( "retained" ), "second" ) );
		CompletableFuture.allOf( one, two ).join();
		TemporalPreservationTestFiles.prepareCase( first );
		try ( var entries = Files.list( first ) ) {
			assertThat( entries.toList() ).isEmpty();
		}
		assertThat( Files.readString( second.resolve( "retained" ) ) ).isEqualTo( "second" );
		assertThatThrownBy( () -> TemporalPreservationTestFiles.casePath( directory, "../outside" ) ).isInstanceOf( IllegalArgumentException.class );
		assertThat( TemporalPreservationTestFiles.casePath( directory, "Owner.method-MAP" ) ).isEqualTo( first );
	}

	private static void write(Path path, String text) {
		try {
			Files.writeString( path, text );
		}
		catch (IOException failure) {
			throw new UncheckedIOException( failure );
		}
	}
}
