package org.hibernate.orm.test.stream;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.ScrollMode;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.SelectionQuery;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = {
		CollectionFetchScrollValidationTest.Owner.class,
		CollectionFetchScrollValidationTest.Child.class,
		CollectionFetchScrollValidationTest.Holder.class,
		CollectionFetchScrollValidationTest.CompositeOwner.class,
		CollectionFetchScrollValidationTest.CompositeChild.class
})
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-16588")
class CollectionFetchScrollValidationTest {
	private static final String FETCH = "from Owner o join fetch o.children c";

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 2; id++ ) {
				var owner = new Owner();
				owner.id = id;
				owner.name = "same name";
				session.persist( owner );
				var holder = new Holder();
				holder.id = id;
				holder.owner = owner;
				session.persist( holder );
				var composite = new CompositeOwner();
				composite.id = new OwnerId( 1, (int) id );
				session.persist( composite );
				for ( long childId = id; childId <= 6; childId += 2 ) {
					var child = new Child();
					child.id = childId;
					child.owner = owner;
					session.persist( child );
					var compositeChild = new CompositeChild();
					compositeChild.id = childId;
					compositeChild.owner = composite;
					session.persist( compositeChild );
				}
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rejectUnsafeOrderBeforeExecutingSql(Execution execution, SessionFactoryScope scope) {
		for ( String order : List.of( " order by c.id", " order by c.id, o.id" ) ) {
			scope.inTransaction( session -> {
				assertRejected( session.createSelectionQuery( FETCH + order, Owner.class ), execution, scope );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void orderedCollectionsAreCompleteWhenDelivered(Execution execution, SessionFactoryScope scope) {
		for ( String order : List.of( "o.id, c.id", "o.name, o.id, c.id", "o.id desc, c.id desc" ) ) {
			scope.inTransaction( session -> {
				List<Long> owners = new ArrayList<>();
				execution.consume( session.createSelectionQuery( FETCH + " order by " + order, Owner.class ), owner -> {
					assertChildren( owner );
					owners.add( owner.id );
				} );
				assertThat( owners ).containsExactlyInAnyOrder( 1L, 2L );
			} );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsBackwardsScrollableResultSets.class)
	void scrollInsensitive(SessionFactoryScope scope) {
		rejectUnsafeOrderBeforeExecutingSql( Execution.SCROLL_INSENSITIVE, scope );
		orderedCollectionsAreCompleteWhenDelivered( Execution.SCROLL_INSENSITIVE, scope );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void listThenStreamStillChecksOrdering(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery( FETCH + " order by c.id", Owner.class );
			assertThat( query.getResultList() ).hasSize( 2 ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
			session.clear();
			assertRejected( query, execution, scope );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void ordinaryQueriesDoNotRequireOrdering(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( "select o.id from Owner o", Long.class ), ids::add );
			assertThat( ids ).containsExactlyInAnyOrder( 1L, 2L );
			ids.clear();
			execution.consume( session.createSelectionQuery( "from Holder h join fetch h.owner", Holder.class ),
					holder -> ids.add( holder.id ) );
			assertThat( ids ).containsExactlyInAnyOrder( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void criteriaFetch(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Owner.class );
			var owner = criteria.from( Owner.class );
			var children = (jakarta.persistence.criteria.Join<?, ?>) owner.fetch( "children" );
			criteria.select( owner );
			criteria.orderBy( builder.asc( children.get( "id" ) ) );
			assertRejected( session.createQuery( criteria ), execution, scope );
			criteria.orderBy( builder.asc( owner.get( "id" ) ) );
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createQuery( criteria ), result -> {
				assertChildren( result );
				ids.add( result.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void entityGraphFetch(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNodes( "children" );
			execution.consume( session.createSelectionQuery( "from Owner o where o.id = 1", Owner.class )
					.setEntityGraph( graph, GraphSemantic.FETCH ), CollectionFetchScrollValidationTest::assertChildren );
			execution.consume( session.createSelectionQuery( "from Owner o order by o.id", Owner.class )
					.setEntityGraph( graph, GraphSemantic.FETCH ), CollectionFetchScrollValidationTest::assertChildren );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void nestedCollectionFetch(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			String hql = "from Holder h join fetch h.owner o join fetch o.children c";
			assertRejected( session.createSelectionQuery( hql + " order by c.id", Holder.class ), execution, scope );
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( hql + " order by h.id, c.id", Holder.class ), holder -> {
				assertChildren( holder.owner );
				ids.add( holder.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void compositeIdentifierOrdering(Execution execution, SessionFactoryScope scope) {
		String hql = "from CompositeOwner o join fetch o.children c";
		for ( String order : List.of( "c.id", "c.id, o.id.first, o.id.second" ) ) {
			scope.inTransaction( session -> assertRejected(
					session.createSelectionQuery( hql + " order by " + order, CompositeOwner.class ), execution, scope ) );
		}
		for ( String order : List.of( "o.id", "o.id.second desc, o.id.first" ) ) {
			scope.inTransaction( session -> {
				List<Integer> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( hql + " order by " + order, CompositeOwner.class ), owner -> {
					assertThat( owner.children ).hasSize( 3 );
					ids.add( owner.id.second );
				} );
				assertThat( ids ).containsExactlyInAnyOrder( 1, 2 );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void ownerScalarProjectionIsSafe(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"select o, o.name " + FETCH + " order by o.id, c.id", Object[].class ), row -> {
				var owner = (Owner) row[0];
				assertChildren( owner );
				assertThat( row[1] ).isEqualTo( owner.name );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void constructorResultCannotGroupCollectionRows(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( OwnerResult.class );
			var owner = criteria.from( Owner.class );
			owner.fetch( "children" );
			criteria.select( builder.construct( OwnerResult.class, owner ) );
			criteria.orderBy( builder.asc( owner.get( "id" ) ) );
			var exception = assertThrows( IllegalQueryOperationException.class,
					() -> execution.consume( session.createQuery( criteria ), ignored -> {} ) );
			assertThat( exception ).hasMessageContaining( "no entity key for grouping rows" );
			assertThat( session.createQuery( criteria ).getResultList() )
					.allSatisfy( result -> assertChildren( result.owner ) );
		} );
	}

	public record OwnerResult(Owner owner) {
	}

	@Test
	void statelessSession(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			assertRejected( session.createSelectionQuery( FETCH + " order by c.id", Owner.class ), Execution.STREAM, scope );
			Execution.STREAM.consume( session.createSelectionQuery( FETCH + " order by o.id", Owner.class ),
					CollectionFetchScrollValidationTest::assertChildren );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void paginationAndUnpaginatedExecutionDoNotBypassCheck(boolean paginatedFirst, SessionFactoryScope scope) {
		for ( boolean paginated : new boolean[] { paginatedFirst, !paginatedFirst } ) {
			scope.inTransaction( session -> {
				var query = session.createSelectionQuery( FETCH + " order by c.id", Owner.class );
				if ( paginated ) {
					query.setMaxResults( 2 );
				}
				assertRejected( query, Execution.STREAM, scope );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void singleOwnerCanUseChildOrdering(Execution execution, SessionFactoryScope scope) {
		for ( String restriction : List.of( "o.id = 1", "1 = o.id", "o.id = :id", "o.id in (1)", "o.id in (:id)" ) ) {
			scope.inTransaction( session -> {
				var query = session.createSelectionQuery( FETCH + " where " + restriction + " order by c.id", Owner.class );
				if ( restriction.contains( ":id" ) ) {
					query.setParameter( "id", 1L );
				}
				List<Long> ids = new ArrayList<>();
				execution.consume( query, owner -> {
					assertChildren( owner );
					ids.add( owner.id );
				} );
				assertThat( ids ).containsExactly( 1L );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void compositeOwnerRestriction(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			String hql = "from CompositeOwner o join fetch o.children c where o.id.first = 1";
			assertRejected( session.createSelectionQuery( hql + " order by c.id", CompositeOwner.class ), execution, scope );
			List<OwnerId> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( hql + " and o.id.second = :id order by c.id", CompositeOwner.class )
					.setParameter( "id", 1 ), owner -> {
				assertThat( owner.children ).hasSize( 3 );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( new OwnerId( 1, 1 ) );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void collectionForeignKeyGroupsOwners(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( FETCH + " order by fk(c.owner), c.id", Owner.class ), owner -> {
				assertChildren( owner );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@Test
	void unrecognizedOrderingIsNotRejected(SessionFactoryScope scope) {
		for ( String order : List.of( "", " order by o.name", " order by abs(o.id)" ) ) {
			scope.inTransaction( session -> {
				// Acceptance is not a guarantee of grouping. Preserve existing behavior
				// when the validator cannot identify collection-first ordering.
				try ( var stream = session.createSelectionQuery( FETCH + order, Owner.class ).getResultStream() ) {
					assertThat( stream ).isNotNull();
				}
			} );
		}
	}

	private static void assertRejected(SelectionQuery<?> query, Execution execution, SessionFactoryScope scope) {
		var sql = scope.getCollectingStatementObserver();
		sql.clear();
		var exception = assertThrows( IllegalQueryOperationException.class,
				() -> execution.consume( query, ignored -> { throw new AssertionError("Delivered an unsafe result"); } ) );
		assertThat( exception ).hasMessageContaining( "can interleave rows for different owners" )
				.hasMessageContaining( "getResultList()" );
		assertThat( sql.getSqlQueries() ).isEmpty();
	}

	private static void assertChildren(Owner owner) {
		assertThat( owner.children ).extracting( child -> child.id )
				.containsExactlyInAnyOrder( owner.id, owner.id + 2, owner.id + 4 );
	}

	enum Execution {
		STREAM, FORWARD_ONLY, SCROLL_INSENSITIVE;

		<T> void consume(SelectionQuery<T> query, Consumer<T> consumer) {
			if ( this == STREAM ) {
				try ( var stream = query.getResultStream() ) {
					stream.forEach( consumer );
				}
			}
			else {
				try ( var scroll = query.scroll( this == FORWARD_ONLY ? ScrollMode.FORWARD_ONLY : ScrollMode.SCROLL_INSENSITIVE ) ) {
					while ( scroll.next() ) {
						consumer.accept( scroll.get() );
					}
				}
			}
		}
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id Long id;
		String name;
		@OneToMany(mappedBy = "owner") List<Child> children = new ArrayList<>();
	}

	@Entity(name = "Child")
	static class Child {
		@Id Long id;
		@ManyToOne Owner owner;
	}

	@Entity(name = "Holder")
	static class Holder {
		@Id Long id;
		@ManyToOne Owner owner;
	}

	@Embeddable
	record OwnerId(@Column(name = "tenant_id") int first, @Column(name = "local_id") int second) implements Serializable {
	}

	@Entity(name = "CompositeOwner")
	static class CompositeOwner {
		@EmbeddedId OwnerId id;
		@OneToMany(mappedBy = "owner") List<CompositeChild> children = new ArrayList<>();
	}

	@Entity(name = "CompositeChild")
	static class CompositeChild {
		@Id Long id;
		@ManyToOne CompositeOwner owner;
	}
}
