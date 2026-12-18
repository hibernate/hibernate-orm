package org.hibernate.orm.test.mapping.collections;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.hibernate.annotations.ListIndexBase;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLInsert;
import org.hibernate.annotations.SQLUpdate;
import org.hibernate.engine.spi.SessionImplementor;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The order column of a list with a [ListIndexBase] holds the base plus the
/// Java index, including when custom SQL writes the rows of the list, and
/// when a native SQL query reads them.
@DomainModel(annotatedClasses = { ListIndexBaseCustomSqlTest.Owner.class, ListIndexBaseCustomSqlTest.Item.class })
@SessionFactory
class ListIndexBaseCustomSqlTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void customInsert(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner( 1L );
			owner.tags.add( "a" );
			owner.tags.add( "b" );
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			assertEquals( List.of( 1, 2 ), positions( session, "owner_tags" ) );
			assertEquals( List.of( "a", "b" ), session.find( Owner.class, 1L ).tags );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void customUpdateAndDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Owner( 1L ) );
			session.flush();
			insertTag( session, 1, "a" );
			insertTag( session, 2, "b" );
			insertTag( session, 3, "c" );
		} );
		scope.inTransaction( session -> {
			final var tags = session.find( Owner.class, 1L ).tags;
			assertEquals( List.of( "a", "b", "c" ), tags );
			tags.set( 0, "x" );
			tags.remove( 2 );
		} );
		scope.inTransaction( session -> {
			assertEquals( List.of( 1, 2 ), positions( session, "owner_tags" ) );
			assertEquals(
					List.of( "x", "b" ),
					session.createNativeQuery( "select tag from owner_tags order by pos", String.class )
							.getResultList()
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void nativeQueryFetch(SessionFactoryScope scope) {
		assertNativeQueryFetch(
				scope,
				"select {o.*}, {i.*} from list_owner o join list_item i on i.owner_id = o.id order by i.pos"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void nativeQueryFetchByColumnName(SessionFactoryScope scope) {
		assertNativeQueryFetch(
				scope,
				"select o.id, i.owner_id, i.pos, i.item_id, i.name"
						+ " from list_owner o join list_item i on i.owner_id = o.id order by i.pos"
		);
	}

	private static void assertNativeQueryFetch(SessionFactoryScope scope, String sql) {
		scope.inTransaction( session -> {
			final var owner = new Owner( 1L );
			owner.items.add( new Item( 1L, "x" ) );
			owner.items.add( new Item( 2L, "y" ) );
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			assertEquals( List.of( 1, 2 ), positions( session, "list_item" ) );
			final var owner = session.createNativeQuery( sql, Owner.class, "o" )
					.addJoin( "i", "o.items" )
					.getResultList()
					.get( 0 );
			assertTrue( Hibernate.isInitialized( owner.items ) );
			assertEquals( 2, owner.items.size() );
			assertEquals( "x", owner.items.get( 0 ).name );
			assertEquals( "y", owner.items.get( 1 ).name );
		} );
	}

	private static List<Integer> positions(SessionImplementor session, String table) {
		return session.createNativeQuery( "select pos from " + table + " order by pos", Integer.class )
				.getResultList();
	}

	private static void insertTag(SessionImplementor session, int position, String tag) {
		session.createNativeMutationQuery( "insert into owner_tags (owner_id, pos, tag) values (1, :pos, :tag)" )
				.setParameter( "pos", position )
				.setParameter( "tag", tag )
				.executeUpdate();
	}

	@Entity(name = "ListOwner")
	@Table(name = "list_owner")
	static class Owner {
		@Id
		Long id;

		@ElementCollection
		@CollectionTable(name = "owner_tags", joinColumns = @JoinColumn(name = "owner_id"))
		@OrderColumn(name = "pos")
		@ListIndexBase(1)
		@Column(name = "tag")
		@SQLInsert(sql = "insert into owner_tags (owner_id, pos, tag) values (?, ?, ?)")
		@SQLUpdate(sql = "update owner_tags set tag = ? where owner_id = ? and pos = ?")
		@SQLDelete(sql = "delete from owner_tags where owner_id = ? and pos = ?")
		List<String> tags = new ArrayList<>();

		@OneToMany(cascade = CascadeType.ALL)
		@JoinColumn(name = "owner_id")
		@OrderColumn(name = "pos")
		@ListIndexBase(1)
		List<Item> items = new ArrayList<>();

		Owner() {
		}

		Owner(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "ListItem")
	@Table(name = "list_item")
	static class Item {
		@Id
		@Column(name = "item_id")
		Long id;

		String name;

		Item() {
		}

		Item(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
