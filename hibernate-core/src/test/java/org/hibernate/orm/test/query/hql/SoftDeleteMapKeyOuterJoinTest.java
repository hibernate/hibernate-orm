package org.hibernate.orm.test.query.hql;

import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyJoinColumn;

import org.hibernate.annotations.SoftDelete;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DomainModel(annotatedClasses = {
		SoftDeleteMapKeyOuterJoinTest.Owner.class,
		SoftDeleteMapKeyOuterJoinTest.MapKeyEntity.class,
		SoftDeleteMapKeyOuterJoinTest.Item.class
})
@SessionFactory
@JiraKey("HHH-21308")
class SoftDeleteMapKeyOuterJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = 1;
			final var visible = new Item();
			visible.id = 1;
			session.persist( visible );
			final var hidden = new Item();
			hidden.id = 2;
			session.persist( hidden );
			final var visibleKey = new MapKeyEntity();
			visibleKey.id = 1;
			session.persist( visibleKey );
			final var deletedKey = new MapKeyEntity();
			deletedKey.id = 2;
			session.persist( deletedKey );
			final var keyOfDeletedItem = new MapKeyEntity();
			keyOfDeletedItem.id = 3;
			session.persist( keyOfDeletedItem );

			owner.items.put( visibleKey, visible );
			owner.items.put( deletedKey, visible );
			owner.items.put( keyOfDeletedItem, hidden );
			session.persist( owner );
			final var empty = new Owner();
			empty.id = 2;
			session.persist( empty );
		} );
		scope.inTransaction( session -> {
			session.remove( session.find( MapKeyEntity.class, 2 ) );
			session.remove( session.find( Item.class, 2 ) );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinExcludesSoftDeletedKeysAndValues(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var from = " from SoftMapOwner o right join o.items i";
			final var hql = "select o.id, i.id, key(i).id" + from;

			// Only the entry with a visible key and visible value remains.
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 1, 1, 1 ) );
			// An unmatched visible value is returned once, without an owner or stored map key.
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( null, 1, null ) );
			assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
					.isEqualTo( 1L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void fullJoinExcludesSoftDeletedEntriesAndPreservesOwners(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select o.id, i.id, key(i).id from SoftMapOwner o full join o.items i";

			// FULL joins also retain the empty owner.
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1, 1, 1 ), tuple( 2, null, null ) );
			// With no matching owner, the visible map entry still retains its stored key.
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, null, null ), tuple( 2, null, null ), tuple( null, 1, 1 )
					);
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21308")
	void rightJoinPreservesValueWhoseOnlyKeyIsSoftDeleted(SessionFactoryScope scope) {
		addValueWithOnlySoftDeletedKey( scope );
		scope.inTransaction( session -> {
			final var hql = "select o.id, i.id, key(i).id from SoftMapOwner o right join o.items i";
			// Rejecting every owner still preserves both visible values.
			assertThat( session.createQuery(
					hql + " on 1=0",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( null, 1, null ), tuple( null, 3, null ) );
			// An invisible membership must not remove its visible value either.
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1, 1, 1 ), tuple( null, 3, null ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21308")
	void fullJoinPreservesValueWhoseOnlyKeyIsSoftDeleted(SessionFactoryScope scope) {
		addValueWithOnlySoftDeletedKey( scope );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select o.id, i.id, key(i).id from SoftMapOwner o full join o.items i",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrder(
								tuple( 1, 1, 1 ),
								tuple( 2, null, null ),
								tuple( 3, null, null ),
								tuple( null, 3, null )
						) );
	}

	private void addValueWithOnlySoftDeletedKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var value = new Item();
			value.id = 3;
			session.persist( value );
			final var key = new MapKeyEntity();
			key.id = 4;
			session.persist( key );
			final var owner = new Owner();
			owner.id = 3;
			owner.items.put( key, value );
			session.persist( owner );
		} );
		scope.inTransaction( session -> session.remove( session.find( MapKeyEntity.class, 4 ) ) );
	}

	@Entity(name = "SoftMapOwner")
	static class Owner {
		@Id
		Integer id;

		@ManyToMany
		@MapKeyJoinColumn(name = "key_id")
		Map<MapKeyEntity, Item> items = new HashMap<>();
	}

	@Entity(name = "SoftMapKey")
	@SoftDelete
	static class MapKeyEntity {
		@Id
		Integer id;
	}

	@Entity(name = "SoftMapItem")
	@SoftDelete
	static class Item {
		@Id
		Integer id;
	}
}
