package org.hibernate.orm.test.type.temporal.preservation;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Properties;
import java.util.concurrent.Executor;

import org.hibernate.Version;
import org.hibernate.boot.model.process.internal.NamedConverterResolution;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Value;
import org.hibernate.type.descriptor.converter.internal.TimeZoneAdjustmentConverter;

import static org.assertj.core.api.Assertions.assertThat;

/// Private configuration, independently observed JDBC state and public evidence protocol.
///
/// @author Steve Ebersole
final class TemporalPreservationProcessSupport {
	static final Executor DIRECT = Runnable::run;

	static Properties read(Path path) throws IOException {
		var properties = new Properties();
		try ( var input = Files.newInputStream( path ) ) {
			properties.load( input );
		}
		return properties;
	}

	static void write(Path path, Properties properties) throws IOException {
		try ( var output = Files.newOutputStream( path ) ) {
			properties.store( output, "Temporal preservation process evidence v1" );
		}
	}

	static String fingerprint(Path classpath) throws Exception {
		var digest = MessageDigest.getInstance( "SHA-256" );
		digest.update( Files.readAllBytes( classpath ) );
		for ( var type : new Class<?>[] { TemporalPreservationProcessChild.class,
				TemporalPreservationProcessModel.class, TemporalPreservationProcessModel.HandoffRow.class,
				TemporalPreservationProcessModel.Proof.class, TemporalPreservationProcessSupport.class,
				Version.class,
				TimeZoneAdjustmentConverter.class,
				NamedConverterResolution.class } ) {
			try ( var input = type.getResourceAsStream( "/" + type.getName().replace( '.', '/' ) + ".class" ) ) {
				assertThat( input ).as( "loaded resource %s", type.getName() ).isNotNull();
				digest.update( input.readAllBytes() );
			}
		}
		return HexFormat.of().formatHex( digest.digest() );
	}

	static void mappings(MetadataImplementor metadata, Properties evidence) {
		for ( var entity : metadata.getEntityBindings() ) {
			mapping( metadata, entity.getIdentifier(), entity.getEntityName() + ".id", evidence );
			for ( var property : entity.getProperties() ) {
				mapping( metadata, property.getValue(), entity.getEntityName() + "." + property.getName(), evidence );
			}
		}
	}

	private static void mapping(MetadataImplementor metadata, Value value, String role, Properties evidence) {
		if ( value instanceof Collection collection ) {
			evidence.setProperty( "mapping." + role, collection.getCollectionTable().getName() + ":"
					+ collection.getCollectionSemantics().getCollectionClassification() );
			mapping( metadata, collection.getElement(), role + ".element", evidence );
			return;
		}
		evidence.setProperty( "mapping." + role, value.getType().getReturnedClass().getName() );
		for ( var column : value.getColumns() ) {
			evidence.setProperty( "mapping." + role + "." + column.getName(), column.getSqlType( metadata )
					+ ":code=" + column.getSqlTypeCode( metadata ) + ":precision=" + column.getPrecision()
					+ ":scale=" + column.getScale() );
		}
		if ( value instanceof Component component ) {
			for ( var property : component.getProperties() ) {
				mapping( metadata, property.getValue(), role + "." + property.getName(), evidence );
			}
		}
		else if ( value instanceof BasicValue basic ) {
			var resolution = basic.resolve();
			evidence.setProperty( "descriptor." + role, resolution.getDomainJavaType().getClass().getName()
					+ ":relational=" + resolution.getRelationalJavaType().getJavaTypeClass().getName()
					+ ":jdbc=" + resolution.getJdbcType().getClass().getName() );
		}
	}

	static void tuple(MetadataImplementor metadata, Value value, String companion, int sqlType, Class<?> domain) {
		assertThat( value ).isInstanceOf( Component.class );
		assertThat( value.getColumnSpan() ).isEqualTo( 2 );
		assertThat( value.getType().getReturnedClass() ).isEqualTo( domain );
		var column = value.getColumns().stream().filter( candidate -> candidate.getName().equals( companion ) )
				.findFirst().orElseThrow();
		assertThat( column.getSqlTypeCode( metadata ) ).isEqualTo( sqlType );
	}

	static Connection connect(Properties config, String zone) throws Exception {
		Class.forName( config.getProperty( "hibernate.connection.driver_class" ) );
		var properties = new Properties();
		properties.setProperty( "user", config.getProperty( "hibernate.connection.username", "" ) );
		properties.setProperty( "password", config.getProperty( "hibernate.connection.password", "" ) );
		// Driver-local limits; never change DriverManager's process-global timeout.
		properties.setProperty( "loginTimeout", "30" );
		properties.setProperty( "connectTimeout", "30" );
		properties.setProperty( "socketTimeout", "60" );
		var connection = DriverManager.getConnection( config.getProperty( "hibernate.connection.url" ), properties );
		try {
			connection.setNetworkTimeout( DIRECT, 60_000 );
			if ( config.containsKey( "schema" ) ) {
				connection.setSchema( config.getProperty( "schema" ) );
			}
			inspect( connection, zone, new Properties(), config );
			return connection;
		}
		catch (Throwable failure) {
			connection.close();
			throw failure;
		}
	}

	static void inspect(Connection connection, String zone, Properties evidence, Properties config) throws SQLException {
		observe( connection, zone, evidence );
		assertThat( connection.getCatalog() ).isEqualTo( config.getProperty( "expected.catalog" ) );
		assertThat( connection.getSchema() ).isEqualTo( config.getProperty( "schema",
				connection.getMetaData().getDatabaseProductName().equals( "H2" ) ? "PUBLIC" : "public" ) );
	}

	static void observe(Connection connection, String zone, Properties evidence) throws SQLException {
		var product = connection.getMetaData().getDatabaseProductName();
		boolean postgres = product.equals( "PostgreSQL" );
		assertThat( postgres || product.equals( "H2" ) ).isTrue();
		try ( var statement = connection.createStatement() ) {
			statement.setQueryTimeout( 30 );
			statement.execute( "set time zone '" + ZoneId.of( zone ).getId() + "'" );
			try ( var result = statement.executeQuery( postgres
					? "select current_setting('TimeZone'), pg_backend_pid(), backend_start::text "
							+ "from pg_stat_activity where pid=pg_backend_pid()"
					: "select setting_value, session_id(), 'H2 session' from information_schema.settings "
							+ "where setting_name='TIME ZONE'" ) ) {
				assertThat( result.next() ).isTrue();
				assertThat( ZoneId.of( result.getString( 1 ) ) ).isEqualTo( ZoneId.of( zone ) );
				evidence.setProperty( "db.zone", result.getString( 1 ) );
				evidence.setProperty( "db.session", result.getString( 2 ) );
				evidence.setProperty( "db.session.start", result.getString( 3 ) );
			}
		}
		evidence.setProperty( "db.product", product );
		evidence.setProperty( "db.version", connection.getMetaData().getDatabaseProductVersion() );
		evidence.setProperty( "driver.version", connection.getMetaData().getDriverVersion() );
		evidence.setProperty( "db.catalog", String.valueOf( connection.getCatalog() ) );
		evidence.setProperty( "db.schema", String.valueOf( connection.getSchema() ) );
	}

	static void physical(Properties config, String zone) throws Exception {
		try ( var connection = connect( config, zone ); var statement = connection.createStatement() ) {
			statement.setQueryTimeout( 30 );
			for ( int id : new int[] { 1, 2, 3, 4, 101 } ) {
				var expected = TemporalPreservationProcessModel.vector( id );
				try ( var result = statement.executeQuery( "select local_date, local_time, local_datetime, "
						+ "extract(epoch from instant_value), offset_time_utc, offset_time_seconds, "
						+ "extract(epoch from offset_datetime_utc), offset_datetime_seconds, "
						+ "extract(epoch from zoned_utc), zoned_id, extract(epoch from normalized_zoned), "
						+ "extract(epoch from adjusted_zoned) from tp_pc_handoff where id=" + id ) ) {
					assertThat( result.next() ).isTrue();
					assertThat( result.getObject( 1, LocalDate.class ) ).isEqualTo( expected.date );
					assertThat( result.getObject( 2, LocalTime.class ) ).isEqualTo( expected.time );
					assertThat( result.getObject( 3, LocalDateTime.class ) ).isEqualTo( expected.datetime );
					epoch( result.getBigDecimal( 4 ), expected.instant );
					if ( expected.offsetTime == null ) {
						assertThat( result.getObject( 5 ) ).isNull();
						assertThat( result.getObject( 6 ) ).isNull();
					}
					else {
						var utc = expected.offsetTime.withOffsetSameInstant( ZoneOffset.UTC ).toLocalTime();
						if ( result.getMetaData().getColumnType( 5 ) == Types.TIME_WITH_TIMEZONE ) {
							var stored = result.getObject( 5, OffsetTime.class );
							assertThat( stored.getOffset() ).isEqualTo( ZoneOffset.UTC );
							assertThat( stored.toLocalTime() ).isEqualTo( utc );
						}
						else {
							assertThat( result.getObject( 5, LocalTime.class ) ).isEqualTo( utc );
						}
						assertThat( result.getInt( 6 ) ).isEqualTo( expected.offsetTime.getOffset().getTotalSeconds() );
					}
					epoch( result.getBigDecimal( 7 ), expected.offsetDatetime == null ? null : expected.offsetDatetime.toInstant() );
					assertThat( result.getObject( 8 ) ).isEqualTo( expected.offsetDatetime == null
							? null : expected.offsetDatetime.getOffset().getTotalSeconds() );
					epoch( result.getBigDecimal( 9 ), expected.zoned == null ? null : expected.zoned.toInstant() );
					assertThat( result.getString( 10 ) ).isEqualTo( expected.zoned == null ? null : expected.zoned.getZone().getId() );
					epoch( result.getBigDecimal( 11 ), expected.instant );
					epoch( result.getBigDecimal( 12 ), expected.instant );
					assertThat( result.next() ).isFalse();
				}
			}
			try ( var result = statement.executeQuery( "select offset_time_seconds from tp_pc_handoff where id=999" ) ) {
				assertThat( result.next() ).isTrue();
				assertThat( result.getInt( 1 ) ).isEqualTo( 64801 );
			}
		}
	}

	private static void epoch(BigDecimal actual, Instant expected) {
		if ( expected == null ) {
			assertThat( actual ).isNull();
		}
		else {
			assertThat( actual ).isEqualByComparingTo( BigDecimal.valueOf( expected.getEpochSecond() ) );
		}
	}
}
