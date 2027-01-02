package org.hibernate.orm.test.cache;

import java.io.Serializable;
import java.util.HashSet;
import java.util.Set;

import org.hibernate.Session;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-21556")
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = AvailableSettings.GENERATE_STATISTICS, value = "true")
})
@DomainModel(annotatedClasses = {
		ManyToOneUniqueKeyInEmbeddedIdCacheTest.Boss.class,
		ManyToOneUniqueKeyInEmbeddedIdCacheTest.Worker.class,
		ManyToOneUniqueKeyInEmbeddedIdCacheTest.Team.class
})
@SessionFactory
class ManyToOneUniqueKeyInEmbeddedIdCacheTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void entityIsCached(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = persistBoss( session );
			final var worker = new Worker();
			worker.id = new MemberId( boss, "W" );
			worker.name = "Gavin";
			session.persist( worker );
		} );

		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			final var boss = session.find( Boss.class, 1 );
			final var worker = session.find( Worker.class, new MemberId( boss, "W" ) );
			assertNotNull( worker );
			assertEquals( "Gavin", worker.name );
			assertEquals( "B", worker.id.boss().code );
		} );
		assertEquals( 1, statistics.getSecondLevelCacheHitCount() );
	}

	@Test
	void collectionIsCached(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = persistBoss( session );
			final var team = new Team();
			team.id = new MemberId( boss, "T" );
			team.tags.add( "a" );
			session.persist( team );
		} );

		final var statistics = scope.getSessionFactory().getStatistics();
		scope.inTransaction( ManyToOneUniqueKeyInEmbeddedIdCacheTest::assertTags );
		statistics.clear();
		scope.inTransaction( ManyToOneUniqueKeyInEmbeddedIdCacheTest::assertTags );
		assertEquals( 1, statistics.getSecondLevelCacheHitCount() );
	}

	private static void assertTags(Session session) {
		final var boss = session.find( Boss.class, 1 );
		final var team = session.find( Team.class, new MemberId( boss, "T" ) );
		assertTrue( team.tags.contains( "a" ) );
	}

	private static Boss persistBoss(Session session) {
		final var boss = new Boss();
		boss.id = 1;
		boss.code = "B";
		session.persist( boss );
		return boss;
	}

	@Entity(name = "Boss")
	static class Boss implements Serializable {
		@Id
		int id;
		@Column(unique = true)
		String code;

		@Override
		public boolean equals(Object object) {
			return object instanceof Boss that && code.equals( that.code );
		}

		@Override
		public int hashCode() {
			return code.hashCode();
		}
	}

	@Embeddable
	record MemberId(
			@ManyToOne @JoinColumn(name = "boss_code", referencedColumnName = "code") Boss boss,
			String n) implements Serializable {
	}

	@Entity(name = "Worker")
	@Cacheable
	static class Worker {
		@EmbeddedId
		MemberId id;
		String name;
	}

	@Entity(name = "Team")
	static class Team {
		@EmbeddedId
		MemberId id;
		@ElementCollection
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		Set<String> tags = new HashSet<>();
	}
}
