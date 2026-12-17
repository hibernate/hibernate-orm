package org.hibernate.orm.test.entitygraph;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.FetchMethod;
import org.hibernate.Hibernate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		NestedReusedOwnerTest.Employee.class,
		NestedReusedOwnerTest.Person.class,
		NestedReusedOwnerTest.Skill.class,
		NestedReusedOwnerTest.Phone.class,
		NestedReusedOwnerTest.Node.class,
		NestedReusedOwnerTest.Holder.class
})
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedCollectionFetch.class)
class NestedReusedOwnerTest {

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	private void persistEmployee(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final var skill = new Skill();
			skill.id = 100L;
			s.persist( skill );
			final var person = new Person();
			person.id = 10L;
			person.skills.add( skill );
			person.lazySkills = new HashSet<>( Set.of( skill ) );
			person.nicknames.add( "nick" );
			final var phone = new Phone();
			phone.id = 1000L;
			s.persist( phone );
			person.phones.add( phone );
			s.persist( person );
			final var employee = new Employee();
			employee.id = 1L;
			employee.manager = person;
			employee.mentor = person;
			s.persist( employee );
		} );
	}

	private Employee loadEmployee(SessionFactoryScope scope, String attribute, FetchMethod method) {
		return scope.fromTransaction( s -> {
			final var graph = s.createEntityGraph( Employee.class );
			graph.addSubgraph( "mentor" ).addAttributeNode( attribute ).addOption( method );
			return s.createSelectionQuery(
					"from PrEmployee e left join fetch e.manager left join fetch e.mentor", graph )
					.getSingleResult();
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void twoPathsSameRowManyToMany(FetchMethod method, SessionFactoryScope scope) {
		persistEmployee( scope );
		final var employee = loadEmployee( scope, "skills", method );
		assertThat( employee.mentor ).isSameAs( employee.manager );
		assertThat( Hibernate.isInitialized( employee.mentor.skills ) ).isTrue();
		assertThat( employee.mentor.skills ).hasSize( 1 );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void twoPathsSameRowManyToManyNullField(FetchMethod method, SessionFactoryScope scope) {
		persistEmployee( scope );
		final var employee = loadEmployee( scope, "lazySkills", method );
		assertThat( Hibernate.isInitialized( employee.mentor.lazySkills ) ).isTrue();
		assertThat( employee.mentor.lazySkills ).hasSize( 1 );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void twoPathsSameRowOneToMany(FetchMethod method, SessionFactoryScope scope) {
		persistEmployee( scope );
		final var employee = loadEmployee( scope, "phones", method );
		assertThat( Hibernate.isInitialized( employee.mentor.phones ) ).isTrue();
		assertThat( employee.mentor.phones ).hasSize( 1 );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void twoPathsSameRowElementCollection(FetchMethod method, SessionFactoryScope scope) {
		persistEmployee( scope );
		final var employee = loadEmployee( scope, "nicknames", method );
		assertThat( Hibernate.isInitialized( employee.mentor.nicknames ) ).isTrue();
		assertThat( employee.mentor.nicknames ).hasSize( 1 );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void selfReference(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final var skill = new Skill();
			skill.id = 100L;
			s.persist( skill );
			final var node = new Node();
			node.id = 1L;
			node.parent = node;
			node.targets.add( skill );
			s.persist( node );
		} );
		final var node = scope.fromTransaction( s -> {
			final var graph = s.createEntityGraph( Node.class );
			graph.addSubgraph( "parent" ).addAttributeNode( "targets" ).addOption( method );
			return s.createSelectionQuery( "from PrNode n left join fetch n.parent", graph ).getSingleResult();
		} );
		assertThat( node.parent ).isSameAs( node );
		assertThat( Hibernate.isInitialized( node.targets ) ).isTrue();
		assertThat( node.targets ).hasSize( 1 );
	}

	private List<Holder> loadHolders(SessionFactoryScope scope, FetchMethod method, String order) {
		scope.inTransaction( s -> {
			final var skill = new Skill();
			skill.id = 100L;
			s.persist( skill );
			final var parent = new Holder();
			parent.id = 1L;
			parent.links.targets.add( skill );
			s.persist( parent );
			final var child = new Holder();
			child.id = 2L;
			child.parent = parent;
			s.persist( child );
		} );
		return scope.fromTransaction( s -> {
			final var graph = s.createEntityGraph( Holder.class );
			graph.addSubgraph( "parent" ).addSubgraph( "links" ).addAttributeNode( "targets" ).addOption( method );
			return s.createSelectionQuery( "from PrHolder h left join fetch h.parent order by h.id " + order, graph )
					.getResultList();
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void embeddedCollectionOwnerLoadedFirstAsFetch(FetchMethod method, SessionFactoryScope scope) {
		final var holders = loadHolders( scope, method, "desc" );
		final var parent = holders.get( 0 ).parent;
		assertThat( Hibernate.isInitialized( parent.links.targets ) ).isTrue();
		assertThat( parent.links.targets ).hasSize( 1 );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = "NESTED")
	void embeddedCollectionOwnerLoadedFirstAsRoot(FetchMethod method, SessionFactoryScope scope) {
		final var holders = loadHolders( scope, method, "asc" );
		final var parent = holders.get( 1 ).parent;
		assertThat( Hibernate.isInitialized( parent.links.targets ) ).isTrue();
		assertThat( parent.links.targets ).hasSize( 1 );
	}

	@Entity(name = "PrEmployee")
	static class Employee {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Person manager;
		@ManyToOne(fetch = FetchType.LAZY)
		Person mentor;
	}

	@Entity(name = "PrPerson")
	static class Person {
		@Id
		Long id;
		@ManyToMany
		@JoinTable(name = "pr_person_skill")
		Set<Skill> skills = new HashSet<>();
		@ManyToMany
		@JoinTable(name = "pr_person_lazy_skill")
		Set<Skill> lazySkills;
		@OneToMany
		@JoinColumn(name = "person_id")
		List<Phone> phones = new ArrayList<>();
		@ElementCollection
		Set<String> nicknames = new HashSet<>();
	}

	@Entity(name = "PrSkill")
	static class Skill {
		@Id
		Long id;
	}

	@Entity(name = "PrPhone")
	static class Phone {
		@Id
		Long id;
	}

	@Entity(name = "PrNode")
	static class Node {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Node parent;
		@ManyToMany
		@JoinTable(name = "pr_node_skill")
		List<Skill> targets = new ArrayList<>();
	}

	@Entity(name = "PrHolder")
	static class Holder {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Holder parent;
		@Embedded
		Links links = new Links();
	}

	@Embeddable
	static class Links {
		@ManyToMany
		@JoinTable(name = "pr_holder_skill")
		List<Skill> targets = new ArrayList<>();
	}
}
