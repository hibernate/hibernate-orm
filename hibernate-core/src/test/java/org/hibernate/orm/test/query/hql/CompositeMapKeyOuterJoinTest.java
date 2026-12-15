package org.hibernate.orm.test.query.hql;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MapKeyJoinColumns;
import jakarta.persistence.OneToMany;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DomainModel(annotatedClasses = {
		CompositeMapKeyOuterJoinTest.Owner.class,
		CompositeMapKeyOuterJoinTest.Item.class,
		CompositeMapKeyOuterJoinTest.MapKeyEntity.class
})
@SessionFactory
@JiraKey("HHH-21308")
class CompositeMapKeyOuterJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var key = new MapKeyEntity();
			key.id = new KeyId( 1, 2 );
			session.persist( key );
			final var unusedKey = new MapKeyEntity();
			unusedKey.id = new KeyId( 9, 9 );
			session.persist( unusedKey );
			final var item = new Item();
			item.id = 1;
			session.persist( item );
			final var unassociatedItem = new Item();
			unassociatedItem.id = 2;
			session.persist( unassociatedItem );
			final var owner = new Owner();
			owner.id = 1;
			owner.items.put( key, item );
			owner.sharedItems.put( key, item );
			session.persist( owner );
			final var emptyOwner = new Owner();
			emptyOwner.id = 2;
			session.persist( emptyOwner );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(strings = { "items", "sharedItems" })
	void rightJoin(
			String collection,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			final var from = " from CompositeMapOwner o right join o." + collection + " i";
			assertThat( session.createQuery(
					"select o.id, i.id, key(i).id.partA, key(i).id.partB" + from,
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
					.containsExactlyInAnyOrder( tuple( 1, 1, 1, 2 ), tuple( null, 2, null, null ) );
			assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
					.isEqualTo( 2L );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "items", "sharedItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void fullJoin(
			String collection,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select o.id, i.id, key(i).id.partA, key(i).id.partB"
							+ " from CompositeMapOwner o full join o." + collection + " i",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
					.containsExactlyInAnyOrder(
							tuple( 1, 1, 1, 2 ), tuple( null, 2, null, null ), tuple( 2, null, null, null )
					);
		} );
	}

	@Test
	void rightJoinPreservesEntryWithNullCompositeKey(SessionFactoryScope scope) {
		// The item still belongs to its owner when both columns of the map key are null.
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update CompositeMapItem set key_a = null, key_b = null where id = 1"
		).executeUpdate() );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select o.id, i.id, key(i).id.partA from CompositeMapOwner o right join o.items i",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrder( tuple( 1, 1, null ), tuple( null, 2, null ) ) );
	}

	@Embeddable
	record KeyId(Integer partA, Integer partB) implements Serializable {}

	@Entity(name = "CompositeMapKey")
	static class MapKeyEntity {
		@EmbeddedId
		KeyId id;
	}

	@Entity(name = "CompositeMapItem")
	static class Item {
		@Id
		Integer id;
	}

	@Entity(name = "CompositeMapOwner")
	static class Owner {
		@Id
		Integer id;

		@OneToMany
		@JoinColumn(name = "owner_id")
		@MapKeyJoinColumns({
				@MapKeyJoinColumn(name = "key_a", referencedColumnName = "partA", nullable = true),
				@MapKeyJoinColumn(name = "key_b", referencedColumnName = "partB", nullable = true)
		})
		Map<MapKeyEntity, Item> items = new HashMap<>();

		@ManyToMany
		@JoinTable(name = "composite_map_shared")
		@MapKeyJoinColumns({
				@MapKeyJoinColumn(name = "key_a", referencedColumnName = "partA"),
				@MapKeyJoinColumn(name = "key_b", referencedColumnName = "partB")
		})
		Map<MapKeyEntity, Item> sharedItems = new HashMap<>();
	}
}
