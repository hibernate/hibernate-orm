package org.hibernate.orm.test.agent.filters;

import org.hibernate.boot.MetadataSources;
import org.hibernate.bytecode.enhance.internal.BytecodeEnhancementLogging;
import org.hibernate.engine.spi.Managed;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.orm.test.agent.filters.acme.AcmeModel;
import org.hibernate.orm.test.agent.filters.acme.excluded.ExcludedModel;
import org.hibernate.orm.test.agent.filters.acmestore.AcmestoreModel;
import org.hibernate.orm.test.agent.filters.elsewhere.ElsewhereModel;
import org.hibernate.orm.test.agent.filters.other.OtherModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO;

/// Tests the Java agent started with
/// `include=...filters.acme,...filters.other;exclude=...filters.acme.excluded`.
/// The models live in packages of their own, since the package is what is tested.
///
/// @author Steve Ebersole
@MessageKeyInspection(
		messageKey = "HHH90009043",
		logger = @Logger(loggerName = BytecodeEnhancementLogging.LOGGER_NAME)
)
public class FilterTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classesOfIncludedPackagesAreEnhanced() {
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( AcmeModel.Included.class );
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( OtherModel.Other.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classesOutsideIncludedPackagesAreNotEnhanced() {
		assertThat( Managed.class.isAssignableFrom( ElsewhereModel.Outside.class ) ).isFalse();
		// "acme" is a package, not a prefix of a name
		assertThat( Managed.class.isAssignableFrom( AcmestoreModel.Lookalike.class ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void exclusionWinsOverInclusion() {
		assertThat( Managed.class.isAssignableFrom( ExcludedModel.Excluded.class ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classesLeftAloneWorkAndAreReported(MessageKeyWatcher notEnhanced) {
		notEnhanced.reset();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( HBM2DDL_AUTO, "create-drop" )
				.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( AcmeModel.Included.class )
						.addAnnotatedClass( ExcludedModel.Excluded.class )
						.addAnnotatedClass( ElsewhereModel.Outside.class )
						.buildMetadata()
						.buildSessionFactory() ) {
			factory.inTransaction( session -> {
				final var excluded = new ExcludedModel.Excluded();
				excluded.setId( 1L );
				excluded.setName( "initial" );
				session.persist( excluded );
			} );
			factory.inTransaction( session -> session.find( ExcludedModel.Excluded.class, 1L ).setName( "changed" ) );
			final String name = factory.fromTransaction( session -> session.find( ExcludedModel.Excluded.class, 1L ).getName() );
			assertThat( name ).isEqualTo( "changed" );
		}

		assertThat( notEnhanced.getTriggeredMessages() )
				.hasSize( 2 )
				.anyMatch( message -> message.contains( "[" + ExcludedModel.Excluded.class.getName() + "]" ) )
				.anyMatch( message -> message.contains( "[" + ElsewhereModel.Outside.class.getName() + "]" ) );
	}
}
