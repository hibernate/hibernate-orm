package org.hibernate.orm.test.mapping.encrypted;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.MappingException;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.exception.EncryptedValueException;
import org.hibernate.orm.test.mapping.encrypted.EncryptedBlindIndexTest.Account;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_MANAGER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_VERSION;
import static org.hibernate.cfg.JdbcSettings.STATEMENT_INSPECTOR;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedAttributeTest.KEY;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedKeyRotationTest.NEW_KEY;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedKeyRotationTest.factory;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedKeyRotationTest.rotation;

@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = @Setting(name = ENCRYPTION_KEY, value = KEY))
@DomainModel(annotatedClasses = Account.class)
@org.hibernate.testing.orm.junit.SessionFactory
@SkipForDialect(dialectClass = InformixDialect.class,
		reason = "Blind index uses `byte` type which fails with: Blobs are not allowed in this expression")
class EncryptedJdbcTypeTest {
	private static final byte[] TOKEN = { 0, 1, -1, 0, 42 };
	private static final String EMAIL = "Español 日本語 🔐";

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static SessionFactory inspectedFactory(SQLStatementInspector inspector) {
		return factory(
				new StandardServiceRegistryBuilder()
						.applySetting( ENCRYPTION_KEY, KEY )
						.applySetting( STATEMENT_INSPECTOR, inspector ),
				Account.class
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void providerSuppliesOnce(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Account( 1, "N1", EMAIL, TOKEN, null ) ) );
		final var requests = new AtomicInteger();
		final KeyManager keyManager = request -> {
			requests.incrementAndGet();
			assertThat( request.tenantIdentifier() ).isNull();
			assertThat( request.version() ).isOne();
			final var bytes = Base64.getDecoder().decode( KEY );
			request.supply( bytes );
			Arrays.fill( bytes, (byte) 0 );
			assertThatThrownBy( () -> request.supply( bytes ) ).isInstanceOf( IllegalStateException.class );
		};
		final var builder = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_MANAGER, keyManager );
		try ( var factory = factory( builder, Account.class ) ) {
			final var registry = factory.unwrap( SessionFactoryImplementor.class ).getServiceRegistry();
			assertThat( registry.requireService( ConfigurationService.class ).getSettings() )
					.containsEntry( ENCRYPTION_KEY_MANAGER, "****" );
			assertThat( factory.getProperties() ).containsEntry( ENCRYPTION_KEY_MANAGER, "****" );
			factory.inTransaction( session -> session.find( Account.class, 1 ).note = EMAIL );
			assertThat( requests ).hasValue( 1 );
		}
		scope.inTransaction( session -> assertThat( session.find( Account.class, 1 ).note ).isEqualTo( EMAIL ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void missingKey() {
		final KeyManager keyManager = request -> {};
		final var builder = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_MANAGER, keyManager );
		assertThatThrownBy( () -> factory( builder, Account.class ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "supplied no key" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void roundTripAcrossFactories(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Account( 1, "N1", EMAIL, TOKEN, null ) ) );
		final var inspector = new SQLStatementInspector();
		try ( var factory = inspectedFactory( inspector ) ) {
			factory.inTransaction( session -> {
				final var account = session.createSelectionQuery(
						"from Account where email = :email",
						Account.class
				).setParameter( "email", EMAIL ).getSingleResult();
				assertThat( account.number ).isEqualTo( "N1" );
				assertThat( account.email ).isEqualTo( EMAIL );
				assertThat( account.token ).isEqualTo( TOKEN );
				assertThat( account.note ).isNull();
				session.setJdbcBatchSize( 10 );
				account.email = "changed";
				session.persist( new Account( 2, "N2", "second", TOKEN, EMAIL ) );
				session.persist( new Account( 3, "N3", "third", null, EMAIL ) );
			} );
			factory.inTransaction( session -> {
				assertThat( session.createSelectionQuery(
						"select email from Account where token = :token order by id",
						String.class
				).setParameter( "token", TOKEN ).getResultList() ).containsExactly( "changed", "second" );
				assertThat( session.createSelectionQuery(
						"select id from Account where email in (:emails) and token is null",
						Integer.class
				).setParameter( "emails", List.of( "second", "third" ) ).getResultList() ).containsExactly( 3 );
				assertThat( session.createSelectionQuery(
						"select note from Account where email = 'second'",
						String.class
				).getSingleResult() ).isEqualTo( EMAIL );
			} );
			factory.inStatelessTransaction( session -> {
				final var account = session.get( Account.class, 2 );
				account.email = EMAIL;
				session.update( account );
			} );
			assertThat( inspector.getSqlQueries() ).isNotEmpty().allSatisfy( sql -> assertThat( sql )
					.doesNotContainIgnoringCase( "encrypt(", "decrypt(", "hmac(", "hashbytes(", "second", "bypassphrase(" ) );
		}
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"from Account where email = 'changed'",
					Account.class
			).getSingleResult().id ).isOne();
			final var account = session.bySimpleNaturalId( Account.class ).load( "N2" );
			assertThat( account.email ).isEqualTo( EMAIL );
			assertThat( account.note ).isEqualTo( EMAIL );
			assertThat( account.token ).isEqualTo( TOKEN );
			assertThat( session.find( Account.class, 3 ).token ).isNull();
			final var bytes = session.createNativeQuery(
					"select note from encrypted_account where id in (2,3)",
					byte[].class
			).getResultList();
			assertThat( bytes.get( 0 ) ).isNotEqualTo( bytes.get( 1 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void statelessUpsert(SessionFactoryScope scope) {
		final var account = new Account( 1, "N1", EMAIL, TOKEN, null );
		scope.inStatelessTransaction( session -> session.upsert( account ) );
		scope.inTransaction( session -> {
			final var inserted = session.bySimpleNaturalId( Account.class ).load( "N1" );
			assertThat( inserted ).isNotNull();
			assertThat( inserted.email ).isEqualTo( EMAIL );
			assertThat( inserted.token ).isEqualTo( TOKEN );
			assertThat( inserted.note ).isNull();
		} );
		account.email = "changed";
		account.note = EMAIL;
		scope.inStatelessTransaction( session -> session.upsert( account ) );
		scope.inTransaction( session -> {
			final var updated = session.createSelectionQuery(
					"from Account where email = 'changed'",
					Account.class
			).getSingleResult();
			assertThat( updated.note ).isEqualTo( EMAIL );
			assertThat( updated.token ).isEqualTo( TOKEN );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectSqlOperations(SessionFactoryScope scope) {
		final var inspector = new SQLStatementInspector();
		try ( var factory = inspectedFactory( inspector ) ) {
			for ( var query : List.of(
					"from Account where note = :value",
					"from Account where email like :value",
					"from Account where upper(email) = :value",
					"update Account set email = :value",
					"update Account set email = lower(:value)",
					"insert into Account (id,number,email) select id+10,number,:value from Account",
					"insert into Account (id,number,email) values (1,'N1',:value)"
			) ) {
				assertThatThrownBy( () -> factory.inTransaction( session -> {
					if ( query.startsWith( "update" ) || query.startsWith( "insert" ) ) {
						session.createMutationQuery( query ).setParameter( "value", EMAIL ).executeUpdate();
					}
					else {
						session.createSelectionQuery( query, Account.class ).setParameter( "value", EMAIL ).getResultList();
					}
				} ) ).hasMessageContaining( "encrypted attribute" );
			}
			for ( var query : List.of(
					"select distinct email from Account",
					"select email from Account order by 1",
					"select note from Account order by email",
					"select email from Account group by email"
			) ) {
				assertThatThrownBy( () -> factory.inTransaction( session ->
						session.createSelectionQuery( query, String.class ).getResultList() ) )
						.hasMessageContaining( "encrypted attribute" );
			}
			assertThat( inspector.getSqlQueries() ).isEmpty();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectCorruption(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Account( 1, "N1", EMAIL, TOKEN, null ) ) );
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update encrypted_account set note = email where id = 1"
		).executeUpdate() );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.find( Account.class, 1 ) ) )
				.isInstanceOf( EncryptedValueException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void rotateKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Account( 1, "N1", EMAIL, TOKEN, null ) ) );
		final var manager = scope.getSessionFactory().getSchemaManager();
		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var factory = factory( rotation(), Account.class ) ) {
			factory.inTransaction( session -> session.persist( new Account( 2, "N2", "before", TOKEN, null ) ) );
			scope.inTransaction( session ->
					assertThat( session.bySimpleNaturalId( Account.class ).load( "N2" ).email ).isEqualTo( "before" ) );
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			factory.inTransaction( session -> {
				assertThat( session.bySimpleNaturalId( Account.class ).load( "N1" ).email ).isEqualTo( EMAIL );
				session.persist( new Account( 3, "N3", "after", TOKEN, null ) );
			} );
		}
		manager.endKeyRotation().toCompletableFuture().join();
		try ( var retired = factory(
				new StandardServiceRegistryBuilder()
						.applySetting( ENCRYPTION_KEY, NEW_KEY )
						.applySetting( ENCRYPTION_KEY_VERSION, 2 ),
				Account.class
		) ) {
			retired.inTransaction( session -> {
				assertThat( session.bySimpleNaturalId( Account.class ).load( "N1" ).email ).isEqualTo( EMAIL );
				assertThat( session.bySimpleNaturalId( Account.class ).load( "N2" ).email ).isEqualTo( "before" );
				assertThat( session.bySimpleNaturalId( Account.class ).load( "N3" ).email ).isEqualTo( "after" );
			} );
		}
	}
}
