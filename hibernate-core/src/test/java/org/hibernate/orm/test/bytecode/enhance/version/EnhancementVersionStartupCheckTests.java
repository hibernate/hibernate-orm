package org.hibernate.orm.test.bytecode.enhance.version;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;

import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.bytecode.enhance.InconsistentEnhancementException;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.Version;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.bytecode.enhance.VersionMismatchException;
import org.hibernate.bytecode.enhance.spi.EnhancementInfo;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/// Tests for the check, made while a `SessionFactory` is built, that classes
/// carrying [EnhancementInfo] were enhanced by the version of Hibernate in use.
///
/// The "stale" classes here are not really enhanced. They only declare the
/// annotation, which is all the check reads.
///
/// @author Steve Ebersole
@ServiceRegistry
public class EnhancementVersionStartupCheckTests {
	private static final String STALE_VERSION = "0.0.0.Stale";
	private static final String OTHER_STALE_VERSION = "0.0.1.Stale";

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void staleEntityIsRejected(ServiceRegistryScope registryScope) {
		final var mismatch = bootExpectingMismatch( registryScope, StaleEntity.class );

		assertThat( mismatch.getTypeName() ).isEqualTo( StaleEntity.class.getName() );
		assertThat( mismatch.getEnhancementVersion() ).isEqualTo( STALE_VERSION );
		assertThat( mismatch.getRuntimeVersion() ).isEqualTo( Version.getVersionString() );
		assertThat( mismatch.getMessage() )
				.contains( StaleEntity.class.getName() )
				.contains( STALE_VERSION )
				.contains( Version.getVersionString() )
				.contains( "enhance the class again" );
		assertThat( mismatch.getSuppressed() ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void staleMappedSuperclassIsRejected(ServiceRegistryScope registryScope) {
		final var mismatch = bootExpectingMismatch( registryScope, CleanSubEntity.class );

		assertThat( mismatch.getTypeName() ).isEqualTo( StaleMappedSuperclass.class.getName() );
		assertThat( mismatch.getSuppressed() ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void staleEmbeddableUsedTwiceIsReportedOnce(ServiceRegistryScope registryScope) {
		final var mismatch = bootExpectingMismatch( registryScope, CleanOwnerEntity.class );

		assertThat( mismatch.getTypeName() ).isEqualTo( StaleEmbeddable.class.getName() );
		assertThat( mismatch.getSuppressed() ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void staleXmlMappedEntityIsRejected(ServiceRegistryScope registryScope) {
		final var sources = new MappingSources()
				.addMappingResource( "org/hibernate/orm/test/bytecode/enhance/version/stale-entity.orm.xml" );

		final var mismatch = catchThrowableOfType(
				VersionMismatchException.class,
				() -> SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
						registryScope.getRegistry(),
						sources
					) ).close()
		);

		assertThat( mismatch ).isNotNull();
		assertThat( mismatch.getTypeName() ).isEqualTo( XmlStaleEntity.class.getName() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void allStaleClassesAreReportedTogether(ServiceRegistryScope registryScope) {
		final var mismatch = bootExpectingMismatch(
				registryScope,
				StaleEntity.class,
				AnotherStaleEntity.class,
				CleanEntity.class
		);

		// ordered by class name
		assertThat( mismatch.getTypeName() ).isEqualTo( AnotherStaleEntity.class.getName() );
		assertThat( mismatch.getEnhancementVersion() ).isEqualTo( OTHER_STALE_VERSION );
		assertThat( mismatch.getSuppressed() ).hasSize( 1 );
		assertThat( mismatch.getSuppressed()[0] ).isInstanceOf( VersionMismatchException.class );
		assertThat( ( (VersionMismatchException) mismatch.getSuppressed()[0] ).getTypeName() )
				.isEqualTo( StaleEntity.class.getName() );
		assertThat( mismatch.getMessage() )
				.contains( AnotherStaleEntity.class.getName() )
				.contains( OTHER_STALE_VERSION )
				.contains( StaleEntity.class.getName() )
				.contains( STALE_VERSION )
				.contains( Version.getVersionString() )
				.contains( "enhance the classes again" )
				.doesNotContain( CleanEntity.class.getName() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void ignoredVersionIsAccepted(ServiceRegistryScope registryScope) {
		boot( registryScope, IgnoredVersionEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void classWithoutEnhancementInfoIsAccepted(ServiceRegistryScope registryScope) {
		boot( registryScope, CleanEntity.class );
	}

	/// Tooling such as schema export builds a model from mappings alone,
	/// without the classes they name.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void classlessToolingMappingsSkipEnhancementChecks(ServiceRegistryScope registryScope) {
		final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata(
				registryScope.getRegistry(),
				new MappingSources().addMappingResource( "org/hibernate/orm/test/bytecode/enhance/version/unloadable-entity.orm.xml" )
			);

		// as schema export does
		metadata.validate();

		assertThat( metadata.getEntityBindings() ).hasSize( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void staleClassesAreRejectedAfterIndependentArchiveRestores() {
		final var models = Map.of(
				StaleEntity.class, StaleEntity.class,
				CleanSubEntity.class, StaleMappedSuperclass.class,
				CleanOwnerEntity.class, StaleEmbeddable.class
		);
		for ( var model : models.entrySet() ) {
			final var archive = archive( model.getKey() );
			for ( var consumer = 0; consumer < 2; consumer++ ) {
				try ( var registry = ServiceRegistryUtil.serviceRegistry() ) {
					final var restored = MetadataSerialization.read( new ByteArrayInputStream( archive ) ).restore( registry );
					final var mismatch = catchThrowableOfType(
							VersionMismatchException.class,
							() -> restored.buildSessionFactory().close()
					);
					assertThat( mismatch ).isNotNull();
					assertThat( mismatch.getTypeName() ).isEqualTo( model.getValue().getName() );
					assertThat( mismatch.getEnhancementVersion() ).isEqualTo( STALE_VERSION );
				}
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void inconsistentEnhancementIsRejectedAfterIndependentArchiveRestores() {
		final var archive = archive( CleanEntity.class, ArchiveTrackedChild.class );
		for ( var consumer = 0; consumer < 2; consumer++ ) {
			try ( var registry = ServiceRegistryUtil.serviceRegistry() ) {
				final var restored = MetadataSerialization.read( new ByteArrayInputStream( archive ) ).restore( registry );
				assertThatThrownBy( () -> restored.buildSessionFactory().close() )
						.isInstanceOf( InconsistentEnhancementException.class )
						.hasMessageContaining( CleanEntity.class.getName() )
						.hasMessageContaining( ArchiveTrackedChild.class.getName() );
			}
		}
	}

	private static byte[] archive(Class<?>... classes) {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, classes );
			final var output = new ByteArrayOutputStream();
			MetadataSerialization.serialize( metadata ).writeTo( output );
			return output.toByteArray();
		}
	}

	@Entity(name = "ArchiveTrackedChild")
	@EnhancementInfo(version = "ignore", includesDirtyChecking = true, includesAssociationManagement = false)
	public static class ArchiveTrackedChild extends CleanEntity {
	}

	private static void boot(ServiceRegistryScope registryScope, Class<?>... classes) {
		SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata( registryScope.getRegistry(), classes ) )
				.close();
	}

	private static VersionMismatchException bootExpectingMismatch(
			ServiceRegistryScope registryScope,
			Class<?>... classes) {
		final var mismatch = catchThrowableOfType(
				VersionMismatchException.class,
				() -> boot( registryScope, classes )
		);
		assertThat( mismatch ).isNotNull();
		return mismatch;
	}

	@Entity(name = "StaleEntity")
	@EnhancementInfo(version = STALE_VERSION, includesDirtyChecking = false, includesAssociationManagement = false)
	public static class StaleEntity {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "AnotherStaleEntity")
	@EnhancementInfo(version = OTHER_STALE_VERSION, includesDirtyChecking = false, includesAssociationManagement = false)
	public static class AnotherStaleEntity {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "IgnoredVersionEntity")
	@EnhancementInfo(version = "ignore", includesDirtyChecking = false, includesAssociationManagement = false)
	public static class IgnoredVersionEntity {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "CleanEntity")
	public static class CleanEntity {
		@Id
		private Integer id;
		private String name;
	}

	@MappedSuperclass
	@EnhancementInfo(version = STALE_VERSION, includesDirtyChecking = false, includesAssociationManagement = false)
	public static class StaleMappedSuperclass {
		@Id
		private Integer id;
	}

	@Entity(name = "CleanSubEntity")
	public static class CleanSubEntity extends StaleMappedSuperclass {
		private String name;
	}

	@Embeddable
	@EnhancementInfo(version = STALE_VERSION, includesDirtyChecking = false, includesAssociationManagement = false)
	public static class StaleEmbeddable {
		private String street;
	}

	@Entity(name = "CleanOwnerEntity")
	public static class CleanOwnerEntity {
		@Id
		private Integer id;
		@Embedded
		private StaleEmbeddable home;
		@Embedded
		@AttributeOverride(name = "street", column = @Column(name = "work_street"))
		private StaleEmbeddable work;
	}

	@EnhancementInfo(version = STALE_VERSION, includesDirtyChecking = false, includesAssociationManagement = false)
	public static class XmlStaleEntity {
		private Integer id;
		private String name;
	}
}
