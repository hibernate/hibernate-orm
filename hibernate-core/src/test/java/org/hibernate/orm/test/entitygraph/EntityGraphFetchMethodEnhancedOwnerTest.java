package org.hibernate.orm.test.entitygraph;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Basic;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.FetchMethod;
import org.hibernate.Hibernate;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		EntityGraphFetchMethodEnhancedOwnerTest.Employee.class,
		EntityGraphFetchMethodEnhancedOwnerTest.Person.class
})
@SessionFactory(useCollectingStatementObserver = true)
@BytecodeEnhanced(testEnhancedClasses = EntityGraphFetchMethodEnhancedOwnerTest.Person.class)
@EnhancementOptions(lazyLoading = true, inlineDirtyChecking = true, extendedEnhancement = true)
@JiraKey("HHH-21342")
class EntityGraphFetchMethodEnhancedOwnerTest {

	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var person = new Person();
			person.id = 1L;
			person.description = "mentor description";
			person.skills.add( "Java" );
			session.persist( person );

			final var employee = new Employee();
			employee.id = 1L;
			employee.manager = person;
			employee.mentor = person;
			session.persist( employee );
		} );
		scope.getCollectingStatementObserver().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void collectionOfOwnerClaimedInSameRow(SessionFactoryScope scope) {
		collectionOfOwnerClaimedInSameRow( false, scope );
	}

	@Test
	void collectionAlongsideLazyBasicFetch(SessionFactoryScope scope) {
		collectionOfOwnerClaimedInSameRow( true, scope );
	}

	private void collectionOfOwnerClaimedInSameRow(boolean fetchDescription, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Employee.class );
			final var mentor = graph.addSubgraph( "mentor" );
			if ( fetchDescription ) {
				// Fetching a lazy basic attribute keeps this initializer RESOLVED,
				// even though the manager initializer has already claimed the owner.
				mentor.addAttributeNode( "description" );
			}
			mentor.addAttributeNode( "skills" ).addOption( FetchMethod.BY_ID );

			final var employee = session.createSelectionQuery(
						"from Employee e join fetch e.manager join fetch e.mentor", Employee.class )
					.setEntityGraph( graph, GraphSemantic.FETCH )
					.getSingleResult();

			assertThat( employee.mentor ).isSameAs( employee.manager );
			assertThat( Hibernate.isPropertyInitialized( employee.mentor, "description" ) )
					.isEqualTo( fetchDescription );
			assertThat( Hibernate.isInitialized( employee.mentor.skills ) ).isTrue();
			assertThat( employee.mentor.skills ).containsExactly( "Java" );
			if ( fetchDescription ) {
				assertThat( employee.mentor.description ).isEqualTo( "mentor description" );
			}
		} );
		scope.getCollectingStatementObserver().assertStatements().hasSize( 2 );
	}

	@Entity(name = "Employee")
	@Table(name = "graph_enhanced_employee")
	static class Employee {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Person manager;
		@ManyToOne(fetch = FetchType.LAZY)
		Person mentor;
	}

	@Entity(name = "Person")
	@Table(name = "graph_enhanced_person")
	static class Person {
		@Id
		Long id;
		@Basic(fetch = FetchType.LAZY)
		String description;
		@ElementCollection
		Set<String> skills = new HashSet<>();
	}
}
