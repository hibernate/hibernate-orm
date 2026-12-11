package org.hibernate.orm.test.query.hql;

import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import org.hibernate.cfg.QuerySettings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// A parameter which may accept a multi-valued binding (the sole element of an `IN` list,
/// or the last argument of a function) but is bound to a single value should not prevent
/// the query plan from being cached. Bound collections still bypass the cache.
@DomainModel(annotatedClasses = {
		SingleValueBindingPlanCacheTest.Owner.class,
		SingleValueBindingPlanCacheTest.Item.class
})
@ServiceRegistry(settings = @Setting(name = QuerySettings.CRITERIA_PLAN_CACHE_ENABLED, value = "true"))
@SessionFactory
@JiraKey("HHH-21412")
class SingleValueBindingPlanCacheTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var first = new Owner( 1L );
			var second = new Owner( 2L );
			session.persist( first );
			session.persist( second );
			session.persist( new Item( 1L, "a", first ) );
			session.persist( new Item( 2L, "b", first ) );
			session.persist( new Item( 3L, "c", second ) );
		} );
		scope.getSessionFactory().getQueryEngine().getInterpretationCache().close();
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void inListWithSingleValueReusesPlan(SessionFactoryScope scope) {
		var hql = "select i.id from Item i where i.name in (:name)";
		assertEquals( List.of( 1L ), selectIds( scope, hql, "a" ) );
		assertEquals( List.of( 2L ), selectIds( scope, hql, "b" ) );
		assertEquals( List.of( 3L ), selectIds( scope, hql, "c" ) );
		assertEquals( 1, cachedPlans( scope ) );
	}

	@Test
	void functionArgumentWithSingleValueReusesPlan(SessionFactoryScope scope) {
		var hql = "select i.id from Item i where upper(i.name) = upper(:name)";
		assertEquals( List.of( 1L ), selectIds( scope, hql, "A" ) );
		assertEquals( List.of( 2L ), selectIds( scope, hql, "B" ) );
		assertEquals( List.of( 3L ), selectIds( scope, hql, "C" ) );
		assertEquals( 1, cachedPlans( scope ) );
	}

	@Test
	void criteriaEntityParameterReusesPlan(SessionFactoryScope scope) {
		assertEquals( List.of( 1L, 2L ), selectIdsByOwner( scope, 1L ) );
		assertEquals( List.of( 3L ), selectIdsByOwner( scope, 2L ) );
		assertEquals( 1, cachedPlans( scope ) );
	}

	@Test
	void boundCollectionIsNotCached(SessionFactoryScope scope) {
		var hql = "select i.id from Item i where i.name in (:name) order by i.id";
		assertEquals( List.of( 1L, 2L ), selectIds( scope, hql, List.of( "a", "b" ) ) );
		assertEquals( 0, cachedPlans( scope ) );
	}

	@Test
	void singleValueAndCollectionBindingsCanAlternate(SessionFactoryScope scope) {
		var hql = "select i.id from Item i where i.name in (:name) order by i.id";
		assertEquals( List.of( 1L ), selectIds( scope, hql, "a" ) );
		assertEquals( List.of( 1L, 2L, 3L ), selectIds( scope, hql, List.of( "a", "b", "c" ) ) );
		assertEquals( List.of( 3L ), selectIds( scope, hql, "c" ) );
		assertEquals( List.of( 2L ), selectIds( scope, hql, List.of( "b" ) ) );
		assertEquals( List.of( 2L ), selectIds( scope, hql, "b" ) );
		assertEquals( 1, cachedPlans( scope ) );
	}

	private static List<Long> selectIds(SessionFactoryScope scope, String hql, Object name) {
		return scope.fromSession( session -> session.createSelectionQuery( hql, Long.class )
				.setParameter( "name", name )
				.getResultList() );
	}

	private static List<Long> selectIdsByOwner(SessionFactoryScope scope, long ownerId) {
		return scope.fromSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Long.class );
			var item = query.from( Item.class );
			var owner = builder.parameter( Owner.class, "owner" );
			query.select( item.get( "id" ) )
					.where( builder.equal( item.get( "owner" ), owner ) )
					.orderBy( builder.asc( item.get( "id" ) ) );
			return session.createQuery( query )
					.setParameter( owner, session.getReference( Owner.class, ownerId ) )
					.getResultList();
		} );
	}

	private static int cachedPlans(SessionFactoryScope scope) {
		return scope.getSessionFactory().getQueryEngine().getInterpretationCache().getNumberOfCachedQueryPlans();
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Long id;

		Owner() {
		}

		Owner(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Item")
	static class Item {
		@Id
		Long id;
		String name;
		@ManyToOne
		Owner owner;

		Item() {
		}

		Item(Long id, String name, Owner owner) {
			this.id = id;
			this.name = name;
			this.owner = owner;
		}
	}
}
