package org.hibernate.orm.test.annotations.derivedidentities;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import static org.assertj.core.api.Assertions.assertThat;

/// The favorite worker's identifier refers back to the boss by unique key.
/// An update to the boss must leave the favorite's foreign key intact.
@DomainModel(annotatedClasses = {
		UniqueKeyInIdCycleTest.Boss.class,
		UniqueKeyInIdCycleTest.Worker.class,
		UniqueKeyInIdCycleTest.RegionalBoss.class,
		UniqueKeyInIdCycleTest.RegionalWorker.class
})
@SessionFactory
class UniqueKeyInIdCycleTest {
	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = new Boss();
			boss.id = 1;
			boss.code = "BC";
			session.persist( boss );
			final var worker = new Worker();
			worker.id = new WorkerId( boss, "W1" );
			session.persist( worker );

			final var regionalBoss = new RegionalBoss();
			regionalBoss.id = 1;
			regionalBoss.code = "BC";
			regionalBoss.region = "NW";
			session.persist( regionalBoss );
			final var regionalWorker = new RegionalWorker();
			regionalWorker.id = new RegionalWorkerId( regionalBoss, "W2" );
			session.persist( regionalWorker );

			session.flush();
			boss.favorite = worker;
			regionalBoss.favorite = regionalWorker;
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Boss set favorite = null" ).execute();
			session.createMutationQuery( "update RegionalBoss set favorite = null" ).execute();
		} );
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void singleColumnUniqueKey(SessionFactoryScope scope) {
		final var boss = scope.fromTransaction( session -> {
			final var loaded = session.find( Boss.class, 1 );
			loaded.note = "updated";
			return loaded;
		} );
		scope.inTransaction( session -> {
			final var row = session.createNativeQuery(
					"select note, fav_code, fav_worker from cycle_boss",
					Object[].class
			).getSingleResult();
			assertThat( row ).containsExactly( "updated", "BC", "W1" );
			final var favorite = session.find( Boss.class, 1 ).favorite;
			assertThat( session.find( Worker.class, favorite.id ) ).isSameAs( favorite );
		} );
		assertThat( boss.favorite ).isNotNull();
		assertThat( boss.favorite.id.boss() ).isSameAs( boss );
		assertThat( boss.codeAssignments ).isOne();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void compositeUniqueKey(SessionFactoryScope scope) {
		final var boss = scope.fromTransaction( session -> {
			final var loaded = session.find( RegionalBoss.class, 1 );
			loaded.note = "updated";
			return loaded;
		} );
		scope.inTransaction( session -> {
			final var row = session.createNativeQuery(
					"select note, fav_code, fav_region, fav_worker from regional_boss",
					Object[].class
			).getSingleResult();
			assertThat( row ).containsExactly( "updated", "BC", "NW", "W2" );
			final var favorite = session.find( RegionalBoss.class, 1 ).favorite;
			assertThat( session.find( RegionalWorker.class, favorite.id ) ).isSameAs( favorite );
		} );
		assertThat( boss.favorite ).isNotNull();
		assertThat( boss.favorite.id.boss() ).isSameAs( boss );
	}

	@Entity(name = "Boss")
	@Table(name = "cycle_boss")
	static class Boss {
		@Id
		int id;
		String note;
		transient String code;
		transient int codeAssignments;

		@Access(AccessType.PROPERTY)
		@Column(unique = true, length = 8)
		public String getCode() {
			return code;
		}

		public void setCode(String code) {
			this.code = code;
			codeAssignments++;
		}

		@ManyToOne
		@JoinColumn(name = "fav_code", referencedColumnName = "boss_code")
		@JoinColumn(name = "fav_worker", referencedColumnName = "worker_code")
		Worker favorite;
	}

	@Entity(name = "Worker")
	static class Worker {
		@EmbeddedId
		WorkerId id;
	}

	@Embeddable
	record WorkerId(
			@ManyToOne @JoinColumn(name = "boss_code", referencedColumnName = "code") Boss boss,
			@Column(name = "worker_code", length = 8) String workerCode
	) {}

	@Entity(name = "RegionalBoss")
	@Table(name = "regional_boss", uniqueConstraints = @UniqueConstraint(columnNames = { "code", "region" }))
	static class RegionalBoss {
		@Id
		int id;
		String note;
		@Column(length = 8)
		String code;
		@Column(length = 8)
		String region;

		@ManyToOne
		@JoinColumn(name = "fav_code", referencedColumnName = "boss_code")
		@JoinColumn(name = "fav_region", referencedColumnName = "boss_region")
		@JoinColumn(name = "fav_worker", referencedColumnName = "worker_code")
		RegionalWorker favorite;
	}

	@Entity(name = "RegionalWorker")
	static class RegionalWorker {
		@EmbeddedId
		RegionalWorkerId id;
	}

	@Embeddable
	record RegionalWorkerId(
			@ManyToOne
			@JoinColumn(name = "boss_code", referencedColumnName = "code")
			@JoinColumn(name = "boss_region", referencedColumnName = "region")
			RegionalBoss boss,
			@Column(name = "worker_code", length = 8) String workerCode
	) {}
}
