package org.hibernate.orm.test.inheritance;

import java.util.List;
import java.util.Set;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Joining a basic {@link ElementCollection} on a treated root and restricting
 * on its elements must not fail: the elements are stored in the collection
 * table, so there is no shared subclass column to wrap in a case expression.
 */
@DomainModel(
		annotatedClasses = {
				TreatedRootElementCollectionJoinTest.SingleTableParent.class,
				TreatedRootElementCollectionJoinTest.SingleTableChild.class,
				TreatedRootElementCollectionJoinTest.SingleTableOther.class,
				TreatedRootElementCollectionJoinTest.JoinedParent.class,
				TreatedRootElementCollectionJoinTest.JoinedChild.class
		}
)
@SessionFactory
@JiraKey("HHH-20142")
public class TreatedRootElementCollectionJoinTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new SingleTableParent( 1L ) );
			session.persist( new SingleTableChild( 2L, Set.of( "A", "B" ) ) );
			session.persist( new SingleTableChild( 3L, Set.of( "C" ) ) );
			session.persist( new SingleTableOther( 4L ) );
			session.persist( new JoinedParent( 1L ) );
			session.persist( new JoinedChild( 2L, Set.of( "A", "B" ) ) );
			session.persist( new JoinedChild( 3L, Set.of( "C" ) ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testCriteriaSingleTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final CriteriaBuilder cb = session.getCriteriaBuilder();
			final CriteriaQuery<SingleTableParent> query = cb.createQuery( SingleTableParent.class );
			final Root<SingleTableParent> root = query.from( SingleTableParent.class );
			final Path<String> item = cb.treat( root, SingleTableChild.class ).join( "itemIds", JoinType.LEFT );
			query.select( root ).distinct( true ).where( item.in( "A" ) );
			final List<SingleTableParent> results = session.createQuery( query ).getResultList();
			assertThat( results ).extracting( SingleTableParent::getId ).containsExactly( 2L );
		} );
	}

	@Test
	public void testHqlSingleTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<SingleTableParent> results = session.createQuery(
					"select distinct p from SingleTableParent p join treat(p as SingleTableChild).itemIds i where i in ('B', 'C')",
					SingleTableParent.class
			).getResultList();
			assertThat( results ).extracting( SingleTableParent::getId ).containsExactlyInAnyOrder( 2L, 3L );
		} );
	}

	@Test
	public void testCriteriaJoined(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final CriteriaBuilder cb = session.getCriteriaBuilder();
			final CriteriaQuery<JoinedParent> query = cb.createQuery( JoinedParent.class );
			final Root<JoinedParent> root = query.from( JoinedParent.class );
			final Path<String> item = cb.treat( root, JoinedChild.class ).join( "itemIds", JoinType.LEFT );
			query.select( root ).distinct( true ).where( item.in( "C" ) );
			final List<JoinedParent> results = session.createQuery( query ).getResultList();
			assertThat( results ).extracting( JoinedParent::getId ).containsExactly( 3L );
		} );
	}

	@Entity(name = "SingleTableParent")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	public static class SingleTableParent {
		@Id
		private Long id;

		public SingleTableParent() {
		}

		public SingleTableParent(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}
	}

	@Entity(name = "SingleTableChild")
	public static class SingleTableChild extends SingleTableParent {
		@ElementCollection
		private Set<String> itemIds;

		public SingleTableChild() {
		}

		public SingleTableChild(Long id, Set<String> itemIds) {
			super( id );
			this.itemIds = itemIds;
		}
	}

	@Entity(name = "SingleTableOther")
	public static class SingleTableOther extends SingleTableParent {
		public SingleTableOther() {
		}

		public SingleTableOther(Long id) {
			super( id );
		}
	}

	@Entity(name = "JoinedParent")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class JoinedParent {
		@Id
		private Long id;

		public JoinedParent() {
		}

		public JoinedParent(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}
	}

	@Entity(name = "JoinedChild")
	public static class JoinedChild extends JoinedParent {
		@ElementCollection
		private Set<String> itemIds;

		public JoinedChild() {
		}

		public JoinedChild(Long id, Set<String> itemIds) {
			super( id );
			this.itemIds = itemIds;
		}
	}
}
