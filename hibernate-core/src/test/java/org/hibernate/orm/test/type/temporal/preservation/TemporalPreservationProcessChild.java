package org.hibernate.orm.test.type.temporal.preservation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.zone.ZoneRulesProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

import org.hibernate.Session;
import org.hibernate.engine.jdbc.connections.internal.ConnectionCreatorFactoryImpl;
import org.hibernate.engine.jdbc.connections.internal.DriverManagerConnectionProvider;
import org.hibernate.mapping.Component;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationProcessModel.HandoffRow;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationProcessModel.Proof;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationProcessSupport.inspect;

/// Standalone writer/reader entry point; no state is inherited from the parent's SessionFactory.
///
/// @author Steve Ebersole
public final class TemporalPreservationProcessChild {
	public static void main(String[] args) throws Exception {
		var config = TemporalPreservationProcessSupport.read( Path.of( args[0] ) );
		var phase = args[1];
		var evidence = new Properties();
		evidence.setProperty( "protocol", "1" );
		evidence.setProperty( "token", config.getProperty( "token" ) );
		evidence.setProperty( "phase", phase );
		evidence.setProperty( "nonce", UUID.randomUUID().toString() );
		evidence.setProperty( "pid", Long.toString( ProcessHandle.current().pid() ) );
		evidence.setProperty( "started", ProcessHandle.current().info().startInstant().orElseThrow().toString() );
		evidence.setProperty( "jdk", Runtime.version().toString() );
		evidence.setProperty( "jdk.vendor", System.getProperty( "java.vendor" ) );
		evidence.setProperty( "tzdb", ZoneRulesProvider.getVersions( "America/New_York" ).lastKey() );
		evidence.setProperty( "java", Path.of( ProcessHandle.current().info().command().orElseThrow() ).toRealPath().toString() );
		evidence.setProperty( "jvm.zone", ZoneId.systemDefault().getId() );
		assertThat( evidence.getProperty( "jvm.zone" ) ).isEqualTo( config.getProperty( phase + ".jvm" ) );
		assertThat( evidence.getProperty( "jdk" ) ).isEqualTo( config.getProperty( "jdk" ) );
		assertThat( evidence.getProperty( "java" ) ).isEqualTo( config.getProperty( "java" ) );
		var fingerprint = TemporalPreservationProcessSupport.fingerprint( Path.of( config.getProperty( "classpath.file" ) ) );
		assertThat( fingerprint ).isEqualTo( config.getProperty( "fingerprint" ) );
		evidence.setProperty( "fingerprint", fingerprint );
		Class.forName( config.getProperty( "hibernate.connection.driver_class" ) );
		var settings = new HashMap<String, Object>();
		config.forEach( (key, value) -> {
			if ( key.toString().startsWith( "hibernate." ) ) {
				settings.put( key.toString(), value );
			}
		} );
		settings.put( DriverManagerConnectionProvider.CONNECTION_CREATOR_FACTORY, ConnectionCreatorFactoryImpl.INSTANCE );
		settings.put( "hibernate.type.temporal_preservation", true );
		settings.put( "hibernate.cache.use_second_level_cache", false );
		settings.put( "hibernate.cache.use_query_cache", false );
		settings.put( "hibernate.jdbc.time_zone", "Pacific/Chatham" );
		settings.put( "hibernate.connection.handling_mode", "DELAYED_ACQUISITION_AND_HOLD" );
		settings.put( "hibernate.connection.loginTimeout", "30" );
		settings.put( "hibernate.connection.connectTimeout", "30" );
		settings.put( "hibernate.connection.socketTimeout", "60" );
		settings.put( "hibernate.hbm2ddl.auto", phase.equals( "writer" ) ? "create" : "validate" );
		settings.put( "hibernate.show_sql", false );
		if ( config.containsKey( "schema" ) ) {
			settings.put( "hibernate.default_schema", config.getProperty( "schema" ) );
			settings.put( "hibernate.connection.init_sql", "set statement_timeout=30000; set search_path to " + config.getProperty( "schema" ) );
		}
		var zone = config.getProperty( phase + ".db" );
		try ( var scope = new TemporalPreservationTestScope( settings, HandoffRow.class, Proof.class ) ) {
			var options = scope.factory.getSessionFactoryOptions();
			assertThat( options.isTemporalPreservationEnabled() ).isTrue();
			assertThat( options.isSecondLevelCacheEnabled() ).isFalse();
			assertThat( options.isQueryCacheEnabled() ).isFalse();
			assertThat( options.getJdbcTimeZone().getID() ).isEqualTo( "Pacific/Chatham" );
			TemporalPreservationProcessSupport.mappings( scope.metadata, evidence );
			var binding = scope.metadata.getEntityBinding( HandoffRow.class.getName() );
			for ( var name : new String[] { "offsetTime", "offsetDatetime", "zoned" } ) {
				var component = (Component) binding.getProperty( name ).getValue();
				assertThat( component.getColumnSpan() ).isEqualTo( 2 );
				evidence.setProperty( "mapping." + name, component.getType().getReturnedClass().getName()
						+ ":" + component.getColumns() );
			}
			TemporalPreservationProcessSupport.tuple( scope.metadata, binding.getProperty( "offsetTime" ).getValue(),
					"offset_time_seconds", Types.INTEGER, OffsetTime.class );
			TemporalPreservationProcessSupport.tuple( scope.metadata, binding.getProperty( "offsetDatetime" ).getValue(),
					"offset_datetime_seconds", Types.INTEGER, OffsetDateTime.class );
			TemporalPreservationProcessSupport.tuple( scope.metadata, binding.getProperty( "zoned" ).getValue(),
					"zoned_id", Types.VARCHAR, ZonedDateTime.class );
			for ( var name : new String[] { "normalized", "adjusted" } ) {
				assertThat( binding.getProperty( name ).getColumnSpan() ).isEqualTo( 1 );
			}
			if ( phase.equals( "writer" ) ) {
				write( scope, config, evidence, zone );
			}
			else {
				read( scope, config, evidence, zone );
			}
		}
		evidence.setProperty( "complete", "true" );
		TemporalPreservationProcessSupport.write( Path.of( config.getProperty( "reports" ), phase + ".properties" ), evidence );
	}

	private static void transaction(
			TemporalPreservationTestScope scope,
			Properties config,
			Properties evidence,
			String zone,
			Consumer<Session> action
	) {
		try ( var session = scope.factory.openSession() ) {
			var transaction = session.getTransaction();
			transaction.setTimeout( 30 );
			transaction.begin();
			try {
				var connection = session.doReturningWork( current -> {
					current.setNetworkTimeout( TemporalPreservationProcessSupport.DIRECT, 60_000 );
					inspect( current, zone, evidence, config );
					return current;
				} );
				var identity = evidence.getProperty( "db.session" ) + "/" + evidence.getProperty( "db.session.start" );
				Throwable primary = null;
				try {
					action.accept( session );
				}
				catch (RuntimeException | Error failure) {
					primary = failure;
					throw failure;
				}
				finally {
					Runnable verify = () -> session.doWork( current -> {
						assertThat( current ).isSameAs( connection );
						inspect( current, zone, evidence, config );
						assertThat( evidence.getProperty( "db.session" ) + "/" + evidence.getProperty( "db.session.start" ) )
								.isEqualTo( identity );
					} );
					if ( primary == null ) {
						verify.run();
					}
					else {
						TemporalPreservationProcessHarness.cleanupPreserving( primary, verify::run );
					}
				}
				transaction.commit();
			}
			catch (RuntimeException | Error failure) {
				if ( transaction.isActive() ) {
					TemporalPreservationProcessHarness.cleanupPreserving( failure, transaction::rollback );
				}
				throw failure;
			}
		}
		evidence.setProperty( "orm.connection.held", "true" );
		evidence.setProperty( "orm.transaction.timeout.seconds", "30" );
	}

	private static void write(
			TemporalPreservationTestScope scope,
			Properties config,
			Properties evidence,
			String zone
	) throws Exception {
		var sources = new ArrayList<HandoffRow>();
		transaction( scope, config, evidence, zone, session -> {
			for ( int id = 1; id <= 4; id++ ) {
				var source = TemporalPreservationProcessModel.vector( id );
				sources.add( source );
				session.persist( source );
				if ( id != 4 ) {
					assertThat( source.adjusted.getZone() ).isEqualTo( TemporalPreservationProcessModel.PARIS );
				}
			}
			var proof = new Proof();
			proof.id = 1;
			proof.token = config.getProperty( "token" );
			proof.pid = Long.parseLong( evidence.getProperty( "pid" ) );
			proof.started = evidence.getProperty( "started" );
			proof.nonce = evidence.getProperty( "nonce" );
			proof.jvmZone = evidence.getProperty( "jvm.zone" );
			proof.databaseZone = evidence.getProperty( "db.zone" );
			proof.fingerprint = evidence.getProperty( "fingerprint" );
			session.persist( proof );
			session.flush();
		} );
		for ( var source : sources ) {
			var expected = TemporalPreservationProcessModel.vector( source.id );
			assertThat( source.adjusted ).isEqualTo( expected.adjusted );
			assertThat( source.normalized ).isEqualTo( expected.normalized );
			assertThat( source.offsetTime ).isEqualTo( expected.offsetTime );
			assertThat( source.offsetDatetime ).isEqualTo( expected.offsetDatetime );
			assertThat( source.zoned ).isEqualTo( expected.zoned );
		}
		try ( var connection = TemporalPreservationProcessSupport.connect( config, zone );
				var statement = connection.createStatement() ) {
			statement.setQueryTimeout( 30 );
			statement.executeUpdate( "insert into tp_pc_handoff (id, offset_time_utc, offset_time_seconds, zoned_utc, zoned_id) "
					+ "values (101, time with time zone '06:30:00+00:00', -18000, "
					+ "timestamp with time zone '2026-11-01 06:30:00+00:00', 'America/New_York')" );
			statement.executeUpdate( "insert into tp_pc_handoff (id, offset_time_utc, offset_time_seconds) "
					+ "values (999, time with time zone '06:30:00+00:00', 64801)" );
		}
		TemporalPreservationProcessSupport.physical( config, zone );
		evidence.setProperty( "raw.rows.validated", "6" );
		evidence.setProperty( "orm.written", "4" );
		evidence.setProperty( "jdbc.valid.written", "1" );
		evidence.setProperty( "jdbc.invalid.written", "1" );
		evidence.setProperty( "proof.written", "1" );
		var fault = config.getProperty( "fault", "none" );
		if ( fault.equals( "timeout" ) || fault.equals( "nonzero" ) ) {
			// The parent polls for this file, so it must never be visible before its content is.
			var ready = Path.of( config.getProperty( "ready" ) );
			var pending = ready.resolveSibling( ready.getFileName() + ".pending" );
			Files.writeString( pending, "OWNED-STATE-READY" );
			Files.move( pending, ready, ATOMIC_MOVE );
			if ( fault.equals( "nonzero" ) ) {
				throw new IllegalStateException( "INJECTED-WRITER-NONZERO" );
			}
			new CountDownLatch( 1 ).await();
		}
	}

	private static void read(
			TemporalPreservationTestScope scope,
			Properties config,
			Properties evidence,
			String zone
	) throws Exception {
		// Ownership is checked before any temporal value is materialized.
		scope.sql.clear();
		try {
			transaction( scope, config, evidence, zone, session -> {
				var proof = session.find( Proof.class, 1 );
				assertThat( proof.token ).as( "HANDOFF-OWNER-TOKEN" ).isEqualTo( config.getProperty( "expected.token" ) );
				for ( var key : new String[] { "pid", "started", "nonce", "fingerprint" } ) {
					var actual = switch (key) {
						case "pid" -> Long.toString( proof.pid );
						case "started" -> proof.started;
						case "nonce" -> proof.nonce;
						default -> proof.fingerprint;
					};
					assertThat( actual ).isEqualTo( config.getProperty( "writer." + key ) );
				}
				assertThat( proof.jvmZone ).isEqualTo( config.getProperty( "writer.jvm" ) );
				assertThat( proof.databaseZone ).isEqualTo( config.getProperty( "writer.db" ) );
			} );
		}
		catch (RuntimeException | Error failure) {
			assertThat( scope.sql.getSqlQueries() ).noneMatch( sql -> sql.toLowerCase().startsWith( "select " )
					&& sql.toLowerCase().contains( "tp_pc_handoff" ) );
			evidence.setProperty( "complete", "false" );
			evidence.setProperty( "failure.stage", "ownership-before-temporal-hydration" );
			evidence.setProperty( "orm.validated", "0" );
			evidence.setProperty( "ownership.sql", scope.sql.getSqlQueries().toString() );
			TemporalPreservationProcessSupport.write( Path.of( config.getProperty( "reports" ), "reader.failure.properties" ), evidence );
			throw failure;
		}
		evidence.setProperty( "proof.validated", "1" );
		for ( int id : new int[] { 1, 2, 3, 4, 101 } ) {
			scope.sql.clear();
			transaction( scope, config, evidence, zone, session -> {
				TemporalPreservationProcessModel.check( session.find( HandoffRow.class, id ),
						TemporalPreservationProcessModel.vector( id ) );
			} );
			assertThat( scope.sql.getSqlQueries() ).anyMatch( sql -> sql.toLowerCase().contains( "tp_pc_handoff" ) );
			evidence.setProperty( "select.valid." + id, scope.sql.getSqlQueries().toString() );
		}
		scope.sql.clear();
		var failure = catchThrowable( () -> transaction( scope, config, evidence, zone, session -> {
			session.find( HandoffRow.class, 999 );
		} ) );
		assertThat( failure ).as( "row 999 / offset_time_seconds" ).isNotNull();
		var cause = failure;
		while ( !(cause instanceof DateTimeException) && cause.getCause() != null ) {
			cause = cause.getCause();
		}
		assertThat( cause ).isInstanceOf( DateTimeException.class );
		assertThat( scope.sql.getSqlQueries() ).anyMatch( sql -> sql.toLowerCase().contains( "tp_pc_handoff" ) );
		evidence.setProperty( "select.invalid.999", scope.sql.getSqlQueries().toString() );
		TemporalPreservationProcessSupport.physical( config, zone );
		evidence.setProperty( "raw.rows.validated", "6" );
		evidence.setProperty( "orm.validated", "5" );
		evidence.setProperty( "extraction.refused", "1" );
		evidence.setProperty( "refusal", "999/offset_time_seconds/" + cause.getClass().getName() );
	}
}
