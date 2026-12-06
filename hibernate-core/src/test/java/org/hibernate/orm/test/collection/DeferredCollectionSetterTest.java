package org.hibernate.orm.test.collection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Cacheable;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Version;

import org.hibernate.CacheMode;
import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.SortNatural;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.cfg.StatisticsSettings;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		DeferredCollectionSetterTest.Owner.class,
		DeferredCollectionSetterTest.EmbeddedOwner.class,
		DeferredCollectionSetterTest.Values.class,
		DeferredCollectionSetterTest.MutatingOwner.class,
		DeferredCollectionSetterTest.LazyOwner.class,
		DeferredCollectionSetterTest.SubselectOwner.class,
		DeferredCollectionSetterTest.FieldOwner.class,
		DeferredCollectionSetterTest.BaseOwner.class,
		DeferredCollectionSetterTest.DerivedOwner.class,
		DeferredCollectionSetterTest.MixedOwner.class
})
@ServiceRegistry(settings = {
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = CacheSettings.USE_QUERY_CACHE, value = "true"),
		@Setting(name = StatisticsSettings.GENERATE_STATISTICS, value = "true")
})
@SessionFactory
@BytecodeEnhanced(runNotEnhancedAsWell = true)
class DeferredCollectionSetterTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 2; id++ ) {
				var owner = new Owner();
				owner.id = id;
				if ( id == 1 ) {
					owner.ordered.addAll( List.of( "a", "b", "c" ) );
					owner.bag.addAll( List.of( "a", "a", "b" ) );
					owner.set.addAll( Set.of( "a", "b", "c" ) );
					owner.sorted.addAll( Set.of( "a", "b", "c" ) );
					owner.map.putAll( Map.of( "a", "A", "b", "B", "c", "C" ) );
				}
				session.persist( owner );
				var subselectOwner = new SubselectOwner();
				subselectOwner.id = id;
				subselectOwner.elements.addAll( List.of( "a", "b", "c" ) );
				session.persist( subselectOwner );
			}
			var embeddedOwner = new EmbeddedOwner();
			embeddedOwner.id = 1;
			embeddedOwner.values.copyOnLoad = false;
			embeddedOwner.values.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( embeddedOwner );
			var mutating = new MutatingOwner();
			mutating.id = 1;
			mutating.filterOnLoad = false;
			mutating.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( mutating );
			var lazy = new LazyOwner();
			lazy.id = 1;
			lazy.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( lazy );
			var fieldOwner = new FieldOwner();
			fieldOwner.id = 1;
			fieldOwner.name = "field";
			fieldOwner.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( fieldOwner );
			var base = new BaseOwner();
			base.id = 1;
			base.name = "base";
			base.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( base );
			var derived = new DerivedOwner();
			derived.id = 2;
			derived.name = "derived";
			derived.elements.addAll( List.of( "a", "b", "c" ) );
			derived.extra.addAll( List.of( "x", "y" ) );
			session.persist( derived );
			var mixed = new MixedOwner();
			mixed.id = 1;
			mixed.label = "mixed";
			mixed.numeric = 1234567890123L;
			mixed.ratio = 1.25;
			mixed.eager.addAll( List.of( "a", "b", "c" ) );
			mixed.lazy.addAll( List.of( "x", "y" ) );
			session.persist( mixed );
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	private static void assertOwner(Owner owner, int size) {
		assertEquals( size, owner.ordered.size() );
		assertEquals( size, owner.bag.size() );
		assertEquals( size, owner.set.size() );
		assertEquals( size, owner.sorted.size() );
		assertEquals( size, owner.map.size() );
		assertEquals( Map.of( "ordered", size, "bag", size, "set", size, "sorted", size, "map", size ), owner.seen );
		assertEquals( Map.of( "ordered", 1, "bag", 1, "set", 1, "sorted", 1, "map", 1 ), owner.calls );
		assertTrue( owner.postLoaded );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void secondarySelectsAndEmptyCollections(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertOwner( session.find( Owner.class, 1 ), 3 );
			assertOwner( session.find( Owner.class, 2 ), 0 );
			session.flush();
			assertEquals( 0, scope.getSessionFactory().getStatistics().getEntityUpdateCount() );
			assertEquals( 0, scope.getSessionFactory().getStatistics().getCollectionUpdateCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void joinFetchOrdered(SessionFactoryScope scope) {
		joinFetch( "ordered", scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void joinFetchBag(SessionFactoryScope scope) {
		joinFetch( "bag", scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void joinFetchSet(SessionFactoryScope scope) {
		joinFetch( "set", scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void joinFetchSorted(SessionFactoryScope scope) {
		joinFetch( "sorted", scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void joinFetchMap(SessionFactoryScope scope) {
		joinFetch( "map", scope );
	}

	private void joinFetch(String attribute, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owners = session.createSelectionQuery(
					"from DeferredOwner o left join fetch o." + attribute + " order by o.id",
					Owner.class
			).getResultList();
			assertEquals( 2, owners.size() );
			assertOwner( owners.get( 0 ), 3 );
			assertOwner( owners.get( 1 ), 0 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void secondLevelCache(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertOwner( session.find( Owner.class, 1 ), 3 ) );
		scope.getSessionFactory().getStatistics().clear();
		scope.inTransaction( session -> assertOwner( session.find( Owner.class, 1 ), 3 ) );
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		assertEquals( 6, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void collectionCacheMiss(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertOwner( session.find( Owner.class, 1 ), 3 ) );
		scope.getSessionFactory().getCache().evictCollectionData();
		var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> assertOwner( session.find( Owner.class, 1 ), 3 ) );
		assertEquals( 5, statistics.getPrepareStatementCount() );
		assertEquals( 1, statistics.getSecondLevelCacheHitCount() );
		assertEquals( 5, statistics.getSecondLevelCacheMissCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void ignoredSecondLevelCache(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertOwner( session.find( Owner.class, 1 ), 3 ) );
		var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			session.setCacheMode( CacheMode.IGNORE );
			assertOwner( session.find( Owner.class, 1 ), 3 );
		} );
		assertEquals( 6, statistics.getPrepareStatementCount() );
		assertEquals( 0, statistics.getSecondLevelCacheHitCount() );
		assertEquals( 0, statistics.getSecondLevelCacheMissCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void queryCache(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.inTransaction( session -> {
				var owner = session.createSelectionQuery(
						"from DeferredOwner o join fetch o.ordered where o.id=1",
						Owner.class
				).setCacheable( true ).getSingleResult();
				assertOwner( owner, 3 );
			} );
		}
		assertEquals( 1, scope.getSessionFactory().getStatistics().getQueryCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void refresh(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1 );
			owner.ordered.clear();
			owner.seen.clear();
			owner.calls.clear();
			owner.postLoaded = false;
			session.refresh( owner );
			assertOwner( owner, 3 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void scroll(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			try ( var results = session.createSelectionQuery(
					"from DeferredOwner o left join fetch o.ordered order by o.id",
					Owner.class
			).scroll( ScrollMode.FORWARD_ONLY ) ) {
				assertTrue( results.next() );
				assertOwner( results.get(), 3 );
				assertTrue( results.next() );
				assertOwner( results.get(), 0 );
				assertFalse( results.next() );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void stateless(SessionFactoryScope scope) {
		scope.inStatelessSession( session -> assertOwner( session.get( Owner.class, 1 ), 3 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void embeddedCollection(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var owner = session.find( EmbeddedOwner.class, 1 );
			assertEquals( List.of( "a", "b", "c" ), owner.values.elements );
			assertEquals( 1, owner.values.calls );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void embeddedCollectionFromCache(SessionFactoryScope scope) {
		embeddedCollection( scope );
		scope.getSessionFactory().getStatistics().clear();
		embeddedCollection( scope );
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		assertEquals( 2, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void subselect(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owners = session.createSelectionQuery( "from DeferredSubselectOwner", SubselectOwner.class ).getResultList();
			assertEquals( 2, owners.size() );
			for ( var owner : owners ) {
				assertEquals( List.of( "a", "b", "c" ), owner.elements );
				assertEquals( 3, owner.seen );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void setterMutationsRemainDirtyAndDoNotPolluteCache(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var transaction = session.beginTransaction();
			try {
				var owner = session.find( MutatingOwner.class, 1 );
				assertEquals( 3, owner.seen );
				assertEquals( List.of( "a", "c" ), owner.elements );
			}
			finally {
				transaction.rollback();
			}
		} );
		scope.inTransaction( session -> {
			var owner = session.find( MutatingOwner.class, 1 );
			assertEquals( 3, owner.seen, "Cache retains database contents before setter mutation" );
			assertEquals( List.of( "a", "c" ), owner.elements );
		} );
		scope.inTransaction( session -> assertEquals(
				List.of( "a", "c" ),
				session.createNativeQuery(
						"select element_value from deferred_mutating_values order by element_value",
						String.class
				).getResultList()
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void lazyCollectionRemainsUninitialized(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( LazyOwner.class, 1 );
			assertFalse( owner.sawInitialized );
			assertFalse( Hibernate.isInitialized( owner.elements ) );
			assertEquals( 1, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void lazyCollectionFromCacheRemainsUninitialized(SessionFactoryScope scope) {
		scope.inSession( session -> session.find( LazyOwner.class, 1 ) );
		scope.getSessionFactory().getStatistics().clear();
		scope.inSession( session -> {
			var owner = session.find( LazyOwner.class, 1 );
			assertFalse( owner.sawInitialized );
			assertFalse( Hibernate.isInitialized( owner.elements ) );
		} );
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		assertEquals( 1, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void fieldAccessFromDatabaseAndCache(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.getSessionFactory().getStatistics().clear();
			scope.inSession( session -> {
				var owner = session.find( FieldOwner.class, 1 );
				assertEquals( "field", owner.name );
				assertTrue( Hibernate.isInitialized( owner.elements ) );
				assertEquals( List.of( "a", "b", "c" ), owner.elements );
			} );
		}
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void polymorphicCollectionProperties(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var owners = session.createSelectionQuery(
					"from DeferredBaseOwner order by id",
					BaseOwner.class
			).getResultList();
			assertEquals( 2, owners.size() );
			assertPolymorphicOwners( owners.get( 0 ), owners.get( 1 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void polymorphicCollectionPropertiesFromCache(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.getSessionFactory().getStatistics().clear();
			scope.inSession( session -> assertPolymorphicOwners(
					session.find( BaseOwner.class, 1 ),
					session.find( BaseOwner.class, 2 )
			) );
		}
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void generatedWriterSkipsCollectionSetters(SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Owner.class );
		var writer = persister.getRepresentationStrategy().getCollectionSkippingWriter();
		assertNotNull( writer );
		var values = new Object[persister.getNumberOfAttributeMappings()];
		values[persister.findAttributeMapping( "version" ).getStateArrayPosition()] = 7;
		var owner = new Owner();
		var ordered = owner.ordered;
		writer.set( owner, values );
		assertEquals( 7, owner.version );
		assertSame( ordered, owner.ordered );
		assertTrue( owner.calls.isEmpty() );
		assertTrue( owner.seen.isEmpty() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void generatedWriterSkipsInheritedCollections(SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( DerivedOwner.class );
		var writer = persister.getRepresentationStrategy().getCollectionSkippingWriter();
		assertNotNull( writer );
		var values = new Object[persister.getNumberOfAttributeMappings()];
		values[persister.findAttributeMapping( "name" ).getStateArrayPosition()] = "assigned";
		var owner = new DerivedOwner();
		var elements = owner.elements;
		var extra = owner.extra;
		writer.set( owner, values );
		assertEquals( "assigned", owner.name );
		assertSame( elements, owner.elements );
		assertSame( extra, owner.extra );
		assertEquals( 0, owner.calls );
		assertEquals( 0, owner.extraCalls );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void generatedEmbeddableWriterSkipsAllProperties(SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( EmbeddedOwner.class );
		var embedded = (EmbeddableValuedModelPart) persister.findAttributeMapping( "values" );
		var mapping = embedded.getEmbeddableTypeDescriptor();
		var writer = mapping.getRepresentationStrategy().getCollectionSkippingWriter();
		assertNotNull( writer );
		var values = new Values();
		var elements = values.elements;
		writer.set( values, new Object[mapping.getNumberOfAttributeMappings()] );
		assertSame( elements, values.elements );
		assertEquals( 0, values.calls );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void mixedCollectionProperties(SessionFactoryScope scope) {
		scope.inSession( session -> assertMixedOwner( session.find( MixedOwner.class, 1 ), false ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void mixedCollectionPropertiesFromCache(SessionFactoryScope scope) {
		mixedCollectionProperties( scope );
		scope.getSessionFactory().getStatistics().clear();
		mixedCollectionProperties( scope );
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		assertEquals( 2, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void mixedCollectionPropertiesWithLazyJoinFetch(SessionFactoryScope scope) {
		scope.inSession( session -> assertMixedOwner(
				session.createSelectionQuery(
						"from DeferredMixedOwner o join fetch o.lazy where o.id = 1",
						MixedOwner.class
				).getSingleResult(),
				true
		) );
	}

	private static void assertMixedOwner(MixedOwner owner, boolean lazyFetched) {
		assertEquals( "mixed", owner.label );
		assertEquals( 1234567890123L, owner.numeric );
		assertEquals( 1.25, owner.ratio );
		assertEquals( List.of( "a", "b", "c" ), owner.eager );
		assertEquals( 1, owner.eagerCalls );
		assertEquals( 1, owner.lazyCalls );
		assertEquals( lazyFetched, Hibernate.isInitialized( owner.lazy ) );
		assertEquals( lazyFetched, owner.lazyWasInitialized );
		if ( lazyFetched ) {
			assertEquals( List.of( "x", "y" ), owner.lazy );
		}
	}

	private static void assertPolymorphicOwners(BaseOwner base, BaseOwner derived) {
		assertEquals( "base", base.name );
		assertEquals( "derived", derived.name );
		assertEquals( List.of( "a", "b", "c" ), base.elements );
		assertEquals( List.of( "a", "b", "c" ), derived.elements );
		assertEquals( 1, base.calls );
		assertEquals( 1, derived.calls );
		assertEquals( List.of( "x", "y" ), ( (DerivedOwner) derived ).extra );
		assertEquals( 1, ( (DerivedOwner) derived ).extraCalls );
	}

	@Entity(name = "DeferredOwner")
	@Access(AccessType.PROPERTY)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Owner {
		int id;
		int version;
		List<String> ordered = new ArrayList<>();
		List<String> bag = new ArrayList<>();
		Set<String> set = new HashSet<>();
		SortedSet<String> sorted = new TreeSet<>();
		Map<String, String> map = new HashMap<>();
		Map<String, Integer> seen = new HashMap<>();
		Map<String, Integer> calls = new HashMap<>();
		boolean postLoaded;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@Version
		public int getVersion() {
			return version;
		}

		public void setVersion(int version) {
			this.version = version;
		}

		@PostLoad
		void postLoad() {
			assertEquals( 5, seen.size(), "All collection setters run before PostLoad" );
			postLoaded = true;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@OrderColumn
		public List<String> getOrdered() {
			return ordered;
		}

		public void setOrdered(List<String> ordered) {
			assertTrue( Hibernate.isInitialized( ordered ), "Fetched collection is initialized before its setter" );
			this.ordered = ordered;
			seen.put( "ordered", ordered.size() );
			calls.merge( "ordered", 1, Integer::sum );
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public List<String> getBag() {
			return bag;
		}

		public void setBag(List<String> bag) {
			assertTrue( Hibernate.isInitialized( bag ), "Fetched collection is initialized before its setter" );
			this.bag = bag;
			seen.put( "bag", bag.size() );
			calls.merge( "bag", 1, Integer::sum );
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@Column(name = "element_value")
		public Set<String> getSet() {
			return set;
		}

		public void setSet(Set<String> set) {
			assertTrue( Hibernate.isInitialized( set ), "Fetched collection is initialized before its setter" );
			this.set = set;
			seen.put( "set", set.size() );
			calls.merge( "set", 1, Integer::sum );
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@SortNatural
		public SortedSet<String> getSorted() {
			return sorted;
		}

		public void setSorted(SortedSet<String> sorted) {
			assertTrue( Hibernate.isInitialized( sorted ), "Fetched collection is initialized before its setter" );
			this.sorted = sorted;
			seen.put( "sorted", sorted.size() );
			calls.merge( "sorted", 1, Integer::sum );
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@MapKeyColumn
		public Map<String, String> getMap() {
			return map;
		}

		public void setMap(Map<String, String> map) {
			assertTrue( Hibernate.isInitialized( map ), "Fetched collection is initialized before its setter" );
			this.map = map;
			seen.put( "map", map.size() );
			calls.merge( "map", 1, Integer::sum );
		}
	}

	@Entity(name = "DeferredEmbeddedOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class EmbeddedOwner {
		@Id
		int id;

		@Embedded
		Values values = new Values();
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	static class Values {
		List<String> elements = new ArrayList<>();
		int calls;
		boolean copyOnLoad = true;

		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			assertTrue( Hibernate.isInitialized( elements ) );
			this.elements = copyOnLoad ? new ArrayList<>( elements ) : elements;
			calls++;
		}
	}

	@Entity(name = "DeferredMutatingOwner")
	@Access(AccessType.PROPERTY)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class MutatingOwner {
		int id;
		List<String> elements = new ArrayList<>();
		boolean filterOnLoad = true;
		int seen;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@CollectionTable(name = "deferred_mutating_values", joinColumns = @JoinColumn(name = "owner_id"))
		@Column(name = "element_value")
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			assertTrue( Hibernate.isInitialized( elements ) );
			this.elements = elements;
			seen = elements.size();
			if ( filterOnLoad ) {
				elements.remove( "b" );
			}
		}
	}

	@Entity(name = "DeferredLazyOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@Access(AccessType.PROPERTY)
	static class LazyOwner {
		int id;
		List<String> elements = new ArrayList<>();
		boolean sawInitialized;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.LAZY)
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
			sawInitialized = Hibernate.isInitialized( elements );
		}
	}

	@Entity(name = "DeferredSubselectOwner")
	@Access(AccessType.PROPERTY)
	static class SubselectOwner {
		int id;
		List<String> elements = new ArrayList<>();
		int seen;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SUBSELECT)
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			assertTrue( Hibernate.isInitialized( elements ) );
			this.elements = elements;
			seen = elements.size();
		}
	}

	@Entity(name = "DeferredFieldOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class FieldOwner {
		@Id
		int id;
		String name;

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		List<String> elements = new ArrayList<>();
	}

	@Entity(name = "DeferredBaseOwner")
	@Inheritance
	@Access(AccessType.PROPERTY)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class BaseOwner {
		int id;
		String name;
		List<String> elements = new ArrayList<>();
		int calls;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			assertTrue( Hibernate.isInitialized( elements ) );
			this.elements = elements;
			calls++;
		}
	}

	@Entity(name = "DeferredDerivedOwner")
	@Access(AccessType.PROPERTY)
	static class DerivedOwner extends BaseOwner {
		List<String> extra = new ArrayList<>();
		int extraCalls;

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public List<String> getExtra() {
			return extra;
		}

		public void setExtra(List<String> extra) {
			assertTrue( Hibernate.isInitialized( extra ) );
			this.extra = extra;
			extraCalls++;
		}
	}

	@Entity(name = "DeferredMixedOwner")
	@Access(AccessType.PROPERTY)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class MixedOwner {
		int id;
		String label;
		long numeric;
		double ratio;
		List<String> eager = new ArrayList<>();
		List<String> lazy = new ArrayList<>();
		int eagerCalls;
		int lazyCalls;
		boolean lazyWasInitialized;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@Column(name = "label_text")
		public String getLabel() {
			return label;
		}

		public void setLabel(String label) {
			this.label = label;
		}

		@Column(name = "numeric_value")
		public long getNumeric() {
			return numeric;
		}

		public void setNumeric(long numeric) {
			this.numeric = numeric;
		}

		public double getRatio() {
			return ratio;
		}

		public void setRatio(double ratio) {
			this.ratio = ratio;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public List<String> getEager() {
			return eager;
		}

		public void setEager(List<String> eager) {
			assertTrue( Hibernate.isInitialized( eager ) );
			this.eager = eager;
			eagerCalls++;
		}

		@ElementCollection(fetch = FetchType.LAZY)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public List<String> getLazy() {
			return lazy;
		}

		public void setLazy(List<String> lazy) {
			this.lazy = lazy;
			lazyCalls++;
			lazyWasInitialized = Hibernate.isInitialized( lazy );
		}
	}
}
