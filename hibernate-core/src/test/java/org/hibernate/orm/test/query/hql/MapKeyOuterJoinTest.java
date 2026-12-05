package org.hibernate.orm.test.query.hql;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.FilterJoinTable;
import org.hibernate.annotations.ParamDef;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.SoftDelete;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.orm.test.sql.ast.SqlAstHelper;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DomainModel(annotatedClasses = {
		MapKeyOuterJoinTest.Warehouse.class,
		MapKeyOuterJoinTest.StockItem.class,
		MapKeyOuterJoinTest.Product.class,
		MapKeyOuterJoinTest.RestrictedItem.class,
		MapKeyOuterJoinTest.NonNullableKeyItem.class,
		MapKeyOuterJoinTest.BasicItem.class
})
@SessionFactory
@JiraKey("HHH-21308")
class MapKeyOuterJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// Warehouse 1 stocks a Keyboard; warehouse 2 is empty. Monitor is unused by the entity-valued maps.
			final var keyboard = new Product( 1, "Keyboard" );
			final var monitor = new Product( 2, "Monitor" );
			final var stock = new StockItem();
			stock.id = 1;
			stock.quantity = 10;
			stock.product = keyboard;
			final var warehouse = new Warehouse();
			warehouse.id = 1;
			warehouse.stockQuantities.put( keyboard, 10 );
			warehouse.stockItems.put( keyboard, stock );
			warehouse.allocatedItems.put( keyboard, stock );
			warehouse.sharedItems.put( keyboard, stock );
			warehouse.derivedItems.put( keyboard, stock );
			warehouse.derivedStockItems.put( keyboard, stock );
			warehouse.stockDetails.put( keyboard, new StockDetails( "visible", 10 ) );
			warehouse.stockDetails.put( monitor, new StockDetails( "hidden", 0 ) );
			session.persist( keyboard );
			session.persist( monitor );
			session.persist( stock );
			session.persist( warehouse );

			final var emptyWarehouse = new Warehouse();
			emptyWarehouse.id = 2;
			session.persist( emptyWarehouse );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(strings = { "stockItems", "allocatedItems", "sharedItems", "derivedItems" })
	void rightJoinPreservesUnassociatedValue(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertOuterJoinPreservesUnassociatedValue( "right", collectionAttribute, scope );
	}

	@ParameterizedTest
	@ValueSource(strings = { "stockItems", "allocatedItems", "sharedItems", "derivedItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinPreservesUnassociatedValue(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertOuterJoinPreservesUnassociatedValue( "full", collectionAttribute, scope );
	}

	private void assertOuterJoinPreservesUnassociatedValue(
			String joinType,
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			final String hql = "select s.id from Warehouse w " + joinType
					+ " join w." + collectionAttribute
					+ " s where w.id is null and s.id is not null";
			assertThat( session.createQuery( hql, Integer.class ).getResultList() )
					.containsExactly( 3 );
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"left, sharedItems", "right, sharedItems",
			"left, derivedItems", "right, derivedItems"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void entityGraphDoesNotReuseRestrictedOuterJoin(
			String joinType,
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			final var stock = new StockItem();
			stock.id = 2;
			stock.quantity = 20;
			stock.product = session.getReference( Product.class, 2 );
			session.persist( stock );
			final var warehouse = session.find( Warehouse.class, 1 );
			warehouse.sharedItems.put( stock.product, stock );
			warehouse.derivedItems.put( stock.product, stock );
		} );
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Warehouse.class );
			graph.addAttributeNode( collectionAttribute );
			final var warehouses = session.createQuery(
					"select w from Warehouse w " + joinType + " join w." + collectionAttribute
							+ " s on s.quantity = :quantity",
					Warehouse.class
			)
					.setParameter( "quantity", 10 )
					.setEntityGraph( graph, GraphSemantic.FETCH )
					.getResultList();
			assertThat( warehouses ).filteredOn( warehouse -> warehouse != null )
					.extracting( warehouse -> warehouse.id )
					.containsExactlyInAnyOrderElementsOf( joinType.equals( "left" ) ? List.of( 1, 2 ) : List.of( 1 ) );
			assertThat( warehouses ).filteredOn( warehouse -> warehouse == null )
					.hasSize( joinType.equals( "right" ) ? 1 : 0 );
			for ( var warehouse : warehouses ) {
				if ( warehouse != null ) {
					final var items = collectionAttribute.equals( "sharedItems" )
							? warehouse.sharedItems : warehouse.derivedItems;
					assertThat( Hibernate.isInitialized( items ) ).isTrue();
					assertThat( items.values() ).extracting( item -> item.id )
							.containsExactlyInAnyOrderElementsOf( warehouse.id == 1 ? List.of( 1, 2 ) : List.of() );
				}
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "sharedItems", "derivedItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinDoesNotRestoreMembershipOfOwnerExcludedByEarlierJoin(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		// The right join must not restore membership excluded by the preceding inner join.
		shareValueWithSecondWarehouse( scope );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id, key(s).id from Warehouse w "
								+ "join Product p on p.id = w.id and w.id = 1 right join w." + collectionAttribute + " s",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactly( tuple( 1, 1, 1 ) ) );
	}

	@ParameterizedTest
	@CsvSource({
			"sharedItems, 0", "sharedItems, 1", "sharedItems, 2",
			"derivedItems, 0", "derivedItems, 1", "derivedItems, 2"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesEachMatchingOwnerOfSharedValue(
			String collectionAttribute,
			int maximumOwnerId,
			SessionFactoryScope scope
	) {
		shareValueWithSecondWarehouse( scope );
		addUnassociatedValue( scope );
		final var expectedMatches = new ArrayList<Tuple>();
		for ( var ownerId = 1; ownerId <= maximumOwnerId; ownerId++ ) {
			expectedMatches.add( tuple( ownerId, 1, 1, "Keyboard" ) );
		}
		final boolean derivedKey = collectionAttribute.equals( "derivedItems" );
		final var expectedRowsWithOnPredicate = new ArrayList<>( expectedMatches );
		if ( expectedMatches.isEmpty() ) {
			expectedRowsWithOnPredicate.add( tuple( null, 1, derivedKey ? 1 : null, derivedKey ? "Keyboard" : null ) );
		}
		expectedRowsWithOnPredicate.add( tuple( null, 3, derivedKey ? 1 : null, derivedKey ? "Keyboard" : null ) );

		scope.inTransaction( session -> {
			final var hql = "select w.id, s.id, key(s).id, key(s).name from Warehouse w right join w."
					+ collectionAttribute + " s";
			assertThat( session.createQuery(
					hql + " on w.id <= :maximumOwnerId",
					Object[].class
			).setParameter( "maximumOwnerId", maximumOwnerId ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
					.containsExactlyInAnyOrderElementsOf( expectedRowsWithOnPredicate );
			assertThat( session.createQuery(
					hql + " where w.id <= :maximumOwnerId",
					Object[].class
			).setParameter( "maximumOwnerId", maximumOwnerId ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
					.containsExactlyInAnyOrderElementsOf( expectedMatches );
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"inner, stockQuantities, s", "left, stockQuantities, s",
			"inner, stockItems, s.quantity", "left, stockItems, s.quantity",
			"inner, allocatedItems, s.quantity", "left, allocatedItems, s.quantity",
			"inner, sharedItems, s.quantity",
			"inner, derivedItems, s.quantity", "left, derivedItems, s.quantity",
			"inner, derivedStockItems, s.quantity", "left, derivedStockItems, s.quantity"
	})
	void innerAndLeftJoinsDoNotPreserveUnassociatedValues(
			String joinType,
			String collectionAttribute,
			String valueExpression,
			SessionFactoryScope scope
	) {
		assertInnerOrLeftJoinDoesNotPreserveUnassociatedValues( joinType, collectionAttribute, valueExpression, scope );
	}

	@Test
	@RequiresDialectFeature(
			feature = DialectFeatureChecks.SupportsNestedJoinGroups.class,
			comment = "Soft-deleted map membership is rendered using a nested join group"
	)
	void leftJoinSoftDeletedMapDoesNotPreserveUnassociatedValues(SessionFactoryScope scope) {
		assertInnerOrLeftJoinDoesNotPreserveUnassociatedValues( "left", "sharedItems", "s.quantity", scope );
	}

	private void assertInnerOrLeftJoinDoesNotPreserveUnassociatedValues(
			String joinType,
			String collectionAttribute,
			String valueExpression,
			SessionFactoryScope scope
	) {
		// Unlike RIGHT/FULL joins, INNER/LEFT joins must not return unassociated values.
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			final var from = " from Warehouse w " + joinType + " join w." + collectionAttribute + " s";
			final var rows = session.createQuery(
					"select w.id, " + valueExpression + ", key(s).name" + from,
					Object[].class
			).getResultList();
			final var expected = new ArrayList<>( List.of( tuple( 1, 10, "Keyboard" ) ) );
			if ( joinType.equals( "left" ) ) {
				expected.add( tuple( 2, null, null ) );
			}
			assertThat( rows ).extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrderElementsOf( expected );
			assertThat( session.createQuery(
					"select count(*)" + from,
					Long.class
			).getSingleResult() ).isEqualTo( (long) expected.size() );
		} );
	}

	@Test
	@RequiresDialectFeature(
			feature = DialectFeatureChecks.SupportsNestedJoinGroups.class,
			comment = "Restricting the preserved collection operand requires a nested join group"
	)
	void rightJoinEmbeddableValuesHonorsCollectionRestriction(SessionFactoryScope scope) {
		assertEmbeddableValueCollectionRestriction( "right", scope );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinEmbeddableValuesHonorsCollectionRestriction(SessionFactoryScope scope) {
		assertEmbeddableValueCollectionRestriction( "full", scope );
	}

	private void assertEmbeddableValueCollectionRestriction(String joinType, SessionFactoryScope scope) {
		final var expectedRows = new ArrayList<>( List.of( tuple( 1, "visible" ) ) );
		if ( joinType.equals( "full" ) ) {
			expectedRows.add( tuple( 2, null ) );
		}
		scope.inTransaction( session -> {
			final var from = " from Warehouse w " + joinType + " join w.stockDetails d";
			assertThat( session.createQuery(
					"select w.id, d.description" + from,
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1] )
					.containsExactlyInAnyOrderElementsOf( expectedRows );
			if ( joinType.equals( "right" ) ) {
				assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
						.isEqualTo( (long) expectedRows.size() );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(
			feature = DialectFeatureChecks.SupportsNestedJoinGroups.class,
			comment = "The entity-key join is nested in the preserved collection operand"
	)
	void rightJoinElementCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var from = " from Warehouse w right join w.stockQuantities s";
			assertThat( session.createQuery(
					"select w.id, s, key(s).name" + from,
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 1, 10, "Keyboard" ) );
			assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
					.isEqualTo( 1L );
			assertThat( session.createQuery( "select s" + from, Integer.class ).getResultList() )
					.containsExactly( 10 );
			assertThat( session.createQuery( "select key(s).id" + from, Integer.class ).getResultList() )
					.containsExactly( 1 );
			assertThat( session.createQuery( "select key(s).name" + from, String.class ).getResultList() )
					.containsExactly( "Keyboard" );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinElementCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var from = " from Warehouse w full join w.stockQuantities s";
			assertThat( session.createQuery(
					"select w.id, s, key(s).name" + from,
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1, 10, "Keyboard" ), tuple( 2, null, null ) );
			assertThat( session.createQuery( "select s" + from, Integer.class ).getResultList() )
					.containsExactlyInAnyOrder( 10, null );
			assertThat( session.createQuery( "select key(s).id" + from, Integer.class ).getResultList() )
					.containsExactlyInAnyOrder( 1, null );
			assertThat( session.createQuery( "select key(s).name" + from, String.class ).getResultList() )
					.containsExactlyInAnyOrder( "Keyboard", null );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesEntriesWhenOnPredicateDoesNotMatch(SessionFactoryScope scope) {
		// A false ON predicate nulls the owner, not the map entry.
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id, s.quantity, key(s).name from Warehouse w right join w.stockItems s"
							+ " on key(s).name = 'Monitor'",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( null, 10, "Keyboard" ) );
		} );
	}

	@Test
	void rightJoinPreservesEntryWithNullJoinColumnKey(SessionFactoryScope scope) {
		// A null map key must not hide an item that still belongs to the warehouse.
		clearStockItemKey( scope );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.quantity, key(s).name from Warehouse w right join w.stockItems s",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactly( tuple( 1, 10, null ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesNullKeyEntryWhenOnPredicateDoesNotMatch(SessionFactoryScope scope) {
		clearStockItemKey( scope );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.quantity, key(s).name from Warehouse w right join w.stockItems s"
								+ " on key(s).name = 'Monitor'",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactly( tuple( null, 10, null ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinPreservesUnmatchedOwnersAndEntries(SessionFactoryScope scope) {
		// A false ON predicate returns each owner and the unmatched entry once.
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.quantity, key(s).name from Warehouse w full join w.stockItems s"
								+ " on key(s).name = 'Monitor'",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrder(
								tuple( 1, null, null ), tuple( 2, null, null ), tuple( null, 10, "Keyboard" ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinPreservesEntryWithNullJoinColumnKey(SessionFactoryScope scope) {
		// The null-key entry survives both a matching and a nonmatching owner predicate.
		clearStockItemKey( scope );
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.quantity, key(s).name from Warehouse w full join w.stockItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, 10, null ), tuple( 2, null, null ) );
			assertThat( session.createQuery(
					hql + " on key(s).name = 'Monitor'",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, null, null ), tuple( 2, null, null ),
							tuple( null, 10, null )
					);
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"stockItems, false", "stockItems, true",
			"allocatedItems, false", "allocatedItems, true",
			"sharedItems, false", "sharedItems, true",
			"derivedItems, false", "derivedItems, true",
			"derivedStockItems, false", "derivedStockItems, true"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinIsIndependentOfKeyProjection(
			String collectionAttribute,
			boolean keyFilterEnabled,
			SessionFactoryScope scope
	) {
		assertProjectionConsistency( "right", collectionAttribute, keyFilterEnabled, scope );
	}

	@ParameterizedTest
	@CsvSource({
			"stockItems, false", "stockItems, true",
			"allocatedItems, false", "allocatedItems, true",
			"sharedItems, false", "sharedItems, true",
			"derivedItems, false", "derivedItems, true",
			"derivedStockItems, false", "derivedStockItems, true"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void fullJoinIsIndependentOfKeyProjection(
			String collectionAttribute,
			boolean keyFilterEnabled,
			SessionFactoryScope scope
	) {
		assertProjectionConsistency( "full", collectionAttribute, keyFilterEnabled, scope );
	}

	private void assertProjectionConsistency(
			String joinType,
			String collectionAttribute,
			boolean keyFilterEnabled,
			SessionFactoryScope scope
	) {
		addItemWithNullDerivedKey( scope );
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			if ( keyFilterEnabled ) {
				session.enableFilter( "products" ).setParameter( "excluded", 2 );
			}
			final var from = " from Warehouse w " + joinType + " join w." + collectionAttribute + " s";
			final boolean derivedKey = collectionAttribute.startsWith( "derived" );
			// Stored keys belong to a membership; derived keys belong to the value itself.
			final var expected = new ArrayList<>( List.of(
					new ExpectedRow( 1, 1, 1, "Keyboard" ),
					new ExpectedRow( derivedKey ? 1 : null, 2, null, null ),
					new ExpectedRow( null, 3, derivedKey ? 1 : null, derivedKey ? "Keyboard" : null )
			) );
			if ( joinType.equals( "full" ) ) {
				expected.add( new ExpectedRow( 2, null, null, null ) );
			}
			assertThat( session.createQuery( "select s.id" + from, Integer.class ).getResultList() )
					.containsExactlyInAnyOrderElementsOf( expected.stream().map( ExpectedRow::itemId ).toList() );
			assertThat( session.createQuery( "select s.id, key(s).id" + from, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1] )
					.containsExactlyInAnyOrderElementsOf(
							expected.stream().map( row -> tuple( row.itemId(), row.keyId() ) ).toList()
					);
			assertThat( session.createQuery(
					"select w.id, s.id, key(s).name" + from,
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrderElementsOf(
							expected.stream().map( row -> tuple( row.ownerId(), row.itemId(), row.keyName() ) ).toList()
					);
			// Key-only projections may eliminate joins that the tuple projection needs.
			assertThat( session.createQuery( "select key(s).id" + from, Integer.class ).getResultList() )
					.containsExactlyInAnyOrderElementsOf( expected.stream().map( ExpectedRow::keyId ).toList() );
			assertThat( session.createQuery( "select key(s).name" + from, String.class ).getResultList() )
					.containsExactlyInAnyOrderElementsOf( expected.stream().map( ExpectedRow::keyName ).toList() );
			if ( joinType.equals( "right" ) ) {
				assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
						.isEqualTo( 3L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "visible", "filtered", "deleted" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinRestrictsMembershipBeforePreservingValues(
			String visibility,
			SessionFactoryScope scope
	) {
		assertMembershipRestriction( "right", visibility, scope );
	}

	@ParameterizedTest
	@ValueSource(strings = { "visible", "filtered", "deleted" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void fullJoinRestrictsMembershipBeforePreservingValues(
			String visibility,
			SessionFactoryScope scope
	) {
		assertMembershipRestriction( "full", visibility, scope );
	}

	private void assertMembershipRestriction(
			String joinType,
			String visibility,
			SessionFactoryScope scope
	) {
		if ( visibility.equals( "deleted" ) ) {
			scope.inTransaction( session -> session.find( Warehouse.class, 1 ).sharedItems.clear() );
		}
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			session.enableFilter( "mapMemberships" )
					.setParameter( "excluded", visibility.equals( "filtered" ) ? 1 : 2 );
			final boolean hidden = !visibility.equals( "visible" );
			final var from = " from Warehouse w " + joinType + " join w.sharedItems s";
			final var expected = new ArrayList<Tuple>();
			expected.add( tuple( hidden ? null : 1, 1, hidden ? null : "Keyboard" ) );
			expected.add( tuple( null, 3, null ) );
			if ( joinType.equals( "full" ) ) {
				expected.add( tuple( 2, null, null ) );
				if ( hidden ) {
					expected.add( tuple( 1, null, null ) );
				}
			}
			assertThat( session.createQuery(
					"select w.id, s.id, key(s).name" + from,
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrderElementsOf( expected );
			if ( joinType.equals( "right" ) ) {
				assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
						.isEqualTo( 2L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "stockItems", "allocatedItems", "sharedItems", "derivedItems", "derivedStockItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesUnassociatedValueWithOnPredicate(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertUnassociatedValueWithOnPredicate( "right", collectionAttribute, scope );
	}

	@ParameterizedTest
	@ValueSource(strings = { "stockItems", "allocatedItems", "sharedItems", "derivedItems", "derivedStockItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void fullJoinPreservesUnassociatedValueWithOnPredicate(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertUnassociatedValueWithOnPredicate( "full", collectionAttribute, scope );
	}

	private void assertUnassociatedValueWithOnPredicate(
			String joinType,
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			final var hql = "select s.id from Warehouse w " + joinType + " join w." + collectionAttribute + " s";
			final var unassociatedValuePredicate = " where w.id is null and s.id = 3";
			assertThat( session.createQuery(
					hql + " on s.id > :limit" + unassociatedValuePredicate,
					Integer.class
			).setParameter( "limit", 0 ).getResultList() )
					.as( "ON predicate on the value" )
					.containsExactly( 3 );
			assertThat( session.createQuery(
					hql + " on key(s).name = :name" + unassociatedValuePredicate,
					Integer.class
			).setParameter( "name", "Monitor" ).getResultList() )
					.as( "ON predicate on the key" )
					.containsExactly( 3 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesUnmatchedDerivedKeyEntries(SessionFactoryScope scope) {
		addItemWithNullDerivedKey( scope );
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id, s.id, key(s).name from Warehouse w right join w.derivedItems s"
							+ " on key(s).name = 'Monitor'",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( null, 1, "Keyboard" ), tuple( null, 2, null ) );
			assertThat( session.createQuery(
					"select s.id, key(s).name from Warehouse w right join w.derivedStockItems s on s.id > 0",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1] )
					.containsExactlyInAnyOrder( tuple( 1, "Keyboard" ), tuple( 2, null ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "derivedItems", "derivedStockItems" })
	void leftJoinFollowedByInnerJoinToDerivedKey(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertInnerJoinToDerivedKey( "left", collectionAttribute, scope );
	}

	@ParameterizedTest
	@ValueSource(strings = { "derivedItems", "derivedStockItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinFollowedByInnerJoinToDerivedKey(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertInnerJoinToDerivedKey( "right", collectionAttribute, scope );
	}

	@ParameterizedTest
	@ValueSource(strings = { "derivedItems", "derivedStockItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void fullJoinFollowedByInnerJoinToDerivedKey(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertInnerJoinToDerivedKey( "full", collectionAttribute, scope );
	}

	private void assertInnerJoinToDerivedKey(
			String joinType,
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		addItemWithNullDerivedKey( scope );
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			final var expected = joinType.equals( "left" )
					? List.of( tuple( 1, 1, 1 ) )
					: List.of( tuple( 1, 1, 1 ), tuple( null, 3, 1 ) );
			final var hql = "select w.id, s.id, p.id from Warehouse w " + joinType
					+ " join w." + collectionAttribute + " s join s.product p";
			// A tautological ON predicate must not change the INNER join's cardinality.
			for ( var predicate : List.of( " on 1=1", "" ) ) {
				assertThat( session.createQuery(
						hql + predicate,
						Object[].class
				).getResultList() )
						.as( "%s join followed by INNER join%s", joinType, predicate )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrderElementsOf( expected );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinSupportsRestrictionsOnBothKeyAndValue(SessionFactoryScope scope) {
		// Key and value restrictions must use different aliases of the same table.
		setUpRestrictedItems( scope );
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.id, key(s).id from Warehouse w right join w.restrictedItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					// Keys 2 and 3 are also visible value entities, but belong to no map as values.
					.containsExactlyInAnyOrder(
							tuple( 1, 1, 1 ),
							tuple( 1, 1, 2 ),
							tuple( null, 2, null ),
							tuple( null, 3, null )
					);
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					// A false ON predicate preserves each visible value once, without a map key.
					.containsExactlyInAnyOrder(
							tuple( null, 1, null ),
							tuple( null, 2, null ),
							tuple( null, 3, null )
					);
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinFiltersEntriesWithoutDroppingOwners(SessionFactoryScope scope) {
		setUpRestrictedItems( scope );
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.id, key(s).id from Warehouse w full join w.restrictedItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, 1, 1 ),
							tuple( 1, 1, 2 ),
							tuple( 2, null, null ),
							tuple( null, 2, null ),
							tuple( null, 3, null )
					);
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, null, null ),
							tuple( 2, null, null ),
							tuple( null, 1, 1 ),
							tuple( null, 1, 2 ),
							tuple( null, 2, null ),
							tuple( null, 3, null )
					);
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinRestrictsValuesOnExistingInnerJoin(SessionFactoryScope scope) {
		setUpRestrictedItems( scope );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id from Warehouse w full join w.basicKeyRestrictedItems s",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1] )
						.containsExactlyInAnyOrder( tuple( 1, 1 ), tuple( 1, 1 ), tuple( 2, null ) ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "stockItems", "allocatedItems", "sharedItems", "derivedItems", "derivedStockItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinHonorsParameterizedFilters(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertFilteredEntries( "right", collectionAttribute, "products", scope );
		assertFilteredEntries( "right", collectionAttribute, "stock", scope );
	}

	@ParameterizedTest
	@ValueSource(strings = { "stockItems", "allocatedItems", "sharedItems", "derivedItems", "derivedStockItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinHonorsParameterizedFilters(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		assertFilteredEntries( "full", collectionAttribute, "products", scope );
		assertFilteredEntries( "full", collectionAttribute, "stock", scope );
	}

	private void assertFilteredEntries(
			String joinType,
			String collectionAttribute,
			String filterName,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			session.enableFilter( filterName ).setParameter( "excluded", 1 );
			final String hql = "select w.id, s.id, key(s).name from Warehouse w " + joinType
					+ " join w." + collectionAttribute + " s on s.id > :limit";
			final var rows = session.createQuery( hql, Object[].class ).setParameter( "limit", 0 ).getResultList();
			// A filtered stored key hides membership, whereas a value restriction hides the value itself.
			final boolean preservesFilteredValue = filterName.equals( "products" )
					&& ( collectionAttribute.equals( "allocatedItems" ) || collectionAttribute.equals( "sharedItems" ) );
			if ( joinType.equals( "full" ) ) {
				final var expected = new ArrayList<>( List.of( tuple( 1, null, null ), tuple( 2, null, null ) ) );
				if ( preservesFilteredValue ) {
					expected.add( tuple( null, 1, null ) );
				}
				assertThat( rows ).extracting( row -> row[0], row -> row[1], row -> row[2] )
						.as( "Filter %s", filterName )
						.containsExactlyInAnyOrderElementsOf( expected );
			}
			else if ( preservesFilteredValue ) {
				assertThat( rows ).extracting( row -> row[0], row -> row[1], row -> row[2] )
						.as( "Filter %s", filterName )
						.containsExactly( tuple( null, 1, null ) );
			}
			else {
				assertThat( rows ).as( "Filter %s", filterName ).isEmpty();
			}
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"inner, false, INNER, false",
			"inner, true, INNER, false",
			"left, false, LEFT, false",
			"left, true, INNER, true",
			"right, false, LEFT, false",
			"right, true, LEFT, true"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void nonNullableKeyJoinType(
			String joinType,
			boolean keyFilterEnabled,
			SqlAstJoinType expectedKeyJoinType,
			boolean expectedKeyJoinNested,
			SessionFactoryScope scope
	) {
		setUpNonNullableKeyItems( scope );
		assertNonNullableKeyJoin( joinType, keyFilterEnabled, expectedKeyJoinType, expectedKeyJoinNested, scope );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void fullJoinWithNonNullableKey(
			boolean keyFilterEnabled,
			SessionFactoryScope scope
	) {
		setUpNonNullableKeyItems( scope );
		assertNonNullableKeyJoin( "full", keyFilterEnabled, SqlAstJoinType.LEFT, true, scope );
	}

	private void assertNonNullableKeyJoin(
			String joinType,
			boolean keyFilterEnabled,
			SqlAstJoinType expectedKeyJoinType,
			boolean expectedKeyJoinNested,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			if ( keyFilterEnabled ) {
				session.enableFilter( "products" ).setParameter( "excluded", 2 );
			}
			final var hql = "select w.id, i.id, key(i).name from Warehouse w "
					+ joinType + " join w.nonNullableKeyItems i";
			final var sqlAst = SqlAstHelper.translateHqlSelectQuery( hql, Object[].class, session );
			final var collection = (PluralTableGroup) sqlAst.getQuerySpec().getFromClause().getRoots().get( 0 )
					.getTableGroupJoins().get( 0 ).getJoinedGroup();
			final var keyJoin = collection.findTableGroupJoin( collection.getIndexTableGroup() );
			final boolean preservesItems = joinType.equals( "right" ) || joinType.equals( "full" );
			assertThat( keyJoin.getJoinType() ).isEqualTo( expectedKeyJoinType );
			assertThat( collection.getNestedTableGroupJoins().contains( keyJoin ) ).isEqualTo( expectedKeyJoinNested );

			final var expected = new ArrayList<Tuple>();
			expected.add( tuple( 1, 1, "Keyboard" ) );
			if ( !keyFilterEnabled ) {
				expected.add( tuple( 1, 2, "Monitor" ) );
			}
			if ( joinType.equals( "left" ) || joinType.equals( "full" ) ) {
				expected.add( tuple( 2, null, null ) );
			}
			if ( preservesItems ) {
				expected.add( tuple( null, 3, "Keyboard" ) );
			}
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrderElementsOf( expected );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "inner", "left", "right" })
	void basicKeyNeedsNoEntityJoin(
			String joinType,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			final var basic = new BasicItem();
			basic.id = 1;
			session.persist( basic );
			session.find( Warehouse.class, 1 ).basicItems.put( 7, basic );
		} );
		scope.inTransaction( session -> {
			final var hql = "select w.id, i.id, key(i) from Warehouse w " + joinType + " join w.basicItems i";
			final var sqlAst = SqlAstHelper.translateHqlSelectQuery( hql, Object[].class, session );
			final var collection = (PluralTableGroup) sqlAst.getQuerySpec().getFromClause().getRoots().get( 0 )
					.getTableGroupJoins().get( 0 ).getJoinedGroup();
			assertThat( collection.getIndexTableGroup() ).isNull();
			assertThat( collection.getNestedTableGroupJoins() ).isEmpty();
			final var rows = session.createQuery( hql, Object[].class ).getResultList();
			if ( joinType.equals( "left" ) ) {
				assertThat( rows ).extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrder( tuple( 1, 1, 7 ), tuple( 2, null, null ) );
			}
			else {
				assertThat( rows ).extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactly( tuple( 1, 1, 7 ) );
			}
		} );
	}

	private record ExpectedRow(Integer ownerId, Integer itemId, Integer keyId, String keyName) {}

	private void clearStockItemKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update StockItem set product_id = null where id = 1"
		).executeUpdate() );
	}

	private void setUpNonNullableKeyItems(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var warehouse = session.find( Warehouse.class, 1 );
			// Items 1 and 2 belong to the warehouse; item 3 has a key but no owner.
			for ( int id = 1; id <= 3; id++ ) {
				final var item = new NonNullableKeyItem();
				item.id = id;
				item.product = session.getReference( Product.class, id == 2 ? 2 : 1 );
				session.persist( item );
				if ( id <= 2 ) {
					warehouse.nonNullableKeyItems.put( item.product, item );
				}
			}
		} );
	}

	private void setUpRestrictedItems(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// The SQL restriction hides item 0, whether it is used as a key or as a value.
			final var hiddenItem = new RestrictedItem();
			hiddenItem.id = 0;
			session.persist( hiddenItem );
			final var visibleItem = new RestrictedItem();
			visibleItem.id = 1;
			session.persist( visibleItem );
			final var otherVisibleItem = new RestrictedItem();
			otherVisibleItem.id = 2;
			session.persist( otherVisibleItem );
			final var anotherVisibleItem = new RestrictedItem();
			anotherVisibleItem.id = 3;
			session.persist( anotherVisibleItem );

			final var warehouse = session.find( Warehouse.class, 1 );
			warehouse.restrictedItems.put( hiddenItem, visibleItem ); // Hidden key
			warehouse.restrictedItems.put( visibleItem, visibleItem );
			warehouse.restrictedItems.put( otherVisibleItem, visibleItem );
			warehouse.restrictedItems.put( anotherVisibleItem, hiddenItem ); // Hidden value
			warehouse.basicKeyRestrictedItems.put( 0, hiddenItem );
			warehouse.basicKeyRestrictedItems.put( 1, visibleItem );
			warehouse.basicKeyRestrictedItems.put( 2, visibleItem );
		} );
	}

	private void addItemWithNullDerivedKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var stock = new StockItem();
			stock.id = 2;
			session.persist( stock );
			final var warehouse = session.find( Warehouse.class, 1 );
			warehouse.derivedItems.put( null, stock );
			warehouse.derivedStockItems.put( null, stock );
		} );
	}

	private void shareValueWithSecondWarehouse(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var warehouse = session.find( Warehouse.class, 2 );
			final var key = session.getReference( Product.class, 1 );
			final var value = session.getReference( StockItem.class, 1 );
			warehouse.sharedItems.put( key, value );
			warehouse.derivedItems.put( key, value );
		} );
	}

	private void addUnassociatedValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var stock = new StockItem();
			stock.id = 3;
			stock.product = session.getReference( Product.class, 1 );
			session.persist( stock );
		} );
	}

	@Entity(name = "Warehouse")
	@FilterDef(name = "mapMemberships", parameters = @ParamDef(name = "excluded", type = Integer.class))
	static class Warehouse {
		@Id
		Integer id;

		@ElementCollection
		@MapKeyJoinColumn(name = "product_id")
		Map<Product, Integer> stockQuantities = new HashMap<>();

		@ElementCollection
		@MapKeyJoinColumn(name = "product_id")
		@SQLRestriction("quantity > 0")
		Map<Product, StockDetails> stockDetails = new HashMap<>();

		// Membership and the stored key are columns of StockItem.
		@OneToMany
		@JoinColumn(name = "warehouse_id")
		@MapKeyJoinColumn(name = "product_id", nullable = true)
		@Filter(name = "stock", condition = "id <> :excluded")
		Map<Product, StockItem> stockItems = new HashMap<>();

		// Membership and the stored key are columns of a separate join table.
		@OneToMany
		@JoinTable(name = "warehouse_allocated_stock")
		@MapKeyJoinColumn(name = "product_id")
		@Filter(name = "stock", condition = "id <> :excluded")
		Map<Product, StockItem> allocatedItems = new HashMap<>();

		// The same value may belong to multiple warehouses.
		@ManyToMany
		@JoinTable(name = "warehouse_shared_stock")
		@MapKeyJoinColumn(name = "product_id")
		@Filter(name = "stock", condition = "id <> :excluded")
		@FilterJoinTable(name = "mapMemberships", condition = "Warehouse_id <> :excluded")
		@SoftDelete
		Map<Product, StockItem> sharedItems = new HashMap<>();

		// Unlike stored keys, derived keys are available even without a matching membership.
		@ManyToMany
		@JoinTable(name = "warehouse_derived_stock")
		@MapKey(name = "product")
		@Filter(name = "stock", condition = "id <> :excluded")
		Map<Product, StockItem> derivedItems = new HashMap<>();

		@OneToMany
		@JoinColumn(name = "derived_warehouse_id")
		@MapKey(name = "product")
		@Filter(name = "stock", condition = "id <> :excluded")
		Map<Product, StockItem> derivedStockItems = new HashMap<>();

		@ManyToMany
		@JoinTable(name = "warehouse_restricted_stock")
		@MapKeyJoinColumn(name = "product_id")
		Map<RestrictedItem, RestrictedItem> restrictedItems = new HashMap<>();

		@ManyToMany
		Map<Integer, RestrictedItem> basicKeyRestrictedItems = new HashMap<>();

		@OneToMany
		@JoinColumn(name = "warehouse_id")
		@MapKeyJoinColumn(name = "product_id", nullable = false)
		Map<Product, NonNullableKeyItem> nonNullableKeyItems = new HashMap<>();

		@OneToMany
		@JoinColumn(name = "warehouse_id")
		@MapKeyColumn(name = "map_index")
		Map<Integer, BasicItem> basicItems = new HashMap<>();
	}

	@Embeddable
	static class StockDetails {
		String description;
		Integer quantity;

		StockDetails() {
		}

		StockDetails(String description, Integer quantity) {
			this.description = description;
			this.quantity = quantity;
		}
	}

	@Entity(name = "NonNullableKeyItem")
	static class NonNullableKeyItem {
		@Id
		Integer id;

		@ManyToOne
		@JoinColumn(name = "product_id", nullable = false)
		Product product;
	}

	@Entity(name = "BasicItem")
	static class BasicItem {
		@Id
		Integer id;
	}

	@Entity(name = "StockItem")
	@FilterDef(name = "stock", parameters = @ParamDef(name = "excluded", type = Integer.class))
	static class StockItem {
		@Id
		Integer id;
		Integer quantity;

		@ManyToOne
		@JoinColumn(name = "derived_product_id")
		Product product;
	}

	@Entity(name = "Product")
	@FilterDef(name = "products", applyToLoadByKey = true,
			parameters = @ParamDef(name = "excluded", type = Integer.class))
	@Filter(name = "products", condition = "id <> :excluded")
	static class Product {
		@Id
		Integer id;
		String name;

		Product() {
		}

		Product(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "RestrictedItem")
	@SQLRestriction("id > 0")
	static class RestrictedItem {
		@Id
		Integer id;
	}
}
