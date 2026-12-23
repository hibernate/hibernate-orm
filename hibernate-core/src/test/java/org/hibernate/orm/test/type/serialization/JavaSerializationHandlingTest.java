package org.hibernate.orm.test.type.serialization;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.HibernateException;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.cfg.Environment;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// Tests interpretation of [MappingSettings#JAVA_SERIALIZATION].
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-21484")
public class JavaSerializationHandlingTest {

	@Test
	void testValues() {
		assertThat( JavaSerializationHandling.interpret( null ) ).isEqualTo( JavaSerializationHandling.DISALLOW );
		for ( var handling : JavaSerializationHandling.values() ) {
			assertThat( JavaSerializationHandling.interpret( handling ) ).isEqualTo( handling );
			assertThat( JavaSerializationHandling.interpret( handling.name() ) ).isEqualTo( handling );
		}
		assertThat( JavaSerializationHandling.interpret( "allow" ) ).isEqualTo( JavaSerializationHandling.ALLOW );
		assertThat( JavaSerializationHandling.interpret( "Warn" ) ).isEqualTo( JavaSerializationHandling.WARN );
		assertThat( JavaSerializationHandling.interpret( "disallow" ) ).isEqualTo( JavaSerializationHandling.DISALLOW );
	}

	@Test
	void testUnrecognizedValue() {
		assertThatThrownBy( () -> JavaSerializationHandling.interpret( "true" ) )
				.isInstanceOf( HibernateException.class )
				.hasMessageContaining( MappingSettings.JAVA_SERIALIZATION )
				.hasMessageContaining( "'allow', 'warn', or 'disallow'" );
		assertThatThrownBy( () -> JavaSerializationHandling.interpret( Boolean.TRUE ) )
				.isInstanceOf( HibernateException.class );
	}

	@Test
	void testUnrecognizedValueFailsStartup() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JAVA_SERIALIZATION, "sometimes" )
				.build() ) {
			assertThatThrownBy( () -> MetadataBuildingHelper.buildMetadata( registry, new MappingSources() ) )
					.isInstanceOf( HibernateException.class )
					.hasMessageContaining( "sometimes" );
		}
	}

	@Test
	void testSessionFactoryOption() {
		assertOption( "disallow", JavaSerializationHandling.DISALLOW );
		assertOption( "warn", JavaSerializationHandling.WARN );
		assertOption( JavaSerializationHandling.ALLOW, JavaSerializationHandling.ALLOW );
	}

	@Test
	void testSessionFactoryOptionDefault() {
		assumeFalse( Environment.getProperties().containsKey( MappingSettings.JAVA_SERIALIZATION ),
				"The test configuration of this database sets the option" );
		assertOption( null, JavaSerializationHandling.DISALLOW );
	}

	private static void assertOption(Object setting, JavaSerializationHandling expected) {
		final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
		if ( setting != null ) {
			builder.applySetting( MappingSettings.JAVA_SERIALIZATION, setting );
		}
		try ( var registry = builder.build();
				var sessionFactory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingHelper.buildMetadata( registry, new MappingSources() ) ) ) {
			assertThat( sessionFactory.unwrap( SessionFactoryImplementor.class )
					.getSessionFactoryOptions().getJavaSerializationHandling() ).isEqualTo( expected );
			sessionFactory.inSession( session ->
					assertThat( session.unwrap( SharedSessionContractImplementor.class )
							.getJavaSerializationHandling() ).isEqualTo( expected ) );
		}
	}
}
