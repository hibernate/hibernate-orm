package org.hibernate.orm.test.query.hql.size;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.query.sqm.produce.function.FunctionArgumentException;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DomainModel(annotatedClasses = SizeArgumentValidationTest.Person.class)
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-14533")
class SizeArgumentValidationTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Person( 1, "parent" );
			parent.tags.addAll( List.of( "first", "second" ) );
			parent.labels.put( "one", "first" );
			parent.labels.put( "two", "second" );
			session.persist( parent );
			for ( int id = 2; id <= 3; id++ ) {
				final var child = new Person( id, "child" );
				child.parent = parent;
				parent.children.add( child );
				session.persist( child );
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@CsvSource({
			"p, from Person p",
			"p.name, from Person p",
			"p.id, from Person p",
			"p.address, from Person p",
			"p.parent, from Person p",
			"child, from Person p join p.children child",
			"tag, from Person p join p.tags tag",
			"label, from Person p join p.labels label",
			"key(label), from Person p join p.labels label"
	})
	void rejectsNonCollectionArgument(String argument, String fromClause, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var inspector = scope.getCollectingStatementObserver();
			inspector.clear();
			assertThatThrownBy( () -> session.createQuery( "select size(" + argument + ") " + fromClause, Integer.class ) )
					.hasRootCauseInstanceOf( FunctionArgumentException.class )
					.hasMessageContaining( "size()" )
					.hasMessageContaining( "collection-valued path" );
			assertThat( inspector.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	void rejectsJoinAliasInWhereClause(SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery(
				"from Person p join p.children child where size(child) > 1", Person.class ) )
				.hasRootCauseInstanceOf( FunctionArgumentException.class )
				.hasMessageContaining( "size()" )
				.hasMessageContaining( "collection-valued path" )
				.hasMessageContaining( "child" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "p.children", "children", "p.tags", "p.labels" })
	void acceptsCollectionPath(String path, SessionFactoryScope scope) {
		scope.inSession( session -> assertThat( session.createQuery(
				"select size(" + path + ") from Person p order by p.id", Integer.class ).getResultList() )
				.containsExactly( 2, 0, 0 ) );
	}

	@Test
	void acceptsCollectionPathThroughJoin(SessionFactoryScope scope) {
		scope.inSession( session -> assertThat( session.createQuery(
				"select size(parent.children) from Person p join p.parent parent order by p.id", Integer.class )
				.getResultList() ).containsExactly( 2, 2 ) );
	}

	@Test
	void countOfRestrictedJoin(SessionFactoryScope scope) {
		scope.inSession( session -> assertThat( session.createQuery(
				"select count(child) from Person p join p.children child where child.id > 2 group by p.id", Long.class )
				.getResultList() ).containsExactly( 1L ) );
	}

	@Test
	void rejectsNonCollectionCriteriaPath(SessionFactoryScope scope) {
		final var builder = scope.getSessionFactory().getCriteriaBuilder();
		final var query = builder.createQuery( Integer.class );
		final var person = query.from( Person.class );
		assertThatThrownBy( () -> builder.size( person.get( "name" ) ) )
				.isInstanceOf( FunctionArgumentException.class )
				.hasMessageContaining( "size()" )
				.hasMessageContaining( "collection-valued path" );
	}

	@Test
	void acceptsCollectionCriteriaPath(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var builder = session.getCriteriaBuilder();
			final var query = builder.createQuery( Integer.class );
			final var person = query.from( Person.class );
			query.select( builder.size( person.get( "children" ) ) ).orderBy( builder.asc( person.get( "id" ) ) );
			assertThat( session.createQuery( query ).getResultList() ).containsExactly( 2, 0, 0 );
		} );
	}

	@Entity(name = "Person")
	static class Person {
		@Id
		int id;
		String name;
		@Embedded
		Address address;
		@ManyToOne
		Person parent;
		@OneToMany(mappedBy = "parent")
		Set<Person> children = new HashSet<>();
		@ElementCollection
		List<String> tags = new ArrayList<>();
		@ElementCollection
		Map<String, String> labels = new HashMap<>();

		Person() {
		}

		Person(int id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Embeddable
	static class Address {
		String street;
	}
}
