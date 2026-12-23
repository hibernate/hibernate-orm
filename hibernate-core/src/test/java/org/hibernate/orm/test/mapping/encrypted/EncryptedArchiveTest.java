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
import org.hibernate.encryption.internal.EncryptionPlan;
import org.hibernate.encryption.internal.EncryptionKeys;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Encryption archives retain mapping declarations and recreate consumer runtime state.
///
/// @author Steve Ebersole
@BaseUnitTest
class EncryptedArchiveTest {
	@ParameterizedTest
	@CsvSource({ "false,false", "true,false", "false,true", "true,true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void initializedOriginalAndIndependentRestoresUseConsumerKeys(
			boolean tenantSpecific,
			boolean reverseSourceOrder
	) {
		final var archive = new ByteArrayOutputStream();
		final var originalKey = key( 1 );
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( AvailableSettings.ENCRYPTION_KEY, originalKey )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var primary = tenantSpecific ? TenantSecret.class : Secret.class;
			final var classes = reverseSourceOrder ? new Class<?>[] { OtherSecret.class, primary }
					: new Class<?>[] { primary, OtherSecret.class };
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, classes );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				verifyIo( factory, tenantSpecific );
				final var auxiliaryCommands = auxiliaryCreateCommands( metadata );
				MetadataSerialization.serialize( metadata ).writeTo( archive );
				assertThat( new String( archive.toByteArray(), StandardCharsets.ISO_8859_1 ) )
						.doesNotContain( originalKey );
				Object previousPlan = null;
				Object previousKeys = null;
				for ( int i = 2; i <= 3; i++ ) {
					final int version = i;
					final var advertisedVersion = new AtomicInteger( version );
					final var advertisedNext = new AtomicInteger();
					final var consumerKey = Base64.getDecoder().decode( key( i ) );
					final var requests = new AtomicInteger();
					final KeyManager keyManagement = new KeyManager() {
						@Override
						public int getCurrentVersion() {
							return advertisedVersion.get();
						}

						@Override
						public Integer getNextVersion() {
							return advertisedNext.get() == 0 ? null : advertisedNext.get();
						}

						@Override
						public void supplyKey(KeyRequest request) {
							requests.incrementAndGet();
							assertThat( request.tenantIdentifier() ).isIn( null, "acme" );
							assertThat( request.version() ).isEqualTo( version );
							final var supplied = consumerKey.clone();
							request.supply( supplied );
							Arrays.fill( supplied, (byte) 0 );
						}
					};
					try ( var consumer = ServiceRegistryUtil.serviceRegistryBuilder()
							.applySetting( AvailableSettings.ENCRYPTION_KEY_MANAGER, keyManagement )
							.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" ).build() ) {
						final var restored = MetadataSerialization.read(
								new ByteArrayInputStream( archive.toByteArray() )
						).restore( consumer );
						assertThat( auxiliaryCreateCommands( restored.getMetadata() ) ).isEqualTo( auxiliaryCommands );
						assertThat( consumer.requireService( ConfigurationService.class ).getSettings() )
								.containsEntry( AvailableSettings.ENCRYPTION_KEY_MANAGER, "****" );
						assertThat( KeySource.class.getMethods() ).extracting( java.lang.reflect.Method::getName )
								.doesNotContain( "request", "access" );
						try ( var restoredFactory = restored.buildSessionFactory() ) {
							final var runtime = restoredFactory.unwrap( SessionFactoryImplementor.class );
							final var plan = runtime.getExtension( EncryptionPlan.class );
							final var keys = runtime.getExtension( EncryptionKeys.class );
							assertThat( plan ).isNotSameAs( factory.getExtension( EncryptionPlan.class ) ).isNotSameAs( previousPlan );
							assertThat( keys ).isNotSameAs( factory.getExtension( EncryptionKeys.class ) ).isNotSameAs( previousKeys );
							previousPlan = plan;
							previousKeys = keys;
							advertisedVersion.set( 7 );
							advertisedNext.set( version + 1 );
							final var text = runtime.getMappingMetamodel().getEntityDescriptor( primary )
									.findAttributeMapping( "text" ).asBasicValuedModelPart().getValueTransformer();
							assertThat( text.getEqualityComparison().values( new QueryLiteral<>(
									"archive secret",
									runtime.getTypeConfiguration().getBasicTypeForJavaType( String.class )
							) ) ).hasSize( 1 );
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
