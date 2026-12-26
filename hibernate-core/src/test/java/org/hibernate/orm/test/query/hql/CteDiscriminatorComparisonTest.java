package org.hibernate.orm.test.query.hql;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

@DomainModel(annotatedClasses = {
		CteDiscriminatorComparisonTest.Parent.class,
		CteDiscriminatorComparisonTest.ChildOne.class,
		CteDiscriminatorComparisonTest.ChildTwo.class
})
@SessionFactory
@RequiresDialect(H2Dialect.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-20226")
class CteDiscriminatorComparisonTest {
	@Test
	void compareDiscriminatorFromCte(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new ChildOne( 1 ) );
			session.persist( new ChildOne( 2 ) );
			session.persist( new ChildTwo( 3 ) );
			session.persist( new Parent( 4 ) );
			session.flush();
			assertArrayEquals( new Object[] { 2L, 1L }, session.createQuery( """
					select count(*) filter (where type(e) = CteChildOne),
					       count(*) filter (where type(e) = CteChildTwo)
					from CteParent e
					""", Object[].class ).getSingleResult() );
			assertArrayEquals( new Object[] { 2L, 1L }, session.createQuery( """
					with cte as (
					    select type(e) as entityType from CteParent e
					    where type(e) in (CteChildOne, CteChildTwo)
					)
					select count(*) filter (where c.entityType = CteChildOne),
					       count(*) filter (where c.entityType = CteChildTwo)
					from cte c
					""", Object[].class ).getSingleResult() );
			session.createMutationQuery( "delete from CteParent" ).executeUpdate();
		} );
	}

	@Entity(name = "CteParent")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	@DiscriminatorValue("parent")
	static class Parent {
		@Id
		Integer id;

		Parent() {
		}

		Parent(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "CteChildOne")
	@DiscriminatorValue("one")
	static class ChildOne extends Parent {
		ChildOne() {
		}

		ChildOne(Integer id) {
			super( id );
		}
	}

	@Entity(name = "CteChildTwo")
	@DiscriminatorValue("two")
	static class ChildTwo extends Parent {
		ChildTwo() {
		}

		ChildTwo(Integer id) {
			super( id );
		}
	}
}
