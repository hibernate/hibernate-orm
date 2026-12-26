package org.hibernate.orm.test.mapping.encrypted;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.TimeZone;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.Session;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.engine.spi.SessionDelegatorBaseImpl;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.exception.EncryptedValueException;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_MANAGER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_KEY_UPGRADE_TENANT;
import static org.hibernate.cfg.SchemaToolingSettings.JAKARTA_HBM2DDL_DATABASE_ACTION;
import static org.hibernate.orm.test.mapping.encrypted.EncryptionTestSupport.hmacSha256;

@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = {
		@Setting(name = ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = MULTI_TENANT_IDENTIFIER_RESOLVER,
				value = "org.hibernate.orm.test.mapping.encrypted.EncryptedTenantTest$Resolver"),
		@Setting(name = MULTI_TENANT_RLS_ENABLED, value = "false")
})
@DomainModel(annotatedClasses = {
		EncryptedTenantTest.TenantSecret.class,
		EncryptedTenantTest.SharedSecret.class,
		EncryptedTenantTest.SplitSecret.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@SkipForDialect(dialectClass = InformixDialect.class,
		reason = "Blind index uses `byte` type which fails with: Blobs are not allowed in this expression")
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void cachedAttributeUsesSessionTenant(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var entity = factory.getMappingMetamodel().getEntityDescriptor( TenantSecret.class );
		final var token = entity.findAttributeMapping( "token" );
		final var type = entity.getPropertyTypes()[token.getStateArrayPosition()];
		final var cached = scope.fromSession( session -> type.disassemble( TOKEN, session, null ) );
		scope.inSession( session -> assertThat( type.assemble( cached, session, null ) ).isEqualTo( TOKEN ) );
		try ( var other = factory.withOptions().tenantIdentifier( "globex" ).openSession() ) {
			assertThatThrownBy( () -> type.assemble( cached, other, null ) )
					.isInstanceOf( EncryptedValueException.class );
		}
		try ( var root = factory.withOptions().tenantIdentifier( "root" ).openSession() ) {
			assertThatThrownBy( () -> type.assemble( cached, root, null ) )
					.isInstanceOf( HibernateException.class ).hasMessageContaining( "root tenant" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectUnvalidatedSession(SessionFactoryScope scope) {
		final var entity = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( TenantSecret.class );
		final var token = (BasicValuedModelPart) entity.findAttributeMapping( "token" );
		final var binder = token.getJdbcMapping().getJdbcValueBinder();
		scope.inSession( session -> {
			final var wrapper = new SessionDelegatorBaseImpl( session.unwrap( SessionImplementor.class ) ) {
				@Override
				public String getTenantIdentifier() {
					return "globex";
				}

				@Override
				public Object getTenantIdentifierValue() {
					return "globex";
				}
			};
			session.doWork( connection -> {
				try ( var statement = connection.prepareStatement( "update tenant_secret set token=? where id=?" ) ) {
					assertThatThrownBy( () -> binder.bind( statement, TOKEN, 1, wrapper ) )
							.isInstanceOf( HibernateException.class )
							.hasMessageContaining( "Hibernate session" );
				}
			} );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void validateMutableTenantBeforeKeyRequest(SessionFactoryScope scope) {
		inTenant( scope, "Europe/Paris", session -> session.persist( new TenantSecret( 1 ) ) );
		final var tenant = TimeZone.getTimeZone( "UTC" );
		final var resolver = new CurrentTenantIdentifierResolver<TimeZone>() {
			@Override
			public TimeZone resolveCurrentTenantIdentifier() {
				return tenant;
			}

			@Override
			public void validateTenantIdentifier(TimeZone tenantId) {
				if ( !"UTC".equals( tenantId.getID() ) ) {
					throw new SecurityException( "Tenant access denied" );
				}
			}

			@Override
			public boolean validateExistingCurrentSessions() {
				return false;
			}
		};
		final KeyManager manager = request -> {
			throw new AssertionError( "Unexpected key request" );
		};
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, resolver )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false )
				.applySetting( ENCRYPTION_KEY_MANAGER, manager )
				.build();
				var factory = new MetadataSources( registry ).addAnnotatedClass( ZoneSecret.class )
						.buildMetadata().buildSessionFactory();
				var session = factory.openSession() ) {
			tenant.setID( "Europe/Paris" );
			assertThatThrownBy( () -> session.find( ZoneSecret.class, 1 ) )
					.hasStackTraceContaining( "Tenant access denied" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void rejectUnauthorizedRotation(SessionFactoryScope scope) {
		persistSecrets( scope );
		final var resolver = new Resolver() {
			@Override
			public void validateTenantIdentifier(String tenantId) {
				if ( "globex".equals( tenantId ) ) {
					throw new SecurityException( "Tenant access denied" );
				}
			}
		};
		final var keys = new KeyManager() {
			@Override
			public Integer getNextVersion() {
				return 2;
			}

			@Override
			public void supplyKey(KeyRequest request) {
				throw new AssertionError( "All tenants must be authorized before the first key request" );
			}
		};
		final var settings = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_MANAGER, keys )
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, resolver )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false );
		try ( var factory = EncryptedKeyRotationTest.factory( settings, TenantSecret.class ) ) {
			// A registry may be reused when building another factory.
			factory.unwrap( SessionFactoryImplementor.class ).getServiceRegistry()
					.requireService( MultiTenancy.class ).setCurrentTenantIdentifierResolver( new Resolver() );
			assertThatThrownBy( () -> factory.withOptions().tenantIdentifier( "globex" ).openSession() )
					.isInstanceOf( SecurityException.class );
			final var manager = factory.getSchemaManager();
			assertThatThrownBy( () -> manager.executeKeyRotation( "globex" ).toCompletableFuture().join() )
					.hasRootCauseInstanceOf( SecurityException.class );
			assertThatThrownBy( () -> manager.executeKeyRotation().toCompletableFuture().join() )
					.hasRootCauseInstanceOf( SecurityException.class );
		}
		inTenant( scope, "root", session ->
				assertThat( versions( session, "tenant_secret" ) ).containsExactly( 1, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void rotateSecondaryTableKey(SessionFactoryScope scope) {
		inTenant( scope, "acme", session -> session.persist( new SplitSecret( 1 ) ) );
		inTenant( scope, "globex", session -> session.persist( new SplitSecret( 2 ) ) );
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		final var settings = EncryptedKeyRotationTest.rotation()
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, Resolver.class.getName() )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false );
		try ( var factory = EncryptedKeyRotationTest.factory( settings, SplitSecret.class ) ) {
			factory.getSchemaManager().executeKeyRotation( "acme" ).toCompletableFuture().join();
			factory.inTransaction( session -> assertThat( session.find( SplitSecret.class, 1 ).token ).isEqualTo( TOKEN ) );
			inTenant( scope, "globex", session -> assertThat( session.find( SplitSecret.class, 2 ).token ).isEqualTo( TOKEN ) );
			inTenant( scope, "root", session -> {
				final var tokens = session.createNativeQuery(
						"select token from split_payload order by id", byte[].class ).getResultList();
				assertThat( tokens.get( 0 )[1] ).isEqualTo( (byte) 2 );
				assertThat( tokens.get( 1 )[1] ).isEqualTo( (byte) 1 );
			} );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void configuredTenantRotation(SessionFactoryScope scope) {
		persistSecrets( scope );
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		final var settings = EncryptedKeyRotationTest.rotation()
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, Resolver.class.getName() )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false )
				.applySetting( JAKARTA_HBM2DDL_DATABASE_ACTION + ".orm", "execute-key-rotation" )
				.applySetting( HBM2DDL_KEY_UPGRADE_TENANT, "globex" );
		try ( var factory = EncryptedKeyRotationTest.factory( settings, TenantSecret.class ) ) {
			inTenant( scope, "root", session -> {
				final var tokens = session.createNativeQuery(
						"select token from tenant_secret order by id", byte[].class ).getResultList();
				assertThat( tokens.get( 0 )[1] ).isEqualTo( (byte) 1 );
				assertThat( tokens.get( 1 )[1] ).isEqualTo( (byte) 2 );
			} );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void executeKeyRotation(boolean targeted, SessionFactoryScope scope) {
		persistSecrets( scope );
		inTenant( scope, "acme", session -> {
			session.persist( new SharedSecret() );
			session.persist( new SplitSecret( 1 ) );
		} );
		// This tenant has encrypted data only in the secondary table.
		inTenant( scope, "initech", session -> session.persist( new SplitSecret( 2 ) ) );
		scope.getSessionFactory().getSchemaManager().beginKeyRotation().toCompletableFuture().join();
		final var requests = new ArrayList<String>();
		final var keyManager = new KeyManager() {
			@Override
			public Integer getNextVersion() {
				return 7;
			}

			@Override
			public void supplyKey(KeyRequest request) {
				final var tenant = request.tenantIdentifier();
				if ( request.version() == 1 ) {
					request.supply( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
					return;
				}
				assertThat( request.version() ).isEqualTo( 7 );
				requests.add( tenant );
				final var key = Base64.getDecoder().decode( EncryptedKeyRotationTest.NEW_KEY );
				if ( tenant != null ) {
					key[0] = (byte) switch ( tenant ) {
						case "acme" -> 3;
						case "globex" -> 4;
						case "initech" -> 5;
						default -> throw new AssertionError( tenant );
					};
				}
				request.supply( key );
			}
		};
		final var settings = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_MANAGER, keyManager )
				.applySetting( MULTI_TENANT_IDENTIFIER_RESOLVER, Resolver.class.getName() )
				.applySetting( MULTI_TENANT_RLS_ENABLED, false );
		try ( var registry = settings.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( TenantSecret.class )
						.addAnnotatedClass( SharedSecret.class )
						.addAnnotatedClass( SplitSecret.class )
						.buildMetadata().buildSessionFactory() ) {
			requests.clear();
			final var manager = factory.getSchemaManager();
			if ( targeted ) {
				manager.executeKeyRotation( "acme" ).toCompletableFuture().join();
				assertThat( requests ).containsExactly( "acme" );
			}
			else {
				manager.executeKeyRotation().toCompletableFuture().join();
				assertThat( requests ).containsExactlyInAnyOrder( null, "acme", "globex", "initech" );
			}
			inTenant( scope, "root", session -> {
				assertThat( versions( session, "SharedSecret" ) ).containsExactly( targeted ? 1 : 7 );
				assertThat( versions( session, "tenant_secret" ) ).containsExactly( 7, targeted ? 1 : 7 );
				assertThat( versions( session, "split_payload" ) ).containsExactly( 7, targeted ? 1 : 7 );
			} );
			factory.inTransaction( session -> {
				assertThat( session.find( TenantSecret.class, 1 ).token ).isEqualTo( TOKEN );
				assertThat( session.find( SplitSecret.class, 1 ).token ).isEqualTo( TOKEN );
				assertThat( session.find( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
			} );
			if ( targeted ) {
				// The switch applies to new writes for every tenant in this schema.
				try ( var session = factory.withOptions().tenantIdentifier( "globex" ).openSession() ) {
					final var transaction = session.beginTransaction();
					session.persist( new TenantSecret( 3 ) );
					transaction.commit();
				}
				inTenant( scope, "root", session ->
						assertThat( versions( session, "tenant_secret" ) ).containsExactly( 7, 1, 7 ) );
				manager.executeKeyRotation().toCompletableFuture().join();
				inTenant( scope, "root", session ->
						assertThat( versions( session, "tenant_secret" ) ).containsExactly( 7, 7, 7 ) );
			}
		}
		scope.getSessionFactory().getSchemaManager().endKeyRotation().toCompletableFuture().join();
	}

	private static List<Integer> versions(Session session, String table) {
		return session.createNativeQuery( "select token from " + table + " order by id", byte[].class )
				.getResultList().stream().map( token -> Byte.toUnsignedInt( token[1] ) ).toList();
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
		final var insert = "insert into TenantSecret (id, tenant) values (:id, :tenant)";
		inTenant( scope, "acme", session -> session.createMutationQuery( insert )
				.setParameter( "id", 1 ).setParameter( "tenant", "acme" ).executeUpdate() );
		assertThatThrownBy( () -> inTenant( scope, "globex", session -> session.createMutationQuery( insert )
				.setParameter( "id", 2 ).setParameter( "tenant", "acme" ).executeUpdate() ) )
				.hasStackTraceContaining( "session tenant id" );
		inTenant( scope, "acme", session -> session.createMutationQuery(
				"insert into TenantSecret (id, tenant) select id+2, 'acme' from TenantSecret"
		).executeUpdate() );
		inTenant( scope, "acme", session -> assertThat( session.find( TenantSecret.class, 3 ).token ).isNull() );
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void copiedCiphertext(SessionFactoryScope scope) {
		persistSecrets( scope );
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"insert into tenant_secret (id, tenant, token, token_idx) "
						+ "select 3, :tenant, token, token_idx from tenant_secret where id = 1"
		).setParameter( "tenant", "globex" ).executeUpdate() );
		assertThatThrownBy( () -> inTenant( scope, "globex", session ->
				session.createSelectionQuery( "select token from TenantSecret where id = 3", byte[].class ).getSingleResult() ) )
				.isInstanceOf( EncryptedValueException.class );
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sessionKeysWithoutDiscriminator(boolean schemaBased, SessionFactoryScope scope) {
		final String schema = scope.fromSession( session -> session.doReturningWork( connection ->
				connection.getSchema() == null ? connection.getCatalog() : connection.getSchema() ) );
		final var requests = new ArrayList<String>();
		final KeyManager keyManager = request -> {
			requests.add( request.tenantIdentifier() );
			assertThat( request.version() ).isOne();
			request.supply( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
		};
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_MANAGER, keyManager )
				.build();
				var factory = new MetadataSources( registry ).addAnnotatedClass( SharedSecret.class )
						.buildMetadata().getSessionFactoryBuilder()
						.applyMultiTenancy( !schemaBased )
						.applyTenantSchemaMapper( schemaBased ? tenant -> schema : null )
						.build() ) {
			assertThat( requests ).isEmpty();
			try ( var session = factory.withStatelessOptions().tenantIdentifier( "acme" ).openStatelessSession() ) {
				final var transaction = session.beginTransaction();
				session.insert( new SharedSecret() );
				assertThat( session.get( SharedSecret.class, 1 ).token ).isEqualTo( TOKEN );
				transaction.commit();
			}
			if ( schemaBased ) {
				try ( var session = factory.openSession() ) {
					assertThatThrownBy( () -> session.find( SharedSecret.class, 1 ) )
							.hasStackTraceContaining( "requires a tenant identifier" );
				}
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

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void standaloneTenantRotation(boolean targeted, SessionFactoryScope scope) {
		inTenant( scope, "UTC", session -> session.persist( new TenantSecret( 1 ) ) );
		inTenant( scope, "Europe/Paris", session -> session.persist( new TenantSecret( 2 ) ) );
		final var builder = EncryptedKeyRotationTest.rotation()
				.applySetting( MULTI_TENANT_RLS_ENABLED, false )
				.applySetting( JAKARTA_HBM2DDL_DATABASE_ACTION, "execute-key-rotation" );
		if ( targeted ) {
			builder.applySetting( HBM2DDL_KEY_UPGRADE_TENANT, "UTC" );
		}
		try ( var registry = builder.build() ) {
			// Both discovered values and the string setting must use the mapped TimeZone type.
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( ZoneSecret.class ).buildMetadata();
			SchemaManagementToolCoordinator.process( metadata, registry, builder.getSettings(), action -> {} );
		}
		inTenant( scope, "root", session ->
				assertThat( versions( session, "tenant_secret" ) ).containsExactly( 2, targeted ? 1 : 2 ) );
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
				assertThat( session.find( TenantSecret.class, 1 ) ).isNull();
				assertThatThrownBy( () -> session.createSelectionQuery(
						"from TenantSecret where token = :token",
						TenantSecret.class
				).setParameter( "token", TOKEN ).getResultList() ).hasStackTraceContaining( "hibernate-unknown" );
			}
		}
	}

	@Entity(name = "SplitSecret")
	@SecondaryTable(name = "split_payload")
	static class SplitSecret {
		@Id int id;
		@TenantId String tenant;
		@Column(table = "split_payload", name = "tenant") String unrelated = "globex";
		@Encrypted @Column(table = "split_payload") byte[] token;

		SplitSecret() {
		}

		SplitSecret(int id) {
			this.id = id;
			token = TOKEN;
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
