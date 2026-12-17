package org.hibernate.orm.test.mapping.encrypted;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.Session;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.transaction.TransactionUtil;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Encryption archives retain mapping declarations and recreate consumer runtime state.
///
/// @author Steve Ebersole
@BaseUnitTest
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
class EncryptedArchiveTest {
	@ParameterizedTest
	@CsvSource({ "false,database,false", "true,database,false", "false,jvm,false", "true,jvm,false",
			"false,database,true", "true,database,true", "false,jvm,true", "true,jvm,true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void initializedOriginalAndIndependentRestoresUseConsumerKeys(
			boolean tenantSpecific,
			String execution,
			boolean reverseSourceOrder
	) {
		final var archive = new ByteArrayOutputStream();
		final var originalKey = key( 1 );
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( AvailableSettings.ENCRYPTION_EXECUTION, execution )
				.applySetting( AvailableSettings.ENCRYPTION_KEY, originalKey )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var primary = tenantSpecific ? TenantSecret.class : Secret.class;
			final var classes = reverseSourceOrder ? new Class<?>[] { OtherSecret.class, primary }
					: new Class<?>[] { primary, OtherSecret.class };
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, classes );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				try ( var session = openSession( factory, tenantSpecific ) ) {
					TransactionUtil.inTransaction(
							session.unwrap( SessionImplementor.class ),
							(SessionImplementor prepared) -> EncryptionTestSupport.prepare( prepared )
					);
				}
				verifyIo( factory, tenantSpecific );
				final var auxiliaryCommands = auxiliaryCreateCommands( metadata );
				MetadataSerialization.serialize( metadata ).writeTo( archive );
				assertThat( new String( archive.toByteArray(), StandardCharsets.ISO_8859_1 ) )
						.doesNotContain( originalKey );
				try ( var conflicting = ServiceRegistryUtil.serviceRegistryBuilder()
						.applySetting( AvailableSettings.ENCRYPTION_EXECUTION, execution.equals( "jvm" ) ? "database" : "jvm" )
						.build() ) {
					assertThatThrownBy( () -> MetadataSerialization.read(
							new ByteArrayInputStream( archive.toByteArray() ) ).restore( conflicting ) )
							.hasStackTraceContaining( "Encryption execution mode conflicts with archived mappings" );
				}
				for ( int i = 2; i <= 3; i++ ) {
					final var consumerKey = Base64.getDecoder().decode( key( i ) );
					final var requests = new AtomicInteger();
					final KeyManager keyManagement = request -> {
						requests.incrementAndGet();
						assertThat( request.tenantIdentifier() ).isIn( null, "acme" );
						final var supplied = consumerKey.clone();
						request.supply( supplied );
						Arrays.fill( supplied, (byte) 0 );
					};
					try ( var consumer = ServiceRegistryUtil.serviceRegistryBuilder()
							.applySetting( AvailableSettings.ENCRYPTION_KEY_MANAGER, keyManagement )
							.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" ).build() ) {
						final var restored = MetadataSerialization.read(
								new ByteArrayInputStream( archive.toByteArray() )
						).restore( consumer );
						assertThat( auxiliaryCreateCommands( restored.getMetadata() ) ).isEqualTo( auxiliaryCommands );
						if ( execution.equals( "jvm" ) ) {
							assertThat( consumer.requireService( ConfigurationService.class ).getSettings() )
									.containsEntry( AvailableSettings.ENCRYPTION_KEY_MANAGER, "****" );
							assertThatThrownBy( () -> consumer.requireService( KeySource.class )
									.request( new KeyRequest.Database( null, 1 ) ) ).isInstanceOf( ClassCastException.class );
						}
						try ( var restoredFactory = restored.buildSessionFactory() ) {
							verifyIo( restoredFactory, tenantSpecific );
							assertThat( requests.get() ).isPositive();
						}
					}
				}
				verifyIo( factory, tenantSpecific );
			}
		}
	}

	private static List<String> auxiliaryCreateCommands(Metadata metadata) {
		final var database = metadata.getDatabase();
		final var context = SqlStringGenerationContextImpl.fromConfigurationMap(
				database.getJdbcEnvironment(),
				database,
				Map.of()
		);
		return database.getAuxiliaryDatabaseObjects().stream()
				.flatMap( object -> Arrays.stream( object.sqlCreateStrings( context ) ) )
				.toList();
	}

	private static String key(int value) {
		final var bytes = new byte[32];
		Arrays.fill( bytes, (byte) value );
		return Base64.getEncoder().encodeToString( bytes );
	}

	private static Session openSession(SessionFactory factory, boolean tenantSpecific) {
		return tenantSpecific
				? factory.withOptions().tenantIdentifier( "acme" ).openSession()
				: factory.openSession();
	}

	private static void verifyIo(SessionFactory factory, boolean tenantSpecific) {
		verifyIo(
				factory,
				tenantSpecific ? "ArchiveTenantSecret" : "ArchiveSecret",
				tenantSpecific ? new TenantSecret() : new Secret(),
				tenantSpecific
		);
		verifyIo( factory, "ArchiveOtherSecret", new OtherSecret(), tenantSpecific );
	}

	private static void verifyIo(SessionFactory factory, String entityName, BaseSecret secret, boolean tenantSpecific) {
		try ( var session = openSession( factory, tenantSpecific ) ) {
			final var transaction = session.beginTransaction();
			secret.id = 1;
			secret.text = "archive secret";
			secret.other = "another context";
			session.persist( secret );
			transaction.commit();
		}
		try ( var session = openSession( factory, tenantSpecific ) ) {
			final var transaction = session.beginTransaction();
			assertThat( session.createQuery( "from " + entityName + " where text = :value", BaseSecret.class )
					.setParameter( "value", "archive secret" ).getSingleResult().text ).isEqualTo( "archive secret" );
			assertThat( session.createQuery( "from " + entityName + " where other = :value", BaseSecret.class )
					.setParameter( "value", "another context" ).getSingleResult().other ).isEqualTo( "another context" );
			session.createMutationQuery( "delete from " + entityName ).executeUpdate();
			transaction.commit();
		}
	}

	@MappedSuperclass
	static class BaseSecret {
		@Id
		Integer id;

		@Encrypted(indexColumn = "secret_index")
		@Column(name = "secret_value")
		String text;

		@Encrypted(context = "archive.other", indexColumn = "other_index")
		String other;
	}
	@Entity(name = "ArchiveSecret")
	static class Secret extends BaseSecret {
	}

	@Entity(name = "ArchiveOtherSecret")
	static class OtherSecret extends BaseSecret {
	}

	@Entity(name = "ArchiveTenantSecret")
	static class TenantSecret extends BaseSecret {
		@TenantId
		String tenant;
	}

}
