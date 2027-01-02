package org.hibernate.orm.test.entitygraph;

import java.util.HashSet;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedSubgraph;
import jakarta.persistence.OneToMany;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-21568")
@DomainModel(annotatedClasses = {
		TreatedSubgraphAttributeTest.Owner.class,
		TreatedSubgraphAttributeTest.Value.class,
		TreatedSubgraphAttributeTest.AddressValue.class,
		TreatedSubgraphAttributeTest.ListValue.class,
		TreatedSubgraphAttributeTest.Target.class
})
@SessionFactory
class TreatedSubgraphAttributeTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var address = new Target( 1 );
			final var list = new Target( 2 );
			session.persist( address );
			session.persist( list );
			final var owner = new Owner();
			owner.id = 1;
			final var addressValue = new AddressValue();
			addressValue.id = 1;
			addressValue.address = address;
			final var listValue = new ListValue();
			listValue.id = 2;
			listValue.list = list;
			owner.values.add( addressValue );
			owner.values.add( listValue );
			session.persist( owner );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(strings = { "jakarta.persistence.fetchgraph", "jakarta.persistence.loadgraph" })
	void queryWithTypedSubgraphsOfSameAttribute(String hint, SessionFactoryScope scope) {
		final var owner = scope.fromTransaction( session ->
				session.createSelectionQuery( "from Owner", Owner.class )
						.setHint( hint, session.getEntityGraph( "Owner.values" ) )
						.getSingleResult() );
		assertValuesFetched( owner );
	}

	@Test
	void findWithTypedSubgraphsOfSameAttribute(SessionFactoryScope scope) {
		final var owner = scope.fromTransaction( session -> {
			@SuppressWarnings("unchecked")
			final var graph = (jakarta.persistence.EntityGraph<Owner>) session.getEntityGraph( "Owner.values" );
			return session.find( graph, 1 );
		} );
		assertValuesFetched( owner );
	}

	@Test
	void findNodeInTypedSubgraphs(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Value.class );
			graph.addTreatedSubgraph( AddressValue.class ).addAttributeNode( "address" );
			graph.addTreatedSubgraph( ListValue.class ).addAttributeNode( "list" );
			assertNotNull( graph.findNode( "address" ) );
			assertNotNull( graph.findNode( "list" ) );
			assertNull( graph.findNode( "id" ) );
		} );
	}

	private static void assertValuesFetched(Owner owner) {
		assertTrue( Hibernate.isInitialized( owner.values ) );
		assertEquals( 2, owner.values.size() );
		for ( var value : owner.values ) {
			if ( value instanceof AddressValue addressValue ) {
				assertTrue( Hibernate.isInitialized( addressValue.address ) );
			}
			else if ( value instanceof ListValue listValue ) {
				assertTrue( Hibernate.isInitialized( listValue.list ) );
			}
		}
	}

	@Entity(name = "Owner")
	@NamedEntityGraph(
			name = "Owner.values",
			attributeNodes = @NamedAttributeNode(value = "values", subgraph = "values"),
			subgraphs = {
					@NamedSubgraph(name = "values", type = AddressValue.class,
							attributeNodes = @NamedAttributeNode("address")),
					@NamedSubgraph(name = "values", type = ListValue.class,
							attributeNodes = @NamedAttributeNode("list"))
			}
	)
	static class Owner {
		@Id
		int id;
		@OneToMany(cascade = CascadeType.PERSIST)
		Set<Value> values = new HashSet<>();
	}

	@Entity(name = "GraphValue")
	static abstract class Value {
		@Id
		int id;
	}

	@Entity(name = "AddressValue")
	static class AddressValue extends Value {
		@ManyToOne(fetch = FetchType.LAZY)
		Target address;
	}

	@Entity(name = "ListValue")
	static class ListValue extends Value {
		@ManyToOne(fetch = FetchType.LAZY)
		Target list;
	}

	@Entity(name = "Target")
	static class Target {
		@Id
		int id;

		Target() {
		}

		Target(int id) {
			this.id = id;
		}
	}
}
