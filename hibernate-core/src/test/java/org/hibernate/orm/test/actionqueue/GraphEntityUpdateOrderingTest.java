package org.hibernate.orm.test.actionqueue;

import java.util.List;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.cfg.BatchSettings;

import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Jpa(
		annotatedClasses = GraphEntityUpdateOrderingTest.Account.class,
		integrationSettings = {
				@Setting(name = BatchSettings.ORDER_UPDATES, value = "true"),
				@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "0"),
				@Setting(name = "hibernate.flush.queue.type", value = "graph")
		},
		useCollectingStatementInspector = true
)
class GraphEntityUpdateOrderingTest {
	@Test
	void independentUpdatesAreOrderedByIdentifier(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			for ( long id = 1; id <= 3; id++ ) {
				final Account account = new Account();
				account.id = id;
				em.persist( account );
			}
		} );
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			// Different dirty attributes expose the row order without parsing bind values.
			em.find( Account.class, 3L ).third = "updated";
			em.find( Account.class, 1L ).first = "updated";
			em.find( Account.class, 2L ).second = "updated";
			inspector.clear();
			em.flush();
		} );
		final List<String> updates = inspector.getSqlQueries().stream()
				.map( sql -> sql.toLowerCase( Locale.ROOT ) )
				.filter( sql -> sql.contains( "update graph_order_account" ) )
				.toList();
		assertEquals( 3, updates.size(), updates.toString() );
		assertTrue( updates.get( 0 ).contains( "name_first" ), updates.toString() );
		assertTrue( updates.get( 1 ).contains( "name_second" ), updates.toString() );
		assertTrue( updates.get( 2 ).contains( "name_third" ), updates.toString() );
	}

	@Test
	void repeatedStatementShapesDoNotLeapfrogLowerIdentifiers(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			for ( long id = 11; id <= 13; id++ ) {
				final Account account = new Account();
				account.id = id;
				em.persist( account );
			}
		} );
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			em.find( Account.class, 13L ).first = "updated";
			em.find( Account.class, 11L ).first = "updated";
			em.find( Account.class, 12L ).second = "updated";
			inspector.clear();
			em.flush();
		} );
		final List<String> updates = inspector.getSqlQueries().stream()
				.map( sql -> sql.toLowerCase( Locale.ROOT ) )
				.filter( sql -> sql.contains( "update graph_order_account" ) )
				.toList();
		assertEquals( 3, updates.size(), updates.toString() );
		assertTrue( updates.get( 0 ).contains( "name_first" ), updates.toString() );
		assertTrue( updates.get( 1 ).contains( "name_second" ), updates.toString() );
		assertTrue( updates.get( 2 ).contains( "name_first" ), updates.toString() );
	}

	@Test
	@Jpa(
			annotatedClasses = GraphEntityUpdateOrderingTest.Account.class,
			integrationSettings = {
					@Setting(name = BatchSettings.ORDER_UPDATES, value = "false"),
					@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "0"),
					@Setting(name = "hibernate.flush.queue.type", value = "graph")
			},
			useCollectingStatementInspector = true
	)
	void disabledOrderingRetainsEncounterOrder(EntityManagerFactoryScope scope) {
		assertOrdering( scope, 21L, List.of( "name_third", "name_first", "name_second" ) );
	}

	@Test
	@Jpa(
			annotatedClasses = GraphEntityUpdateOrderingTest.Account.class,
			integrationSettings = {
					@Setting(name = BatchSettings.ORDER_UPDATES, value = "true"),
					@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "0"),
					@Setting(name = "hibernate.flush.queue.type", value = "legacy")
			},
			useCollectingStatementInspector = true
	)
	void legacyOrderingRemainsTheReference(EntityManagerFactoryScope scope) {
		assertOrdering( scope, 31L, List.of( "name_first", "name_second", "name_third" ) );
	}

	private static void assertOrdering(EntityManagerFactoryScope scope, long start, List<String> expected) {
		scope.inTransaction( em -> {
			for ( long id = start; id < start + 3; id++ ) {
				final Account account = new Account();
				account.id = id;
				em.persist( account );
			}
		} );
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( em -> {
			em.find( Account.class, start + 2 ).third = "updated";
			em.find( Account.class, start ).first = "updated";
			em.find( Account.class, start + 1 ).second = "updated";
			inspector.clear();
			em.flush();
		} );
		final List<String> updates = inspector.getSqlQueries().stream()
				.map( sql -> sql.toLowerCase( Locale.ROOT ) )
				.filter( sql -> sql.contains( "update graph_order_account" ) )
				.toList();
		assertEquals( expected.size(), updates.size(), updates.toString() );
		for ( int i = 0; i < expected.size(); i++ ) {
			assertTrue( updates.get( i ).contains( expected.get( i ) ), updates.toString() );
		}
	}

	@Entity(name = "GraphOrderAccount")
	@Table(name = "graph_order_account")
	@DynamicUpdate
	public static class Account {
		@Id
		Long id;
		@Column(name = "name_first")
		String first;
		@Column(name = "name_second")
		String second;
		@Column(name = "name_third")
		String third;
	}
}
