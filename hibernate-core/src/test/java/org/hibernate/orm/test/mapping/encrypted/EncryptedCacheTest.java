package org.hibernate.orm.test.mapping.encrypted;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Mutability;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cache.spi.QueryKey;
import org.hibernate.cache.spi.entry.CacheEntry;
import org.hibernate.cache.spi.entry.CollectionCacheEntry;
import org.hibernate.cache.spi.support.StorageAccess;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.engine.internal.NaturalIdLogging;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.exception.EncryptedValueException;
import org.hibernate.internal.util.EntityPrinter;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.sql.results.jdbc.internal.CachedJdbcValuesMetadata;
import org.hibernate.sql.results.jdbc.internal.CachedJdbcValuesMetadata.CacheMetadataIncompleteException;
import org.hibernate.type.descriptor.java.Immutability;

import org.hibernate.testing.cache.CachingRegionFactory;
import org.hibernate.testing.cache.MapStorageAccessImpl;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedKeyRotationTest.NEW_KEY;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedKeyRotationTest.rotation;
import static org.hibernate.orm.test.mapping.encrypted.EncryptionTestSupport.blindIndex;
import static org.hibernate.orm.test.mapping.encrypted.EncryptionTestSupport.decryptAuthenticated;

@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = AvailableSettings.USE_DIRECT_REFERENCE_CACHE_ENTRIES, value = "true"),
		@Setting(name = AvailableSettings.USE_QUERY_CACHE, value = "true"),
		@Setting(name = AvailableSettings.QUERY_CACHE_LAYOUT, value = "FULL"),
		@Setting(name = AvailableSettings.CACHE_REGION_FACTORY,
				value = "org.hibernate.orm.test.mapping.encrypted.EncryptedCacheTest$RegionFactory")
})
@SkipForDialect(dialectClass = InformixDialect.class, reason = "Informix cannot compare binary blind indexes")
@DomainModel(annotatedClasses = { EncryptedCacheTest.Secret.class, EncryptedCacheTest.Directory.class })
@SessionFactory(generateStatistics = true)
class EncryptedCacheTest {
	private static final String EMAIL = "alice@example.org";
	private static final String OTHER = "bob@example.org";
	private static final byte[] DATA = "confidential binary value".getBytes( UTF_8 );
	private static final String MAP_ROLE = Directory.class.getName() + ".byEmail";

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var alice = new Secret( 1, EMAIL, DATA.clone() );
			alice.token = DATA.clone();
			session.persist( alice );
			final var bob = new Secret( 2, OTHER, null );
			bob.nickname = EMAIL;
			session.persist( bob );
			final var directory = new Directory();
			directory.id = 1;
			directory.owner = new Address( EMAIL );
			directory.byEmail.put( EMAIL, alice );
			session.persist( directory );
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.dropData();
	}

	private static CacheEntry cachedEntry(SessionFactoryImplementor factory) {
		final var persister = factory.getMappingMetamodel().getEntityDescriptor( Secret.class );
		final var cache = persister.getCacheAccessStrategy();
		try ( var session = factory.openSession() ) {
			final var key = cache.generateCacheKey( 1, persister, factory, null );
			return (CacheEntry) cache.get( session, key );
		}
	}

	private static void cacheEntry(SessionFactoryImplementor factory, CacheEntry entry) {
		final var persister = factory.getMappingMetamodel().getEntityDescriptor( Secret.class );
		final var cache = persister.getCacheAccessStrategy();
		try ( var session = factory.openSession() ) {
			final var key = cache.generateCacheKey( 1, persister, factory, null );
			cache.putFromLoad( session, key, entry, null );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void entityAndNaturalId(SessionFactoryScope scope) throws Exception {
		final var factory = scope.getSessionFactory();
		final var persister = factory.getMappingMetamodel().getEntityDescriptor( Secret.class );
		assertThat( persister.canUseReferenceCacheEntries() ).isFalse();
		scope.inSession( session -> session.find( Secret.class, 1 ).data[0]++ );
		final var state = cachedEntry( factory ).getDisassembledState();
		final var names = List.of( persister.getPropertyNames() );
		assertThat( decryptAuthenticated( "secret.email", (byte[]) state[names.indexOf( "email" )] ) )
				.isEqualTo( EMAIL.getBytes( UTF_8 ) );
		assertThat( decryptAuthenticated( "secret.data", (byte[]) state[names.indexOf( "data" )] ) )
				.isEqualTo( DATA );

		final var naturalId = persister.getNaturalIdCacheAccessStrategy();
		final var key = scope.fromSession( session -> naturalId.generateCacheKey( EMAIL, persister, session ) );
		final var values = (Object[]) naturalId.getNaturalIdValues( key );
		assertThat( values[0] ).isEqualTo( blindIndex( "secret.email", EMAIL.getBytes( UTF_8 ) ) );
		factory.getStatistics().clear();
		scope.inSession( session -> {
			final var secret = session.bySimpleNaturalId( Secret.class ).load( EMAIL );
			assertThat( secret.email ).isEqualTo( EMAIL );
			assertThat( secret.data ).isEqualTo( DATA );
		} );
		assertThat( factory.getStatistics().getNaturalIdCacheHitCount() ).isOne();
		assertThat( factory.getStatistics().getSecondLevelCacheHitCount() ).isOne();
		assertThat( factory.getStatistics().getPrepareStatementCount() ).isZero();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void entityLogging(SessionFactoryScope scope) {
		final var printer = new EntityPrinter( scope.getSessionFactory() );
		scope.inSession( session -> {
			assertThat( printer.toString( Secret.class.getName(), session.find( Secret.class, 1 ) ) )
					.contains( "email=****", "data=****" ).doesNotContain( EMAIL );
			assertThat( printer.toString( Secret.class.getName(), session.find( Secret.class, 2 ) ) )
					.contains( "nickname=" + EMAIL ).doesNotContain( OTHER );
			assertThat( printer.toString( Directory.class.getName(), session.find( Directory.class, 1 ) ) )
					.contains( "email=****" ).doesNotContain( EMAIL );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@MessageKeyInspection(logger = @Logger(loggerName = NaturalIdLogging.LOGGER_NAME), messageKey = "HHH0900")
	void naturalIdLogging(SessionFactoryScope scope, MessageKeyWatcher watcher) {
		final var logger = NaturalIdLogging.LOGGER_NAME;
		final var previousLevel = LogManager.getLogger( logger ).getLevel();
		try {
			Configurator.setLevel( logger, Level.TRACE );
			scope.inSession( session -> {
				session.find( Secret.class, 1 );
				session.bySimpleNaturalId( Secret.class ).load( EMAIL );
				session.find( Directory.class, 1 );
			} );
			scope.inSession( session -> {
				session.bySimpleNaturalId( Secret.class ).load( EMAIL );
				session.bySimpleNaturalId( Secret.class ).getReference( OTHER );
			} );
			scope.inTransaction( session -> session.remove( session.find( Secret.class, 2 ) ) );
			assertThat( watcher.getTriggeredMessages() )
					.anyMatch( message -> message.startsWith( "HHH090003" ) )
					.anyMatch( message -> message.startsWith( "HHH090004" ) )
					.anyMatch( message -> message.startsWith( "HHH090005" ) )
					.anyMatch( message -> message.startsWith( "HHH090006" ) )
					.allSatisfy( message -> assertThat( message ).contains( "****" ).doesNotContain( EMAIL, OTHER ) );
		}
		finally {
			Configurator.setLevel( logger, previousLevel );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void explicitMutabilityPlan(SessionFactoryScope scope) throws Exception {
		final var factory = scope.getSessionFactory();
		final var persister = factory.getMappingMetamodel().getEntityDescriptor( Secret.class );
		final var token = persister.findAttributeMapping( "token" ).getAttributeMetadata().getMutabilityPlan();
		final var data = persister.findAttributeMapping( "data" ).getAttributeMetadata().getMutabilityPlan();
		assertThat( token.isMutable() ).isFalse();
		assertThat( data.isMutable() ).isTrue();

		scope.inSession( session -> session.find( Secret.class, 1 ) );
		final var index = List.of( persister.getPropertyNames() ).indexOf( "token" );
		final var stored = (byte[]) cachedEntry( factory ).getDisassembledState()[index];
		assertThat( decryptAuthenticated( "secret.token", stored ) ).isEqualTo( DATA );
		scope.inSession( session -> assertThat( session.find( Secret.class, 1 ).token ).isEqualTo( DATA ) );
		assertThat( factory.getStatistics().getSecondLevelCacheHitCount() ).isOne();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void queryArgumentsAndResults(SessionFactoryScope scope) throws Exception {
		final var factory = scope.getSessionFactory();
		final var hql = "select s.email, s.data from Secret s where s.email = :email";
		for ( int i = 0; i < 2; i++ ) {
			scope.inSession( session -> {
				final var row = session.createQuery( hql, Object[].class )
						.setParameter( "email", EMAIL ).setCacheable( true ).getSingleResult();
				assertThat( row[0] ).isEqualTo( EMAIL );
				assertThat( row[1] ).isEqualTo( DATA );
				( (byte[]) row[1] )[0]++;
			} );
		}
		assertThat( factory.getStatistics().getQueryCacheHitCount() ).isOne();
		final var key = lastQueryKey( scope );
		final var serialized = SerializationHelper.serialize( key );
		assertThat( new String( serialized, ISO_8859_1 ) ).doesNotContain( EMAIL );
		assertThat( serialized ).containsSequence( blindIndex( "secret.email", EMAIL.getBytes( UTF_8 ) ) );
		final var results = scope.fromSession( session -> factory.getCache().getQueryResultsCache( null )
				.get( key, Set.of( "secret" ), session ) );
		// This projection needs cache compatibility information, but no JDBC column discovery.
		final var metadata = (CachedJdbcValuesMetadata) results.get( 0 );
		assertThatThrownBy( metadata::getColumnCount ).isInstanceOf( CacheMetadataIncompleteException.class );
		final var cached = (Object[]) results.get( results.size() - 2 );
		assertThat( decryptAuthenticated( "secret.email", (byte[]) cached[0] ) ).isEqualTo( EMAIL.getBytes( UTF_8 ) );
		assertThat( decryptAuthenticated( "secret.data", (byte[]) cached[1] ) ).isEqualTo( DATA );

		scope.inSession( session -> {
			final var row = session.createQuery( hql, Object[].class )
					.setParameter( "email", OTHER ).setCacheable( true ).getSingleResult();
			assertThat( row[0] ).isEqualTo( OTHER );
			assertThat( row[1] ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void queryCacheCompatibility(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var cache = factory.getCache().getQueryResultsCache( null );
		scope.inSession( session -> session.createQuery( "select email from Secret where id = 1", String.class )
				.setCacheable( true ).getSingleResult() );
		final var email = scope.fromSession( session -> cache.get( lastQueryKey( scope ), Set.of( "secret" ), session ) );

		// Simulate a cached String result from a different mapping of the same SQL.
		for ( var attribute : List.of( "nickname", "recovery" ) ) {
			final var hql = "select " + attribute + " from Secret where id = 1";
			scope.inSession( session -> session.createQuery( hql, String.class ).setCacheable( true ).getSingleResult() );
			scope.inSession( session -> cache.put( lastQueryKey( scope ), email, session ) );
			factory.getStatistics().clear();
			for ( int i = 0; i < 2; i++ ) {
				scope.inSession( session -> assertThat( session.createQuery( hql, String.class )
						.setCacheable( true ).getSingleResult() ).isNull() );
			}
			assertThat( factory.getStatistics().getQueryCacheMissCount() ).isOne();
			assertThat( factory.getStatistics().getQueryCacheHitCount() ).isOne();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void authenticateCachedValue(SessionFactoryScope scope) {
		scope.inSession( session -> session.find( Secret.class, 1 ) );
		final var cached = cachedEntry( scope.getSessionFactory() ).getDisassembledState();
		final var ciphertext = (byte[]) cached[0];
		ciphertext[ciphertext.length - 1] ^= 1;
		assertThatThrownBy( () -> scope.inSession( session -> session.find( Secret.class, 1 ) ) )
				.isInstanceOf( EncryptedValueException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void authenticateCachedMapKey(SessionFactoryScope scope) throws Exception {
		final var ciphertext = (byte[]) cachedMap( scope.getSessionFactory() ).getState()[0];
		assertThat( decryptAuthenticated( "secret.email", ciphertext ) ).isEqualTo( EMAIL.getBytes( UTF_8 ) );
		ciphertext[ciphertext.length - 1] ^= 1;
		assertThatThrownBy( () -> scope.inSession( session -> session.find( Directory.class, 1 ).byEmail.size() ) )
				.isInstanceOf( EncryptedValueException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void repeatedParameter(SessionFactoryScope scope) throws Exception {
		for ( var hql : List.of(
				"select id from Secret where email = :value or :value is null",
				"select id from Secret where :value is null or email = :value"
		) ) {
			scope.inSession( session -> assertThat( session.createQuery( hql, Integer.class )
					.setParameter( "value", EMAIL, String.class ).setCacheable( true ).getSingleResult() ).isOne() );
			final var key = SerializationHelper.serialize( lastQueryKey( scope ) );
			assertThat( new String( key, ISO_8859_1 ) ).doesNotContain( EMAIL );
			assertThat( key ).containsSequence( blindIndex( "secret.email", EMAIL.getBytes( UTF_8 ) ) );
			scope.inSession( session -> assertThat( session.createQuery( hql, Integer.class )
					.setParameter( "value", null, String.class ).setCacheable( true ).getResultList() )
					.containsExactlyInAnyOrder( 1, 2 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sameParameterInTwoContexts(SessionFactoryScope scope) {
		for ( var email : List.of( EMAIL, OTHER, EMAIL, OTHER ) ) {
			scope.inSession( session -> assertThat( session.createQuery(
					"select email from Secret where email = :value or recovery = :value",
					String.class
			).setParameter( "value", email ).setCacheable( true ).getSingleResult() ).isEqualTo( email ) );
			final var key = SerializationHelper.serialize( lastQueryKey( scope ) );
			assertThat( new String( key, ISO_8859_1 ) ).doesNotContain( email );
		}
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isEqualTo( 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sameParameterWithPlainAttribute(SessionFactoryScope scope) throws Exception {
		for ( var hql : List.of(
				"select id from Secret where email = :value or nickname = :value",
				"select id from Secret where nickname = :value or email = :value"
		) ) {
			for ( int i = 0; i < 2; i++ ) {
				scope.inSession( session -> assertThat( session.createQuery( hql, Integer.class )
						.setParameter( "value", EMAIL ).setCacheable( true ).getResultList() )
						.containsExactlyInAnyOrder( 1, 2 ) );
				final var key = SerializationHelper.serialize( lastQueryKey( scope ) );
				assertThat( new String( key, ISO_8859_1 ) ).doesNotContain( EMAIL );
				assertThat( key ).containsSequence( blindIndex( "secret.email", EMAIL.getBytes( UTF_8 ) ) );
			}
		}
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isEqualTo( 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sharedParameterWithNullCheckInCachedPlan(SessionFactoryScope scope) {
		for ( var hql : List.of(
				"select id from Secret where :value is null or nickname = :value or email = :value",
				"select id from Secret where nickname = :value or :value is null or email = :value"
		) ) {
			checkCachedPlan( scope, hql, 1, 2 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sharedParameterWithTwoEncryptedAttributesInCachedPlan(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var carol = new Secret( 3, "carol@example.org", null );
			carol.recovery = EMAIL;
			session.persist( carol );
		} );
		final var hql = "select id from Secret where email = :value or nickname = :value or recovery = :value";
		checkCachedPlan( scope, hql, 1, 2, 3 );
	}

	private static void checkCachedPlan(SessionFactoryScope scope, String hql, Integer... expectedIds) {
		for ( int i = 1; i <= 2; i++ ) {
			final var ids = scope.fromSession( session -> session.createQuery( hql, Integer.class )
					.setParameter( "value", EMAIL ).setCacheable( false ).getResultList() );
			assertThat( ids ).as( "execution %d", i ).containsExactlyInAnyOrder( expectedIds );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void parameterList(SessionFactoryScope scope) throws Exception {
		final var factory = scope.getSessionFactory();
		for ( int i = 0; i < 2; i++ ) {
			scope.inSession( session -> assertThat( session.createQuery(
					"select id from Secret where email in (:emails) order by id",
					Integer.class
			).setParameterList( "emails", List.of( EMAIL, OTHER ) ).setCacheable( true ).getResultList() )
					.containsExactly( 1, 2 ) );
		}
		final var key = SerializationHelper.serialize( lastQueryKey( scope ) );
		assertThat( new String( key, ISO_8859_1 ) ).doesNotContain( EMAIL, OTHER );
		assertThat( key ).containsSequence( blindIndex( "secret.email", EMAIL.getBytes( UTF_8 ) ) )
				.containsSequence( blindIndex( "secret.email", OTHER.getBytes( UTF_8 ) ) );
		assertThat( factory.getStatistics().getQueryCacheHitCount() ).isOne();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void literalAndScalar(SessionFactoryScope scope) {
		for ( var email : List.of( EMAIL, OTHER, EMAIL, OTHER ) ) {
			scope.inSession( session -> assertThat( session.createQuery(
					"select email from Secret where email = '" + email + "'",
					String.class
			).setCacheable( true ).getSingleResult() ).isEqualTo( email ) );
		}
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isEqualTo( 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void fullEntityQuery(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.getSessionFactory().getCache().evictEntityData();
			scope.inSession( session -> {
				final var secret = session.createQuery( "from Secret where id = 1", Secret.class )
						.setCacheable( true ).getSingleResult();
				assertThat( secret.email ).isEqualTo( EMAIL );
				assertThat( secret.data ).isEqualTo( DATA );
			} );
		}
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isOne();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void rollingKeyChange(SessionFactoryScope scope) {
		final var original = scope.getSessionFactory();
		final var manager = original.getSchemaManager();
		final var hql = "select email from Secret where id = 1";
		scope.inSession( session -> {
			session.find( Secret.class, 1 );
			session.createQuery( hql, String.class ).setCacheable( true ).getSingleResult();
		} );
		final var oldEntry = cachedEntry( original );
		final var oldMap = cachedMap( original );
		final var persister = original.getMappingMetamodel().getEntityDescriptor( Secret.class );
		final var oldKey = scope.fromSession( session ->
				persister.getNaturalIdCacheAccessStrategy().generateCacheKey( OTHER, persister, session ) );
		final var queryKey = lastQueryKey( scope );
		final var oldResults = scope.fromSession( session -> original.getCache().getQueryResultsCache( null )
				.get( queryKey, Set.of( "secret" ), session ) );

		manager.beginKeyRotation().toCompletableFuture().join();
		try ( var rotating = cachedFactory( rotation() ) ) {
			cacheEntry( rotating, oldEntry );
			rotating.inSession( session -> assertThat( session.find( Secret.class, 1 ).email ).isEqualTo( EMAIL ) );
			assertThat( rotating.getStatistics().getSecondLevelCacheHitCount() ).isOne();
			rotating.getCache().evictEntityData();
			// A cache put before the database switches keys needs no transaction.
			rotating.inSession( session -> assertThat( session.find( Secret.class, 1 ).data ).isEqualTo( DATA ) );
			assertThat( (byte[]) cachedEntry( rotating ).getDisassembledState()[0] ).startsWith( 1, 2 );
			assertThat( rotating.getStatistics().getNaturalIdCachePutCount() ).isZero();
			// The original deployment does not yet have the next key.
			checkMapCacheMiss( original, cachedMap( rotating ) );
			// Another node may still cache a resolution under the original key.
			final var naturalId = rotating.getMappingMetamodel().getEntityDescriptor( Secret.class )
					.getNaturalIdCacheAccessStrategy();
			try ( var session = rotating.openSession() ) {
				naturalId.putFromLoad( session, oldKey, 2, null );
			}
			assertThat( naturalId.contains( oldKey ) ).isTrue();
			rotating.inTransaction( session -> session.remove( session.find( Secret.class, 2 ) ) );
			assertThat( naturalId.contains( oldKey ) ).isFalse();
			checkNaturalIdUpdate( scope, rotating );
			rotating.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
		}
		manager.endKeyRotation().toCompletableFuture().join();

		final var settings = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY, NEW_KEY )
				.applySetting( AvailableSettings.ENCRYPTION_KEY_VERSION, 2 );
		try ( var retired = cachedFactory( settings ) ) {
			// Simulate entries left in a shared region by the original deployment.
			cacheEntry( retired, oldEntry );
			try ( var session = retired.openSession() ) {
				retired.getCache().getQueryResultsCache( null ).put( queryKey, oldResults, session );
			}
			for ( int i = 0; i < 2; i++ ) {
				retired.inSession( session -> {
					assertThat( session.find( Secret.class, 1 ).email ).isEqualTo( EMAIL );
					assertThat( session.createQuery( hql, String.class ).setCacheable( true ).getSingleResult() )
							.isEqualTo( EMAIL );
				} );
			}
			final var statistics = retired.getStatistics();
			assertThat( statistics.getSecondLevelCacheMissCount() ).isOne();
			assertThat( statistics.getSecondLevelCacheHitCount() ).isOne();
			assertThat( statistics.getQueryCacheMissCount() ).isOne();
			assertThat( statistics.getQueryCacheHitCount() ).isOne();
			checkMapCacheMiss( retired, oldMap );
		}
	}

	private static void checkNaturalIdUpdate(SessionFactoryScope scope, SessionFactoryImplementor rotating) {
		final var directory = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Directory.class );
		final var original = new Address( EMAIL );
		final var oldKey = scope.fromSession( session ->
				directory.getNaturalIdCacheAccessStrategy().generateCacheKey( original, directory, session ) );
		final var cache = rotating.getMappingMetamodel().getEntityDescriptor( Directory.class )
				.getNaturalIdCacheAccessStrategy();
		try ( var session = rotating.openSession() ) {
			cache.putFromLoad( session, oldKey, 1, null );
		}
		assertThat( cache.contains( oldKey ) ).isTrue();
		// The addresses compare equal in Java, but have different blind indexes.
		final var replacement = new Address( EMAIL.toUpperCase( Locale.ROOT ) );
		assertThat( replacement ).isEqualTo( original );
		rotating.inTransaction( session -> session.find( Directory.class, 1 ).owner = replacement );
		assertThat( cache.contains( oldKey ) ).isFalse();
	}

	private static CollectionCacheEntry cachedMap(SessionFactoryImplementor factory) {
		final var persister = factory.getMappingMetamodel().getCollectionDescriptor( MAP_ROLE );
		final var cache = persister.getCacheAccessStrategy();
		try ( var session = factory.openSession() ) {
			assertThat( session.find( Directory.class, 1 ).byEmail ).containsOnlyKeys( EMAIL );
			final var key = cache.generateCacheKey( 1, persister, factory, null );
			return (CollectionCacheEntry) cache.get( session, key );
		}
	}

	private static void checkMapCacheMiss(SessionFactoryImplementor factory, CollectionCacheEntry entry) {
		final var persister = factory.getMappingMetamodel().getCollectionDescriptor( MAP_ROLE );
		final var cache = persister.getCacheAccessStrategy();
		factory.getCache().evictCollectionData( MAP_ROLE );
		try ( var session = factory.openSession() ) {
			final var key = cache.generateCacheKey( 1, persister, factory, null );
			assertThat( cache.putFromLoad( session, key, entry, null ) ).isTrue();
		}
		factory.getStatistics().clear();
		for ( int i = 0; i < 2; i++ ) {
			factory.inSession( session ->
					assertThat( session.find( Directory.class, 1 ).byEmail ).containsOnlyKeys( EMAIL ) );
		}
		final var statistics = factory.getStatistics().getCollectionStatistics( MAP_ROLE );
		assertThat( statistics.getCacheMissCount() ).isOne();
		assertThat( statistics.getCacheHitCount() ).isOne();
	}

	private static SessionFactoryImplementor cachedFactory(StandardServiceRegistryBuilder settings) {
		return EncryptedKeyRotationTest.factory(
				settings.applySetting( AvailableSettings.USE_SECOND_LEVEL_CACHE, true )
						.applySetting( AvailableSettings.USE_QUERY_CACHE, true )
						.applySetting( AvailableSettings.GENERATE_STATISTICS, true )
						.applySetting( AvailableSettings.CACHE_REGION_FACTORY, RegionFactory.class ),
				Secret.class,
				Directory.class
		).unwrap( SessionFactoryImplementor.class );
	}

	private static QueryKey lastQueryKey(SessionFactoryScope scope) {
		final var regions = (RegionFactory) scope.getSessionFactory().getCache().getRegionFactory();
		return regions.lastKey;
	}

	public static class RegionFactory extends CachingRegionFactory {
		private QueryKey lastKey;

		@Override
		protected StorageAccess createQueryResultsRegionStorageAccess(
				String regionName,
				SessionFactoryImplementor sessionFactory
		) {
			return new MapStorageAccessImpl() {
				@Override
				public void putIntoCache(
						Object key,
						Object value,
						SharedSessionContractImplementor session
				) {
					lastKey = (QueryKey) key;
					super.putIntoCache( key, value, session );
				}
			};
		}
	}

	@Embeddable
	record Address(@Encrypted(indexColumn = "email_idx") String email) {
		@Override
		public boolean equals(Object other) {
			return other instanceof Address address && email.equalsIgnoreCase( address.email );
		}

		@Override
		public int hashCode() {
			return email.toLowerCase( Locale.ROOT ).hashCode();
		}
	}

	@Entity(name = "Directory")
	@Table(name = "secret_directory")
	@NaturalIdCache
	static class Directory {
		@Id
		int id;

		@NaturalId(mutable = true)
		Address owner;

		@OneToMany
		@MapKey(name = "email")
		@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
		Map<String, Secret> byEmail = new HashMap<>();
	}

	@Entity(name = "Secret")
	@Table(name = "secret")
	@Immutable
	@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
	@NaturalIdCache
	static class Secret {
		@Id
		int id;

		@NaturalId
		@Encrypted(indexColumn = "email_idx")
		String email;

		@Encrypted(indexColumn = "recovery_idx")
		String recovery;

		@Encrypted
		byte[] data;

		@Encrypted
		@Mutability(Immutability.class)
		byte[] token;

		String nickname;

		Secret() {
		}

		Secret(int id, String email, byte[] data) {
			this.id = id;
			this.email = email;
			this.data = data;
		}
	}
}
