package org.hibernate.orm.test.stream;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.ColumnTransformer;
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
		CollectionFetchScrollValidationTest.ChildDetail.class,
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
				owner.code = "owner-" + id;
				owner.createdOn = LocalDate.of( 2020, 1, (int) id );
				owner.upperName = "same name";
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
					var detail = new ChildDetail();
					detail.id = childId;
					session.persist( detail );
					child.detail = detail;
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
		for ( String order : List.of( " order by c.id", " order by c.id, o.id", " order by o.name, c.id",
				" order by abs(c.id)", " order by c.id + 0",
				" where o.id > 0 order by c.id", " where o.id in (1, 2) order by c.id",
				" where o.name = 'same name' order by c.id", " join c.detail d order by d.id" ) ) {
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
		for ( String order : List.of( "c.id", "c.id, o.id.first, o.id.second", "o.id.first, c.id" ) ) {
			scope.inTransaction( session -> assertRejected(
					session.createSelectionQuery( hql + " order by " + order, CompositeOwner.class ), execution, scope ) );
		}
		for ( String order : List.of( "o.id", "o.id.second desc, o.id.first", "o.id.first" ) ) {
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
			assertThat( exception ).hasMessageContaining( "no entity key for grouping collection rows" );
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
		for ( String restriction : List.of( "o.id = 1", "1 = o.id", "o.id = :id", "o.id in (1)", "o.id in (:id)", "o.id in (1, 1)", "o.id = 1 or o.id = 1",
				"o.id = 1 and o.name = 'same name'", "o.id > 0 and o.id = 1" ) ) {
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

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void addIdentifierTieBreakers(Execution execution, SessionFactoryScope scope) {
		for ( String order : List.of( "", " order by o.name", " order by abs(o.id)" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( FETCH + order, Owner.class ), owner -> {
					assertChildren( owner );
					ids.add( owner.id );
				} );
				assertThat( ids ).containsExactly( 1L, 2L );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rejectVaryingTupleValues(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
				"select o, c.id " + FETCH + " order by o.id, c.id", Object[].class ), execution, scope ) );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void ownerFunctionsAndToOneProjectionsAreSafe(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"select h, upper(o.name), o.id from Holder h join fetch h.owner o join fetch o.children c order by h.id, c.id",
					Object[].class ), row -> {
				var owner = ((Holder) row[0]).owner;
				assertChildren( owner );
				assertThat( row[1] ).isEqualTo( "SAME NAME" );
				assertThat( row[2] ).isEqualTo( owner.id );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void naturalIdGroupsOwners(Execution execution, SessionFactoryScope scope) {
		for ( String suffix : List.of( " order by o.code, c.id", " where o.code = 'owner-1' order by c.id" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( FETCH + suffix, Owner.class ), owner -> {
					assertChildren( owner );
					ids.add( owner.id );
				} );
				assertThat( ids ).hasSize( suffix.contains( "where" ) ? 1 : 2 );
			} );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void listAndStreamDoNotShareOrderingChanges(boolean listFirst, SessionFactoryScope scope) {
		for ( boolean list : new boolean[] { listFirst, !listFirst } ) {
			scope.inTransaction( session -> {
				var sql = scope.getCollectingStatementObserver();
				sql.clear();
				var query = session.createSelectionQuery( FETCH, Owner.class );
				if ( list ) {
					assertThat( query.getResultList() ).hasSize( 2 );
					assertThat( sql.getSqlQueries().get( 0 ).toLowerCase() ).doesNotContain( "order by" );
				}
				else {
					Execution.STREAM.consume( query, CollectionFetchScrollValidationTest::assertChildren );
					assertThat( sql.getSqlQueries().get( 0 ).toLowerCase() ).contains( "order by" );
				}
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void mappingOrderDoesNotInterleaveOwners(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( "from Owner o join fetch o.orderedChildren", Owner.class ), owner -> {
				assertThat( owner.orderedChildren ).extracting( child -> child.id )
						.containsExactly( owner.id, owner.id + 2, owner.id + 4 );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void scalarConstructorBeforeOwnerIsSafe(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"select new java.lang.String(o.name), o " + FETCH, Object[].class ), row -> {
				var owner = (Owner) row[1];
				assertChildren( owner );
				assertThat( row[0] ).isEqualTo( owner.name );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void embeddableBeforeOwnerCannotSupplyEntityKey(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
				"select o.id, o from CompositeOwner o join fetch o.children c order by o.id", Object[].class ), execution, scope ) );
		scope.inTransaction( session -> {
			List<OwnerId> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"select o, o.id from CompositeOwner o join fetch o.children c", Object[].class ), row -> {
				var owner = (CompositeOwner) row[0];
				assertThat( owner.children ).hasSize( 3 );
				assertThat( row[1] ).isEqualTo( owner.id );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( new OwnerId( 1, 1 ), new OwnerId( 1, 2 ) );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void entityValuedOrderAndEquality(Execution execution, SessionFactoryScope scope) {
		for ( String order : List.of( "o", "o, c.id" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( FETCH + " order by " + order, Owner.class ), owner -> {
					assertChildren( owner );
					ids.add( owner.id );
				} );
				assertThat( ids ).containsExactly( 1L, 2L );
			} );
		}
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"from Holder h join fetch h.owner o join fetch o.children c order by h.owner", Holder.class ), holder -> {
				assertChildren( holder.owner );
				ids.add( holder.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( FETCH + " where o = :owner order by c.id", Owner.class )
					.setParameter( "owner", session.find( Owner.class, 1L ) ), owner -> {
				assertChildren( owner );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void ownerExpressionsAreSafe(Execution execution, SessionFactoryScope scope) {
		for ( String expression : List.of(
				"case when o.name = 'x' then 0 else 1 end",
				"case o.name when 'x' then 0 else 1 end",
				"case when o.id in (1, 2) and o.name like 'same%' then length(o.name) end",
				"cast(o.id as String)", "left(o.name, 1)", "right(o.name, 1)",
				"extract(year from o.createdOn)", "year(o.createdOn)", "size(o.children)" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery(
						"select o, " + expression + " " + FETCH + " order by " + expression, Object[].class ), row -> {
					var owner = (Owner) row[0];
					assertChildren( owner );
					assertThat( row[1] ).isNotNull();
					if ( expression.equals( "size(o.children)" ) ) {
						assertThat( row[1] ).isEqualTo( 3 );
					}
					ids.add( owner.id );
				} );
				assertThat( ids ).containsExactly( 1L, 2L );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void expressionsMustBeOwnerDependent(Execution execution, SessionFactoryScope scope) {
		for ( String expression : List.of(
				"case when c.id = 1 then 0 else 1 end",
				"case o.id when 1 then c.id else 0 end",
				"case when o.id = 1 then 0 else c.id end", "cast(c.id as String)",
				"left(cast(c.id as String), 1)" ) ) {
			scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
					FETCH + " order by " + expression, Owner.class ), execution, scope ) );
			scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
					"select o, " + expression + " " + FETCH + " order by o.id", Object[].class ), execution, scope ) );
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( FETCH + " order by o.id, " + expression, Owner.class ), owner -> {
					assertChildren( owner );
					ids.add( owner.id );
				} );
				assertThat( ids ).containsExactly( 1L, 2L );
			} );
		}
	}

	@Test
	void rejectionIdentifiesItemAndReason(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			assertThat( assertThrows( IllegalQueryOperationException.class, () ->
					session.createSelectionQuery( FETCH + " order by o.name, c.id", Owner.class ).getResultStream() ) )
					.hasMessageContaining( "ORDER BY item 2 'c.id' may vary within an owner" );
			assertThat( assertThrows( IllegalQueryOperationException.class, () -> session.createSelectionQuery(
					"select o, c.id " + FETCH + " order by o.id", Object[].class ).getResultStream() ) )
					.hasMessageContaining( "projection item 2 'c.id' may vary within an owner" );
			for ( String expression : List.of( "function('unclassified_function', o.id)", "rand()", "o.nameLength", "o.upperName",
					"(select max(c2.id) from Child c2 where c2.owner = o)" ) ) {
				assertThat( assertThrows( IllegalQueryOperationException.class, () -> session.createSelectionQuery(
						FETCH + " order by " + expression, Owner.class ).getResultStream() ) )
						.hasMessageContaining( "ORDER BY item 1" ).hasMessageContaining( "cannot be verified" );
				assertThat( assertThrows( IllegalQueryOperationException.class, () -> session.createSelectionQuery(
						"select o, " + expression + " " + FETCH, Object[].class ).getResultStream() ) )
						.hasMessageContaining( "projection item 2" ).hasMessageContaining( "cannot be verified" );
			}
			assertThat( sql.getSqlQueries() ).isEmpty();
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void mappingOrderSurvivesPaginationRewrite(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"from Owner o join fetch o.orderedChildren order by o.name", Owner.class ).setMaxResults( 1 ), owner -> {
				assertThat( owner.orderedChildren ).extracting( child -> child.id )
						.containsExactly( owner.id, owner.id + 2, owner.id + 4 );
				ids.add( owner.id );
			} );
			assertThat( ids ).hasSize( 1 );
		} );
	}

	private void addNullOwners(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 3; id <= 4; id++ ) {
				var holder = new Holder();
				holder.id = id;
				session.persist( holder );
			}
		} );
	}

	private static String nullableOwnerQuery(String nullOrder) {
		return "select o from Holder h left join h.owner o left join fetch o.children c order by o.id nulls " + nullOrder;
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void nullableSelectedOwner(Execution execution, SessionFactoryScope scope) {
		addNullOwners( scope );
		for ( String nullOrder : List.of( "first", "last" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( nullableOwnerQuery( nullOrder ), Owner.class ), owner -> {
					if ( owner != null ) {
						assertChildren( owner );
					}
					ids.add( owner == null ? null : owner.id );
				} );
				assertThat( ids ).containsExactlyElementsOf( nullOrder.equals( "first" )
						? Arrays.asList( null, 1L, 2L ) : Arrays.asList( 1L, 2L, null ) );
			} );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "first", "last" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsBackwardsScrollableResultSets.class)
	void nullableOwnerBackwardScroll(String nullOrder, SessionFactoryScope scope) {
		addNullOwners( scope );
		scope.inTransaction( session -> {
			var expected = nullOrder.equals( "first" )
					? Arrays.asList( null, 1L, 2L ) : Arrays.asList( 1L, 2L, null );
			try ( var rows = session.createSelectionQuery( nullableOwnerQuery( nullOrder ), Owner.class )
					.scroll( ScrollMode.SCROLL_INSENSITIVE ) ) {
				for ( Long id : expected ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get() == null ? null : rows.get().id ).isEqualTo( id );
				}
				assertThat( rows.next() ).isFalse();
				for ( int i = expected.size() - 1; i >= 0; i-- ) {
					assertThat( rows.previous() ).isTrue();
					var owner = rows.get();
					assertThat( owner == null ? null : owner.id ).isEqualTo( expected.get( i ) );
					if ( owner != null ) {
						assertChildren( owner );
					}
				}
				assertThat( rows.previous() ).isFalse();
				assertThat( rows.next() ).isTrue();
				assertThat( rows.get() == null ? null : rows.get().id ).isEqualTo( expected.get( 0 ) );
			}
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void ownerBooleanProjectionsAndOrdering(Execution execution, SessionFactoryScope scope) {
		for ( String expression : List.of( "o.id > 0", "o.name is null", "o.id in (1, 2)",
				"o.id between 1 and 2", "o.name like 'same%'", "not (o.id = 3 or o.id = 4)" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery(
						"select o, " + expression + " as flag " + FETCH + " order by flag", Object[].class ), row -> {
					var owner = (Owner) row[0];
					assertChildren( owner );
					assertThat( row[1] ).isEqualTo( !expression.equals( "o.name is null" ) );
					ids.add( owner.id );
				} );
				assertThat( ids ).containsExactly( 1L, 2L );
			} );
		}
		for ( String expression : List.of( "c.id > 2", "c.id is null", "o.id = 1 or c.id > 2" ) ) {
			scope.inTransaction( session -> {
				assertRejected( session.createSelectionQuery( "select o, " + expression + " " + FETCH, Object[].class ), execution, scope );
			} );
		}
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Owner.class );
			var owner = criteria.from( Owner.class );
			var children = (jakarta.persistence.criteria.Join<?, ?>) owner.fetch( "children" );
			criteria.select( owner ).orderBy( builder.asc( builder.greaterThan( children.get( "id" ), 2L ) ) );
			assertRejected( session.createQuery( criteria ), execution, scope );
			criteria.orderBy( builder.asc( builder.greaterThan( owner.get( "id" ), 0L ) ) );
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
	void repeatedParameterFixesTheOwnerAcrossBindings(Execution execution, SessionFactoryScope scope) {
		for ( String restriction : List.of( "o.id = :id or o.id = :id", "o.id in (:id, :id)",
				"o.id = ?1 or o.id = ?1", "o.id in (?1, ?1)" ) ) {
			for ( long id = 1; id <= 2; id++ ) {
				final long expected = id;
				scope.inTransaction( session -> {
					var query = session.createSelectionQuery( FETCH + " where " + restriction + " order by c.id", Owner.class );
					if ( restriction.contains( ":id" ) ) {
						query.setParameter( "id", expected );
					}
					else {
						query.setParameter( 1, expected );
					}
					List<Long> ids = new ArrayList<>();
					execution.consume( query, owner -> {
						assertChildren( owner );
						ids.add( owner.id );
					} );
					assertThat( ids ).containsExactly( expected );
				} );
			}
		}
		scope.inTransaction( session -> {
			List<OwnerId> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( "from CompositeOwner o join fetch o.children c "
					+ "where o.id = :id or o.id = :id order by c.id", CompositeOwner.class )
					.setParameter( "id", new OwnerId( 1, 2 ) ), owner -> {
				assertThat( owner.children ).hasSize( 3 );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( new OwnerId( 1, 2 ) );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void repeatedCriteriaParameter(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Owner.class );
			var owner = criteria.from( Owner.class );
			var children = (jakarta.persistence.criteria.Join<?, ?>) owner.fetch( "children" );
			var parameter = builder.parameter( Long.class, "id" );
			criteria.select( owner ).where( builder.or( builder.equal( owner.get( "id" ), parameter ),
					builder.equal( owner.get( "id" ), parameter ) ) ).orderBy( builder.asc( children.get( "id" ) ) );
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createQuery( criteria ).setParameter( parameter, 2L ), result -> {
				assertChildren( result );
				ids.add( result.id );
			} );
			assertThat( ids ).containsExactly( 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void distinctAndExpandedParametersDoNotFixTheOwner(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( String restriction : List.of( "o.id = :a or o.id = :b", "o.id in (:a, :b)" ) ) {
				// Equal current bindings do not prove safety for subsequent executions.
				assertRejected( session.createSelectionQuery( FETCH + " where " + restriction + " order by c.id", Owner.class )
						.setParameter( "a", 1L ).setParameter( "b", 1L ), execution, scope );
			}
		} );
		for ( String restriction : List.of( "o.id in (:ids)", "o.id in (:ids) or o.id in (:ids)" ) ) {
			for ( var bindings : List.of( List.of( 1L ), List.of( 1L, 2L ), List.of( 2L ) ) ) {
				scope.inTransaction( session -> {
					var query = session.createSelectionQuery( FETCH + " where " + restriction + " order by c.id", Owner.class )
							.setParameterList( "ids", bindings );
					if ( bindings.size() > 1 ) {
						assertRejected( query, execution, scope );
					}
					else {
						List<Long> ids = new ArrayList<>();
						execution.consume( query, owner -> {
							assertChildren( owner );
							ids.add( owner.id );
						} );
						assertThat( ids ).containsExactlyElementsOf( bindings );
					}
				} );
			}
		}
	}

	@Test
	void streamDoesNotInitializeLaterOwners(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var second = session.getReference( Owner.class, 2L );
			try ( var stream = session.createSelectionQuery( FETCH, Owner.class ).getResultStream() ) {
				var first = stream.iterator().next();
				assertThat( first.id ).isEqualTo( 1L );
				assertChildren( first );
				assertThat( Hibernate.isInitialized( second ) ).isFalse();
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "union", "union all", "intersect", "intersect all", "except", "except all" })
	void rejectSetOperationsWithCollectionFetches(String operator, SessionFactoryScope scope) {
		for ( Execution execution : Execution.values() ) {
			scope.inTransaction( session -> {
				var query = session.createSelectionQuery( FETCH + " " + operator + " " + FETCH + " order by o.id", Owner.class );
				assertSetOperationRejected( query, execution, scope );
				assertSetOperationRejected( query.setMaxResults( 1 ), execution, scope );
			} );
		}
	}

	private static void assertSetOperationRejected(SelectionQuery<?> query, Execution execution, SessionFactoryScope scope) {
		var exception = assertRejected( query, execution, scope );
		assertThat( exception )
				.hasMessageContaining( "Cannot stream or scroll a query combining set operations with collection fetches" )
				.hasMessageContaining( "Use getResultList(), or fetch the collections separately" );
		assertThat( exception.getMessage() ).doesNotContain( "Order by the complete owner identifier" );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rejectCriteriaSetOperationsWithCollectionFetches(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var first = builder.createQuery( Owner.class );
			var firstOwner = first.from( Owner.class );
			firstOwner.fetch( "children" );
			first.select( firstOwner );
			var second = builder.createQuery( Owner.class );
			var secondOwner = second.from( Owner.class );
			secondOwner.fetch( "children" );
			second.select( secondOwner );
			var union = builder.unionAll( first, second );
			assertSetOperationRejected( session.createQuery( union ), execution, scope );
			assertSetOperationRejected( session.createQuery( builder.unionAll( union, first ) ), execution, scope );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rejectSetOperationCollectionGraph(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNodes( "children" );
			assertSetOperationRejected( session.createSelectionQuery(
					"from Owner o where o.id = 1 union all from Owner o where o.id = 2", Owner.class )
					.setEntityGraph( graph, GraphSemantic.FETCH ), execution, scope );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void setOperationsStillSupportListsAndOrdinaryStreaming(Execution execution, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			String branches = FETCH + " where c.id <= 3 union all " + FETCH + " where c.id > 3";
			var query = session.createSelectionQuery( branches, Owner.class );
			assertSetOperationRejected( query, execution, scope );
			assertThat( query.getResultList() ).hasSize( 2 ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
		} );
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"from Owner o where o.id = 1 union all from Owner o where o.id = 2 order by o.id", Owner.class ), owner -> {
				assertThat( Hibernate.isInitialized( owner.children ) ).isFalse();
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	private static final String RIGHT_FETCH = "from Holder h right join h.owner o "
			+ "left join fetch h.owner p left join fetch p.children c";

	private void addOwnersWithoutHolders(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 3; id <= 4; id++ ) {
				var owner = new Owner();
				owner.id = id;
				owner.name = id == 3 ? "a-orphan" : "z-orphan";
				owner.code = "owner-" + id;
				session.persist( owner );
				var child = new Child();
				child.id = id + 10;
				child.owner = owner;
				session.persist( child );
			}
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rightJoinProjectionMustBeConstantForNullOwner(Execution execution, SessionFactoryScope scope) {
		addOwnersWithoutHolders( scope );
		String hql = "select h, o.name " + RIGHT_FETCH + " order by h.id nulls first, o.id";
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( hql, Object[].class ).getResultList().stream()
					.map( row -> (row[0] == null ? "null" : ((Holder) row[0]).id) + ":" + row[1] ).distinct().toList() )
					.containsExactly( "null:a-orphan", "null:z-orphan", "1:same name", "2:same name" );
		} );
		scope.inTransaction( session -> {
			assertThat( assertRejected( session.createSelectionQuery( hql, Object[].class ), execution, scope ) )
					.hasMessageContaining( "projection item 2 'o.name' may vary within an owner" );
			assertRejected( session.createSelectionQuery( "select h, o " + RIGHT_FETCH, Object[].class ), execution, scope );
			assertThat( assertRejected( session.createSelectionQuery(
					"select h " + RIGHT_FETCH + " order by o.name, h.id", Holder.class ), execution, scope ) )
					.hasMessageContaining( "ORDER BY item 1 'o.name' may vary within an owner" );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void safeRightJoinProjectionsRemainSupported(Execution execution, SessionFactoryScope scope) {
		addOwnersWithoutHolders( scope );
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"select h " + RIGHT_FETCH + " order by h.id nulls first, o.id", Holder.class ), holder -> {
				if ( holder != null ) {
					assertChildren( holder.owner );
				}
				ids.add( holder == null ? null : holder.id );
			} );
			assertThat( ids ).containsExactly( null, 1L, 2L );
		} );
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery(
					"select h, p.name " + RIGHT_FETCH + " order by h.id nulls first", Object[].class ), row -> {
				var holder = (Holder) row[0];
				assertThat( row[1] ).isEqualTo( holder == null ? null : "same name" );
				if ( holder != null ) {
					assertChildren( holder.owner );
				}
				ids.add( holder == null ? null : holder.id );
			} );
			assertThat( ids ).containsExactly( null, 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rightJoinWithNullOwnersExcludedIsSafe(Execution execution, SessionFactoryScope scope) {
		addOwnersWithoutHolders( scope );
		for ( String predicate : List.of( "h.id is not null", "h is not null", "not h.id is null", "h.id > 0",
				"h.id between 1 and 2", "h.id in (1, 2)", "h.id = 1 or h.id = 2",
				"h.id is not null and o.name like 'same%'", "h.id is not null or h.id > 0" ) ) {
			scope.inTransaction( session -> {
				List<Long> ids = new ArrayList<>();
				execution.consume( session.createSelectionQuery( "select h, o.name " + RIGHT_FETCH + " where " + predicate
						+ " order by o.name, h.id", Object[].class ), row -> {
					var holder = (Holder) row[0];
					assertChildren( holder.owner );
					assertThat( row[1] ).isEqualTo( "same name" );
					ids.add( holder.id );
				} );
				assertThat( ids ).containsExactly( 1L, 2L );
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void predicatesAllowingNullOwnersDoNotProveRightJoinSafe(Execution execution, SessionFactoryScope scope) {
		addOwnersWithoutHolders( scope );
		for ( String predicate : List.of( "h.id is null", "not h.id is not null",
				"h.id is not null or o.name like '%orphan'", "coalesce(h.id, 1) > 0",
				"h.id is not distinct from null", "h.id is distinct from 0" ) ) {
			scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
					"select h, o.name " + RIGHT_FETCH + " where " + predicate, Object[].class ), execution, scope ) );
		}
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void onlyLaterInnerJoinsEliminateUnmatchedRightRows(Execution execution, SessionFactoryScope scope) {
		addOwnersWithoutHolders( scope );
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( "select h, o.name "
					+ RIGHT_FETCH.replace( "left join fetch h.owner", "join fetch h.owner" ) + " order by h.id", Object[].class ), row -> {
				var holder = (Holder) row[0];
				assertChildren( holder.owner );
				assertThat( row[1] ).isEqualTo( "same name" );
				ids.add( holder.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
		scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
				"select h, o.name from Holder h join fetch h.owner p left join fetch p.children c right join h.owner o",
				Object[].class ), execution, scope ) );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void criteriaRightJoin(Execution execution, SessionFactoryScope scope) {
		addOwnersWithoutHolders( scope );
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Object[].class );
			var holder = criteria.from( Holder.class );
			var owner = holder.join( "owner", jakarta.persistence.criteria.JoinType.RIGHT );
			holder.fetch( "owner", jakarta.persistence.criteria.JoinType.LEFT )
					.fetch( "children", jakarta.persistence.criteria.JoinType.LEFT );
			criteria.multiselect( holder, owner.get( "name" ) ).orderBy( builder.asc( holder.get( "id" ) ) );
			assertRejected( session.createQuery( criteria ), execution, scope );
			criteria.where( builder.isNotNull( holder.get( "id" ) ) );
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createQuery( criteria ), row -> {
				var result = (Holder) row[0];
				assertChildren( result.owner );
				ids.add( result.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = Execution.class, names = { "STREAM", "FORWARD_ONLY" })
	void rightCollectionJoinForeignKeyMustBeConstant(Execution execution, SessionFactoryScope scope) {
		String hql = "select o, c.owner.id from Owner o right join o.children c on o.id = 0 left join fetch o.children p";
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( hql, Object[].class ).getResultList().stream()
					.map( row -> row[1] ).distinct().toList() ).containsExactlyInAnyOrder( 1L, 2L );
		} );
		scope.inTransaction( session -> assertRejected(
				session.createSelectionQuery( hql, Object[].class ), execution, scope ) );
		scope.inTransaction( session -> {
			List<Long> ids = new ArrayList<>();
			execution.consume( session.createSelectionQuery( hql.replace( "o.id = 0", "o.id > 0" )
					+ " where o.id is not null order by o.id", Object[].class ), row -> {
				var owner = (Owner) row[0];
				assertChildren( owner );
				assertThat( row[1] ).isEqualTo( owner.id );
				ids.add( owner.id );
			} );
			assertThat( ids ).containsExactly( 1L, 2L );
		} );
	}

	@Test
	void fullJoinDoesNotMakeOtherValuesConstant(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertRejected( session.createSelectionQuery(
				"select h, o.name " + RIGHT_FETCH.replace( "right join", "full join" ), Object[].class ), Execution.STREAM, scope ) );
	}

	private static IllegalQueryOperationException assertRejected(SelectionQuery<?> query, Execution execution, SessionFactoryScope scope) {
		var sql = scope.getCollectingStatementObserver();
		sql.clear();
		var exception = assertThrows( IllegalQueryOperationException.class,
				() -> execution.consume( query, ignored -> { throw new AssertionError("Delivered an unsafe result"); } ) );
		assertThat( exception ).hasMessageContaining( "Cannot stream or scroll" )
				.hasMessageContaining( "getResultList()" );
		assertThat( sql.getSqlQueries() ).isEmpty();
		return exception;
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
		LocalDate createdOn;
		@Formula("length(name)") int nameLength;
		@Column(name = "transformed_name")
		@ColumnTransformer(read = "upper(transformed_name)") String upperName;
		@NaturalId @Column(nullable = false) String code;
		@OneToMany(mappedBy = "owner") Set<Child> children = new HashSet<>();
		@OneToMany(mappedBy = "owner") @OrderBy("id") List<Child> orderedChildren;
	}

	@Entity(name = "Child")
	static class Child {
		@Id Long id;
		@ManyToOne Owner owner;
		@ManyToOne ChildDetail detail;
	}

	@Entity(name = "ChildDetail")
	static class ChildDetail {
		@Id Long id;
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
