package org.hibernate.orm.test.collection;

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
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		ReadCollectionWhileLoadingTest.SetOwner.class,
		ReadCollectionWhileLoadingTest.SetElement.class
})
@ServiceRegistry(settings = {
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = StatisticsSettings.GENERATE_STATISTICS, value = "true")
})
@SessionFactory(useCollectingStatementObserver = true)
class HistoricalSetterCacheTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new ReadCollectionWhileLoadingTest.SetOwner();
			owner.id = 1;
			session.persist( owner );
			for ( int id = 1; id <= 3; id++ ) {
				var element = new ReadCollectionWhileLoadingTest.SetElement();
				element.id = id;
				element.owner = owner;
				session.persist( element );
			}
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
		scope.getCollectingStatementObserver().clear();
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21369")
	void cachedSetMatchesDatabase(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createSelectionQuery(
					"from SetOwner o join fetch o.elements",
					ReadCollectionWhileLoadingTest.SetOwner.class
			).getSingleResult();
			System.out.println( "HHH-21369: initial set size=" + owner.getElements().size() );
			assertEquals( 3, owner.getElements().size() );
		} );
		var statistics = scope.getSessionFactory().getStatistics();
		System.out.println( "HHH-21369: initial SQL count=" + statistics.getPrepareStatementCount() );
		var role = ReadCollectionWhileLoadingTest.SetOwner.class.getName() + ".elements";
		var collectionStatistics = statistics.getCollectionStatistics( role );
		assertEquals( 1, collectionStatistics.getCachePutCount() );
		statistics.clear();
		scope.inTransaction( session -> {
			var owner = session.find( ReadCollectionWhileLoadingTest.SetOwner.class, 1 );
			var size = owner.getElements().size();
			var cacheHits = statistics.getCollectionStatistics( role ).getCacheHitCount();
			System.out.println( "HHH-21369: cached set size=" + size
					+ ", cache hits=" + cacheHits
					+ ", SQL count=" + statistics.getPrepareStatementCount() );
			assertEquals( 1, cacheHits );
			assertEquals( 0, statistics.getPrepareStatementCount() );
			assertEquals( 3, size, "Cached collection contents" );
		} );
	}
}
