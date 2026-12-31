package org.hibernate.orm.test.query.hql;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.query.SemanticException;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = {
		CteDiscriminatorComparisonTest.Parent.class,
		CteDiscriminatorComparisonTest.Middle.class,
		CteDiscriminatorComparisonTest.ChildOne.class,
		CteDiscriminatorComparisonTest.ChildTwo.class,
		CteDiscriminatorComparisonTest.OtherParent.class,
		CteDiscriminatorComparisonTest.OtherChild.class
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
			assertEquals( 2L, session.createQuery( """
					select count(*) from (select type(e) as entityType from CteParent e) c
					where CteChildOne = c.entityType
					""", Long.class ).getSingleResult() );
			assertEquals( 2L, session.createQuery( """
					with cte as (select type(e) as entityType from CteMiddle e)
					select count(*) from cte c where c.entityType = CteChildOne
					""", Long.class ).getSingleResult() );
			session.createMutationQuery( "delete from CteParent" ).executeUpdate();
		} );
	}

	@Test
	void rejectUnrelatedDiscriminatorLiteral(SessionFactoryScope scope) {
		scope.inSession( session -> {
			assertInstanceOf( SemanticException.class, assertThrows( IllegalArgumentException.class, () ->
					session.createQuery( """
							with cte as (select type(e) as entityType from CteParent e)
							select count(*) from cte c where c.entityType = CteOtherChild
							""", Long.class ) ).getCause() );
			assertInstanceOf( SemanticException.class, assertThrows( IllegalArgumentException.class, () ->
					session.createQuery( """
							with cte as (select type(e) as entityType from CteParent e)
							select count(*) from cte c where CteOtherChild = c.entityType
							""", Long.class ) ).getCause() );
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

	@Entity(name = "CteMiddle")
	@DiscriminatorValue("middle")
	static class Middle extends Parent {
		Middle() {
		}

		Middle(Integer id) {
			super( id );
		}
	}

	@Entity(name = "CteChildOne")
	@DiscriminatorValue("one")
	static class ChildOne extends Middle {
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
	@Entity(name = "CteOtherParent")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	@DiscriminatorValue("other-parent")
	static class OtherParent {
		@Id
		Integer id;
	}

	@Entity(name = "CteOtherChild")
	@DiscriminatorValue("one")
	static class OtherChild extends OtherParent {
	}
}
