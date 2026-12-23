package org.hibernate.orm.test.collection;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Cacheable;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Version;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.orm.test.accessor.support.CountingAccessorService;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.SortNatural;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.cfg.StatisticsSettings;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.usertype.CompositeUserType;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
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
		DeferredCollectionSetterTest.MixedOwner.class,
		DeferredCollectionSetterTest.ReentrantOwner.class,
		DeferredCollectionSetterTest.SnapshotOwner.class,
		DeferredCollectionSetterTest.SnapshotValues.class,
		DeferredCollectionSetterTest.PolyOwner.class,
		DeferredCollectionSetterTest.PolyValues.class,
		DeferredCollectionSetterTest.PolyOne.class,
		DeferredCollectionSetterTest.PolyTwo.class,
		DeferredCollectionSetterTest.BatchRoot.class,
		DeferredCollectionSetterTest.PropertyBatchOwner.class,
		DeferredCollectionSetterTest.FieldBatchOwner.class,
		DeferredCollectionSetterTest.OnDemandOwner.class,
		DeferredCollectionSetterTest.MutatingEmbeddedOwner.class,
		DeferredCollectionSetterTest.MutatingValues.class
})
@ServiceRegistry(services = @ServiceRegistry.Service(
		role = PropertyAccessorService.class,
		impl = CountingAccessorService.class
), settings = {
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = CacheSettings.USE_QUERY_CACHE, value = "true"),
		@Setting(name = StatisticsSettings.GENERATE_STATISTICS, value = "true")
})
@SessionFactory
@BytecodeEnhanced(runNotEnhancedAsWell = true)
class DeferredCollectionSetterTest {
	@BeforeAll
	void noSelectiveWritersAtStartup(SessionFactoryScope scope) {
		assertTrue( accessorFactory( scope ).getGeneratedWriters().isEmpty() );
	}

	private CountingAccessorService accessorFactory(SessionFactoryScope scope) {
		return (CountingAccessorService) scope.getSessionFactory().getServiceRegistry()
				.requireService( PropertyAccessorService.class );
	}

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
			var mutatingEmbedded = new MutatingEmbeddedOwner();
			mutatingEmbedded.id = 1;
			mutatingEmbedded.values.filterOnLoad = false;
			mutatingEmbedded.values.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( mutatingEmbedded );
			for ( int id = 1; id <= 2; id++ ) {
				var lazy = new LazyOwner();
				lazy.id = id;
				lazy.elements.addAll( List.of( "a", "b", "c" ) );
				session.persist( lazy );
				var reentrant = new ReentrantOwner();
				reentrant.id = id;
				reentrant.children.add( lazy );
				session.persist( reentrant );
			}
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
			var onDemand = new OnDemandOwner();
			onDemand.id = 1;
			onDemand.label = "lazy";
			onDemand.elements.addAll( List.of( "a", "b" ) );
			session.persist( onDemand );
			var snapshot = new SnapshotOwner();
			snapshot.id = 1;
			snapshot.values.description = "snapshot";
			snapshot.values.elements.addAll( List.of( "a", "b" ) );
			session.persist( snapshot );
			var poly = new PolyOwner();
			poly.id = 1;
			var polyValues = new PolyOne();
			polyValues.oneText = "one";
			polyValues.elements.addAll( List.of( "a", "b" ) );
			poly.values = polyValues;
			session.persist( poly );
			var secondPoly = new PolyOwner();
			secondPoly.id = 2;
			var secondValues = new PolyTwo();
			secondValues.twoText = "two";
			secondValues.elements.addAll( List.of( "x", "y" ) );
			secondPoly.values = secondValues;
			session.persist( secondPoly );
			for ( int id = 1; id <= 8; id++ ) {
				var propertyOwner = new PropertyBatchOwner();
				propertyOwner.id = id;
				propertyOwner.elements.add( "property " + id );
				session.persist( propertyOwner );
				var batchFieldOwner = new FieldBatchOwner();
				batchFieldOwner.id = id;
				batchFieldOwner.elements.add( "field " + id );
				session.persist( batchFieldOwner );
				var root = new BatchRoot();
				root.id = id;
				root.fieldOwner = batchFieldOwner;
				root.propertyOwner = propertyOwner;
				session.persist( root );
			}
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.inTransaction( session -> {
			var poly = new PolyOwner();
			poly.id = 99;
			var values = new PolyOne();
			values.oneText = "cached";
			values.elements.addAll( List.of( "c", "d" ) );
			poly.values = values;
			session.persist( poly );
		} );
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
	void plainEmbeddableSnapshot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( SnapshotOwner.class, 1 );
			assertEquals( List.of( "a", "b" ), owner.values.elements );
			var originalVersion = owner.version;
			assertFalse( session.isDirty() );
			session.flush();
			assertEquals( 0, scope.getSessionFactory().getStatistics().getEntityUpdateCount() );
			assertEquals( originalVersion, owner.version );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void plainEmbeddableSnapshotFromCache(SessionFactoryScope scope) {
		plainEmbeddableSnapshot( scope );
		scope.getSessionFactory().getStatistics().clear();
		plainEmbeddableSnapshot( scope );
		assertEquals( 2, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
		assertEquals( 0, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void customComponentSnapshot(SessionFactoryScope scope) {
		assertCustomComponentSnapshot( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void customComponentSnapshotFromCache(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( SnapshotOwner.class, 1 ) );
		scope.getSessionFactory().getCache().evictCollectionData();
		scope.getSessionFactory().getStatistics().clear();
		assertCustomComponentSnapshot( scope );
		assertEquals( 1, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	private void assertCustomComponentSnapshot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( SnapshotOwner.class, 1 );
			var snapshot = (SnapshotValues) session.getPersistenceContextInternal()
					.getEntry( owner ).getLoadedValue( "values" );
			assertNotNull( owner.values.custom );
			assertNotNull( snapshot.custom );
			assertTrue( snapshot.custom.copied, "The snapshot must use CompositeUserType.deepCopy()" );
			assertNotSame( owner.values.custom, snapshot.custom );
			assertEquals( List.of( "a", "b" ), snapshot.elements );
			assertFalse( session.isDirty() );
			session.flush();
			assertEquals( 0, scope.getSessionFactory().getStatistics().getEntityUpdateCount() );
			var originalVersion = owner.version;
			owner.values.setCustom( new CustomValue( "changed", false ) );
			assertEquals( "original", snapshot.custom.text );
			assertTrue( session.isDirty() );
			session.flush();
			assertEquals( originalVersion + 1, owner.version );
			assertEquals( 1, scope.getSessionFactory().getStatistics().getEntityUpdateCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void plainEmbeddableSnapshotAfterRefresh(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( SnapshotOwner.class, 1 );
			var originalVersion = owner.version;
			owner.values.description = "discarded";
			session.refresh( owner );
			assertEquals( "snapshot", owner.values.description );
			assertEquals( List.of( "a", "b" ), owner.values.elements );
			assertFalse( session.isDirty() );
			session.flush();
			assertEquals( originalVersion, owner.version );
			assertEquals( 0, scope.getSessionFactory().getStatistics().getEntityUpdateCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void selectiveWriterGeneratedOnlyWhenNeeded(SessionFactoryScope scope) {
		var generated = accessorFactory( scope ).getGeneratedWriters();
		assertEquals( 0, generated.getOrDefault( OnDemandOwner.class, 0 ) );
		scope.inSession( session -> {
			var owner = session.find( OnDemandOwner.class, 1 );
			assertFalse( Hibernate.isInitialized( owner.elements ) );
		} );
		assertEquals( 0, generated.getOrDefault( OnDemandOwner.class, 0 ) );
		for ( int i = 0; i < 2; i++ ) {
			scope.inSession( session -> {
				var owner = session.createSelectionQuery(
						"from DeferredOnDemandOwner o join fetch o.elements",
						OnDemandOwner.class
				).getSingleResult();
				assertEquals( List.of( "a", "b" ), owner.elements );
				assertEquals( "lazy", owner.label );
			} );
			assertEquals( 1, generated.getOrDefault( OnDemandOwner.class, 0 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void polymorphicEmbeddableJdbc(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var owner = session.find( PolyOwner.class, 1 );
			assertEquals( "one", ((PolyOne) owner.values).oneText );
			assertEquals( List.of( "a", "b" ), owner.values.elements );
			var second = session.find( PolyOwner.class, 2 );
			assertEquals( "two", ((PolyTwo) second.values).twoText );
			assertEquals( List.of( "x", "y" ), second.values.elements );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void polymorphicEmbeddableCache(SessionFactoryScope scope) {
		// Enhanced setup may update the owner after insertion. The non-updatable
		// discriminator requires invalidation, so seed the entry before testing hydration.
		scope.inSession( session -> session.find( PolyOwner.class, 99 ) );
		assertTrue( scope.getSessionFactory().getCache().containsEntity( PolyOwner.class, 99 ) );
		scope.getSessionFactory().getStatistics().clear();
		scope.inSession( session -> {
			var owner = session.find( PolyOwner.class, 99 );
			assertEquals( "cached", ((PolyOne) owner.values).oneText );
			assertEquals( List.of( "c", "d" ), owner.values.elements );
		} );
		assertEquals( 1, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void nestedSelectBatching(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var roots = session.createSelectionQuery( "from DeferredBatchRoot order by id", BatchRoot.class ).getResultList();
			assertEquals( 8, roots.size() );
			for ( var root : roots ) {
				assertEquals( List.of( "field " + root.id ), root.fieldOwner.elements );
				assertEquals( List.of( "property " + root.id ), root.propertyOwner.elements );
				assertEquals( 1, root.propertyOwner.postLoadSize );
			}
			var statistics = scope.getSessionFactory().getStatistics();
			var fieldFetches = statistics.getCollectionStatistics( FieldBatchOwner.class.getName() + ".elements" ).getFetchCount();
			var propertyFetches = statistics.getCollectionStatistics( PropertyBatchOwner.class.getName() + ".elements" ).getFetchCount();
			assertEquals( 1, fieldFetches );
			assertEquals( fieldFetches, propertyFetches, "Property access must preserve collection batching across nested owner loads" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void nestedSelectBatchingFromCache(SessionFactoryScope scope) {
		scope.inSession( session -> {
			session.createSelectionQuery( "from DeferredPropertyBatchOwner", PropertyBatchOwner.class ).getResultList();
			session.createSelectionQuery( "from DeferredFieldBatchOwner", FieldBatchOwner.class ).getResultList();
		} );
		scope.getSessionFactory().getStatistics().clear();
		nestedSelectBatching( scope );
		assertEquals( 16, scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void embeddableSetterMutationsRemainDirtyAndDoNotPolluteCache(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var transaction = session.beginTransaction();
			try {
				var owner = session.find( MutatingEmbeddedOwner.class, 1 );
				assertEquals( 3, owner.values.seen );
				assertEquals( List.of( "a", "c" ), owner.values.elements );
			}
			finally {
				transaction.rollback();
			}
		} );
		scope.inTransaction( session -> {
			var owner = session.find( MutatingEmbeddedOwner.class, 1 );
			assertEquals( 3, owner.values.seen, "Collection cache retains database contents" );
			assertEquals( List.of( "a", "c" ), owner.values.elements );
			assertTrue( session.isDirty() );
		} );
		scope.inTransaction( session -> assertEquals(
				List.of( "a", "c" ),
				session.createNativeQuery(
						"select element_value from deferred_mutating_embedded_values order by element_value",
						String.class
				).getResultList()
		) );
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
	void joinFetchedSetterInitializesLazyCollection(SessionFactoryScope scope) {
		setterInitializesLazyCollection( scope, true );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void secondarySelectSetterInitializesLazyCollection(SessionFactoryScope scope) {
		setterInitializesLazyCollection( scope, false );
	}

	private void setterInitializesLazyCollection(SessionFactoryScope scope, boolean joinFetch) {
		scope.inTransaction( session -> {
			var owners = session.createSelectionQuery(
					joinFetch
							? "from DeferredReentrantOwner o join fetch o.children order by o.id"
							: "from DeferredReentrantOwner o order by o.id",
					ReentrantOwner.class
			).getResultList();
			assertEquals( 2, owners.size() );
			for ( var owner : owners ) {
				assertEquals( 1, owner.calls );
				assertEquals( List.of( false ), owner.initializedBeforeRead );
				assertEquals( List.of( 3 ), owner.sizesSeen );
				assertEquals( 1, owner.postLoadCalls );
				assertSame( owner, session.find( ReentrantOwner.class, owner.id ) );
				var child = owner.children.get( 0 );
				assertSame( child, session.find( LazyOwner.class, owner.id ) );
				assertTrue( Hibernate.isInitialized( child.getElements() ) );
				assertEquals( List.of( "a", "b", "c" ), child.getElements() );
			}
			assertTrue( session.getPersistenceContextInternal().getLoadContexts().isLoadingFinished() );
			var statistics = scope.getSessionFactory().getStatistics();
			assertEquals( joinFetch ? 3 : 5, statistics.getPrepareStatementCount() );
			session.flush();
			assertEquals( 0, statistics.getEntityUpdateCount() );
			assertEquals( 0, statistics.getCollectionUpdateCount() );
		} );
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
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( FieldOwner.class );
		assertNull( persister.getCollectionSetter(), "Direct field writes do not need deferred assignment" );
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
		assertEquals( 0, accessorFactory( scope ).getGeneratedWriters().getOrDefault( Values.class, 0 ) );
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

	@Entity(name = "DeferredReentrantOwner")
	@Access(AccessType.PROPERTY)
	static class ReentrantOwner {
		int id;
		List<LazyOwner> children = new ArrayList<>();
		List<Boolean> initializedBeforeRead = new ArrayList<>();
		List<Integer> sizesSeen = new ArrayList<>();
		int calls;
		int postLoadCalls;
		boolean setterComplete;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ManyToMany(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@OrderColumn
		public List<LazyOwner> getChildren() {
			return children;
		}

		public void setChildren(List<LazyOwner> children) {
			assertTrue( Hibernate.isInitialized( children ), "The outer collection must be loaded before the setter" );
			this.children = children;
			calls++;
			for ( var child : children ) {
				var elements = child.getElements();
				initializedBeforeRead.add( Hibernate.isInitialized( elements ) );
				sizesSeen.add( elements.size() );
			}
			setterComplete = true;
		}

		@PostLoad
		void postLoad() {
			assertTrue( setterComplete, "The setter and its nested load must finish before PostLoad" );
			postLoadCalls++;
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

	@Entity(name = "DeferredSnapshotOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class SnapshotOwner {
		@Id
		int id;
		@Version
		int version;
		@Embedded
		SnapshotValues values = new SnapshotValues();
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	static class SnapshotValues {
		CustomValue custom = new CustomValue( "original", false );
		String description;
		List<String> elements = new ArrayList<>();

		@CompositeType(CustomValueType.class)
		public CustomValue getCustom() {
			return custom;
		}

		public void setCustom(CustomValue custom) {
			this.custom = custom;
		}

		public String getDescription() {
			return description;
		}

		public void setDescription(String description) {
			this.description = description;
		}

		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
		}
	}

	static class CustomValue {
		String text;
		final boolean copied;

		CustomValue(String text, boolean copied) {
			this.text = text;
			this.copied = copied;
		}
	}

	public static class CustomValueType implements CompositeUserType<CustomValue> {
		@Access(AccessType.FIELD)
		public static class ValueMapping {
			@Column(name = "custom_text")
			String text;
		}

		@Override
		public Object getPropertyValue(CustomValue component, int property) {
			return component.text;
		}

		@Override
		public CustomValue instantiate(ValueAccess valueAccess) {
			return new CustomValue( valueAccess.getValue( 0, String.class ), false );
		}

		@Override
		public Class<?> embeddable() {
			return ValueMapping.class;
		}

		@Override
		public Class<CustomValue> returnedClass() {
			return CustomValue.class;
		}

		@Override
		public boolean equals(CustomValue x, CustomValue y) {
			return x == y || x != null && y != null && Objects.equals( x.text, y.text );
		}

		@Override
		public int hashCode(CustomValue x) {
			return Objects.hashCode( x.text );
		}

		@Override
		public CustomValue deepCopy(CustomValue value) {
			return new CustomValue( value.text, true );
		}

		@Override
		public boolean isMutable() {
			return true;
		}

		@Override
		public Serializable disassemble(CustomValue value) {
			return value.text;
		}

		@Override
		public CustomValue assemble(Serializable cached, Object owner) {
			return new CustomValue( (String) cached, false );
		}

		@Override
		public CustomValue replace(CustomValue detached, CustomValue managed, Object owner) {
			return deepCopy( detached );
		}
	}

	@Entity(name = "DeferredPolyOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class PolyOwner {
		@Id
		int id;
		@Embedded
		PolyValues values;
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	@DiscriminatorColumn(name = "deferred_kind")
	@DiscriminatorValue("base")
	static class PolyValues {
		List<String> elements = new ArrayList<>();

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
		}
	}

	@Embeddable
	@DiscriminatorValue("one")
	static class PolyOne extends PolyValues {
		String oneText;

		public String getOneText() {
			return oneText;
		}

		public void setOneText(String oneText) {
			this.oneText = oneText;
		}
	}

	@Embeddable
	@DiscriminatorValue("two")
	static class PolyTwo extends PolyValues {
		String twoText;

		public String getTwoText() {
			return twoText;
		}

		public void setTwoText(String twoText) {
			this.twoText = twoText;
		}
	}

	@Entity(name = "DeferredBatchRoot")
	static class BatchRoot {
		@Id
		int id;
		@ManyToOne(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		PropertyBatchOwner propertyOwner;
		@ManyToOne(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		FieldBatchOwner fieldOwner;
	}

	@Entity(name = "DeferredPropertyBatchOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@Access(AccessType.PROPERTY)
	static class PropertyBatchOwner {
		int id;
		int postLoadSize;

		@PostLoad
		void loaded() {
			assertTrue( Hibernate.isInitialized( elements ) );
			postLoadSize = elements.size();
		}
		List<String> elements = new ArrayList<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@BatchSize(size = 16)
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
		}
	}

	@Entity(name = "DeferredFieldBatchOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class FieldBatchOwner {
		@Id
		int id;
		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@BatchSize(size = 16)
		@OrderColumn
		List<String> elements = new ArrayList<>();
	}

	@Entity(name = "DeferredOnDemandOwner")
	@Access(AccessType.PROPERTY)
	static class OnDemandOwner {
		int id;
		String label;
		List<String> elements = new ArrayList<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		public String getLabel() {
			return label;
		}

		public void setLabel(String label) {
			this.label = label;
		}

		@ElementCollection
		@OrderColumn
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
		}
	}

	@Entity(name = "DeferredMutatingEmbeddedOwner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class MutatingEmbeddedOwner {
		@Id
		int id;
		@Embedded
		MutatingValues values = new MutatingValues();
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	static class MutatingValues {
		List<String> elements = new ArrayList<>();
		boolean filterOnLoad = true;
		int seen;

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		@CollectionTable(name = "deferred_mutating_embedded_values", joinColumns = @JoinColumn(name = "owner_id"))
		@Column(name = "element_value")
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
			seen = elements.size();
			if ( filterOnLoad ) {
				elements.remove( "b" );
			}
		}
	}

}
