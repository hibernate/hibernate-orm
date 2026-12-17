package org.hibernate.orm.test.collection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.cfg.StatisticsSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// A property setter which iterates a collection while a join fetch
/// is loading it must not trigger a nested load of the collection.
@DomainModel(annotatedClasses = {
		ReadCollectionWhileLoadingTest.SetOwner.class,
		ReadCollectionWhileLoadingTest.SetElement.class,
		ReadCollectionWhileLoadingTest.BagOwner.class,
		ReadCollectionWhileLoadingTest.BagElement.class,
		ReadCollectionWhileLoadingTest.MapOwner.class,
		ReadCollectionWhileLoadingTest.MapElement.class
})
@ServiceRegistry(settings = {
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = StatisticsSettings.GENERATE_STATISTICS, value = "true")
})
@SessionFactory(useCollectingStatementObserver = true)
class ReadCollectionWhileLoadingTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var setOwner = new SetOwner();
			setOwner.id = 1;
			session.persist( setOwner );
			var bagOwner = new BagOwner();
			bagOwner.id = 1;
			session.persist( bagOwner );
			var mapOwner = new MapOwner();
			mapOwner.id = 1;
			session.persist( mapOwner );
			for ( int id = 1; id <= 3; id++ ) {
				var setElement = new SetElement();
				setElement.id = id;
				setElement.owner = setOwner;
				session.persist( setElement );
				var bagElement = new BagElement();
				bagElement.id = id;
				bagElement.owner = bagOwner;
				session.persist( bagElement );
				var mapElement = new MapElement();
				mapElement.id = id;
				mapElement.name = "element" + id;
				mapElement.owner = mapOwner;
				session.persist( mapElement );
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@BeforeEach
	void clearCache(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
		scope.getCollectingStatementObserver().clear();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21369")
	void joinFetchSet(SessionFactoryScope scope) {
		var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			var owner = session.createSelectionQuery( "from SetOwner o join fetch o.elements", SetOwner.class )
					.getSingleResult();
			observer.assertQueries().hasSize( 1 );
			assertEquals( 3, owner.getElements().size() );
		} );

		var role = SetOwner.class.getName() + ".elements";
		var statistics = scope.getSessionFactory().getStatistics().getCollectionStatistics( role );
		assertEquals( 1, statistics.getCachePutCount() );

		observer.clear();
		scope.inTransaction( session -> {
			var owner = session.find( SetOwner.class, 1 );
			assertEquals( 3, owner.getElements().size() );
		} );
		assertEquals( 1, statistics.getCacheHitCount() );
		observer.assertQueries().isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21369")
	void joinFetchBag(SessionFactoryScope scope) {
		var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			var owner = session.createSelectionQuery( "from BagOwner o join fetch o.elements", BagOwner.class )
					.getSingleResult();
			observer.assertQueries().hasSize( 1 );
			assertEquals( 3, owner.getElements().size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21369")
	void joinFetchMap(SessionFactoryScope scope) {
		var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			var owner = session.createSelectionQuery( "from MapOwner o join fetch o.elements", MapOwner.class )
					.getSingleResult();
			observer.assertQueries().hasSize( 1 );
			assertEquals( Set.of( "element1", "element2", "element3" ), owner.getElements().keySet() );
		} );
	}

	@Entity(name = "SetOwner")
	@Cacheable
	static class SetOwner {
		int id;
		Set<SetElement> elements = new HashSet<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(mappedBy = "owner")
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		public Set<SetElement> getElements() {
			return elements;
		}

		public void setElements(Set<SetElement> elements) {
			this.elements = elements;
			elements.forEach( element -> element.owner = this );
		}
	}

	@Entity(name = "SetElement")
	@Cacheable
	static class SetElement {
		@Id
		int id;

		@ManyToOne
		SetOwner owner;
	}

	@Entity(name = "BagOwner")
	static class BagOwner {
		int id;
		List<BagElement> elements = new ArrayList<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(mappedBy = "owner")
		public List<BagElement> getElements() {
			return elements;
		}

		public void setElements(List<BagElement> elements) {
			this.elements = elements;
			elements.forEach( element -> element.owner = this );
		}
	}

	@Entity(name = "BagElement")
	static class BagElement {
		@Id
		int id;

		@ManyToOne
		BagOwner owner;
	}

	@Entity(name = "MapOwner")
	static class MapOwner {
		int id;
		Map<String, MapElement> elements = new HashMap<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(mappedBy = "owner")
		@MapKey(name = "name")
		public Map<String, MapElement> getElements() {
			return elements;
		}

		public void setElements(Map<String, MapElement> elements) {
			this.elements = elements;
			elements.values().forEach( element -> element.owner = this );
		}
	}

	@Entity(name = "MapElement")
	static class MapElement {
		@Id
		int id;

		String name;

		@ManyToOne
		MapOwner owner;
	}
}
