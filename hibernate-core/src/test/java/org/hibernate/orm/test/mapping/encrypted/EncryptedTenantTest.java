package org.hibernate.orm.test.mapping.encrypted;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.TimeZone;
import java.util.function.Consumer;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;

import org.hibernate.MappingException;
import org.hibernate.Session;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_PROVIDER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;
import static org.hibernate.orm.test.mapping.encrypted.EncryptionTestSupport.hmacSha256;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@ServiceRegistry(settings = {
		@Setting(name = ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = MULTI_TENANT_IDENTIFIER_RESOLVER,
				value = "org.hibernate.orm.test.mapping.encrypted.EncryptedTenantTest$Resolver"),
		@Setting(name = MULTI_TENANT_RLS_ENABLED, value = "false")
})
@DomainModel(annotatedClasses = { EncryptedTenantTest.TenantSecret.class, EncryptedTenantTest.SharedSecret.class })
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
class EncryptedTenantTest {
	private static final byte[] TOKEN = { 0, 1, -1, 0, 42 };

	public static class Resolver implements CurrentTenantIdentifierResolver<String> {
		@Override
		public String resolveCurrentTenantIdentifier() {
			return "acme";
		}

		@Override
		public boolean validateExistingCurrentSessions() {
			return false;
		}

		@Override
		public boolean isRoot(String tenantId) {
			return "root".equals( tenantId );
		}
	}

	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	private static void inTenant(SessionFactoryScope scope, String tenant, Consumer<Session> action) {
		scope.inTransaction( factory -> factory.withOptions().tenantIdentifier( tenant ).openSession(), action::accept );
	}

	private static void persistSecrets(SessionFactoryScope scope) {
		inTenant( scope, "acme", session -> session.persist( new TenantSecret( 1 ) ) );
		inTenant( scope, "globex", session -> session.persist( new TenantSecret( 2 ) ) );
	}

	@Test
	void tenantKeys(SessionFactoryScope scope) throws Exception {
		persistSecrets( scope );
		final var indexes = scope.fromSession( session -> session.createNativeQuery(
				"select token_idx from tenant_secret order by id",
				byte[].class
		).getResultList() );
		final var key = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		final var tenantKey = hmacSha256( key, "org.hibernate.encryption.tenant:acme".getBytes( UTF_8 ) );
		final var indexKey = hmacSha256( tenantKey, "org.hibernate.encryption.index:tenant_secret.token".getBytes( UTF_8 ) );
		assertThat( indexes.get( 0 ) ).isEqualTo( hmacSha256( indexKey, TOKEN ) ).isNotEqualTo( indexes.get( 1 ) );

		for ( var tenant : new String[] { "acme", "globex", "acme" } ) {
			inTenant( scope, tenant, session -> {
				final var secret = session.createSelectionQuery(
						"from TenantSecret where token = :token",
						TenantSecret.class
				).setParameter( "token", TOKEN ).getSingleResult();
				assertThat( secret.tenant ).isEqualTo( tenant );
				assertThat( secret.token ).isEqualTo( TOKEN );
			} );
		}
		try ( var session = scope.getSessionFactory().withStatelessOptions().tenantIdentifier( "globex" ).openStatelessSession() ) {
			assertThat( session.get( TenantSecret.class, 2 ).token ).isEqualTo( TOKEN );
		}
	}

	@Test
	void bulkMutations(SessionFactoryScope scope) {
		final var insert = "insert into TenantSecret (id, tenant, token) values (:id, :tenant, :token)";
		inTenant( scope, "acme", session -> session.createMutationQuery( insert )
				.setParameter( "id", 1 ).setParameter( "tenant", "acme" ).setParameter( "token", TOKEN ).executeUpdate() );
		assertThatThrownBy( () -> inTenant( scope, "globex", session -> session.createMutationQuery( insert )
				.setParameter( "id", 2 ).setParameter( "tenant", "acme" ).setParameter( "token", TOKEN ).executeUpdate() ) )
				.hasStackTraceContaining( "session tenant id" );
		inTenant( scope, "acme", session -> session.createMutationQuery(
				"insert into TenantSecret (id, tenant, token) select id+2, 'acme', token from TenantSecret"
		).executeUpdate() );
		inTenant( scope, "acme", session -> assertThat( session.find( TenantSecret.class, 3 ).token ).isEqualTo( TOKEN ) );
		assertThatThrownBy( () -> inTenant( scope, "acme", session -> session.createMutationQuery(
				"update TenantSecret set tenant = 'globex'"
		).executeUpdate() ) ).hasStackTraceContaining( "Cannot change the tenant" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void inheritedEncryptedAttribute() {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY, EncryptedAttributeTest.KEY )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false )
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, new Resolver() )
				.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( TenantSecret.class )
						.addAnnotatedClass( SpecialSecret.class )
						.buildMetadata().buildSessionFactory() ) {
			assertThatThrownBy( () -> factory.inTransaction( session -> session.createMutationQuery(
					"update SpecialSecret set tenant = 'globex'"
			).executeUpdate() ) ).hasStackTraceContaining( "Cannot change the tenant" );
		}
	}

	@Test
	void copiedCiphertext(SessionFactoryScope scope) {
		persistSecrets( scope );
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"insert into tenant_secret (id, tenant, token, token_idx) "
						+ "select 3, 'globex', token, token_idx from tenant_secret where id = 1"
		).executeUpdate() );
		assertThatThrownBy( () -> inTenant( scope, "globex", session ->
				session.createSelectionQuery( "select token from TenantSecret where id = 3", byte[].class ).getSingleResult() ) )
				.isInstanceOf( PersistenceException.class );
	}

	@Test
	void rootAndSharedData(SessionFactoryScope scope) {
		persistSecrets( scope );
		inTenant( scope, "acme", session -> session.persist( new SharedSecret() ) );
		inTenant( scope, "root", session -> {
			assertThat( session.find( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
			assertThat( session.createSelectionQuery( "select id from TenantSecret", Integer.class ).getResultList() )
					.containsExactlyInAnyOrder( 1, 2 );
		} );
		assertThatThrownBy( () -> inTenant( scope, "root", session ->
				session.createSelectionQuery( "from TenantSecret", TenantSecret.class ).getResultList() ) )
				.hasStackTraceContaining( "root tenant" );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void sessionProviderWithoutDiscriminator(boolean schemaBased, SessionFactoryScope scope) {
		final String schema = scope.fromSession( session -> session.doReturningWork( connection ->
				connection.getSchema() == null ? connection.getCatalog() : connection.getSchema() ) );
		final var requests = new ArrayList<String>();
		final EncryptionKeyProvider provider = tenantIdentifier -> {
			requests.add( tenantIdentifier );
			return Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		};
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_PROVIDER, provider )
				.build();
				var factory = new MetadataSources( registry ).addAnnotatedClass( SharedSecret.class )
						.buildMetadata().getSessionFactoryBuilder()
						.applyMultiTenancy( !schemaBased )
						.applyTenantSchemaMapper( schemaBased ? tenant -> schema : null )
						.build() ) {
			assertThat( requests ).isEmpty();
			if ( schemaBased ) {
				try ( var session = factory.openSession() ) {
					assertThatThrownBy( () -> session.find( SharedSecret.class, 1 ) )
							.hasStackTraceContaining( "requires a tenant identifier" );
				}
			}
			try ( var session = factory.withStatelessOptions().tenantIdentifier( "acme" ).openStatelessSession() ) {
				final var transaction = session.beginTransaction();
				session.insert( new SharedSecret() );
				assertThat( session.get( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
				transaction.commit();
			}
			assertThat( requests ).containsExactly( "acme" );
			try ( var session = factory.withOptions().tenantIdentifier( "acme" ).openSession() ) {
				assertThat( session.find( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
			}
			assertThat( requests ).containsExactly( "acme", "acme" );
		}
	}

	private static StandardServiceRegistryBuilder tenantKeyStore(Path directory) throws Exception {
		final var password = "test-store-password".toCharArray();
		final var file = EncryptionTestSupport.keyStore( directory, password );
		return new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_STORE, file.toString() )
				.applySetting( ENCRYPTION_KEY_STORE_PASSWORD, password )
				.applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-{tenant}" )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false )
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, new Resolver() );
	}

	@Test
	void tenantKeyWithoutSharedAlias(@TempDir Path directory) throws Exception {
		try ( var registry = tenantKeyStore( directory ).build();
				var factory = new MetadataSources( registry ).addAnnotatedClass( TenantSecret.class )
						.buildMetadata().buildSessionFactory() ) {
			factory.inTransaction( session -> session.persist( new TenantSecret( 1 ) ) );
			factory.inTransaction( session -> assertThat( session.find( TenantSecret.class, 1 ).token ).isEqualTo( TOKEN ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void tenantAliasUsesMappedString(SessionFactoryScope scope, @TempDir Path directory) throws Exception {
		inTenant( scope, "UTC", session -> session.persist( new TenantSecret( 1 ) ) );
		final var builder = tenantKeyStore( directory );
		builder.getSettings().remove( MULTI_TENANT_IDENTIFIER_RESOLVER );
		// The mapped string is "UTC", whereas TimeZone.toString() includes the zone rules.
		try ( var registry = builder.build();
				var factory = new MetadataSources( registry ).addAnnotatedClass( ZoneSecret.class )
						.buildMetadata().buildSessionFactory();
				var session = factory.withOptions().tenantIdentifier( TimeZone.getTimeZone( "UTC" ) ).openSession() ) {
			assertThat( session.find( ZoneSecret.class, 1 ).token ).isEqualTo( TOKEN );
		}
	}

	@Test
	void sharedDataRequiresSharedAlias(@TempDir Path directory) throws Exception {
		try ( var registry = tenantKeyStore( directory ).build() ) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( TenantSecret.class )
					.addAnnotatedClass( SharedSecret.class )
					.buildMetadata();
			assertThatThrownBy( metadata::buildSessionFactory )
					.isInstanceOf( MappingException.class )
					.hasMessageContaining( ENCRYPTION_KEY_ALIAS )
					.hasMessageContaining( "shared data" );
		}
	}

	@Test
	void sharedAndTenantKeys(SessionFactoryScope scope, @TempDir Path directory) throws Exception {
		inTenant( scope, "acme", session -> {
			session.persist( new SharedSecret() );
			session.persist( new TenantSecret( 1 ) );
		} );
		try ( var registry = tenantKeyStore( directory ).applySetting( ENCRYPTION_KEY_ALIAS, "hibernate" ).build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( SharedSecret.class )
						.addAnnotatedClass( TenantSecret.class )
						.buildMetadata().buildSessionFactory() ) {
			try ( var session = factory.withOptions().tenantIdentifier( "acme" ).openSession() ) {
				assertThat( session.find( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
				assertThat( session.find( TenantSecret.class, 1 ).token ).isEqualTo( TOKEN );
			}
			try ( var session = factory.withOptions().tenantIdentifier( "globex" ).openSession() ) {
				final var transaction = session.beginTransaction();
				session.persist( new TenantSecret( 2 ) );
				transaction.commit();
			}
			try ( var session = factory.withOptions().tenantIdentifier( "globex" ).openSession() ) {
				assertThat( session.find( TenantSecret.class, 2 ).token ).isEqualTo( TOKEN );
				assertThat( session.find( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
			}
			try ( var session = factory.withOptions().tenantIdentifier( "unknown" ).openSession() ) {
				assertThat( session.find( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
				assertThatThrownBy( () -> session.find( TenantSecret.class, 1 ) )
						.hasStackTraceContaining( "hibernate-unknown" );
			}
		}
	}

	@Entity(name = "TenantSecret")
	@Table(name = "tenant_secret")
	static class TenantSecret {
		@Id int id;
		@TenantId String tenant;
		@Encrypted(indexColumn = "token_idx") byte[] token;

		TenantSecret() {
		}

		TenantSecret(int id) {
			this.id = id;
			token = TOKEN;
		}
	}

	@Entity(name = "SpecialSecret")
	static class SpecialSecret extends TenantSecret {
	}

	@Entity(name = "ZoneSecret")
	@Table(name = "tenant_secret")
	static class ZoneSecret {
		@Id int id;
		@TenantId TimeZone tenant;
		@Encrypted byte[] token;
	}

	@Entity(name = "SharedSecret")
	static class SharedSecret {
		@Id int id = 1;
		@Encrypted byte[] token = TOKEN;
	}
}
