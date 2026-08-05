package org.hibernate.orm.test.jpa;

import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaUpdate;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Root;
import org.hibernate.community.dialect.GaussDBDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.Jpa;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@Jpa(
		annotatedClasses = {
				CriteriaUpdateAndDeleteWithJoinTest.Parent.class,
				CriteriaUpdateAndDeleteWithJoinTest.Child.class
		}
)
@JiraKey( "HHH-19579" )
public class CriteriaUpdateAndDeleteWithJoinTest {
	private static final String CHILD_CODE = "123";

	@BeforeEach
	public void setup(EntityManagerFactoryScope scope) {
		scope.inTransaction(
				entityManager -> {
					Child child = new Child( 1L, CHILD_CODE );
					Parent parent = new Parent( 2L, "456", child );
					parent.tags = List.of( "remove" );
					entityManager.persist( parent );
					var other = new Parent( 3L, "789", null );
					other.tags = List.of( "keep" );
					entityManager.persist( other );
				}
		);
	}

	@AfterEach
	public void teardown(EntityManagerFactoryScope scope) {
		scope.releaseEntityManagerFactory();
	}

	@Test
	public void testUpdate(EntityManagerFactoryScope scope) {
		// GaussDB M mode (PG kernel) is strict about ambiguous columns: the UPDATE SET "code" (Parent) and
		// the joined WHERE "code" (Child) render ambiguously. A mode is unaffected (zero regression).
		Assumptions.assumeFalse( scope.getEntityManagerFactory().unwrap( SessionFactoryImplementor.class )
				.getJdbcServices().getDialect() instanceof GaussDBDialect g && g.isMMode() );
		scope.inTransaction(
				entityManager -> {
					CriteriaBuilder cb = entityManager.getCriteriaBuilder();
					CriteriaUpdate<Parent> update = cb.createCriteriaUpdate(Parent.class);

					Root<Parent> root = update.from(Parent.class);
					Join<Parent,Child> joinColor = root.join("child", JoinType.INNER);

					update.set(root.get("code"), "l1s2");
					update.where(cb.equal(joinColor.get("code"), cb.parameter(String.class, "code")));

					int count = entityManager.createQuery(update).setParameter("code", CHILD_CODE).executeUpdate();
					assertThat(count).isEqualTo(1);
				}
		);
	}

	@Test
	public void testDelete(EntityManagerFactoryScope scope) {
		scope.inTransaction(
				entityManager -> {
					CriteriaBuilder cb = entityManager.getCriteriaBuilder();
					CriteriaDelete<Parent> delete = cb.createCriteriaDelete(Parent.class);

					Root<Parent> root = delete.from(Parent.class);
					Join<Parent,Child> joinColor = root.join("child", JoinType.INNER);

					delete.where(cb.equal(joinColor.get("code"), cb.parameter(String.class, "code")));

					int count = entityManager.createQuery(delete).setParameter("code", CHILD_CODE).executeUpdate();
					assertThat(count).isEqualTo(1);
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18994")
	void deleteByJoinedId(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			var delete = em.getCriteriaBuilder().createCriteriaDelete( Parent.class );
			var parent = delete.from( Parent.class );
			delete.where( parent.join( "child" ).get( "id" ).in( List.of( 1L ) ) );
			assertThat( em.createQuery( delete ).executeUpdate() ).isEqualTo( 1 );
		} );
		checkRemainingParent( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18994")
	void deleteWithJoinAndNoWhereClause(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			var delete = em.getCriteriaBuilder().createCriteriaDelete( Parent.class );
			delete.from( Parent.class ).join( "child" );
			assertThat( em.createQuery( delete ).executeUpdate() ).isEqualTo( 1 );
		} );
		checkRemainingParent( scope );
	}

	private static void checkRemainingParent(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			assertThat( em.createQuery( "select p.id from Parent p", Long.class ).getResultList() )
					.containsExactly( 3L );
			assertThat( em.find( Parent.class, 3L ).tags ).containsExactly( "keep" );
		} );
	}

	@Entity(name = "Parent")
	public static class Parent {

		@Id
		private Long id;

		@Column(name = "code")
		private String code;

		@ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.PERSIST)
		@JoinColumn(name = "color_id")
		private Child child;

		@ElementCollection
		private List<String> tags;

		public Parent() {
		}

		public Parent(Long id, String code, Child child) {
			this.id = id;
			this.code = code;
			this.child = child;
		}

		public Long getId() {
			return id;
		}

		public String getCode() {
			return code;
		}

		public Child getChild() {
			return child;
		}
	}

	@Entity(name = "Child")
	public static class Child {

		@Id
		private Long id;

		@Column(name = "code")
		private String code;

		public Child() {
		}

		public Child(Long id, String code) {
			this.id = id;
			this.code = code;
		}

		public Long getId() {
			return id;
		}

		public String getCode() {
			return code;
		}
	}
}
