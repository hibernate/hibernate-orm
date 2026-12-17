package org.hibernate.orm.test.actionqueue;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.SecondaryRow;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The post-insert and post-update handling of an entity (events, entity-entry
/// state, second-level cache) should run only once every statement written for
/// that entity has been executed.
///
/// Each test flushes two entities of one class which is mapped to more than one
/// table. The first entity writes to fewer tables than the second, so that the
/// statements of the two entities which share a table and shape are grouped
/// together ahead of a statement which only the second entity needs.
///
/// A listener records the SQL seen so far at the moment each entity's
/// post-action event is fired. A statement is seen when it is prepared, and a
/// statement shared by several rows is prepared once, so the tests check for
/// the presence of the statement which only the second entity needs, not for
/// counts.
@Jira("https://hibernate.atlassian.net/browse/HHH-21352")
@DomainModel(annotatedClasses = {
		MultiTablePostExecutionOrderingTest.Item.class,
		MultiTablePostExecutionOrderingTest.Doc.class
})
@SessionFactory(useCollectingStatementInspector = true)
class MultiTablePostExecutionOrderingTest {

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	/// The first entity is dirty only in the secondary table; the second is dirty
	/// in the primary table and in the secondary table.
	@Test
	void postUpdateFollowsEveryUpdateOfTheEntity(SessionFactoryScope scope) {
		final var statementsAtEvent = new HashMap<Object, List<String>>();
		final var inspector = scope.getCollectingStatementInspector();
		scope.getSessionFactory().getEventEngine().getListenerRegistry().appendListeners(
				EventType.POST_UPDATE,
				new PostUpdateEventListener() {
					@Override
					public void onPostUpdate(PostUpdateEvent event) {
						statementsAtEvent.put( event.getId(), new ArrayList<>( inspector.getSqlQueries() ) );
					}

					@Override
					public boolean requiresPostCommitHandling(EntityPersister persister) {
						return false;
					}
				}
		);

		scope.inTransaction( session -> {
			session.persist( new Item( 1, "first", "first notes" ) );
			session.persist( new Item( 2, "second", "second notes" ) );
		} );

		scope.inTransaction( session -> {
			final var first = session.find( Item.class, 1 );
			final var second = session.find( Item.class, 2 );
			inspector.clear();

			first.notes = "first notes, changed";
			second.name = "second, changed";
			second.notes = "second notes, changed";
			session.flush();

			final var allStatements = new ArrayList<>( inspector.getSqlQueries() );
			assertThat( updatesOf( "cb_item", allStatements ) )
					.as( "updates of the primary table in the flush: %s", allStatements )
					.isPositive();
			assertThat( updatesOf( "cb_item_details", allStatements ) )
					.as( "updates of the secondary table in the flush: %s", allStatements )
					.isPositive();

			assertThat( statementsAtEvent ).containsKeys( 1, 2 );
			final var beforeSecond = statementsAtEvent.get( 2 );
			assertThat( updatesOf( "cb_item", beforeSecond ) )
					.as( "the second entity's primary-table update should have been executed"
							+ " before its post-update event; executed so far: %s; whole flush: %s",
							beforeSecond, allStatements )
					.isPositive();
			assertThat( updatesOf( "cb_item_details", beforeSecond ) )
					.as( "the second entity's secondary-table update should have been executed"
							+ " before its post-update event; executed so far: %s; whole flush: %s",
							beforeSecond, allStatements )
					.isPositive();
		} );
	}

	/// The first entity has a row only in the second optional secondary table;
	/// the second entity has a row in both.
	@Test
	void postInsertFollowsEveryInsertOfTheEntity(SessionFactoryScope scope) {
		final var statementsAtEvent = new HashMap<Object, List<String>>();
		final var inspector = scope.getCollectingStatementInspector();
		scope.getSessionFactory().getEventEngine().getListenerRegistry().appendListeners(
				EventType.POST_INSERT,
				new PostInsertEventListener() {
					@Override
					public void onPostInsert(PostInsertEvent event) {
						statementsAtEvent.put( event.getId(), new ArrayList<>( inspector.getSqlQueries() ) );
					}

					@Override
					public boolean requiresPostCommitHandling(EntityPersister persister) {
						return false;
					}
				}
		);

		scope.inTransaction( session -> {
			inspector.clear();
			session.persist( new Doc( 1, "first", null, "first in s2" ) );
			session.persist( new Doc( 2, "second", "second in s1", "second in s2" ) );
			session.flush();

			final var allStatements = new ArrayList<>( inspector.getSqlQueries() );
			assertThat( insertsInto( "cb_doc", allStatements ) )
					.as( "inserts into the primary table in the flush: %s", allStatements )
					.isPositive();
			assertThat( insertsInto( "cb_doc_s1", allStatements ) )
					.as( "inserts into the first secondary table in the flush: %s", allStatements )
					.isPositive();
			assertThat( insertsInto( "cb_doc_s2", allStatements ) )
					.as( "inserts into the second secondary table in the flush: %s", allStatements )
					.isPositive();

			assertThat( statementsAtEvent ).containsKeys( 1, 2 );
			final var beforeSecond = statementsAtEvent.get( 2 );
			assertThat( insertsInto( "cb_doc_s1", beforeSecond ) )
					.as( "the second entity's insert into the first secondary table should have been"
							+ " executed before its post-insert event; executed so far: %s; whole flush: %s",
							beforeSecond, allStatements )
					.isPositive();
			assertThat( insertsInto( "cb_doc_s2", beforeSecond ) )
					.as( "the second entity's insert into the second secondary table should have been"
							+ " executed before its post-insert event; executed so far: %s; whole flush: %s",
							beforeSecond, allStatements )
					.isPositive();
		} );
	}

	private static long updatesOf(String table, List<String> statements) {
		return countStartingWith( "update " + table + " ", statements );
	}

	private static long insertsInto(String table, List<String> statements) {
		return countStartingWith( "insert into " + table + " ", statements );
	}

	private static long countStartingWith(String prefix, List<String> statements) {
		return statements.stream()
				.map( sql -> sql.toLowerCase( Locale.ROOT ).replaceAll( "\\s+", " " ).trim() )
				// a column list may follow the table name without a space
				.map( sql -> sql.replace( "(", " (" ) )
				.filter( sql -> sql.startsWith( prefix ) )
				.count();
	}

	@Entity(name = "CallbackItem")
	@Table(name = "cb_item")
	@SecondaryTable(name = "cb_item_details")
	@SecondaryRow(table = "cb_item_details", optional = false)
	@DynamicUpdate
	static class Item {
		@Id
		Integer id;
		String name;
		@Column(table = "cb_item_details")
		String notes;

		Item() {
		}

		Item(Integer id, String name, String notes) {
			this.id = id;
			this.name = name;
			this.notes = notes;
		}
	}

	@Entity(name = "CallbackDoc")
	@Table(name = "cb_doc")
	@SecondaryTable(name = "cb_doc_s1")
	@SecondaryTable(name = "cb_doc_s2")
	static class Doc {
		@Id
		Integer id;
		String title;
		@Column(table = "cb_doc_s1")
		String inFirst;
		@Column(table = "cb_doc_s2")
		String inSecond;

		Doc() {
		}

		Doc(Integer id, String title, String inFirst, String inSecond) {
			this.id = id;
			this.title = title;
			this.inFirst = inFirst;
			this.inSecond = inSecond;
		}
	}
}
