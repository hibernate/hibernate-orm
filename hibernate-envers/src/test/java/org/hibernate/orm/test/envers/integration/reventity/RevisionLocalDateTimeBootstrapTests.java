package org.hibernate.orm.test.envers.integration.reventity;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.hibernate.MappingException;
import org.hibernate.boot.MetadataSources;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.dialect.type.spi.TemporalPreservation;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.envers.configuration.EnversSettings;
import org.hibernate.envers.strategy.internal.DefaultAuditStrategy;
import org.hibernate.envers.strategy.internal.ValidityAuditStrategy;
import org.hibernate.query.sqm.mutation.internal.temptable.GlobalTemporaryTableStrategy;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.LocalDateTimeJdbcType;
import org.hibernate.type.descriptor.jdbc.TimestampJdbcType;
import org.hibernate.mapping.BasicValue;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Actual revision mappings with no attempted JDBC acquisition, including failures.
/// Synthetic loss reports test guards and do not qualify a provider.
///
/// @author Steve Ebersole
class RevisionLocalDateTimeBootstrapTests {
	static Stream<Arguments> profiles() {
		return Stream.of( H2Dialect.class, SybaseASEDialect.class, LosingDialect.class ).flatMap( dialect ->
				Stream.of( false, true ).flatMap( enabled ->
						Stream.of( DefaultAuditStrategy.class, ValidityAuditStrategy.class )
								.map( strategy -> Arguments.of( dialect, enabled, strategy.getName() ) ) ) );
	}

	@ParameterizedTest
	@MethodSource("profiles")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void bootstrapWithoutJdbc(Class<? extends Dialect> dialectClass, boolean enabled, String strategy) throws Exception {
		var attempts = new AtomicInteger();
		var guard = mock( ConnectionProvider.class );
		when( guard.getConnection() ).thenAnswer( invocation -> {
			attempts.incrementAndGet();
			throw new SQLException( "No bootstrap JDBC" );
		} );
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.addService( ConnectionProvider.class, guard )
				.applySetting( AvailableSettings.DIALECT, dialectClass.getConstructor().newInstance() )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.applySetting( AvailableSettings.TEMPORAL_PRESERVATION, enabled )
				.applySetting( AvailableSettings.JAVA_TIME_USE_DIRECT_JDBC, enabled )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" )
				.applySetting( GlobalTemporaryTableStrategy.CREATE_ID_TABLES, false )
				.applySetting( GlobalTemporaryTableStrategy.DROP_ID_TABLES, false )
				.applySetting( AvailableSettings.USE_SECOND_LEVEL_CACHE, false )
				.applySetting( EnversSettings.AUDIT_STRATEGY, strategy ).build() ) {
			var sources = new MetadataSources( registry )
					.addAnnotatedClass( PreservedLocalDateTimeTest.Item.class )
					.addAnnotatedClass( PreservedLocalDateTimeTest.Revision.class );
			if ( enabled && dialectClass != H2Dialect.class ) {
				assertThatThrownBy( () -> {
					try ( var ignored = sources.buildMetadata().buildSessionFactory() ) {
					}
				} ).isInstanceOf( MappingException.class )
						.hasMessageContaining( "timestamp" )
						.hasMessageContaining( "LocalDateTime" )
						.hasMessageContaining( "DATE" )
						.hasMessageContaining( dialectClass == LosingDialect.class ? "LocalDateTimeJdbcType" : "TimestampJdbcType" )
						.hasMessageContaining( dialectClass == LosingDialect.class ? "known to lose" : "not been established" );
			}
			else {
				var metadata = sources.buildMetadata();
				var value = (BasicValue) metadata.getEntityBinding( PreservedLocalDateTimeTest.Revision.class.getName() )
						.getProperty( "timestamp" ).getValue();
				assertThat( value.resolve().getRelationalJavaType().getJavaTypeClass() ).isEqualTo( LocalDateTime.class );
				assertThat( value.resolve().getJdbcType() ).isExactlyInstanceOf( enabled ? LocalDateTimeJdbcType.class : TimestampJdbcType.class );
				try ( var factory = (SessionFactoryImplementor) metadata.buildSessionFactory() ) {
					assertThat( factory.getSessionFactoryOptions().isTemporalPreservationEnabled() ).isEqualTo( enabled );
				}
			}
		}
		finally {
			assertThat( attempts.get() ).isZero();
		}
	}

	public static class LosingDialect extends H2Dialect {
		@Override
		public TemporalPreservation getTemporalPreservation(JavaType<?> javaType, JdbcType jdbcType) {
			return new TemporalPreservation(
					TemporalPreservation.Level.UNSUPPORTED,
					TemporalPreservation.Level.UNSUPPORTED,
					TemporalPreservation.Level.UNSUPPORTED,
					TemporalPreservation.Level.UNSUPPORTED,
					TemporalPreservation.Level.UNSUPPORTED,
					null,
					null,
					null
			);
		}
	}
}
