package org.hibernate.orm.test.cache;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Version;

import org.hibernate.Hibernate;
import org.hibernate.cfg.AvailableSettings;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

@Jira("https://hibernate.atlassian.net/browse/HHH-21571")
@DomainModel(annotatedClasses = {
		StatelessSessionVersionedProxyCacheTest.Parent.class,
		StatelessSessionVersionedProxyCacheTest.Child.class,
		StatelessSessionVersionedProxyCacheTest.Category.class
})
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = AvailableSettings.ENABLE_LAZY_LOAD_NO_TRANS, value = "true")
})
@SessionFactory
public class StatelessSessionVersionedProxyCacheTest {

	private Long parentId;
	private Long childId;
	private Long categoryId;

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var category = new Category();
			category.name = "category";
			session.persist( category );
			final var parent = new Parent();
			session.persist( parent );
			final var child = new Child();
			child.parent = parent;
			child.category = category;
			session.persist( child );
			parentId = parent.id;
			childId = child.id;
			categoryId = category.id;
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testLazyLoadingWithoutSession(SessionFactoryScope scope) {
		final var parent = scope.fromTransaction( session -> session.find( Parent.class, parentId ) );
		assertFalse( Hibernate.isInitialized( parent.children ) );
		assertEquals( 1, parent.children.size() );
		assertChildCached( scope );
	}

	@Test
	void testStatelessSession(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var child = session.get( Child.class, childId );
			assertFalse( Hibernate.isInitialized( child.category ) );
		} );
		assertChildCached( scope );
	}

	@Test
	void testStatelessSessionWithInitializedProxy(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var child = session.get( Child.class, childId );
			session.fetch( child.category );
			assertEquals( "category", child.category.getName() );
			scope.getSessionFactory().getCache().evictAllRegions();
			session.refresh( child );
			assertEquals( categoryId, child.category.getId() );
		} );
	}

	private void assertChildCached(SessionFactoryScope scope) {
		assertTrue( scope.getSessionFactory().getCache().contains( Child.class, childId ) );
		scope.inTransaction( session -> {
			final var child = session.find( Child.class, childId );
			assertEquals( categoryId, child.category.getId() );
			assertEquals( "category", child.category.getName() );
		} );
	}

	@Entity(name = "Parent")
	static class Parent {
		@Id
		@GeneratedValue
		Long id;
		@OneToMany(mappedBy = "parent")
		Set<Child> children = new HashSet<>();
	}

	@Entity(name = "Child")
	@Cacheable
	static class Child {
		@Id
		@GeneratedValue
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Parent parent;
		@ManyToOne(fetch = FetchType.LAZY)
		Category category;
	}

	@Entity(name = "Category")
	static class Category {
		@Id
		@GeneratedValue
		Long id;
		@Version
		Long version;
		String name;

		Long getId() {
			return id;
		}

		String getName() {
			return name;
		}
	}
}
