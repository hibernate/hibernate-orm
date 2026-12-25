package org.hibernate.temporal.audit.collection;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.SQLOrder;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@AuditedTest
@DomainModel(annotatedClasses = {
		AuditOneToManyOrderingTest.Team.class,
		AuditOneToManyOrderingTest.Participant.class,
		DefaultChangelog.class
})
@SessionFactory
class AuditOneToManyOrderingTest {
	private Object initial;
	private Object renamed;

	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		initial = scope.fromTransaction( session -> {
			final var team = new Team();
			for ( var name : List.of( "Alice", "Bob" ) ) {
				final var participant = new Participant();
				participant.id = team.members.size() + 1;
				participant.name = name;
				session.persist( participant );
				team.members.add( participant );
				team.reviewers.add( participant );
			}
			session.persist( team );
			return session.getCurrentChangesetIdentifier();
		} );
		renamed = scope.fromTransaction( session -> {
			session.find( Participant.class, 1 ).name = "Carol";
			return session.getCurrentChangesetIdentifier();
		} );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void orderByAttribute(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( initial ).openSession()) {
			final var members = session.find( Team.class, 1 ).members;
			assertThat( members ).extracting( p -> p.name ).containsExactly( "Bob", "Alice" );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( renamed ).openSession()) {
			final var members = session.find( Team.class, 1 ).members;
			assertThat( members ).extracting( p -> p.name ).containsExactly( "Carol", "Bob" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void orderByPhysicalColumns(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( initial ).openSession()) {
			final var reviewers = session.find( Team.class, 1 ).reviewers;
			assertThat( reviewers ).extracting( p -> p.name ).containsExactly( "Alice", "Bob" );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( renamed ).openSession()) {
			final var reviewers = session.find( Team.class, 1 ).reviewers;
			assertThat( reviewers ).extracting( p -> p.name ).containsExactly( "Bob", "Carol" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void fetchOrderedCollections(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( initial ).openSession()) {
			final var team = session.createSelectionQuery( "from Team t join fetch t.members", Team.class )
					.getSingleResult();
			assertThat( team.members ).extracting( p -> p.name ).containsExactly( "Bob", "Alice" );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( renamed ).openSession()) {
			final var team = session.createSelectionQuery( "from Team t join fetch t.reviewers", Team.class )
					.getSingleResult();
			assertThat( team.reviewers ).extracting( p -> p.name ).containsExactly( "Bob", "Carol" );
		}
	}

	@Audited
	@Entity(name = "Team")
	static class Team {
		@Id
		int id = 1;

		@OneToMany
		@JoinColumn(name = "team_id")
		@Audited.CollectionTable(name = "team_members_aud")
		@OrderBy("name desc")
		List<Participant> members = new ArrayList<>();

		@OneToMany
		@JoinColumn(name = "review_team_id")
		@Audited.CollectionTable(name = "team_reviewers_aud")
		@SQLOrder("review_team_id, display_name")
		List<Participant> reviewers = new ArrayList<>();
	}

	@Audited
	@Entity(name = "Participant")
	static class Participant {
		@Id
		int id;
		@Column(name = "display_name")
		String name;
	}
}
