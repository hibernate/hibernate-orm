package org.hibernate.orm.test.lazyload;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.TransactionSettings.ENABLE_LAZY_LOAD_NO_TRANS;

/**
 * Reproducer for a StackOverflowError when initializing a lazy collection outside
 * of a session with {@code hibernate.enable_lazy_load_no_trans=true}, where the
 * element's {@code hashCode()} reads a lazy association back to the owner.
 * <p>
 * Reported at
 * <a href="https://discourse.hibernate.org/t/12644">discourse.hibernate.org/t/12644</a>.
 */
@ServiceRegistry(settings = @Setting(name = ENABLE_LAZY_LOAD_NO_TRANS, value = "true"))
@DomainModel(annotatedClasses = {
		LazyCollectionNoTransHashCodeTest.Parent.class,
		LazyCollectionNoTransHashCodeTest.Child.class
})
@SessionFactory
public class LazyCollectionNoTransHashCodeTest {

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent( "parent-1" );
			session.persist( parent );
			session.persist( new Child( "child-a", parent ) );
			session.persist( new Child( "child-b", parent ) );
		} );
	}

	@AfterEach
	public void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21483")
	public void testLazySetOutsideSession(SessionFactoryScope scope) {
		var parent = scope.fromSession( session -> session.createQuery(
				"from ReproParent where name = 'parent-1'",
				Parent.class
		).getSingleResult() );
		// Fails with StackOverflowError: Child.hashCode() -> parent proxy hashCode()
		// -> lazy-load-no-trans session -> initialize collection -> Child.hashCode() ...
		assertThat( parent.getChildren() ).hasSize( 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21483")
	public void testLazySetInsideSession(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = session.createQuery(
					"from ReproParent where name = 'parent-1'",
					Parent.class
			).getSingleResult();
			assertThat( parent.getChildren() ).hasSize( 2 );
		} );
	}

	@Entity(name = "ReproParent")
	public static class Parent {
		@Id
		@GeneratedValue
		private Long id;

		private String name;

		@OneToMany(mappedBy = "parent")
		private Set<Child> children = new HashSet<>();

		public Parent() {
		}

		public Parent(String name) {
			this.name = name;
		}

		public Set<Child> getChildren() {
			return children;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Parent that && Objects.equals( name, that.name );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( name );
		}
	}

	@Entity(name = "ReproChild")
	public static class Child {
		@Id
		@GeneratedValue
		private Long id;

		private String name;

		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "parent_id")
		private Parent parent;

		public Child() {
		}

		public Child(String name, Parent parent) {
			this.name = name;
			this.parent = parent;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Child that
				&& Objects.equals( parent, that.parent )
				&& Objects.equals( name, that.name );
		}

		@Override
		public int hashCode() {
			return Objects.hash( parent, name );
		}
	}
}
