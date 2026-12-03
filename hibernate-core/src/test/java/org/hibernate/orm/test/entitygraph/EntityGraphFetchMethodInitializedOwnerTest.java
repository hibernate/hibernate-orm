package org.hibernate.orm.test.entitygraph;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.hibernate.FetchMethod;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.query.SelectionQuery;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A collection fetched {@linkplain FetchMethod#BY_ID by id} according to an
 * entity graph, whose owner is initialized by some other initializer, either
 * in the same row or in a previous row.
 */
@DomainModel(
		annotatedClasses = {
				EntityGraphFetchMethodInitializedOwnerTest.Employee.class,
				EntityGraphFetchMethodInitializedOwnerTest.Person.class,
				EntityGraphFetchMethodInitializedOwnerTest.Skill.class,
				EntityGraphFetchMethodInitializedOwnerTest.Task.class,
				EntityGraphFetchMethodInitializedOwnerTest.Holder.class,
				EntityGraphFetchMethodInitializedOwnerTest.Node.class
		}
)
@SessionFactory(useCollectingStatementInspector = true)
class EntityGraphFetchMethodInitializedOwnerTest {

	private static final String EMPLOYEES =
			"from Employee e left join fetch e.manager left join fetch e.mentor"
					+ " where e.id in :ids order by e.id";

	private static final String EMPLOYEES_AND_MANAGER_SKILLS =
			"from Employee e left join fetch e.manager m left join fetch m.skills left join fetch e.mentor"
					+ " where e.id in :ids order by e.id";

	private static final String EMPLOYEES_AND_MENTOR_SKILLS =
			"from Employee e left join fetch e.manager left join fetch e.mentor m left join fetch m.skills"
					+ " where e.id in :ids order by e.id";

	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var java = new Skill( 1L, "Java" );
			final var sql = new Skill( 2L, "SQL" );
			session.persist( java );
			session.persist( sql );

			final var gavin = new Person( 1L, "Gavin" );
			gavin.skills.add( java );
			gavin.tasks.add( new Task( 1L, "Review" ) );
			gavin.nicknames.add( "gk" );
			gavin.aliases = new HashSet<>( Set.of( "king" ) );
			gavin.tasks.forEach( session::persist );
			session.persist( gavin );
			final var steve = new Person( 2L, "Steve" );
			steve.skills.add( sql );
			session.persist( steve );

			// the manager and the mentor are the same person
			session.persist( new Employee( 1L, gavin, gavin ) );
			// the mentor of the second is the manager of the first, and vice versa
			session.persist( new Employee( 2L, gavin, steve ) );
			session.persist( new Employee( 3L, steve, gavin ) );

			final var parent = new Holder( 1L, null );
			parent.links.targets.add( java );
			session.persist( parent );
			session.persist( new Holder( 2L, parent ) );

			final var node = new Node( 1L );
			node.parent = node;
			node.skills.add( sql );
			session.persist( node );
		} );
		scope.getCollectingStatementInspector().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void manyToManyOfOwnerClaimedInSameRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employee = employee( session, EMPLOYEES, "mentor", "skills" );

			assertThat( employee.mentor ).isSameAs( employee.manager );
			assertThat( Hibernate.isInitialized( employee.mentor.skills ) ).isTrue();
			assertThat( employee.mentor.skills ).extracting( skill -> skill.name ).containsExactly( "Java" );
			assertThat( Hibernate.isInitialized( employee.mentor.tasks ) ).isFalse();
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 2 );
	}

	@Test
	void oneToManyOfOwnerClaimedInSameRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employee = employee( session, EMPLOYEES, "mentor", "tasks" );

			assertThat( Hibernate.isInitialized( employee.mentor.tasks ) ).isTrue();
			assertThat( employee.mentor.tasks ).extracting( task -> task.name ).containsExactly( "Review" );
			assertThat( Hibernate.isInitialized( employee.mentor.skills ) ).isFalse();
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 2 );
	}

	@Test
	void elementCollectionOfOwnerClaimedInSameRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employee = employee( session, EMPLOYEES, "mentor", "nicknames" );

			assertThat( Hibernate.isInitialized( employee.mentor.nicknames ) ).isTrue();
			assertThat( employee.mentor.nicknames ).containsExactly( "gk" );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 2 );
	}

	@Test
	void collectionWithoutFieldInitializerOfOwnerClaimedInSameRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employee = employee( session, EMPLOYEES, "mentor", "aliases" );

			assertThat( Hibernate.isInitialized( employee.mentor.aliases ) ).isTrue();
			assertThat( employee.mentor.aliases ).containsExactly( "king" );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 2 );
	}

	@Test
	void collectionOfOwnerWhichIsItsOwnParent(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Node.class );
			graph.addSubgraph( "parent" ).addAttributeNode( "skills" ).addOption( FetchMethod.BY_ID );
			final var node = session.createSelectionQuery( "from Node n left join fetch n.parent", Node.class )
					.setEntityGraph( graph, GraphSemantic.FETCH )
					.getSingleResult();

			assertThat( node.parent ).isSameAs( node );
			assertThat( Hibernate.isInitialized( node.skills ) ).isTrue();
			assertThat( node.skills ).extracting( skill -> skill.name ).containsExactly( "SQL" );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 2 );
	}

	@Test
	void collectionOfOwnerInitializedByPreviousRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employees = employees( session, EMPLOYEES, "mentor", "skills" );

			final var first = employees.get( 0 );
			final var second = employees.get( 1 );
			assertThat( second.mentor ).isSameAs( first.manager );
			assertThat( Hibernate.isInitialized( second.mentor.skills ) ).isTrue();
			assertThat( second.mentor.skills ).extracting( skill -> skill.name ).containsExactly( "Java" );
			assertThat( second.manager ).isSameAs( first.mentor );
			assertThat( Hibernate.isInitialized( first.mentor.skills ) ).isTrue();
			assertThat( first.mentor.skills ).extracting( skill -> skill.name ).containsExactly( "SQL" );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 3 );
	}

	@Test
	void collectionOfOwnerAlreadyManaged(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final var person = session.find( Person.class, 1L );
			final var skills = person.skills;
			assertThat( Hibernate.isInitialized( skills ) ).isFalse();
			inspector.clear();

			final var employee = employee( session, EMPLOYEES, "mentor", "skills" );

			assertThat( employee.mentor ).isSameAs( person );
			assertThat( person.skills ).isSameAs( skills );
			assertThat( Hibernate.isInitialized( skills ) ).isTrue();
			assertThat( skills ).extracting( skill -> skill.name ).containsExactly( "Java" );
		} );
		inspector.assertExecutedCount( 2 );
	}

	@Test
	void collectionOfEmbeddableOfOwnerInitializedByPreviousRow(SessionFactoryScope scope) {
		collectionOfEmbeddable( scope, "from Holder h left join fetch h.parent order by h.id", 1 );
	}

	@Test
	void collectionOfEmbeddableOfOwnerInitializedByLaterRow(SessionFactoryScope scope) {
		collectionOfEmbeddable( scope, "from Holder h left join fetch h.parent order by h.id desc", 0 );
	}

	private static void collectionOfEmbeddable(SessionFactoryScope scope, String query, int child) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Holder.class );
			graph.addSubgraph( "parent" ).addSubgraph( "links" )
					.addAttributeNode( "targets" ).addOption( FetchMethod.BY_ID );
			final var holders = session.createSelectionQuery( query, Holder.class )
					.setEntityGraph( graph, GraphSemantic.FETCH )
					.getResultList();

			assertThat( holders ).hasSize( 2 );
			final var holder = holders.get( child );
			assertThat( holder.id ).isEqualTo( 2L );
			assertThat( holder.parent ).isSameAs( holders.get( 1 - child ) );
			assertThat( Hibernate.isInitialized( holder.parent.links.targets ) ).isTrue();
			assertThat( holder.parent.links.targets ).extracting( skill -> skill.name ).containsExactly( "Java" );
			assertThat( Hibernate.isInitialized( holder.links.targets ) ).isFalse();
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 2 );
	}

	@Test
	void collectionAlsoJoinFetchedForOwnerClaimedInSameRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employee = employee( session, EMPLOYEES_AND_MANAGER_SKILLS, "mentor", "skills" );

			assertThat( employee.mentor ).isSameAs( employee.manager );
			assertThat( Hibernate.isInitialized( employee.mentor.skills ) ).isTrue();
			assertThat( employee.mentor.skills ).extracting( skill -> skill.name ).containsExactly( "Java" );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 1 );
	}

	@Test
	void collectionAlsoJoinFetchedForOwnerInitializedByPreviousRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employees = employees( session, EMPLOYEES_AND_MANAGER_SKILLS, "mentor", "skills" );

			assertSkillsInitialized( employees );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 1 );
	}

	@Test
	void collectionJoinFetchedLaterInSameRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employee = employee( session, EMPLOYEES_AND_MENTOR_SKILLS, "manager", "skills" );

			assertThat( employee.mentor ).isSameAs( employee.manager );
			assertThat( Hibernate.isInitialized( employee.manager.skills ) ).isTrue();
			assertThat( employee.manager.skills ).extracting( skill -> skill.name ).containsExactly( "Java" );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 1 );
	}

	@Test
	void collectionJoinFetchedInLaterRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var employees = employees( session, EMPLOYEES_AND_MENTOR_SKILLS, "manager", "skills" );

			assertSkillsInitialized( employees );
		} );
		scope.getCollectingStatementInspector().assertExecutedCount( 1 );
	}

	private static void assertSkillsInitialized(List<Employee> employees) {
		for ( var employee : employees ) {
			for ( var person : List.of( employee.manager, employee.mentor ) ) {
				assertThat( Hibernate.isInitialized( person.skills ) ).isTrue();
				assertThat( person.skills ).extracting( skill -> skill.name )
						.containsExactly( person.id == 1L ? "Java" : "SQL" );
			}
		}
	}

	/**
	 * The employee whose manager and mentor are the same person.
	 */
	private static Employee employee(
			Session session, String query, String association, String collection) {
		return query( session, query, association, collection )
				.setParameter( "ids", List.of( 1L ) )
				.getSingleResult();
	}

	/**
	 * The employees with a manager and a mentor who are the mentor and the manager of the other.
	 */
	private static List<Employee> employees(
			Session session, String query, String association, String collection) {
		final var employees =
				query( session, query, association, collection )
						.setParameter( "ids", List.of( 2L, 3L ) )
						.getResultList();
		assertThat( employees ).hasSize( 2 );
		return employees;
	}

	private static SelectionQuery<Employee> query(
			Session session, String query, String association, String collection) {
		final var graph = session.createEntityGraph( Employee.class );
		graph.addSubgraph( association ).addAttributeNode( collection ).addOption( FetchMethod.BY_ID );
		return session.createSelectionQuery( query, Employee.class )
				.setEntityGraph( graph, GraphSemantic.FETCH );
	}

	@Entity(name = "Employee")
	@Table(name = "graph_owner_employee")
	static class Employee {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Person manager;
		@ManyToOne(fetch = FetchType.LAZY)
		Person mentor;

		Employee() {
		}

		Employee(Long id, Person manager, Person mentor) {
			this.id = id;
			this.manager = manager;
			this.mentor = mentor;
		}
	}

	@Entity(name = "Person")
	@Table(name = "graph_owner_person")
	static class Person {
		@Id
		Long id;
		String name;
		@ManyToMany
		Set<Skill> skills = new HashSet<>();
		@OneToMany
		@JoinColumn(name = "person_id")
		Set<Task> tasks = new HashSet<>();
		@ElementCollection
		Set<String> nicknames = new HashSet<>();
		@ElementCollection
		Set<String> aliases;

		Person() {
		}

		Person(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Skill")
	@Table(name = "graph_owner_skill")
	static class Skill {
		@Id
		Long id;
		String name;

		Skill() {
		}

		Skill(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Task")
	@Table(name = "graph_owner_task")
	static class Task {
		@Id
		Long id;
		String name;

		Task() {
		}

		Task(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Holder")
	@Table(name = "graph_owner_holder")
	static class Holder {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Holder parent;
		@Embedded
		Links links = new Links();

		Holder() {
		}

		Holder(Long id, Holder parent) {
			this.id = id;
			this.parent = parent;
		}
	}

	@Embeddable
	static class Links {
		@ManyToMany
		List<Skill> targets = new ArrayList<>();
	}

	@Entity(name = "Node")
	@Table(name = "graph_owner_node")
	static class Node {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Node parent;
		@ManyToMany
		Set<Skill> skills = new HashSet<>();

		Node() {
		}

		Node(Long id) {
			this.id = id;
		}
	}
}
