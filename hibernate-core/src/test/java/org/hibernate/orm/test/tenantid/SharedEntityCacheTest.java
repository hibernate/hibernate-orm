package org.hibernate.orm.test.tenantid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Version;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.annotations.TenantId;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.AvailableSettings.CACHE_REGION_FACTORY;
import static org.hibernate.cfg.AvailableSettings.USE_SECOND_LEVEL_CACHE;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;

@DomainModel(annotatedClasses = {
		SharedEntityCacheTest.Country.class,
		SharedEntityCacheTest.Region.class,
		SharedEntityCacheTest.Customer.class,
		SharedEntityCacheTest.Document.class,
		SharedEntityCacheTest.Invoice.class
})
@SessionFactory(generateStatistics = true)
@ServiceRegistry(settings = {
		@Setting(name = MULTI_TENANT_IDENTIFIER_RESOLVER, value = "org.hibernate.orm.test.tenantid.TenantIdMutationTest$Resolver"),
		@Setting(name = MULTI_TENANT_RLS_ENABLED, value = "false"),
		@Setting(name = USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = CACHE_REGION_FACTORY, value = "org.hibernate.testing.cache.CachingRegionFactory")
})
@Jira("https://hibernate.atlassian.net/browse/HHH-20706")
class SharedEntityCacheTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		inTenant( scope, "mine", session -> {
			final var country = new Country( 1L, "AT", "Austria" );
			country.aliases.add( "Osterreich" );
			session.persist( country );
			session.persist( new Region( 1L, "Tyrol", country ) );
			session.persist( new Customer( 1L, "My customer", country ) );
		} );
		inTenant( scope, "yours", session ->
				session.persist( new Customer( 2L, "Your customer", session.getReference( Country.class, 1L ) ) ) );
		scope.getSessionFactory().getCache().evictAllRegions();
		readAll( scope, "mine" );
		readAll( scope, "yours" );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	private static void readAll(SessionFactoryScope scope, String tenant) {
		inTenant( scope, tenant, session -> {
			final var country = session.bySimpleNaturalId( Country.class ).load( "AT" );
			assertThat( country.name ).isEqualTo( "Austria" );
			assertThat( country.aliases ).containsExactly( "Osterreich" );
			assertThat( country.regions ).hasSize( 1 );
		} );
	}

	@Test
	void sharedEntityIsCachedOnce(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictAllRegions();
		inTenant( scope, "mine", session -> session.find( Country.class, 1L ) );
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		inTenant( scope, "yours", session -> assertThat( session.find( Country.class, 1L ).name ).isEqualTo( "Austria" ) );
		assertThat( statistics.getSecondLevelCacheHitCount() ).isEqualTo( 1 );
		assertThat( statistics.getPrepareStatementCount() ).isZero();
	}

	@Test
	void updateIsVisibleToOtherTenant(SessionFactoryScope scope) {
		inTenant( scope, "yours", session -> session.find( Country.class, 1L ).name = "Republic of Austria" );
		inTenant( scope, "mine", session ->
				assertThat( session.find( Country.class, 1L ).name ).isEqualTo( "Republic of Austria" ) );
	}

	@Test
	void otherTenantCanUpdateAfterUpdate(SessionFactoryScope scope) {
		inTenant( scope, "yours", session -> session.find( Country.class, 1L ).name = "first" );
		inTenant( scope, "mine", session -> session.find( Country.class, 1L ).name = "second" );
		inTenant( scope, "yours", session -> assertThat( session.find( Country.class, 1L ).name ).isEqualTo( "second" ) );
	}

	@Test
	void statelessUpdateIsVisibleToOtherTenant(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withStatelessOptions().tenantIdentifier( (Object) "yours" ).openStatelessSession() ) {
			session.beginTransaction();
			final var country = session.get( Country.class, 1L );
			country.name = "stateless";
			session.update( country );
			session.getTransaction().commit();
		}
		inTenant( scope, "mine", session -> assertThat( session.find( Country.class, 1L ).name ).isEqualTo( "stateless" ) );
	}

	@Test
	void rootTenantUpdateIsVisibleToOtherTenants(SessionFactoryScope scope) {
		inTenant( scope, "root", session -> {
			final var country = session.find( Country.class, 1L );
			country.name = "root";
			country.aliases.add( "Autriche" );
		} );
		for ( String tenant : List.of( "mine", "yours" ) ) {
			inTenant( scope, tenant, session -> {
				final var country = session.find( Country.class, 1L );
				assertThat( country.name ).isEqualTo( "root" );
				assertThat( country.aliases ).containsExactlyInAnyOrder( "Osterreich", "Autriche" );
			} );
		}
	}

	@Test
	void removalIsVisibleToOtherTenant(SessionFactoryScope scope) {
		inTenant( scope, "mine", session -> session.persist( new Country( 2L, "DE", "Germany" ) ) );
		inTenant( scope, "mine", session -> assertThat( session.find( Country.class, 2L ) ).isNotNull() );
		inTenant( scope, "yours", session -> session.remove( session.find( Country.class, 2L ) ) );
		inTenant( scope, "mine", session -> assertThat( session.find( Country.class, 2L ) ).isNull() );
	}

	@Test
	void naturalIdChangeIsVisibleToOtherTenant(SessionFactoryScope scope) {
		inTenant( scope, "yours", session -> session.find( Country.class, 1L ).code = "OE" );
		inTenant( scope, "mine", session -> {
			assertThat( session.bySimpleNaturalId( Country.class ).load( "AT" ) ).isNull();
			assertThat( session.bySimpleNaturalId( Country.class ).load( "OE" ) ).isNotNull();
		} );
	}

	@Test
	void sharedCollectionsAreVisibleToOtherTenant(SessionFactoryScope scope) {
		inTenant( scope, "yours", session -> {
			final var country = session.find( Country.class, 1L );
			country.aliases.add( "Autriche" );
			final var region = new Region( 2L, "Salzburg", country );
			session.persist( region );
			country.regions.add( region );
		} );
		inTenant( scope, "mine", session -> {
			final var country = session.find( Country.class, 1L );
			assertThat( country.aliases ).containsExactlyInAnyOrder( "Osterreich", "Autriche" );
			assertThat( country.regions ).extracting( r -> r.name ).containsExactlyInAnyOrder( "Tyrol", "Salzburg" );
		} );
	}

	@Test
	void tenantEntityIsNotShared(SessionFactoryScope scope) {
		inTenant( scope, "mine", session -> assertThat( session.find( Customer.class, 1L ) ).isNotNull() );
		inTenant( scope, "mine", session -> assertThat( session.find( Customer.class, 1L ) ).isNotNull() );
		inTenant( scope, "yours", session -> assertThat( session.find( Customer.class, 1L ) ).isNull() );
	}

	@Test
	void hierarchyWithTenantSubclassIsNotShared(SessionFactoryScope scope) {
		inTenant( scope, "mine", session -> session.persist( new Invoice( 1L, "My invoice" ) ) );
		inTenant( scope, "mine", session -> assertThat( session.find( Document.class, 1L ) ).isNotNull() );
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		inTenant( scope, "yours", session -> session.find( Document.class, 1L ) );
		assertThat( statistics.getSecondLevelCacheHitCount() ).isZero();
	}

	private static void inTenant(SessionFactoryScope scope, String tenant, Consumer<SessionImplementor> action) {
		scope.inTransaction( factory -> factory.withOptions().tenantIdentifier( (Object) tenant ).openSession(), action );
	}

	@Entity(name = "Country")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@NaturalIdCache
	static class Country {
		@Id
		Long id;
		@Version
		int version;
		@NaturalId(mutable = true)
		String code;
		String name;
		@ElementCollection
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		List<String> aliases = new ArrayList<>();
		@OneToMany(mappedBy = "country")
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		Set<Region> regions = new HashSet<>();

		Country() {
		}

		Country(Long id, String code, String name) {
			this.id = id;
			this.code = code;
			this.name = name;
		}
	}

	@Entity(name = "Region")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Region {
		@Id
		Long id;
		String name;
		@ManyToOne
		Country country;

		Region() {
		}

		Region(Long id, String name, Country country) {
			this.id = id;
			this.name = name;
			this.country = country;
		}
	}

	@Entity(name = "Customer")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Customer {
		@Id
		Long id;
		@TenantId
		String tenant;
		String name;
		@ManyToOne
		Country country;

		Customer() {
		}

		Customer(Long id, String name, Country country) {
			this.id = id;
			this.name = name;
			this.country = country;
		}
	}

	@Entity(name = "Document")
	@Inheritance(strategy = InheritanceType.JOINED)
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Document {
		@Id
		Long id;
		String title;
	}

	@Entity(name = "Invoice")
	static class Invoice extends Document {
		@TenantId
		String tenant;

		Invoice() {
		}

		Invoice(Long id, String title) {
			this.id = id;
			this.title = title;
		}
	}
}
