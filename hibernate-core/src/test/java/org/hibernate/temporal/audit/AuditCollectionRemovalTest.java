package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.Hibernate.isInitialized;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AuditedTest
@DomainModel(annotatedClasses = {
		AuditCollectionRemovalTest.Owner.class,
		AuditCollectionRemovalTest.Parent.class,
		AuditCollectionRemovalTest.Child.class,
		AuditCollectionRemovalTest.Item.class,
		AuditCollectionRemovalTest.SpecialItem.class
})
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-21304")
class AuditCollectionRemovalTest {

	@Audited
	@Entity(name = "RemovalOwner")
	static class Owner {
		@Id long id;
		@ElementCollection Set<String> tags = new HashSet<>();
		@ElementCollection @OrderColumn List<String> labels = new ArrayList<>();
		@ElementCollection Map<String, String> attributes = new HashMap<>();
		@ElementCollection @OrderColumn String[] codes;
	}

	@Audited
	@Entity(name = "RemovalParent")
	static class Parent {
		@Id long id;
		@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
		@JoinColumn(name = "parent_id", nullable = false)
		List<Child> children = new ArrayList<>();
		@OneToMany(cascade = CascadeType.ALL)
		@JoinColumn(name = "parent_id", nullable = false)
		List<Item> items = new ArrayList<>();
	}

	@Audited
	@Entity(name = "RemovalChild")
	static class Child {
		@Id long id;

		Child() {
		}

		Child(long id) {
			this.id = id;
		}
	}

	@Audited
	@Entity(name = "RemovalItem")
	static class Item {
		@Id long id;

		Item() {
		}

		Item(long id) {
			this.id = id;
		}
	}

	@Entity(name = "SpecialRemovalItem")
	static class SpecialItem extends Item {
		SpecialItem() {
		}

		SpecialItem(long id) {
			super( id );
		}
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	private void createOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( newOwner() ) );
	}

	private Owner newOwner() {
		var owner = new Owner();
		owner.id = 1L;
		owner.tags.addAll( Set.of( "kept", "removed" ) );
		owner.labels.addAll( List.of( "removed", "kept" ) );
		owner.attributes.putAll( Map.of( "a", "removed", "b", "kept" ) );
		owner.codes = new String[] { "removed", "kept" };
		return owner;
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void deleteOwner(boolean initialize, SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			if ( initialize ) {
				owner.tags.size();
				owner.labels.size();
				owner.attributes.size();
			}
			session.remove( owner );
		} );
		assertDeleted( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
	void deleteOwnerWithStatelessSession(SessionFactoryScope scope) {
		createOwner( scope );
		scope.inStatelessTransaction( session -> session.delete( newOwner() ) );
		assertDeleted( scope );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void modifyThenDeleteOwner(boolean sharedSession, SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( parent -> {
			var owner = parent.find( Owner.class, 1L );
			owner.tags.remove( "removed" );
			owner.tags.add( "temporary" );
			owner.labels.remove( 0 );
			owner.labels.add( "temporary" );
			owner.attributes.remove( "a" );
			owner.attributes.put( "c", "temporary" );
			owner.codes = new String[] { "kept", "temporary" };
			parent.flush();
			if ( sharedSession ) {
				try (var child = parent.sessionWithOptions().connection().openSession()) {
					child.remove( child.find( Owner.class, 1L ) );
					child.flush();
				}
			}
			else {
				parent.remove( owner );
			}
		} );
		assertDeleted( scope );
	}

	@Test
	void insertAndDeleteCancel(SessionFactoryScope scope) {
		scope.inTransaction( parent -> {
			parent.persist( newOwner() );
			parent.flush();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.remove( child.find( Owner.class, 1L ) );
				child.flush();
			}
		} );
		scope.inTransaction( session -> {
			assertEquals( 0L, session.createNativeQuery( "select count(*) from RemovalOwner_AUD", Long.class ).getSingleResult() );
			for ( var property : List.of( "tags", "labels", "attributes", "codes" ) ) {
				assertEquals( 0L, session.createNativeQuery(
						"select count(*) from RemovalOwner_" + property + "_AUD", Long.class ).getSingleResult() );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void clearOrReplaceCollections(boolean replace, SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			if ( replace ) {
				owner.tags = new HashSet<>( Set.of( "replacement" ) );
				owner.labels = new ArrayList<>( List.of( "replacement" ) );
				owner.attributes = new HashMap<>( Map.of( "c", "replacement" ) );
				owner.codes = new String[] { "replacement" };
			}
			else {
				owner.tags.clear();
				owner.labels.clear();
				owner.attributes.clear();
				owner.codes = new String[0];
			}
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = log.getHistory( Owner.class, 1L );
			assertEquals( 2, history.size() );
			assertEquals( Set.of( "kept", "removed" ), history.get( 0 ).entity().tags );
			var latest = history.get( 1 ).entity();
			assertEquals( replace ? Set.of( "replacement" ) : Set.of(), latest.tags );
			assertEquals( replace ? List.of( "replacement" ) : List.of(), latest.labels );
			assertEquals( replace ? Map.of( "c", "replacement" ) : Map.of(), latest.attributes );
			assertEquals( replace ? List.of( "replacement" ) : List.of(), List.of( latest.codes ) );
		}
	}

	@Test
	void deleteAndRecreateUsesFinalCollection(SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( parent -> {
			parent.remove( parent.find( Owner.class, 1L ) );
			parent.flush();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var owner = newOwner();
				owner.tags.remove( "removed" );
				owner.tags.add( "replacement" );
				owner.labels.set( 0, "replacement" );
				owner.attributes.put( "a", "replacement" );
				owner.codes[0] = "replacement";
				child.persist( owner );
				child.flush();
			}
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = log.getHistory( Owner.class, 1L );
			assertEquals( 2, history.size() );
			assertEquals( Set.of( "kept", "removed" ), history.get( 0 ).entity().tags );
			var latest = history.get( 1 ).entity();
			assertEquals( Set.of( "kept", "replacement" ), latest.tags );
			assertEquals( List.of( "replacement", "kept" ), latest.labels );
			assertEquals( Map.of( "a", "replacement", "b", "kept" ), latest.attributes );
			assertEquals( List.of( "replacement", "kept" ), List.of( latest.codes ) );
		}
	}

	private void createParent(SessionFactoryScope scope) {
		createParent( scope, new Item( 1L ) );
	}

	private void createParent(SessionFactoryScope scope, Item first) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1L;
			parent.children.add( new Child( 1L ) );
			parent.children.add( new Child( 2L ) );
			parent.items.add( first );
			parent.items.add( new Item( 2L ) );
			session.persist( parent );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void removeOrphans(boolean clear, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			if ( clear ) {
				parent.children.clear();
			}
			else {
				parent.children.removeIf( child -> child.id == 1L );
			}
		} );
		// A deleted child hides a stale membership until its id is reused by another parent.
		scope.inTransaction( session -> {
			var other = new Parent();
			other.id = 2L;
			other.children.add( new Child( 1L ) );
			session.persist( other );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			var revision = log.getChangesets( Parent.class, 2L ).get( 0 );
			var parent = log.find( Parent.class, 1L, revision );
			assertEquals( clear ? List.of() : List.of( 2L ), parent.children.stream().map( child -> child.id ).toList() );
			assertEquals( 2, log.getChangesets( Parent.class, 1L ).size() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void clearOrReplaceWithSubsetWithoutOrphanRemoval(boolean replace, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			if ( replace ) {
				parent.items = new ArrayList<>( parent.items );
				parent.items.removeIf( item -> item.id == 1L );
			}
			else {
				parent.items.clear();
			}
		} );
		// The foreign key cannot be cleared and the items have not been deleted.
		scope.inTransaction( session -> {
			assertEquals( 2, session.find( Parent.class, 1L ).items.size() );
			assertEquals( 0L, session.createNativeQuery(
					"select count(*) from RemovalParent_RemovalItem_AUD where REVTYPE = 2",
					Long.class
			).getSingleResult() );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			var history = log.getHistory( Parent.class, 1L );
			var items = history.get( history.size() - 1 ).entity().items;
			assertEquals( List.of( 1L, 2L ), items.stream().map( item -> item.id ).sorted().toList() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void removeAndAddWithoutClearingForeignKey(boolean clear, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			final var items = session.find( Parent.class, 1L ).items;
			if ( clear ) {
				items.clear();
			}
			else {
				items.removeIf( item -> item.id == 1L );
			}
			items.add( new Item( 3L ) );
		} );
		assertItems( scope, lastParentRevision( scope, 1L ), 1L, List.of( 1L, 2L, 3L ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void removingItemWithoutChangingForeignKey(SessionFactoryScope scope) {
		createParent( scope );
		final var revision = scope.fromTransaction( session -> {
			session.find( Parent.class, 1L ).items.removeIf( item -> item.id == 1L );
			return session.getCurrentChangesetIdentifier();
		} );
		assertItems( scope, revision, 1L, List.of( 1L, 2L ) );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( 1, log.getChangesets( Parent.class, 1L ).size() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21563")
	void moveItems(boolean all, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			final var items = session.find( Parent.class, 1L ).items;
			final var other = new Parent();
			other.id = 2L;
			session.persist( other );
			for ( var item : List.copyOf( items ) ) {
				if ( all || item.id == 1L ) {
					items.remove( item );
					other.items.add( item );
				}
			}
		} );
		final var revision = lastParentRevision( scope, 2L );
		assertItems( scope, revision, 1L, all ? List.of() : List.of( 2L ) );
		assertItems( scope, revision, 2L, all ? List.of( 1L, 2L ) : List.of( 1L ) );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( 2, log.getChangesets( Parent.class, 1L ).size() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
	void reuseDeletedItemId(boolean all, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			final var items = session.find( Parent.class, 1L ).items;
			for ( var item : List.copyOf( items ) ) {
				if ( all || item.id == 1L ) {
					items.remove( item );
					session.remove( item );
				}
			}
		} );
		final var revision = recreateItemUnderAnotherParent( scope );
		assertItems( scope, revision, 1L, all ? List.of() : List.of( 2L ) );
		assertItems( scope, revision, 2L, List.of( 1L ) );
	}

	private static Object recreateItemUnderAnotherParent(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var other = new Parent();
			other.id = 2L;
			other.items.add( new Item( 1L ) );
			session.persist( other );
		} );
		return lastParentRevision( scope, 2L );
	}

	private static Object lastParentRevision(SessionFactoryScope scope, long parentId) {
		// The database may have rounded the changeset timestamp to its column precision.
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var revisions = log.getChangesets( Parent.class, parentId );
			return revisions.get( revisions.size() - 1 );
		}
	}

	enum ItemDeletion {
		ENTITY, SUBCLASS, BULK
	}

	@ParameterizedTest
	@EnumSource(ItemDeletion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
	void deleteItemWithoutLoadingParent(ItemDeletion deletion, SessionFactoryScope scope) {
		createParent( scope, deletion == ItemDeletion.SUBCLASS ? new SpecialItem( 1L ) : new Item( 1L ) );
		scope.inTransaction( session -> {
			switch ( deletion ) {
				case ENTITY -> session.remove( session.find( Item.class, 1L ) );
				case SUBCLASS -> session.remove( session.find( SpecialItem.class, 1L ) );
				case BULK -> session.createMutationQuery( "delete from RemovalItem where id = 1" ).executeUpdate();
			}
		} );
		final var revision = recreateItemUnderAnotherParent( scope );
		assertItems( scope, revision, 1L, List.of( 2L ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void reorderUnindexedChildren(SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			final var children = session.find( Parent.class, 1L ).children;
			children.add( children.remove( 0 ) );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( 1, log.getChangesets( Parent.class, 1L ).size() );
		}
	}

	private static void assertItems(SessionFactoryScope scope, Object revision, long parentId, List<Long> expected) {
		scope.inSession( session -> assertEquals( expected, itemIds( session.find( Parent.class, parentId ) ) ) );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( expected, itemIds( log.find( Parent.class, parentId, revision ) ) );
		}
	}

	private static List<Long> itemIds(Parent parent) {
		return parent.items.stream().map( item -> item.id ).sorted().toList();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void replaceUninitializedCollectionWithoutSelect(SessionFactoryScope scope) {
		createParent( scope );
		var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			var item = session.find( Item.class, 2L );
			assertFalse( isInitialized( parent.items ) );
			observer.clear();
			parent.items = new ArrayList<>( List.of( item ) );
		} );
		observer.assertQueries().map( sql -> sql.toLowerCase( Locale.ROOT ) )
				.noneMatch( sql -> sql.startsWith( "select " ) && sql.contains( "removalitem" ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void deleteParentAfterReplacingCollection(boolean initialize, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = replaceItems( session, initialize );
			parent.items.add( new Item( 3L ) );
			session.flush();
			session.remove( parent );
		} );
		assertNoStaleMemberships( scope );
	}

	enum Emptying {
		CLEAR, REPLACE, SET_NULL
	}

	@ParameterizedTest
	@EnumSource(Emptying.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void deleteParentAfterEmptyingCollection(Emptying operation, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			parent.items.forEach( session::remove );
			switch ( operation ) {
				case CLEAR -> parent.items.clear();
				case REPLACE -> parent.items = new ArrayList<>();
				case SET_NULL -> parent.items = null;
			}
			session.flush();
			session.remove( parent );
		} );
		assertNoStaleMemberships( scope );
	}

	private static Parent replaceItems(SessionImplementor session, boolean initialize) {
		var parent = session.find( Parent.class, 1L );
		parent.items = initialize
				? new ArrayList<>( parent.items )
				: new ArrayList<>( List.of( session.find( Item.class, 1L ), session.find( Item.class, 2L ) ) );
		return parent;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void deleteParentAfterClearingAndRestoringCollection(SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			var items = new ArrayList<>( parent.items );
			parent.items.clear();
			session.flush();
			parent.items.addAll( items );
			session.flush();
			session.remove( parent );
		} );
		assertNoStaleMemberships( scope );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void recreateParentAfterReplacingCollection(boolean initialize, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = replaceItems( session, initialize );
			session.flush();
			session.remove( parent );
			session.flush();
			session.clear();
			var recreated = new Parent();
			recreated.id = 1L;
			recreated.items.add( new Item( 2L ) );
			recreated.items.add( new Item( 3L ) );
			session.persist( recreated );
		} );
		scope.inTransaction( session -> {
			// Only item 1 left the collection. Reuse its id to expose a stale membership.
			assertEquals( List.of( 1L ), session.createNativeQuery(
					"select id from RemovalParent_RemovalItem_AUD where REVTYPE = 2",
					Long.class
			).getResultList() );
			var other = new Parent();
			other.id = 2L;
			other.items.add( new Item( 1L ) );
			session.persist( other );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			var revision = log.getChangesets( Parent.class, 2L ).get( 0 );
			var parent = log.find( Parent.class, 1L, revision );
			assertEquals( List.of( 2L, 3L ), parent.items.stream().map( item -> item.id ).sorted().toList() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void deleteOnlyCurrentMembershipsOfRecreatedParent(SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> session.remove( session.find( Parent.class, 1L ) ) );
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1L;
			parent.items.add( new Item( 3L ) );
			session.persist( parent );
			var other = new Parent();
			other.id = 2L;
			other.items.add( new Item( 4L ) );
			session.persist( other );
		} );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			parent.items = new ArrayList<>( List.of( session.find( Item.class, 3L ) ) );
			session.flush();
			session.remove( parent );
		} );
		// Do not delete items 1 and 2 again, or item 4 belonging to the other parent.
		scope.inTransaction( session -> {
			assertEquals( List.of( 1L, 2L, 3L ), session.createNativeQuery(
					"select id from RemovalParent_RemovalItem_AUD where REVTYPE = 2 order by id",
					Long.class
			).getResultList() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void deleteParentAfterEmptyReplacement(SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			parent.items = new ArrayList<>();
			session.flush();
			// The first flush might have issued no collection SQL at all.
			parent.items.add( new Item( 3L ) );
			session.flush();
			session.clear();
			session.remove( session.find( Parent.class, 1L ) );
		} );
		assertNoStaleMemberships( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void replaceCollectionOfNewParentThenDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1L;
			parent.items.add( new Item( 1L ) );
			session.persist( parent );
			session.flush();
			parent.items = new ArrayList<>( parent.items );
			session.flush();
			session.remove( parent );
		} );
		scope.inTransaction( session -> {
			assertEquals( 0L, session.createNativeQuery(
					"select count(*) from RemovalParent_RemovalItem_AUD",
					Long.class
			).getSingleResult() );
		} );
	}

	private void assertNoStaleMemberships(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// Only the two original memberships should have ADD and DEL rows.
			assertAuditRowCounts( session, "RemovalParent_RemovalItem_AUD" );
			var parent = new Parent();
			parent.id = 1L;
			session.persist( parent );
			var other = new Parent();
			other.id = 2L;
			other.items.add( new Item( 1L ) );
			other.items.add( new Item( 2L ) );
			session.persist( other );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			var revision = log.getChangesets( Parent.class, 2L ).get( 0 );
			assertTrue( log.find( Parent.class, 1L, revision ).items.isEmpty() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21304")
	void deleteParent(boolean modifyFirst, SessionFactoryScope scope) {
		createParent( scope );
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1L );
			if ( modifyFirst ) {
				parent.children.removeIf( child -> child.id == 1L );
				parent.children.add( new Child( 3L ) );
				parent.items.add( new Item( 3L ) );
				session.flush();
			}
			session.remove( parent );
		} );
		scope.inTransaction( session -> {
			// Only the original memberships should have ADD and DEL rows.
			for ( var table : List.of( "RemovalParent_RemovalChild_AUD", "RemovalParent_RemovalItem_AUD" ) ) {
				assertEquals( List.of( 1L, 2L ), session.createNativeQuery(
						"select id from " + table + " where REVTYPE = 2 order by id",
						Long.class
				).getResultList(), table );
				assertAuditRowCounts( session, table );
			}
		} );
	}

	private void assertDeleted(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( var property : List.of( "tags", "labels", "attributes", "codes" ) ) {
				var table = "RemovalOwner_" + property + "_AUD";
				assertEquals( List.of( "kept", "removed" ), session.createNativeQuery(
						"select " + property + " from " + table + " where REVTYPE = 2 order by " + property,
						String.class ).getResultList(), property );
				if ( property.equals( "labels" ) || property.equals( "codes" ) ) {
					assertEquals( List.of( "removed", "kept" ), session.createNativeQuery(
							"select " + property + " from " + table + " where REVTYPE = 2 order by " + property + "_ORDER",
							String.class ).getResultList(), property );
				}
				else if ( property.equals( "attributes" ) ) {
					assertEquals( List.of( "removed", "kept" ), session.createNativeQuery(
							"select attributes from " + table + " where REVTYPE = 2 order by attributes_KEY",
							String.class ).getResultList(), property );
				}
				assertAuditRowCounts( session, table );
			}
		} );
	}

	private static void assertAuditRowCounts(SessionImplementor session, String table) {
		assertEquals( 4L, session.createNativeQuery(
				"select count(*) from " + table,
				Long.class
		).getSingleResult(), table );
		if ( session.getFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
			assertEquals( 0L, session.createNativeQuery(
					"select count(*) from " + table + " where REVTYPE = 0 and REVEND is null",
					Long.class
			).getSingleResult(), table );
		}
	}
}
