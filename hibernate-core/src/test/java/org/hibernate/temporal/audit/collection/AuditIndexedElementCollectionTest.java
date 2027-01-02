package org.hibernate.temporal.audit.collection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Tuple;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.audit.ModificationType;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.audit.ModificationType.ADD;
import static org.hibernate.audit.ModificationType.DEL;
import static org.hibernate.audit.ModificationType.MOD;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest
@DomainModel(annotatedClasses = AuditIndexedElementCollectionTest.Owner.class)
@SessionFactory
@ServiceRegistry(settings = @Setting(name = CHANGESET_ID_SUPPLIER, value = AuditIndexedElementCollectionTest.CHANGESET_IDS))
@JiraKey("HHH-21350")
class AuditIndexedElementCollectionTest {
	static final String CHANGESET_IDS =
			"org.hibernate.temporal.audit.collection.AuditIndexedElementCollectionTest$ChangesetIds";

	/// The audit rows are matched by changeset id in native SQL, and a timestamp
	/// may hold more fractional digits than the column which stores it.
	public static class ChangesetIds implements ChangesetIdentifierSupplier<Integer> {
		private static int current;

		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++current;
		}
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void mutateEmbeddableAndReplaceMapValue(SessionFactoryScope scope) {
		final var before = createOwner( scope );
		scope.inTransaction( session -> session.persist( new Owner( 2 ) ) );
		final var after = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.get( 0 ).name = "changed";
			owner.entries.put( "a", new Item( "replacement", 4 ) );
			return session.getCurrentChangesetIdentifier();
		} );

		assertRows( scope, "items", after, new Row( 0, "changed", 1, MOD ) );
		assertRows( scope, "entries", after, new Row( "a", "replacement", 4, MOD ) );
		assertClosed( scope, "items", before, after, 1 );
		assertClosed( scope, "entries", before, after, 1 );
		assertHistory( scope, before, owner -> {
			assertEquals( "first", owner.items.get( 0 ).name );
			assertEquals( "first", owner.entries.get( "a" ).name );
		} );
		assertHistory( scope, after, owner -> {
			assertEquals( List.of( "changed", "second", "third" ), names( owner ) );
			assertEquals( 1, owner.items.get( 0 ).quantity );
			assertEquals( "replacement", owner.entries.get( "a" ).name );
			assertEquals( 4, owner.entries.get( "a" ).quantity );
			assertEquals( 3, owner.entries.size() );
		} );
		if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
			scope.inSession( session -> {
				for ( var table : List.of( "items", "entries" ) ) {
					assertEquals( 3L, session.createNativeQuery(
							"select count(*) from mod_" + table + "_AUD where owner_id = 2 and REVEND is null",
							Long.class ).getSingleResult() );
				}
			} );
		}
	}

	@Test
	void reorderAndRemoveSlots(SessionFactoryScope scope) {
		final var before = createOwner( scope );
		final var after = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			Collections.swap( owner.items, 0, 1 );
			owner.items.remove( 2 );
			owner.entries.remove( "b" );
			owner.entries.put( "d", new Item( "fourth", 4 ) );
			return session.getCurrentChangesetIdentifier();
		} );

		assertRows( scope, "items", after,
				new Row( 0, "second", 2, MOD ), new Row( 1, "first", 1, MOD ), new Row( 2, "third", 3, DEL ) );
		assertRows( scope, "entries", after, new Row( "b", "second", 2, DEL ), new Row( "d", "fourth", 4, ADD ) );
		assertClosed( scope, "items", before, after, 3 );
		assertClosed( scope, "entries", before, after, 1 );
		assertHistory( scope, before, owner -> assertEquals( List.of( "first", "second", "third" ), names( owner ) ) );
		assertHistory( scope, after, owner -> {
			assertEquals( List.of( "second", "first" ), names( owner ) );
			assertEquals( Map.of( "a", "first", "c", "third", "d", "fourth" ), entryNames( owner ) );
		} );
	}

	@Test
	void removeAndReinsertInLaterChangeset(SessionFactoryScope scope) {
		final var before = createOwner( scope );
		final var removed = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.remove( 2 );
			owner.entries.remove( "c" );
			return session.getCurrentChangesetIdentifier();
		} );
		final var reinserted = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.add( new Item( "replacement", 4 ) );
			owner.entries.put( "c", new Item( "replacement", 4 ) );
			return session.getCurrentChangesetIdentifier();
		} );

		assertRows( scope, "items", removed, new Row( 2, "third", 3, DEL ) );
		assertRows( scope, "entries", removed, new Row( "c", "third", 3, DEL ) );
		assertRows( scope, "items", reinserted, new Row( 2, "replacement", 4, ADD ) );
		assertRows( scope, "entries", reinserted, new Row( "c", "replacement", 4, ADD ) );
		for ( var table : List.of( "items", "entries" ) ) {
			assertClosed( scope, table, before, removed, 1 );
			assertClosed( scope, table, removed, reinserted, 1 );
		}
		assertHistory( scope, removed, owner -> {
			assertEquals( List.of( "first", "second" ), names( owner ) );
			assertEquals( Map.of( "a", "first", "b", "second" ), entryNames( owner ) );
		} );
		assertHistory( scope, reinserted, owner -> {
			assertEquals( List.of( "first", "second", "replacement" ), names( owner ) );
			assertEquals( "replacement", owner.entries.get( "c" ).name );
		} );
	}

	@Test
	void repeatedFlushesRecordOnlyFinalValues(SessionFactoryScope scope) {
		final var before = createOwner( scope );
		final var after = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.get( 0 ).name = "intermediate";
			owner.entries.get( "a" ).name = "intermediate";
			session.flush();
			owner.items.remove( 0 );
			owner.entries.remove( "a" );
			session.flush();
			owner.items.add( 0, new Item( "final", 4 ) );
			owner.entries.put( "a", new Item( "final", 4 ) );
			session.flush();
			return session.getCurrentChangesetIdentifier();
		} );

		assertRows( scope, "items", after, new Row( 0, "final", 4, MOD ) );
		assertRows( scope, "entries", after, new Row( "a", "final", 4, MOD ) );
		assertClosed( scope, "items", before, after, 1 );
		assertClosed( scope, "entries", before, after, 1 );
		assertHistory( scope, before, owner -> {
			assertEquals( "first", owner.items.get( 0 ).name );
			assertEquals( "first", owner.entries.get( "a" ).name );
		} );
		assertHistory( scope, after, owner -> {
			assertEquals( List.of( "final", "second", "third" ), names( owner ) );
			assertEquals( Map.of( "a", "final", "b", "second", "c", "third" ), entryNames( owner ) );
		} );
	}

	@Test
	void updateAfterExistingAddDeleteHistory(SessionFactoryScope scope) {
		final var before = createOwner( scope );
		final var replaced = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.get( 0 ).name = "replacement";
			owner.entries.get( "a" ).name = "replacement";
			return (Integer) session.getCurrentChangesetIdentifier();
		} );
		// Recreate the ADD/DEL pair written by older versions for the same slot and revision.
		scope.inTransaction( session -> {
			for ( var table : List.of( "items", "entries" ) ) {
				final var auditTable = "mod_" + table + "_AUD";
				final var slot = table.equals( "items" ) ? "item_index" : "item_key";
				final var slotValue = table.equals( "items" ) ? (Object) 0 : "a";
				// Spanner does not allow updating REVTYPE, which is part of the primary key.
				session.createNativeMutationQuery(
						"insert into " + auditTable + " (owner_id, " + slot + ", item_name, quantity, REV, REVTYPE)"
								+ " select owner_id, " + slot + ", item_name, quantity, " + replaced
								+ ", case when REV = " + replaced + " then 0 else 2 end"
								+ " from " + auditTable
								+ " where REV in (:before, " + replaced + ") and " + slot + " = :slot"
				)
						.setParameter( "before", before )
						.setParameter( "slot", slotValue )
						.executeUpdate();
				session.createNativeMutationQuery(
						"delete from " + auditTable + " where REV = " + replaced + " and REVTYPE = 1"
				).executeUpdate();
			}
		} );
		final var after = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.get( 0 ).name = "latest";
			owner.entries.get( "a" ).name = "latest";
			return session.getCurrentChangesetIdentifier();
		} );

		assertRows( scope, "items", after, new Row( 0, "latest", 1, MOD ) );
		assertRows( scope, "entries", after, new Row( "a", "latest", 1, MOD ) );
		assertClosed( scope, "items", replaced, after, 2 );
		assertClosed( scope, "entries", replaced, after, 2 );
		assertHistory( scope, before, owner -> {
			assertEquals( "first", owner.items.get( 0 ).name );
			assertEquals( "first", owner.entries.get( "a" ).name );
		} );
		assertHistory( scope, replaced, owner -> {
			assertEquals( List.of( "replacement", "second", "third" ), names( owner ) );
			assertEquals( Map.of( "a", "replacement", "b", "second", "c", "third" ), entryNames( owner ) );
		} );
		assertHistory( scope, after, owner -> {
			assertEquals( List.of( "latest", "second", "third" ), names( owner ) );
			assertEquals( Map.of( "a", "latest", "b", "second", "c", "third" ), entryNames( owner ) );
		} );
	}

	@Test
	void revertedChangesDoNotProduceCollectionAuditRows(SessionFactoryScope scope) {
		final var before = createOwner( scope );
		final var after = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1 );
			owner.items.get( 0 ).name = "intermediate";
			owner.entries.get( "a" ).name = "intermediate";
			session.flush();
			owner.items.get( 0 ).name = "first";
			owner.entries.get( "a" ).name = "first";
			session.flush();
			return session.getCurrentChangesetIdentifier();
		} );

		assertRows( scope, "items", after );
		assertRows( scope, "entries", after );
		assertClosed( scope, "items", before, after, 0 );
		assertClosed( scope, "entries", before, after, 0 );
		assertHistory( scope, after, owner -> {
			assertEquals( List.of( "first", "second", "third" ), names( owner ) );
			assertEquals( Map.of( "a", "first", "b", "second", "c", "third" ), entryNames( owner ) );
		} );
	}

	private Object createOwner(SessionFactoryScope scope) {
		return scope.fromTransaction( session -> {
			session.persist( new Owner( 1 ) );
			return session.getCurrentChangesetIdentifier();
		} );
	}

	private void assertRows(SessionFactoryScope scope, String table, Object revision, Row... expected) {
		scope.inSession( session -> {
			final var slot = table.equals( "items" ) ? "item_index" : "item_key";
			final var rows = session.createNativeQuery(
					"select " + slot + ", item_name, quantity, REVTYPE from mod_" + table + "_AUD"
							+ " where owner_id = 1 and REV = :rev order by " + slot, Tuple.class )
					.setParameter( "rev", revision ).getResultList().stream()
					.map( row -> new Row(
							row.get( 0 ) instanceof Number number ? number.intValue() : row.get( 0 ),
							row.get( 1, String.class ), ((Number) row.get( 2 )).intValue(),
							ModificationType.values()[((Number) row.get( 3 )).intValue()] ) )
					.toList();
			assertEquals( List.of( expected ), rows, table );
		} );
	}

	private void assertClosed(SessionFactoryScope scope, String table, Object before, Object after, long expected) {
		if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
			scope.inSession( session -> assertEquals( expected, session.createNativeQuery(
					"select count(*) from mod_" + table + "_AUD where owner_id = 1 and REV = :before and REVEND = :after",
					Long.class ).setParameter( "before", before ).setParameter( "after", after ).getSingleResult(), table ) );
		}
	}

	private void assertHistory(SessionFactoryScope scope, Object revision, Consumer<Owner> assertion) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( revision ).openSession()) {
			assertion.accept( session.find( Owner.class, 1 ) );
		}
	}

	private static List<String> names(Owner owner) {
		return owner.items.stream().map( item -> item.name ).toList();
	}

	private static Map<String, String> entryNames(Owner owner) {
		final var names = new HashMap<String, String>();
		owner.entries.forEach( (key, item) -> names.put( key, item.name ) );
		return names;
	}

	private record Row(Object slot, String name, int quantity, ModificationType type) {
	}

	@Entity(name = "IndexedAuditOwner")
	@Audited
	static class Owner {
		@Id
		int id;

		@ElementCollection
		@CollectionTable(name = "mod_items", joinColumns = @JoinColumn(name = "owner_id"))
		@OrderColumn(name = "item_index")
		List<Item> items = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "mod_entries", joinColumns = @JoinColumn(name = "owner_id"))
		@MapKeyColumn(name = "item_key")
		Map<String, Item> entries = new HashMap<>();

		Owner() {
		}

		Owner(int id) {
			this.id = id;
			items.addAll( List.of( new Item( "first", 1 ), new Item( "second", 2 ), new Item( "third", 3 ) ) );
			entries.put( "a", new Item( "first", 1 ) );
			entries.put( "b", new Item( "second", 2 ) );
			entries.put( "c", new Item( "third", 3 ) );
		}
	}

	@Embeddable
	static class Item {
		@Column(name = "item_name", nullable = false)
		String name;
		@Column(nullable = false)
		int quantity;

		Item() {
		}

		Item(String name, int quantity) {
			this.name = name;
			this.quantity = quantity;
		}
	}
}
