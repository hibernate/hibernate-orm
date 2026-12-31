package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Tuple;

import org.hibernate.Session;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLog;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/// The history of an association with a join table is recorded in the audit
/// table of the join table, by the changesets which modify the owning side.
/// The unowned side reads it there, even though it was not itself modified.
@JiraKey("HHH-21531")
@AuditedTest
@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = {
		AuditInverseJoinTableTest.Team.class,
		AuditInverseJoinTableTest.Player.class,
		AuditInverseJoinTableTest.Desk.class,
		AuditInverseJoinTableTest.Clerk.class,
		AuditInverseJoinTableTest.CompositeDesk.class,
		AuditInverseJoinTableTest.CompositeClerk.class,
		AuditInverseJoinTableTest.Room.class,
		AuditInverseJoinTableTest.Badge.class,
		AuditInverseJoinTableTest.Locker.class,
		AuditInverseJoinTableTest.Holder.class,
		AuditInverseJoinTableTest.Part.class,
		AuditInverseJoinTableTest.Plug.class,
		AuditInverseJoinTableTest.Socket.class,
		AuditInverseJoinTableTest.Link.class
})
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
@ServiceRegistry(settings = @Setting(name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.TemporalInsertUpdateOrderingTest$Changesets"))
class AuditInverseJoinTableTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void membershipAtEachChangeset(SessionFactoryScope scope) {
		final var changesets = playerHistory( scope );

		final var first = List.of( List.of( 11, 12 ), List.of( 11 ), List.of( 11 ), List.of( 11 ),
				List.of( 11, 12 ), List.of( 11 ) );
		final var second = List.of( List.of(), List.of( 12 ), List.of(), List.of(), List.of(), List.of() );
		for ( int i = 0; i < changesets.size(); i++ ) {
			final int changeset = i;
			at( scope, changesets.get( i ), session -> {
				assertEquals( first.get( changeset ), ids( session.find( Team.class, 1 ).players ) );
				assertEquals( second.get( changeset ), ids( session.find( Team.class, 2 ).players ) );
				assertEquals( first.get( changeset ),
						session.find( Team.class, 1 ).ordered.stream().map( player -> player.id ).toList() );
				assertEquals( new HashSet<>( first.get( changeset ) ),
						session.find( Team.class, 1 ).byId.keySet() );
			} );
			at( scope, changesets.get( i ), session -> {
				final var teams = session.createSelectionQuery(
						"from Team t left join fetch t.players order by t.id", Team.class ).getResultList();
				assertEquals( first.get( changeset ), ids( teams.get( 0 ).players ) );
				assertEquals( second.get( changeset ), ids( teams.get( 1 ).players ) );
			} );
			at( scope, changesets.get( i ), session -> assertEquals(
					List.of( first.get( changeset ).size(), second.get( changeset ).size() ),
					session.createSelectionQuery( "select size(t.players) from Team t order by t.id", Integer.class )
							.getResultList()
			) );
		}
	}

	@Test
	void currentMembership(SessionFactoryScope scope) {
		playerHistory( scope );
		scope.inTransaction( session -> {
			assertEquals( List.of( 11 ), ids( session.find( Team.class, 1 ).players ) );
			assertEquals( List.of(), ids( session.find( Team.class, 2 ).players ) );
		} );
	}

	@Test
	void membershipInAllChangesets(SessionFactoryScope scope) {
		final var changesets = playerHistory( scope );
		final var renamed = scope.fromTransaction( session -> {
			session.find( Team.class, 1 ).name = "renamed";
			session.find( Team.class, 2 ).name = "renamed";
			return session.getCurrentChangesetIdentifier();
		} );
		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			// each revision of a team has the players it had as of that changeset
			assertEquals(
					List.of( row( changesets.get( 0 ), 1, 11 ), row( changesets.get( 0 ), 1, 12 ),
							row( changesets.get( 0 ), 2, null ), row( renamed, 1, 11 ), row( renamed, 2, null ) ),
					rows( session, "select changesetId(t), t.id, p.id from Team t left join t.players p"
							+ " order by changesetId(t), t.id, p.id" )
			);
			assertEquals(
					List.of( row( changesets.get( 0 ), 1, 2 ), row( changesets.get( 0 ), 2, 0 ),
							row( renamed, 1, 1 ), row( renamed, 2, 0 ) ),
					rows( session, "select changesetId(t), t.id, size(t.players) from Team t"
							+ " order by changesetId(t), t.id" )
			);
			// a team reached from a revision of a player is the team as of that revision
			assertEquals(
					List.of( row( changesets.get( 0 ), 1, 2 ), row( changesets.get( 1 ), 2, 1 ),
							row( changesets.get( 4 ), 1, 2 ) ),
					rows( session, "select changesetId(p), t.id, size(t.players) from Player p join p.team t"
							+ " where p.id = 12 and modificationType(p) <> org.hibernate.audit.ModificationType.DEL"
							+ " order by changesetId(p)" )
			);
		} );
	}

	@Test
	void bulkRemovalOfUnownedSide(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Team( 3 ) ) );
		scope.inTransaction( session ->
				session.createMutationQuery( "delete from Team where id = 3" ).executeUpdate() );
		try ( var auditLog = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( 2, auditLog.getChangesets( Team.class, 3 ).size() );
		}
	}

	/// Moves player 12 from team 1 to team 2, to no team, and back to team 1,
	/// and then removes it.
	private static List<Object> playerHistory(SessionFactoryScope scope) {
		final List<Object> changesets = new ArrayList<>();
		changesets.add( change( scope, session -> {
			final var team = new Team( 1 );
			session.persist( team );
			session.persist( new Team( 2 ) );
			session.persist( new Player( 11, team ) );
			session.persist( new Player( 12, team ) );
		} ) );
		changesets.add( change( scope,
				session -> session.find( Player.class, 12 ).team = session.find( Team.class, 2 ) ) );
		changesets.add( change( scope, session -> session.find( Player.class, 12 ).team = null ) );
		changesets.add( change( scope, session -> session.find( Player.class, 12 ).name = "renamed" ) );
		changesets.add( change( scope,
				session -> session.find( Player.class, 12 ).team = session.find( Team.class, 1 ) ) );
		changesets.add( change( scope, session -> session.remove( session.find( Player.class, 12 ) ) ) );
		return changesets;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void nestedInverseJoinUsesClerkChangeset(SessionFactoryScope scope) {
		final var first = change( scope, session -> {
			final var desk = new Desk( 1 );
			session.persist( desk );
			session.persist( new Desk( 2 ) );
			session.persist( new Clerk( 11, desk ) );
		} );
		final var moved = change(
				scope,
				session -> session.find( Clerk.class, 11 ).desk = session.find( Desk.class, 2 )
		);
		final var unassigned = change( scope, session -> session.find( Clerk.class, 11 ).desk = null );

		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			assertEquals(
					List.of( row( first, 11, 1, 11 ), row( moved, 11, 2, 11 ) ),
					rows(
							session,
							"""
							select changesetId(c), c.id, d.id, a.id
							from Clerk c join c.desk d left join d.clerk a
							order by changesetId(c)
							"""
					)
			);
			assertEquals(
					List.of( row( first, 1, 11 ), row( moved, 2, 11 ), row( unassigned, null, null ) ),
					rows(
							session,
							"""
							select changesetId(c), d.id, a.id
							from Clerk c left join c.desk d left join d.clerk a
							order by changesetId(c)
							"""
					)
			);
			assertEquals(
					List.of( row( first, 1, 11 ), row( moved, 2, 11 ), row( unassigned, null, null ) ),
					rows(
							session,
							"""
							select changesetId(c), d.id, a.id
							from Clerk c left join c.desk d on fk(d.clerk) = c.id
							left join d.clerk a
							order by changesetId(c)
							"""
					)
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseFetchUsesEffectiveChangeset(SessionFactoryScope scope) {
		change( scope, session -> {
			final var team = new Team( 5 );
			team.name = "first";
			final var desk = new Desk( 1 );
			desk.name = "original";
			final var clerk = new Clerk( 11, desk );
			clerk.team = team;
			session.persist( team );
			session.persist( desk );
			session.persist( clerk );
		} );
		change( scope, session -> session.find( Team.class, 5 ).name = "second" );
		change( scope, session -> session.find( Desk.class, 1 ).name = "renamed" );

		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			final var desks = session.createSelectionQuery(
					"from Desk d left join fetch d.clerk order by changesetId(d)",
					Desk.class
			).getResultList();
			assertEquals( 2, desks.size() );
			assertSame( desks.get( 0 ), desks.get( 0 ).clerk.desk );
			assertSame( desks.get( 1 ), desks.get( 1 ).clerk.desk );
		} );
		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			final var desks = session.createSelectionQuery(
					"""
					from Desk d left join fetch d.clerk c left join fetch c.team
					order by changesetId(d)
					""",
					Desk.class
			).getResultList();
			assertEquals( 2, desks.size() );
			assertEquals( "first", desks.get( 0 ).clerk.team.name );
			assertEquals( "second", desks.get( 1 ).clerk.team.name );
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"2, from Desk d left join fetch d.clerk",
			"2, select d from Desk d left join d.clerk c",
			"4, select d from Desk d left join d.clerk c on c.id = 12 where c.id is null"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseJoinReusedForFetch(int joins, String hql, SessionFactoryScope scope) {
		change( scope, session -> {
			final var desk = new Desk( 1 );
			session.persist( desk );
			session.persist( new Clerk( 11, desk ) );
		} );
		final var observer = scope.getCollectingStatementObserver();
		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			observer.clear();
			final var desk = session.createSelectionQuery( hql, Desk.class ).getSingleResult();
			assertEquals( 11, desk.clerk.id );
			// Each association needs the clerk history and its join table.
			// Only a user restriction requires a separate join for the fetch.
			observer.assertQuery( 0 ).containsToken( " join ", joins );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseForeignKeyInJoinPredicate(SessionFactoryScope scope) {
		final var first = change( scope, session -> {
			final var desk = new Desk( 1 );
			final var other = new Desk( 2 );
			session.persist( desk );
			session.persist( other );
			session.persist( new Desk( 3 ) );
			session.persist( new Clerk( 11, desk ) );
			session.persist( new Clerk( 12, other ) );
		} );
		final var moved = change(
				scope,
				session -> session.find( Clerk.class, 11 ).desk = session.find( Desk.class, 3 )
		);

		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			assertEquals(
					List.of( row( first, 11, 1 ), row( first, 12, null ), row( moved, 11, 3 ) ),
					rows(
							session,
							"""
							select changesetId(c), c.id, d.id
							from Clerk c left join c.desk d on fk(d.clerk) = 11
							order by changesetId(c), c.id
							"""
					)
			);
			assertEquals(
					List.of( row( first, 11, 1 ), row( moved, 11, 3 ) ),
					rows(
							session,
							"""
							select changesetId(c), c.id, d.id
							from Clerk c join c.desk d on fk(d.clerk) = 11
							order by changesetId(c)
							"""
					)
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseAssociationInCorrelatedJoinPredicate(SessionFactoryScope scope) {
		final var first = change( scope, session -> {
			final var desk = new Desk( 1 );
			session.persist( desk );
			session.persist( new Desk( 2 ) );
			session.persist( new Clerk( 11, desk ) );
		} );
		final var moved = change(
				scope,
				session -> session.find( Clerk.class, 11 ).desk = session.find( Desk.class, 2 )
		);

		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			final var query = """
					select changesetId(c), d.id
					from Clerk c left join c.desk d on %s
					order by changesetId(c)
					""";
			for ( var predicate : List.of(
					"exists (select 1 from d.clerk a where a.id = 11)",
					"exists (select 1 from Clerk x where x.id = d.clerk.id)",
					"exists (select 1 from d.clerk a where a.id = d.clerk.id and d.clerk.name is null)",
					"c.id in (select a.id from d.clerk a)",
					"(select max(x.id) from Clerk x where x = d.clerk) = c.id",
					"exists (select 1 from Clerk x where x.id = fk(d.clerk))",
					"exists (select 1 where fk(d.clerk) = c.id)",
					"c.id in (select x.id from Clerk x where x.id = fk(d.clerk))",
					"(select max(x.id) from Clerk x where x.id = fk(d.clerk)) = c.id",
					"exists (select 1 from Clerk x join x.desk y on exists"
							+ " (select 1 from Clerk z where z.id = fk(d.clerk) and z.id = fk(y.clerk)))"
			) ) {
				assertEquals(
						List.of( row( first, 1 ), row( moved, 2 ) ),
						rows( session, query.formatted( predicate ) ),
						predicate
				);
			}
			for ( var predicate : List.of(
					"exists (select 1 from d.clerk a where a.id = 12)",
					"12 in (select a.id from d.clerk a)",
					"exists (select 1 from Clerk x where x.id = fk(d.clerk) and x.id = 12)"
			) ) {
				assertEquals(
						List.of( row( first, null ), row( moved, null ) ),
						rows( session, query.formatted( predicate ) ),
						predicate
				);
			}
			assertEquals(
					List.of( row( first, 1 ), row( moved, null ) ),
					rows( session, query.formatted( "exists (select 1 from d.clerk a where a.id = 11 and d.id = 1)" ) )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCorrelatedAttributeJoin.class)
	void correlatedLeftJoinPreservesVacantDesk(SessionFactoryScope scope) {
		teamDeskHistory( scope );
		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			final var query = """
					select t.name, d.id from Team t left join t.desks d
					on exists (select 1 from Clerk x left join d.clerk a %s)
					order by changesetId(t)
					""";
			assertEquals(
					List.of( row( "first", 2 ), row( "moved", 1 ) ),
					rows( session, query.formatted( "where a.id is null" ) )
			);
			assertEquals(
					List.of( row( "first", 1 ), row( "moved", 2 ) ),
					rows( session, query.formatted( "on a.id = x.id where a.id is not null" ) )
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCorrelatedAttributeJoin.class)
	void leftJoinFromCorrelatedPathUsesOwnerChangeset(SessionFactoryScope scope) {
		teamDeskHistory( scope );
		// A later desk revision must not produce another match in the subquery.
		change( scope, session -> session.find( Desk.class, 1 ).name = "renamed" );
		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			assertEquals(
					List.of( row( "first", 2 ), row( "moved", 1 ) ),
					rows(
							session,
							"""
							select t.name, d.id from Team t left join t.desks d
							on exists (
								select 1 from t.desks x left join d.clerk a
								where x.id = d.id and a.id is null
							)
							order by changesetId(t)
							"""
					)
			);
			assertEquals(
					List.of( row( 11, 1 ), row( 11, 2 ) ),
					rows(
							session,
							"""
							select c.id, d.id from Clerk c left join c.desk d
							on 1 = (
								select count(*) from c.desk x left join d.clerk a
								where x.id = d.id and a.id = c.id and changesetId(a) = changesetId(c)
							)
							order by changesetId(c)
							"""
					)
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void inverseAssociationInUnionOperands(SessionFactoryScope scope) {
		teamDeskHistory( scope );
		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			final var query = """
					select t.name, d.id from Team t left join t.desks d
					on 11 in (%s union all select b.id from d.clerk b)
					order by changesetId(t), d.id
					""";
			for ( var firstOperand : List.of(
					"select a.id from Clerk a where a.id = 12",
					"select a.id from d.clerk a where a.id = 12"
			) ) {
				assertEquals(
						List.of( row( "first", 1 ), row( "moved", 2 ) ),
						rows( session, query.formatted( firstOperand ) ),
						firstOperand
				);
			}
			// The second operand's correlation must not restrict the first operand.
			assertEquals(
					List.of( row( "first", 1 ), row( "first", 2 ), row( "moved", 1 ), row( "moved", 2 ) ),
					rows( session, query.formatted( "select a.id from Clerk a" ) )
			);
		} );
	}

	private static void teamDeskHistory(SessionFactoryScope scope) {
		change( scope, session -> {
			final var team = new Team( 1 );
			team.name = "first";
			final var first = new Desk( 1 );
			final var second = new Desk( 2 );
			session.persist( first );
			session.persist( second );
			team.desks.add( first );
			team.desks.add( second );
			session.persist( team );
			session.persist( new Clerk( 11, first ) );
		} );
		change( scope, session -> {
			session.find( Clerk.class, 11 ).desk = session.find( Desk.class, 2 );
			session.find( Team.class, 1 ).name = "moved";
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21543")
	void compositeForeignKeyProjection(SessionFactoryScope scope) {
		compositeDeskWithClerk( scope );
		scope.inTransaction( AuditInverseJoinTableTest::assertCompositeForeignKeyProjection );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21543")
	void compositeForeignKeyProjectionAtChangeset(SessionFactoryScope scope) {
		final var created = compositeDeskWithClerk( scope );
		at( scope, created, AuditInverseJoinTableTest::assertCompositeForeignKeyProjection );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21543")
	void compositeForeignKeyProjectionAcrossChangesets(SessionFactoryScope scope) {
		compositeDeskWithClerk( scope );
		at( scope, AuditLog.ALL_CHANGESETS, AuditInverseJoinTableTest::assertCompositeForeignKeyProjection );
	}

	private static Object compositeDeskWithClerk(SessionFactoryScope scope) {
		return change( scope, session -> {
			final var desk = new CompositeDesk();
			desk.id = 1;
			session.persist( desk );
			final var vacant = new CompositeDesk();
			vacant.id = 2;
			session.persist( vacant );
			final var clerk = new CompositeClerk();
			clerk.id = new ClerkKey( 11, 12 );
			clerk.desk = desk;
			session.persist( clerk );
		} );
	}

	private static void assertCompositeForeignKeyProjection(Session session) {
		final var key = new ClerkKey( 11, 12 );
		assertEquals( List.of( row( 1, key ), row( 2, null ) ), rows( session,
				"select d.id, fk(d.clerk) from CompositeDesk d order by d.id" ) );
		assertEquals( List.of( row( 1, key, key ), row( 2, null, null ) ), rows( session,
				"select d.id, fk(d.clerk), fk(d.clerk) from CompositeDesk d order by d.id" ) );
		final var tuples = session.createSelectionQuery(
				"select d.id as deskId, fk(d.clerk) as clerkKey, fk(d.clerk) as repeatedKey from CompositeDesk d order by d.id",
				Tuple.class ).getResultList();
		assertEquals( 2, tuples.size() );
		assertEquals( 1, tuples.get( 0 ).get( "deskId", Integer.class ) );
		assertEquals( key, tuples.get( 0 ).get( "clerkKey", ClerkKey.class ) );
		assertEquals( key, tuples.get( 0 ).get( "repeatedKey", ClerkKey.class ) );
		assertEquals( null, tuples.get( 1 ).get( "clerkKey", ClerkKey.class ) );
		assertEquals( List.of( 1 ), session.createSelectionQuery(
				"select d.id from CompositeDesk d where fk(d.clerk) = :key", Integer.class )
				.setParameter( "key", key ).getResultList() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void compositeInverseAssociationInCorrelatedJoinPredicate(SessionFactoryScope scope) {
		change( scope, session -> {
			final var desk = new CompositeDesk();
			desk.id = 1;
			session.persist( desk );
			final var clerk = new CompositeClerk();
			clerk.id = new ClerkKey( 11, 12 );
			clerk.desk = desk;
			session.persist( clerk );
		} );

		at( scope, AuditLog.ALL_CHANGESETS, session -> assertEquals(
				List.of( row( 11, 1 ) ),
				rows(
						session,
						"""
						select c.id.badgeNumber, d.id
						from CompositeClerk c left join c.desk d
							on exists (select 1 from d.clerk a where a.id = c.id)
						"""
				)
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseJoinTracksChangesToTheOwningRow(SessionFactoryScope scope) {
		teamDeskHistory( scope );
		final var renamed = change( scope, session -> session.find( Clerk.class, 11 ).name = "renamed" );
		final var occupied = change( scope, session -> session.find( Team.class, 1 ).name = "occupied" );
		final var vacant = change( scope, session -> {
			final var clerk = session.find( Clerk.class, 11 );
			clerk.desk.clerk = null;
			session.remove( clerk );
			session.find( Team.class, 1 ).name = "vacant";
		} );

		at( scope, AuditLog.ALL_CHANGESETS, session -> assertEquals(
				List.of( row( occupied, 11, renamed, "renamed" ), row( vacant, null, null, null ) ),
				rows(
						session,
						"""
						select changesetId(t), fk(d.clerk), changesetId(c), c.name
						from Team t join t.desks d left join d.clerk c
						where d.id = 2 and t.name in ('occupied', 'vacant')
						order by changesetId(t)
						"""
				)
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseJoinFromCollectionElementUsesTeamChangeset(SessionFactoryScope scope) {
		final var first = change( scope, session -> {
			final var team = new Team( 1 );
			final var desk = new Desk( 1 );
			session.persist( desk );
			team.desks.add( desk );
			session.persist( team );
			session.persist( new Clerk( 11, desk ) );
		} );
		final var vacant = change( scope, session -> {
			session.find( Clerk.class, 11 ).desk = null;
			session.find( Team.class, 1 ).name = "renamed";
		} );

		at( scope, AuditLog.ALL_CHANGESETS, session -> {
			assertEquals(
					List.of( row( first, 1, 11 ), row( vacant, 1, null ) ),
					rows(
							session,
							"""
							select changesetId(t), d.id, c.id
							from Team t left join t.desks d left join d.clerk c
							order by changesetId(t)
							"""
					)
			);
			assertEquals(
					List.of( row( first, 1, 11 ) ),
					rows(
							session,
							"""
							select changesetId(t), d.id, c.id
							from Team t left join t.desks d join d.clerk c
							"""
					)
			);
			final var query = """
					select changesetId(t), d.id
					from Team t left join t.desks d on %s
					order by changesetId(t)
					""";
			for ( var predicate : List.of(
					"fk(d.clerk) = 11",
					"exists (select 1 from Clerk x where x.id = fk(d.clerk))",
					"exists (select 1 from d.clerk a where a.id = 11)",
					"exists (select 1 from Clerk x where x.id = d.clerk.id)",
					"11 in (select a.id from d.clerk a)"
			) ) {
				assertEquals(
						List.of( row( first, 1 ), row( vacant, null ) ),
						rows( session, query.formatted( predicate ) ),
						predicate
				);
			}
			for ( var predicate : List.of(
					"fk(d.clerk) is null",
					"exists (select 1 from Clerk x where fk(d.clerk) is null)",
					"not exists (select 1 from d.clerk a)"
			) ) {
				assertEquals(
						List.of( row( first, null ), row( vacant, 1 ) ),
						rows( session, query.formatted( predicate ) ),
						predicate
				);
			}
		} );
	}

	@Test
	void unownedOneToOneAtEachChangeset(SessionFactoryScope scope) {
		final List<Object> changesets = new ArrayList<>();
		changesets.add( change( scope, session -> {
			final var desk = new Desk( 1 );
			session.persist( desk );
			session.persist( new Desk( 2 ) );
			session.persist( new Clerk( 11, desk ) );
		} ) );
		// a changeset which does not modify the association, or the unowned side
		changesets.add( change( scope, session -> session.find( Clerk.class, 11 ).name = "renamed" ) );
		changesets.add( change( scope,
				session -> session.find( Clerk.class, 11 ).desk = session.find( Desk.class, 2 ) ) );
		changesets.add( change( scope, session -> session.find( Clerk.class, 11 ).desk = null ) );
		changesets.add( change( scope,
				session -> session.find( Clerk.class, 11 ).desk = session.find( Desk.class, 1 ) ) );
		changesets.add( change( scope, session -> {
			// this modifies the desk too
			final var clerk = session.find( Clerk.class, 11 );
			clerk.desk.clerk = null;
			session.remove( clerk );
		} ) );
		// the removed clerk still refers to the desk in its last audit row
		changesets.add( change( scope,
				session -> session.persist( new Clerk( 12, session.find( Desk.class, 1 ) ) ) ) );

		final var first = Arrays.asList( 11, 11, null, null, 11, null, 12 );
		final var second = Arrays.asList( null, null, 11, null, null, null, null );
		for ( int i = 0; i < changesets.size(); i++ ) {
			final int changeset = i;
			at( scope, changesets.get( i ), session -> {
				assertEquals( first.get( changeset ), clerkId( session.find( Desk.class, 1 ) ) );
				assertEquals( second.get( changeset ), clerkId( session.find( Desk.class, 2 ) ) );
			} );
			at( scope, changesets.get( i ), session -> assertEquals(
					Arrays.asList( first.get( changeset ), second.get( changeset ) ),
					session.createSelectionQuery( "from Desk d left join fetch d.clerk order by d.id", Desk.class )
							.getResultList().stream().map( AuditInverseJoinTableTest::clerkId ).toList()
			) );
		}
		scope.inTransaction( session -> {
			assertEquals( 12, clerkId( session.find( Desk.class, 1 ) ) );
			assertEquals( null, clerkId( session.find( Desk.class, 2 ) ) );
		} );

		final var renamed = change( scope, session -> session.find( Desk.class, 1 ).name = "renamed" );
		at( scope, AuditLog.ALL_CHANGESETS, session -> assertEquals(
				List.of( row( changesets.get( 0 ), 1, 11 ), row( changesets.get( 0 ), 2, null ),
						row( changesets.get( 5 ), 1, null ), row( renamed, 1, 12 ) ),
				rows( session, "select changesetId(d), d.id, c.id from Desk d left join d.clerk c"
						+ " order by changesetId(d), d.id" )
		) );
		try ( var auditLog = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( Arrays.asList( 11, null, 12 ),
					auditLog.getHistory( Desk.class, 1 ).stream().map( entry -> clerkId( entry.entity() ) ).toList() );
		}
	}

	@Test
	void associationExcludedFromAuditing(SessionFactoryScope scope) {
		final var created = change( scope, session -> {
			final var room = new Room( 1 );
			session.persist( room );
			session.persist( new Badge( 11, room ) );
		} );
		change( scope, session -> session.find( Badge.class, 11 ).name = "renamed" );
		// there is no history of the association, so its current state is read
		at( scope, created, session -> {
			final var room = session.find( Room.class, 1 );
			assertEquals( List.of( 11 ), room.badges.stream().map( badge -> badge.id ).toList() );
			assertEquals( 11, room.mainBadge.id );
		} );
	}

	@Test
	void unownedSideExcludedFromAuditing(SessionFactoryScope scope) {
		final var created = change( scope, session -> {
			final var locker = new Locker( 1 );
			session.persist( locker );
			session.persist( new Locker( 2 ) );
			session.persist( new Holder( 11, locker ) );
		} );
		change( scope, session -> {
			final var holder = session.find( Holder.class, 11 );
			holder.locker = session.find( Locker.class, 2 );
			holder.mainLocker = holder.locker;
		} );
		// the owning side has a history
		at( scope, created, session -> {
			assertEquals( 1, session.find( Holder.class, 11 ).locker.id );
			assertEquals( 1, session.find( Holder.class, 11 ).mainLocker.id );
		} );
		// an excluded attribute is absent from an entity read at a changeset
		at( scope, created, session -> {
			assertEquals( null, session.find( Locker.class, 1 ).holders );
			assertEquals( null, session.find( Locker.class, 1 ).mainHolder );
		} );
		// a query which joins the excluded side reads the current association
		at( scope, created, session -> {
			assertEquals( List.of( row( 2, 11 ) ),
					rows( session, "select l.id, h.id from Locker l join l.holders h" ) );
			assertEquals( List.of( row( 2, 11 ) ),
					rows( session, "select l.id, h.id from Locker l join l.mainHolder h" ) );
		} );
	}

	@Test
	void bothSidesInOneHierarchy(SessionFactoryScope scope) {
		final List<Object> changesets = new ArrayList<>();
		changesets.add( change( scope, session -> {
			final var socket = new Socket();
			socket.id = 1;
			session.persist( socket );
			final var other = new Socket();
			other.id = 2;
			session.persist( other );
			final var plug = new Plug();
			plug.id = 11;
			plug.socket = socket;
			session.persist( plug );
		} ) );
		changesets.add( change( scope,
				session -> session.find( Plug.class, 11 ).socket = session.find( Socket.class, 2 ) ) );
		changesets.add( change( scope, session -> session.find( Plug.class, 11 ).socket = null ) );

		final var sockets = Arrays.asList( 1, 2, null );
		for ( int i = 0; i < changesets.size(); i++ ) {
			final Integer expected = sockets.get( i );
			at( scope, changesets.get( i ), session -> {
				final var socket = session.find( Plug.class, 11 ).socket;
				assertEquals( expected, socket == null ? null : socket.id );
			} );
			at( scope, changesets.get( i ), session -> {
				for ( int id = 1; id <= 2; id++ ) {
					final var plug = session.find( Socket.class, id ).plug;
					assertEquals( expected != null && expected == id ? 11 : null, plug == null ? null : plug.id );
				}
			} );
		}
	}

	@Test
	void selfReferencingOneToOneIsRecorded(SessionFactoryScope scope) {
		final var created = change( scope, session -> {
			final var first = new Link();
			first.id = 1;
			session.persist( first );
			final var second = new Link();
			second.id = 2;
			second.next = first;
			session.persist( second );
		} );
		at( scope, created, session -> {
			assertEquals( null, session.find( Link.class, 1 ).next );
			assertEquals( 1, session.find( Link.class, 2 ).next.id );
		} );
	}

	private static Object change(SessionFactoryScope scope, Consumer<Session> action) {
		return scope.fromTransaction( session -> {
			action.accept( session );
			session.flush();
			return session.getCurrentChangesetIdentifier();
		} );
	}

	private static void at(SessionFactoryScope scope, Object changeset, Consumer<Session> action) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession() ) {
			action.accept( session );
		}
	}

	private static List<Object> row(Object... values) {
		return Arrays.asList( values );
	}

	private static List<List<Object>> rows(Session session, String hql) {
		return session.createSelectionQuery( hql, Object[].class ).getResultList().stream()
				.map( (Function<Object[], List<Object>>) Arrays::asList ).toList();
	}

	private static List<Integer> ids(Set<Player> players) {
		return players.stream().map( player -> player.id ).sorted().toList();
	}

	private static Integer clerkId(Desk desk) {
		return desk.clerk == null ? null : desk.clerk.id;
	}

	@Entity(name = "Team")
	@Audited
	static class Team {
		@Id int id;
		String name;
		@OneToMany(mappedBy = "team")
		Set<Player> players = new HashSet<>();
		@OneToMany(mappedBy = "team")
		@OrderBy("id")
		List<Player> ordered = new ArrayList<>();
		@OneToMany(mappedBy = "team")
		@MapKey(name = "id")
		Map<Integer, Player> byId = new HashMap<>();
		@ManyToMany
		Set<Desk> desks = new HashSet<>();

		Team() {
		}

		Team(int id) {
			this.id = id;
		}
	}

	@Entity(name = "Player")
	@Audited
	static class Player {
		@Id int id;
		String name;
		@ManyToOne
		@JoinTable(name = "team_player",
				joinColumns = @JoinColumn(name = "player_id"),
				inverseJoinColumns = @JoinColumn(name = "team_id"))
		Team team;

		Player() {
		}

		Player(int id, Team team) {
			this.id = id;
			this.team = team;
		}
	}

	@Entity(name = "Desk")
	@Audited
	static class Desk {
		@Id int id;
		String name;
		@OneToOne(mappedBy = "desk")
		Clerk clerk;

		Desk() {
		}

		Desk(int id) {
			this.id = id;
		}
	}

	@Entity(name = "Clerk")
	@Audited
	static class Clerk {
		@Id int id;
		String name;
		@ManyToOne(fetch = LAZY)
		Team team;
		@OneToOne
		@JoinTable(name = "desk_clerk",
				joinColumns = @JoinColumn(name = "clerk_id"),
				inverseJoinColumns = @JoinColumn(name = "desk_id"))
		Desk desk;

		Clerk() {
		}

		Clerk(int id, Desk desk) {
			this.id = id;
			this.desk = desk;
		}
	}

	@Entity(name = "CompositeDesk")
	@Audited
	static class CompositeDesk {
		@Id int id;
		@OneToOne(mappedBy = "desk")
		CompositeClerk clerk;
	}

	@Embeddable
	record ClerkKey(int badgeNumber, int branchId) {
	}

	@Entity(name = "CompositeClerk")
	@Audited
	static class CompositeClerk {
		@EmbeddedId ClerkKey id;
		@OneToOne
		@JoinTable(name = "composite_desk_clerk",
				joinColumns = {
						@JoinColumn(name = "clerk_num", referencedColumnName = "badgeNumber"),
						@JoinColumn(name = "clerk_branch", referencedColumnName = "branchId")
				},
				inverseJoinColumns = @JoinColumn(name = "desk_id"))
		CompositeDesk desk;
	}

	@Entity(name = "Room")
	@Audited
	static class Room {
		@Id int id;
		@OneToMany(mappedBy = "room")
		Set<Badge> badges = new HashSet<>();
		@OneToOne(mappedBy = "mainRoom")
		Badge mainBadge;

		Room() {
		}

		Room(int id) {
			this.id = id;
		}
	}

	@Entity(name = "Badge")
	@Audited
	static class Badge {
		@Id int id;
		String name;
		@Audited.Excluded
		@ManyToOne
		@JoinTable(name = "room_badge",
				joinColumns = @JoinColumn(name = "badge_id"),
				inverseJoinColumns = @JoinColumn(name = "room_id"))
		Room room;
		@Audited.Excluded
		@OneToOne
		@JoinTable(name = "room_main_badge",
				joinColumns = @JoinColumn(name = "main_badge_id"),
				inverseJoinColumns = @JoinColumn(name = "main_room_id"))
		Room mainRoom;

		Badge() {
		}

		Badge(int id, Room room) {
			this.id = id;
			this.room = room;
			this.mainRoom = room;
		}
	}

	@Entity(name = "Locker")
	@Audited
	static class Locker {
		@Id int id;
		@Audited.Excluded
		@OneToMany(mappedBy = "locker")
		Set<Holder> holders = new HashSet<>();
		@Audited.Excluded
		@OneToOne(mappedBy = "mainLocker")
		Holder mainHolder;

		Locker() {
		}

		Locker(int id) {
			this.id = id;
		}
	}

	@Entity(name = "Holder")
	@Audited
	static class Holder {
		@Id int id;
		@ManyToOne
		@JoinTable(name = "locker_holder",
				joinColumns = @JoinColumn(name = "holder_id"),
				inverseJoinColumns = @JoinColumn(name = "locker_id"))
		Locker locker;
		@OneToOne
		@JoinTable(name = "locker_main_holder",
				joinColumns = @JoinColumn(name = "main_holder_id"),
				inverseJoinColumns = @JoinColumn(name = "main_locker_id"))
		Locker mainLocker;

		Holder() {
		}

		Holder(int id, Locker locker) {
			this.id = id;
			this.locker = locker;
			this.mainLocker = locker;
		}
	}

	@Entity(name = "Part")
	@Audited
	static class Part {
		@Id int id;
	}

	@Entity(name = "Plug")
	static class Plug extends Part {
		@OneToOne
		@JoinTable(name = "plug_socket",
				joinColumns = @JoinColumn(name = "plug_id"),
				inverseJoinColumns = @JoinColumn(name = "socket_id"))
		Socket socket;
	}

	@Entity(name = "Socket")
	static class Socket extends Part {
		@OneToOne(mappedBy = "socket")
		Plug plug;
	}

	@Entity(name = "Link")
	@Audited
	static class Link {
		@Id int id;
		@OneToOne
		@JoinTable(name = "link_next",
				joinColumns = @JoinColumn(name = "link_id"),
				inverseJoinColumns = @JoinColumn(name = "next_id"))
		Link next;
		@OneToOne(mappedBy = "next")
		Link previous;
	}
}
