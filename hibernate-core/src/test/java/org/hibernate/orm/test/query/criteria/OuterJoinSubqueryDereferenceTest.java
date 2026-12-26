package org.hibernate.orm.test.query.criteria;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.JoinType;

import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Jpa(annotatedClasses = { OuterJoinSubqueryDereferenceTest.Employee.class, OuterJoinSubqueryDereferenceTest.Department.class }, useCollectingStatementInspector = true)
class OuterJoinSubqueryDereferenceTest {
	@BeforeEach
	void setUp(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			final Department matching = new Department( 1L, "matching" );
			final Department other = new Department( 2L, "other" );
			other.parent = matching;
			em.persist( matching );
			em.persist( other );
			em.persist( new Employee( 1L, "matching", matching ) );
			em.persist( new Employee( 2L, "someone", other ) );
			em.persist( new Employee( 3L, "unassigned", null ) );
		} );
	}

	@AfterEach
	void tearDown(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			em.createQuery( "delete from CorrelationEmployee" ).executeUpdate();
			em.createQuery( "update CorrelationDepartment set parent = null" ).executeUpdate();
			em.createQuery( "delete from CorrelationDepartment" ).executeUpdate();
		} );
	}

	@Test
	void implicitInnerJoin(EntityManagerFactoryScope scope) {
		assertQuery( scope, JoinType.INNER, false, List.of( 2L ) );
	}

	@Test
	void implicitLeftJoin(EntityManagerFactoryScope scope) {
		assertQuery( scope, JoinType.LEFT, false, List.of( 2L, 3L ) );
	}

	@Test
	void explicitInnerCorrelation(EntityManagerFactoryScope scope) {
		assertQuery( scope, JoinType.INNER, true, List.of( 2L ) );
	}

	@Test
	void distinctOuterLeftJoinAliasesRemainDistinct(EntityManagerFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			inspector.clear();
			assertEquals( List.of( 2L, 3L ), selectWithRestrictedAliases( em, true ) );
			assertTwoOuterDepartments( inspector.getSqlQueries().get( 0 ) );
			inspector.clear();
			assertEquals( List.of( 1L, 2L, 3L ), selectWithRestrictedAliases( em, false ) );
			assertTwoOuterDepartments( inspector.getSqlQueries().get( 0 ) );
		} );
	}

	private static List<Long> selectWithRestrictedAliases(EntityManager em, boolean matchingAlias) {
		final var cb = em.getCriteriaBuilder();
		final var query = cb.createQuery( Long.class );
		final var root = query.from( Employee.class );
		root.alias( "outerEmployee" );
		final var matching = root.join( "department", JoinType.LEFT );
		matching.alias( "matchingDepartment" );
		matching.on( cb.equal( matching.get( "name" ), "matching" ) );
		final var other = root.join( "department", JoinType.LEFT );
		other.alias( "otherDepartment" );
		other.on( cb.equal( other.get( "name" ), "other" ) );
		final var subquery = query.subquery( Integer.class );
		final var subRoot = subquery.from( Employee.class );
		subRoot.alias( "innerEmployee" );
		final var reference = matchingAlias ? matching : other;
		subquery.select( cb.literal( 1 ) );
		subquery.where( cb.equal( subRoot.get( "name" ), reference.get( "name" ) ) );
		query.select( root.get( "id" ) );
		query.where( cb.and(
				cb.or( cb.isNotNull( matching.get( "name" ) ), cb.isNotNull( other.get( "name" ) ), cb.isNull( root.get( "department" ) ) ),
				cb.not( cb.exists( subquery ) )
		) );
		query.orderBy( cb.asc( root.get( "id" ) ) );
		return em.createQuery( query ).getResultList();
	}

	private static void assertTwoOuterDepartments(String sql) {
		final String lower = sql.toLowerCase( Locale.ROOT );
		final String join = "join criteria_correlation_department";
		final int first = lower.indexOf( join );
		final int second = lower.indexOf( join, first + join.length() );
		assertTrue( first >= 0 && second > first && second < lower.indexOf( "exists" ), sql );
		assertEquals( 2, lower.split( "criteria_correlation_department", -1 ).length - 1, sql );
	}

	@Test
	void nestedImplicitAssociationRemainsInSubquery(EntityManagerFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			final var cb = em.getCriteriaBuilder();
			final var query = cb.createQuery( Long.class );
			final var root = query.from( Employee.class );
			final var department = root.join( "department", JoinType.LEFT );
			final var subquery = query.subquery( Integer.class );
			final var subRoot = subquery.from( Employee.class );
			subquery.select( cb.literal( 1 ) );
			subquery.where( cb.equal( subRoot.get( "name" ), department.get( "parent" ).get( "name" ) ) );
			query.select( root.get( "id" ) );
			query.where( cb.not( cb.exists( subquery ) ) );
			query.orderBy( cb.asc( root.get( "id" ) ) );
			inspector.clear();
			assertEquals( List.of( 1L, 3L ), em.createQuery( query ).getResultList() );
			final String sql = inspector.getSqlQueries().get( 0 ).toLowerCase( Locale.ROOT );
			final String table = "criteria_correlation_department";
			assertTrue( sql.indexOf( table ) < sql.indexOf( "exists" ), sql );
			assertTrue( sql.lastIndexOf( table ) > sql.indexOf( "exists" ), sql );
			assertEquals( 2, sql.split( table, -1 ).length - 1, sql );
		} );
	}

	@Test
	void pluralAttributeJoinIsDereferencedInItsOuterScope(EntityManagerFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			final var cb = em.getCriteriaBuilder();
			final var query = cb.createQuery( Long.class );
			final var root = query.from( Department.class );
			final var employee = root.joinSet( "employees", JoinType.LEFT );
			final var subquery = query.subquery( Integer.class );
			final var subRoot = subquery.from( Department.class );
			subquery.select( cb.literal( 1 ) );
			subquery.where( cb.equal( subRoot.get( "name" ), employee.get( "name" ) ) );
			query.select( root.get( "id" ) );
			query.where( cb.not( cb.exists( subquery ) ) );
			query.orderBy( cb.asc( root.get( "id" ) ) );
			inspector.clear();
			assertEquals( List.of( 2L ), em.createQuery( query ).getResultList() );
			final String sql = inspector.getSqlQueries().get( 0 ).toLowerCase( Locale.ROOT );
			final String table = "criteria_correlation_employee";
			assertTrue( sql.indexOf( table ) >= 0 && sql.indexOf( table ) < sql.indexOf( "exists" ), sql );
			assertEquals( 1, sql.split( table, -1 ).length - 1, sql );
		} );
	}

	private static void assertQuery(
			EntityManagerFactoryScope scope,
			JoinType joinType,
			boolean explicitlyCorrelated,
			List<Long> expected) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			inspector.clear();
			assertEquals( expected, selectIds( em, joinType, explicitlyCorrelated ) );
			assertOuterDepartment( inspector.getSqlQueries().get( 0 ) );
		} );
	}

	private static List<Long> selectIds(EntityManager em, JoinType joinType, boolean explicitlyCorrelated) {
		final var cb = em.getCriteriaBuilder();
		final var query = cb.createQuery( Long.class );
		final var root = query.from( Employee.class );
		final var department = root.join( "department", joinType );
		final var subquery = query.subquery( Integer.class );
		final var subRoot = subquery.from( Employee.class );
		final var reference = explicitlyCorrelated ? subquery.correlate( department ) : department;
		subquery.select( cb.literal( 1 ) );
		subquery.where( cb.equal( subRoot.get( "name" ), reference.get( "name" ) ) );
		query.select( root.get( "id" ) );
		query.where( cb.not( cb.exists( subquery ) ) );
		query.orderBy( cb.asc( root.get( "id" ) ) );
		return em.createQuery( query ).getResultList();
	}

	private static void assertOuterDepartment(String sql) {
		final String lower = sql.toLowerCase( Locale.ROOT );
		final String table = "criteria_correlation_department";
		final int first = lower.indexOf( table );
		assertTrue( first >= 0 && first < lower.indexOf( "exists" ), sql );
		assertEquals( first, lower.lastIndexOf( table ), sql );
	}

	@Entity(name = "CorrelationEmployee")
	@Table(name = "criteria_correlation_employee")
	public static class Employee {
		@Id
		Long id;
		String name;
		@ManyToOne
		Department department;

		public Employee() {
		}

		Employee(Long id, String name, Department department) {
			this.id = id;
			this.name = name;
			this.department = department;
		}
	}

	@Entity(name = "CorrelationDepartment")
	@Table(name = "criteria_correlation_department")
	public static class Department {
		@Id
		Long id;
		String name;
		@ManyToOne
		Department parent;
		@OneToMany(mappedBy = "department")
		Set<Employee> employees = new HashSet<>();

		public Department() {
		}

		Department(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
