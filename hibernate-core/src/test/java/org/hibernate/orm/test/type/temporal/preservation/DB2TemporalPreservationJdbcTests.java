package org.hibernate.orm.test.type.temporal.preservation;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.type.internal.DB2LocalDateTimeAsTextJdbcType;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.LocalDateTimeJavaType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.ZONES;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.execute;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.inConnection;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.readExpression;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.scalar;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.writeExpression;

/// Exercises Db2's production text carrier after parameter description,
/// across independently initialized connections, and in generated ORM SQL.
///
/// @author Steve Ebersole
@RequiresDialect(value = DB2Dialect.class, matchSubTypes = false)
@ServiceRegistry(settings = @Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"))
@DomainModel(annotatedClasses = DB2TemporalPreservationJdbcTests.DateTimeRow.class)
@SessionFactory
class DB2TemporalPreservationJdbcTests {
	@BeforeEach
	void createSchema(SessionFactoryScope scope) {
		scope.getSessionFactory();
	}
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static final DB2LocalDateTimeAsTextJdbcType TYPE = DB2LocalDateTimeAsTextJdbcType.INSTANCE;
	private static final DateTimeFormatter TEXT = DateTimeFormatter.ofPattern( "uuuu-MM-dd HH:mm:ss.SSSSSSSSS", Locale.ROOT );
	private static final LocalDateTime SAMPLE = LocalDateTime.of( 2021, 3, 14, 2, 30, 0, 123_456_789 );
	private static final List<LocalDateTime> VALUES = List.of(
			LocalDateTime.of( 1, 1, 1, 0, 0 ), LocalDateTime.of( 1582, 10, 4, 12, 0 ),
			LocalDateTime.of( 1582, 10, 10, 12, 0 ), LocalDateTime.of( 1582, 10, 15, 0, 0 ),
			LocalDateTime.of( 1883, 11, 18, 12, 0 ), LocalDateTime.of( 1970, 1, 1, 0, 0 ),
			SAMPLE, LocalDateTime.of( 2021, 11, 7, 1, 30 ),
			LocalDateTime.of( 2021, 12, 31, 23, 59, 59, 999_999_999 ),
			LocalDateTime.of( 9999, 12, 31, 23, 59, 59, 999_999_999 )
	);

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void describedParametersPreserveLocalDateTime() {
		for ( String writerZone : ZONES ) {
			final Connection[] writer = new Connection[1];
			inConnection( writerZone, null, (connection, options) -> {
				writer[0] = connection;
				try ( var statement = connection.prepareStatement( "insert into tp_db2_jdbc (id, ts) values (?, " + writeExpression( TYPE ) + ")" ) ) {
					describe( statement, 2 );
					for ( int i = 0; i < VALUES.size(); i++ ) {
						statement.setInt( 1, i );
						bind( statement, 2, VALUES.get( i ), options );
						assertThat( statement.executeUpdate() ).isEqualTo( 1 );
					}
				}
			} );
			for ( String readerZone : ZONES ) {
				inConnection( readerZone, null, (connection, options) -> {
					assertThat( connection ).isNotSameAs( writer[0] );
					for ( int i = 0; i < VALUES.size(); i++ ) {
						assertThat( read( connection, options, i ) ).as( "%s -> %s, row %s", writerZone, readerZone, i ).isEqualTo( VALUES.get( i ) );
						assertThat( scalar( connection, "select count(*) from tp_db2_jdbc where id=" + i + " and ts=timestamp '" + TEXT.format( VALUES.get( i ) ) + "'" ) ).isEqualTo( "1" );
					}
				} );
			}
			inConnection( "UTC", null, (connection, options) -> execute( connection, "delete from tp_db2_jdbc" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void reusedAndBatchedParametersPreserveValuesAndNulls() {
		final var original = Locale.getDefault();
		try {
			for ( var locale : List.of( Locale.ROOT, Locale.forLanguageTag( "th-TH-u-nu-thai" ), Locale.forLanguageTag( "ar-SA" ) ) ) {
				Locale.setDefault( locale );
				inConnection( "America/New_York", null, (connection, options) -> {
					final var values = Arrays.asList( VALUES.get( 2 ), null, SAMPLE );
					try ( var statement = connection.prepareStatement( "insert into tp_db2_jdbc (id, ts) values (?, " + writeExpression( TYPE ) + ")" ) ) {
						describe( statement, 2 );
						for ( int batch = 0; batch < 2; batch++ ) {
							for ( int i = 0; i < values.size(); i++ ) {
								statement.setInt( 1, batch * 3 + i );
								bind( statement, 2, values.get( i ), options );
								if ( batch == 0 ) {
									assertThat( statement.executeUpdate() ).isEqualTo( 1 );
								}
								else {
									statement.addBatch();
								}
							}
							if ( batch == 1 ) {
								assertThat( statement.executeBatch() ).hasSize( 3 );
							}
						}
					}
				} );
				inConnection( "Asia/Kathmandu", null, (connection, options) -> {
					for ( int i = 0; i < 6; i++ ) {
						final var expected = Arrays.asList( VALUES.get( 2 ), null, SAMPLE ).get( i % 3 );
						assertThat( read( connection, options, i ) ).as( "%s row %s", locale, i ).isEqualTo( expected );
						final String predicate = expected == null ? "ts is null" : "ts=timestamp '" + TEXT.format( expected ) + "'";
						assertThat( scalar( connection, "select count(*) from tp_db2_jdbc where id=" + i + " and " + predicate ) ).isEqualTo( "1" );
					}
					execute( connection, "delete from tp_db2_jdbc" );
				} );
			}
		}
		finally {
			Locale.setDefault( original );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void parametersPreserveValuesInSqlExpressions() {
		inConnection( "America/New_York", null, (connection, options) -> {
			execute( connection, "insert into tp_db2_jdbc values (1, timestamp '2021-03-14 02:30:00.123456789'), (2, timestamp '1970-01-01 00:00:00'), (3, null)" );
			for ( String predicate : List.of(
					"ts = #", "ts between # and #", "ts in (#, #)",
					"ts >= # and ts < # + 1 second", "year(ts)=year(#) and ts=#",
					"coalesce(ts,#)=# and id=1", "id in (select id from tp_db2_jdbc where ts=#)",
					"ts=(select max(#) from sysibm.sysdummy1)", "ts=case when 1=1 then # else # end" ) ) {
				try ( var statement = connection.prepareStatement( "select count(*) from tp_db2_jdbc where " + predicate.replace( "#", writeExpression( TYPE ) ) ) ) {
					bindAll( statement, SAMPLE, options );
					try ( var result = statement.executeQuery() ) {
						assertThat( result.next() ).isTrue();
						assertThat( result.getInt( 1 ) ).as( predicate ).isEqualTo( 1 );
					}
				}
			}
			for ( String predicate : List.of( "# is null", "ts=#" ) ) {
				try ( var statement = connection.prepareStatement( "select count(*) from tp_db2_jdbc where " + predicate.replace( "#", writeExpression( TYPE ) ) ) ) {
					bindAll( statement, null, options );
					try ( var result = statement.executeQuery() ) {
						assertThat( result.next() ).isTrue();
						assertThat( result.getInt( 1 ) ).isEqualTo( predicate.contains( "is null" ) ? 3 : 0 );
					}
					bindAll( statement, SAMPLE, options );
					try ( var result = statement.executeQuery() ) {
						assertThat( result.next() ).isTrue();
						assertThat( result.getInt( 1 ) ).isEqualTo( predicate.contains( "is null" ) ? 0 : 1 );
					}
				}
			}
			try ( var statement = connection.prepareStatement( "values " + readExpression( TYPE, writeExpression( TYPE ) ) ) ) {
				bindAll( statement, SAMPLE, options );
				try ( var result = statement.executeQuery() ) {
					assertThat( result.next() ).isTrue();
					assertThat( TYPE.getExtractor( LocalDateTimeJavaType.INSTANCE ).extract( result, 1, options ) ).isEqualTo( SAMPLE );
				}
			}
			try ( var statement = connection.prepareStatement( "update tp_db2_jdbc set ts=" + writeExpression( TYPE ) + " where id=2" ) ) {
				bindAll( statement, SAMPLE, options );
				assertThat( statement.executeUpdate() ).isEqualTo( 1 );
			}
			assertThat( scalar( connection, "select count(*) from tp_db2_jdbc where id=2 and ts=timestamp '2021-03-14 02:30:00.123456789'" ) ).isEqualTo( "1" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void ormPredicatesAndAssignmentsUseTheSelectedCarrier(SessionFactoryScope scope) {
		assertThat( scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( DateTimeRow.class )
				.findAttributeMapping( "value" ).getSingleJdbcMapping().getJdbcType() ).isSameAs( TYPE );
		scope.inTransaction( session -> session.persist( new DateTimeRow( 1, SAMPLE ) ) );
		scope.inTransaction( session -> {
			for ( String predicate : List.of( "r.value=:v", "r.value between :v and :v", "r.value in (:v)" ) ) {
				assertThat( session.createSelectionQuery( "select r.value from DateTimeRow r where " + predicate, LocalDateTime.class )
						.setParameter( "v", SAMPLE ).getResultList() ).containsExactly( SAMPLE );
			}
			assertThat( session.createMutationQuery( "update DateTimeRow r set r.value=:v where r.id=1" )
					.setParameter( "v", VALUES.get( 2 ) ).executeUpdate() ).isEqualTo( 1 );
		} );
		scope.inTransaction( session -> assertThat( session.find( DateTimeRow.class, 1 ).value ).isEqualTo( VALUES.get( 2 ) ) );
	}

	private static void describe(PreparedStatement statement, int index) throws SQLException {
		assertThat( statement.getParameterMetaData().getParameterType( index ) )
				.isIn( Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR );
	}

	private static void bindAll(PreparedStatement statement, LocalDateTime value, WrapperOptions options) throws SQLException {
		final int count = statement.getParameterMetaData().getParameterCount();
		for ( int i = 1; i <= count; i++ ) {
			describe( statement, i );
			bind( statement, i, value, options );
		}
	}

	private static void bind(PreparedStatement statement, int index, LocalDateTime value, WrapperOptions options) throws SQLException {
		TYPE.getBinder( LocalDateTimeJavaType.INSTANCE ).bind( statement, value, index, options );
	}

	private static LocalDateTime read(Connection connection, WrapperOptions options, int id) throws SQLException {
		try ( var statement = connection.prepareStatement( "select " + readExpression( TYPE, "ts" ) + " from tp_db2_jdbc where id=?" ) ) {
			statement.setInt( 1, id );
			try ( var result = statement.executeQuery() ) {
				assertThat( result.next() ).isTrue();
				return TYPE.getExtractor( LocalDateTimeJavaType.INSTANCE ).extract( result, 1, options );
			}
		}
	}

	@Entity(name = "DateTimeRow")
	@Table(name = "tp_db2_jdbc")
	static class DateTimeRow {
		@Id
		Integer id;
		@Column(name = "ts", secondPrecision = 9)
		LocalDateTime value;

		DateTimeRow() {
		}

		DateTimeRow(Integer id, LocalDateTime value) {
			this.id = id;
			this.value = value;
		}
	}
}
