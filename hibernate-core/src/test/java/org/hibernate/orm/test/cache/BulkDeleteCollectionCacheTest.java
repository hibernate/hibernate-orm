package org.hibernate.orm.test.cache;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.annotations.Cache;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.CascadeType.ALL;
import static jakarta.persistence.FetchType.EAGER;
import static org.hibernate.annotations.CacheConcurrencyStrategy.READ_WRITE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		BulkDeleteCollectionCacheTest.Parent.class,
		BulkDeleteCollectionCacheTest.Child.class
})
@SessionFactory
@ServiceRegistry(settings = @Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
class BulkDeleteCollectionCacheTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1;
			var child = new Child();
			child.id = 1;
			child.parent = parent;
			parent.children.add( child );
			session.persist( parent );
		} );
		scope.inTransaction( session -> assertEquals( 1, session.find( Parent.class, 1 ).children.size() ) );
		var cache = scope.getSessionFactory().getCache();
		assertTrue( cache.containsCollection( Parent.class.getName() + ".children", 1 ) );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15247")
	void removeParentAfterBulkDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1 );
			assertEquals( 1, parent.children.size() );
			var deleted = session.createMutationQuery( "delete Child where parent.id = :id" )
					.setParameter( "id", parent.id )
					.execute();
			assertEquals( 1, deleted );
			session.clear();

			var reloaded = session.find( Parent.class, 1 );
			assertTrue( reloaded.children.isEmpty() );
			session.remove( reloaded );
		} );
	}

	@Entity(name = "Parent")
	@Cache(usage = READ_WRITE)
	static class Parent {
		@Id
		int id;

		@OneToMany(mappedBy = "parent", cascade = ALL, fetch = EAGER, orphanRemoval = true)
		@Cache(usage = READ_WRITE)
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "Child")
	@Cache(usage = READ_WRITE)
	static class Child {
		@Id
		int id;

		@ManyToOne
		Parent parent;
	}
}
