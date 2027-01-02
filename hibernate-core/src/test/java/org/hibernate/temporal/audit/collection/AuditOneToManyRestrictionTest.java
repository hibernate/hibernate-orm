package org.hibernate.temporal.audit.collection;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.SqlFragmentAlias;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@AuditedTest
@DomainModel(annotatedClasses = {
		AuditOneToManyRestrictionTest.Department.class,
		AuditOneToManyRestrictionTest.Employee.class,
		DefaultChangelog.class
})
@SessionFactory
class AuditOneToManyRestrictionTest {
	private Object changeset;

	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		changeset = scope.fromTransaction( session -> {
			final var department = new Department();
			for ( var name : List.of( "Alice", "Bob", "Hidden" ) ) {
				final var employee = new Employee();
				employee.id = department.employees.size() + 1;
				employee.name = name;
				session.persist( employee );
				department.employees.add( employee );
			}
			session.persist( department );
			return session.getCurrentChangesetIdentifier();
		} );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void restrictionOnForeignKeyAndElement(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			final var employees = session.find( Department.class, 1 ).employees;
			assertThat( Hibernate.size( employees ) ).isEqualTo( 2 );
			assertThat( employees ).extracting( employee -> employee.name ).containsExactly( "Alice", "Bob" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void filterOnIndexAndElement(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			session.enableFilter( "firstEmployee" );
			final var employees = session.find( Department.class, 1 ).employees;
			assertThat( Hibernate.size( employees ) ).isEqualTo( 1 );
			assertThat( employees ).extracting( employee -> employee.name ).containsExactly( "Alice" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void fetchFilteredEmployees(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			session.enableFilter( "firstByAlias" );
			final var department = session.createSelectionQuery(
					"from Department d left join fetch d.employees",
					Department.class
			).getSingleResult();
			assertThat( department.employees ).extracting( employee -> employee.name ).containsExactly( "Alice" );
		}
	}

	@Audited
	@Entity(name = "Department")
	@FilterDef(name = "firstEmployee")
	@FilterDef(name = "firstByAlias")
	static class Department {
		@Id
		int id = 1;

		@OneToMany
		@JoinColumn(name = "dept_id")
		@OrderColumn(name = "sort_no")
		@SQLRestriction("dept_id is null or (dept_id = 1 and emp_name <> 'Hidden')")
		@Filter(name = "firstEmployee", condition = "sort_no = 0 and emp_name <> 'Carol'")
		@Filter(
				name = "firstByAlias",
				condition = "{e} . sort_no = 0 and {e}.dept_id = 1 and {e}.emp_name <> 'Carol'",
				deduceAliasInjectionPoints = false,
				aliases = @SqlFragmentAlias(alias = "e", entity = Employee.class)
		)
		List<Employee> employees = new ArrayList<>();
	}

	@Audited
	@Entity(name = "Employee")
	static class Employee {
		@Id
		int id;
		@Column(name = "emp_name")
		String name;
	}
}
