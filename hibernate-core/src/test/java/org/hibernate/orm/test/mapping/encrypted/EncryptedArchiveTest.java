package org.hibernate.orm.test.mapping.encrypted;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.SessionFactory;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Encryption archives retain mapping declarations and recreate consumer runtime state.
///
/// @author Steve Ebersole
@BaseUnitTest
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
class EncryptedArchiveTest {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void initializedOriginalAndIndependentRestoresUseConsumerKeys(boolean tenantSpecific) {
		final var archive = new ByteArrayOutputStream();
		final var originalKey = key( 1 );
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( AvailableSettings.ENCRYPTION_KEY, originalKey )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, tenantSpecific ? TenantSecret.class : Secret.class );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				verifyIo( factory, tenantSpecific );
				MetadataSerialization.serialize( metadata ).writeTo( archive );
				assertThat( new String( archive.toByteArray(), StandardCharsets.ISO_8859_1 ) )
						.doesNotContain( originalKey );
				for ( int i = 2; i <= 3; i++ ) {
					final var consumerKey = Base64.getDecoder().decode( key( i ) );
					final var requests = new AtomicInteger();
					final KeyManagementService keyManagement = (tenant, version) -> {
						requests.incrementAndGet();
						assertThat( tenant ).isEqualTo( tenantSpecific ? "acme" : null );
						return consumerKey;
					};
					try ( var consumer = ServiceRegistryUtil.serviceRegistryBuilder()
							.applySetting( AvailableSettings.ENCRYPTION_KEY_MANAGEMENT_SERVICE, keyManagement )
							.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" ).build() ) {
						final var restored = MetadataSerialization.read(
								new ByteArrayInputStream( archive.toByteArray() )
						).restore( consumer );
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

	private static String key(int value) {
		final var bytes = new byte[32];
		Arrays.fill( bytes, (byte) value );
		return Base64.getEncoder().encodeToString( bytes );
	}

	private static void verifyIo(SessionFactory factory, boolean tenantSpecific) {
		final var entityName = tenantSpecific ? "ArchiveTenantSecret" : "ArchiveSecret";
		try ( var session = tenantSpecific ? factory.withOptions().tenantIdentifier( "acme" ).openSession() : factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final BaseSecret secret = tenantSpecific ? new TenantSecret() : new Secret();
			secret.id = 1;
			secret.text = "archive secret";
			session.persist( secret );
			transaction.commit();
		}
		try ( var session = tenantSpecific ? factory.withOptions().tenantIdentifier( "acme" ).openSession() : factory.openSession() ) {
			final var transaction = session.beginTransaction();
			assertThat( session.createQuery( "from " + entityName + " where text = :value", BaseSecret.class )
					.setParameter( "value", "archive secret" ).getSingleResult().text ).isEqualTo( "archive secret" );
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
	}
	@Entity(name = "ArchiveSecret")
	static class Secret extends BaseSecret {
	}

	@Entity(name = "ArchiveTenantSecret")
	static class TenantSecret extends BaseSecret {
		@TenantId
		String tenant;
	}

}
