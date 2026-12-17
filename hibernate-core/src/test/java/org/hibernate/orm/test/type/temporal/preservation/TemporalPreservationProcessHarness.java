package org.hibernate.orm.test.type.temporal.preservation;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.hibernate.cfg.Environment;
import org.hibernate.testing.jdbc.GradleParallelTestingResolver;

import static org.assertj.core.api.Assertions.assertThat;

/// Owns one namespace and at most one live child, with bounded termination and cleanup.
///
/// @author Steve Ebersole
final class TemporalPreservationProcessHarness implements AutoCloseable {
	final String token = UUID.randomUUID().toString();
	final Path reports;
	final Path privateDirectory;
	final Properties config = new Properties();
	final List<Process> processes = new ArrayList<>();
	final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos( 480 );
	boolean schemaOwned;
	boolean closed;
	int readers;

	TemporalPreservationProcessHarness(boolean reverse, String fault) throws Exception {
		var classpath = TemporalPreservationTestFiles.classpath( System.getProperty( TemporalPreservationTestFiles.CLASSPATH ) );
		reports = TemporalPreservationTestFiles.report( "process", reverse ? "D2" : "D1" ).toAbsolutePath();
		privateDirectory = TemporalPreservationTestFiles.privateDirectory();
		try {
			TemporalPreservationTestFiles.prepareCase( reports );
			var environment = Environment.getProperties();
			for ( var key : new String[] { "driver_class", "url", "username", "password" } ) {
				var setting = "hibernate.connection." + key;
				config.setProperty( setting, environment.getProperty( setting, "" ) );
			}
			GradleParallelTestingResolver.resolveFromSettings( config );
			var url = config.getProperty( "hibernate.connection.url" );
			var lowerUrl = url.toLowerCase( Locale.ROOT );
			assertThat( lowerUrl.contains( "password=" ) || lowerUrl.contains( "user=" )
					|| lowerUrl.contains( "username=" ) || lowerUrl.contains( "@" ) )
					.as( "connection URL must not embed credentials" ).isFalse();
			if ( config.getProperty( "hibernate.connection.driver_class" ).equals( "org.h2.Driver" ) ) {
				config.setProperty( "expected.catalog", "OWNED DATABASE" );
				config.setProperty( "hibernate.connection.url", "jdbc:h2:file:"
						+ privateDirectory.resolve( "owned database" ) + ";LOCK_TIMEOUT=30000;QUERY_TIMEOUT=30000" );
			}
			else {
				assertThat( config.getProperty( "hibernate.connection.driver_class" ) ).isEqualTo( "org.postgresql.Driver" );
				config.setProperty( "expected.catalog", URI.create( url.substring( "jdbc:".length() ) ).getPath().substring( 1 ) );
				var schema = "tp_pc_" + token.replace( "-", "" );
				try ( var connection = TemporalPreservationProcessSupport.connect( config, "UTC" );
						var statement = connection.createStatement() ) {
					statement.setQueryTimeout( 30 );
					statement.executeUpdate( "create schema " + schema );
					schemaOwned = true;
					config.setProperty( "schema", schema );
				}
			}
			config.setProperty( "token", token );
			config.setProperty( "expected.token", token );
			config.setProperty( "fault", fault );
			config.setProperty( "reports", reports.toString() );
			config.setProperty( "ready", privateDirectory.resolve( "ready" ).toString() );
			config.setProperty( "writer.jvm", reverse ? "Asia/Tokyo" : "America/Denver" );
			config.setProperty( "reader.jvm", reverse ? "America/Denver" : "Asia/Tokyo" );
			config.setProperty( "writer.db", config.getProperty( "reader.jvm" ) );
			config.setProperty( "reader.db", config.getProperty( "writer.jvm" ) );
			config.setProperty( "jdk", Runtime.version().toString() );
			config.setProperty( "java", Path.of( System.getProperty( "java.home" ), "bin/java" ).toRealPath().toString() );
			config.setProperty( "classpath.file", classpath.toString() );
			config.setProperty( "fingerprint", TemporalPreservationProcessSupport.fingerprint( classpath ) );
		}
		catch (Throwable failure) {
			cleanupPreserving( failure, this::close );
			throw failure;
		}
	}

	Properties launch(String phase) throws Exception {
		assertThat( processes ).allMatch( process -> !process.isAlive() );
		if ( phase.equals( "reader" ) ) {
			readers++;
			assertThat( processes ).hasSize( 1 );
			assertThat( processes.get( 0 ).exitValue() ).isZero();
		}
		var configuration = privateFile( phase + ".properties" );
		TemporalPreservationProcessSupport.write( configuration, config );
		var arguments = privateFile( phase + ".args" );
		var classpath = Files.readString( Path.of( config.getProperty( "classpath.file" ) ) );
		var args = List.of( "-ea", "-Xmx512m", "-Dfile.encoding=UTF-8", "-Duser.language=en", "-Duser.country=US",
				"-Duser.timezone=" + config.getProperty( phase + ".jvm" ),
				"--add-opens=java.base/java.nio.charset=ALL-UNNAMED", "--add-opens=java.base/java.security=ALL-UNNAMED",
				"--add-opens=java.base/java.lang=ALL-UNNAMED", "-Dlog4j2.disableJmx=true",
				"-cp", classpath, TemporalPreservationProcessChild.class.getName(), configuration.toString(), phase );
		Files.writeString( arguments, args.stream().map( TemporalPreservationProcessHarness::quote )
				.collect( Collectors.joining( "\n" ) ) );
		var log = privateFile( phase + ".log" );
		var process = new ProcessBuilder( config.getProperty( "java" ), "@" + arguments )
				.redirectErrorStream( true ).redirectOutput( log.toFile() ).start();
		processes.add( process );
		var parentPid = process.pid();
		var parentStart = process.info().startInstant().orElseThrow();
		Throwable primary = null;
		try {
			var phaseDeadline = Math.min( deadline - TimeUnit.SECONDS.toNanos( 80 ),
					System.nanoTime() + TimeUnit.SECONDS.toNanos( 180 ) );
			if ( config.getProperty( "fault" ).equals( "timeout" ) && phase.equals( "writer" ) ) {
				while ( !Files.exists( Path.of( config.getProperty( "ready" ) ) ) && process.isAlive()
						&& System.nanoTime() < phaseDeadline ) {
					Thread.sleep( 25 );
				}
				assertThat( Files.readString( Path.of( config.getProperty( "ready" ) ) ) ).isEqualTo( "OWNED-STATE-READY" );
				assertThat( process.waitFor( 5, TimeUnit.SECONDS ) ).as( "fault must wait after readiness" ).isFalse();
				throw new PhaseFailure( "INJECTED-WRITER-TIMEOUT" );
			}
			if ( !process.waitFor( Math.max( 1, phaseDeadline - System.nanoTime() ), TimeUnit.NANOSECONDS ) ) {
				throw new PhaseFailure( phase + " exceeded phase deadline" );
			}
			if ( process.exitValue() != 0 ) {
				throw new PhaseFailure( phase + " exited " + process.exitValue() + ": " + sanitized( Files.readString( log ) ) );
			}
			var evidence = TemporalPreservationProcessSupport.read( reports.resolve( phase + ".properties" ) );
			assertThat( evidence.getProperty( "complete" ) ).isEqualTo( "true" );
			assertThat( evidence.getProperty( "protocol" ) ).isEqualTo( "1" );
			assertThat( evidence.getProperty( "token" ) ).isEqualTo( token );
			assertThat( evidence.getProperty( "phase" ) ).isEqualTo( phase );
			assertThat( evidence.getProperty( "pid" ) ).isEqualTo( Long.toString( parentPid ) );
			assertThat( Instant.parse( evidence.getProperty( "started" ) ) ).isEqualTo( parentStart );
			assertThat( evidence.getProperty( "fingerprint" ) ).isEqualTo( config.getProperty( "fingerprint" ) );
			assertThat( evidence.getProperty( "jvm.zone" ) ).isEqualTo( config.getProperty( phase + ".jvm" ) );
			assertThat( evidence.getProperty( "db.zone" ) ).isEqualTo( config.getProperty( phase + ".db" ) );
			assertThat( evidence.getProperty( "db.catalog" ) ).isEqualTo( config.getProperty( "expected.catalog" ) );
			assertThat( evidence.getProperty( "jdk" ) ).isEqualTo( config.getProperty( "jdk" ) );
			assertThat( evidence.getProperty( "java" ) ).isEqualTo( config.getProperty( "java" ) );
			if ( schemaOwned ) {
				assertThat( evidence.getProperty( "db.schema" ) ).isEqualTo( config.getProperty( "schema" ) );
			}
			evidence.setProperty( "parent.pid", Long.toString( parentPid ) );
			evidence.setProperty( "parent.started", parentStart.toString() );
			evidence.setProperty( "parent.observed.exit", Integer.toString( process.exitValue() ) );
			evidence.setProperty( "parent.previous.alive", "false" );
			TemporalPreservationProcessSupport.write( reports.resolve( phase + ".properties" ), evidence );
			if ( phase.equals( "writer" ) ) {
				for ( var key : new String[] { "pid", "started", "nonce", "fingerprint" } ) {
					config.setProperty( "writer." + key, evidence.getProperty( key ) );
				}
			}
			return evidence;
		}
		catch (Exception | Error failure) {
			primary = failure;
			throw failure;
		}
		finally {
			Cleanup cleanup = () -> {
				reap( process );
				Files.writeString( reports.resolve( phase + ".log" ), sanitized( Files.readString( log ) ) );
			};
			if ( primary == null ) {
				cleanup.run();
			}
			else {
				cleanupPreserving( primary, cleanup );
			}
		}
	}

	void success() throws Exception {
		var writer = launch( "writer" );
		assertThat( writer.getProperty( "orm.written" ) ).isEqualTo( "4" );
		assertThat( writer.getProperty( "jdbc.valid.written" ) ).isEqualTo( "1" );
		assertThat( writer.getProperty( "jdbc.invalid.written" ) ).isEqualTo( "1" );
		var reader = launch( "reader" );
		assertThat( reader.getProperty( "orm.validated" ) ).isEqualTo( "5" );
		assertThat( reader.getProperty( "extraction.refused" ) ).isEqualTo( "1" );
		assertThat( writer.getProperty( "proof.written" ) ).isEqualTo( "1" );
		assertThat( reader.getProperty( "proof.validated" ) ).isEqualTo( "1" );
		assertThat( List.of( reader.getProperty( "pid" ), reader.getProperty( "started" ), reader.getProperty( "nonce" ) ) )
				.isNotEqualTo( List.of( writer.getProperty( "pid" ), writer.getProperty( "started" ), writer.getProperty( "nonce" ) ) );
	}

	private Path privateFile(String name) throws IOException {
		return TemporalPreservationTestFiles.privateFile( privateDirectory.resolve( name ) );
	}

	private static String quote(String argument) {
		return "\"" + argument.replace( "\\", "\\\\" ).replace( "\"", "\\\"" ) + "\"";
	}

	private String sanitized(String text) {
		return TemporalPreservationTestFiles.sanitized( text, config );
	}

	private static void reap(Process process) throws InterruptedException {
		if ( process.isAlive() ) {
			process.destroyForcibly();
			assertThat( process.waitFor( 20, TimeUnit.SECONDS ) ).as( "owned child reaped" ).isTrue();
		}
		assertThat( process.isAlive() ).isFalse();
	}

	static void cleanupPreserving(Throwable primary, Cleanup cleanup) {
		try {
			cleanup.run();
		}
		catch (Throwable secondary) {
			primary.addSuppressed( secondary );
		}
	}

	@Override
	public void close() throws Exception {
		if ( closed ) {
			return;
		}
		var problems = new ArrayList<Throwable>();
		for ( var process : processes ) {
			try {
				reap( process );
			}
			catch (Exception | Error problem) {
				problems.add( problem );
			}
		}
		boolean reaped = processes.stream().noneMatch( Process::isAlive );
		if ( reaped ) {
			try {
				if ( schemaOwned ) {
					try ( var connection = TemporalPreservationProcessSupport.connect( config, "UTC" );
							var statement = connection.createStatement() ) {
						statement.setQueryTimeout( 30 );
						statement.executeUpdate( "drop schema " + config.getProperty( "schema" ) + " cascade" );
						try ( var result = statement.executeQuery( "select count(*) from information_schema.schemata where schema_name='"
								+ config.getProperty( "schema" ) + "'" ) ) {
							assertThat( result.next() ).isTrue();
							assertThat( result.getInt( 1 ) ).isZero();
						}
					}
					schemaOwned = false;
				}
			}
			catch (Exception | Error problem) {
				problems.add( problem );
			}
			try ( var files = Files.walk( privateDirectory ) ) {
				for ( var path : files.sorted( Comparator.reverseOrder() ).toList() ) {
					Files.delete( path );
				}
			}
			catch (Exception | Error problem) {
				problems.add( problem );
			}
		}
		closed = reaped && !schemaOwned && !Files.exists( privateDirectory );
		if ( System.nanoTime() >= deadline ) {
			problems.add( new IllegalStateException( "Whole-case deadline including cleanup exceeded" ) );
		}
		var cleanup = new Properties();
		cleanup.setProperty( "private.deleted", Boolean.toString( !Files.exists( privateDirectory ) ) );
		cleanup.setProperty( "children.reaped", Long.toString( processes.stream().filter( process -> !process.isAlive() ).count() ) );
		cleanup.setProperty( "schema.owned", Boolean.toString( schemaOwned ) );
		cleanup.setProperty( "cleanup.failures", Integer.toString( problems.size() ) );
		cleanup.setProperty( "cleanup.success", Boolean.toString( closed && problems.isEmpty() ) );
		cleanup.setProperty( "case.milliseconds", Long.toString( Duration.ofNanos(
				TimeUnit.SECONDS.toNanos( 480 ) - (deadline - System.nanoTime()) ).toMillis() ) );
		for ( int i = 0; i < problems.size(); i++ ) {
			cleanup.setProperty( "failure." + i, sanitized( problems.get( i ).toString() ) );
		}
		try {
			TemporalPreservationProcessSupport.write( reports.resolve( "cleanup.properties" ), cleanup );
		}
		catch (Exception problem) {
			problems.add( problem );
		}
		if ( !problems.isEmpty() ) {
			var failure = problems.get( 0 );
			problems.stream().skip( 1 ).forEach( failure::addSuppressed );
			if ( failure instanceof Exception exception ) {
				throw exception;
			}
			throw (Error) failure;
		}
	}

	@FunctionalInterface
	interface Cleanup {
		void run() throws Exception;
	}

	static class PhaseFailure extends Exception {
		PhaseFailure(String message) {
			super( message );
		}
	}
}
