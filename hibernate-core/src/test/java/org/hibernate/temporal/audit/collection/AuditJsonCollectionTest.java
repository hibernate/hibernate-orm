package org.hibernate.temporal.audit.collection;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.type.SqlTypes;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// PostgreSQL's json type cannot be included in a primary key or compared for equality.
@RequiresDialect(PostgreSQLDialect.class)
@SkipForDialect(
		dialectClass = SpannerPostgreSQLDialect.class,
		reason = "Spanner PostgreSQL supports jsonb but has no json type"
)
@AuditedTest
@DomainModel(annotatedClasses = { AuditJsonCollectionTest.Task.class, DefaultChangelog.class })
@SessionFactory
class AuditJsonCollectionTest {
	private Object created;
	private Object changed;

	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		created = scope.fromTransaction( session -> {
			var task = new Task();
			task.id = 1;
			var first = new Seed( List.of( "first" ) );
			task.seeds.add( first );
			task.bag.addAll( List.of( first, first ) );
			session.persist( task );
			return session.getCurrentChangesetIdentifier();
		} );
		changed = scope.fromTransaction( session -> {
			var task = session.find( Task.class, 1 );
			task.seeds.set( 0, new Seed( List.of( "second" ) ) );
			task.bag.remove( 0 );
			return session.getCurrentChangesetIdentifier();
		} );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void duplicateJsonElements(SessionFactoryScope scope) {
		var factory = scope.getSessionFactory();
		var first = new Seed( List.of( "first" ) );
		try ( var session = factory.withOptions().atChangeset( created ).openSession() ) {
			assertEquals( List.of( first, first ), session.find( Task.class, 1 ).bag );
		}
		try ( var session = factory.withOptions().atChangeset( changed ).openSession() ) {
			assertEquals( List.of( first ), session.find( Task.class, 1 ).bag );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void identifySeedByIndex(SessionFactoryScope scope) {
		var factory = scope.getSessionFactory();
		try ( var session = factory.withOptions().atChangeset( created ).openSession() ) {
			assertEquals( List.of( "first" ), session.find( Task.class, 1 ).seeds.get( 0 ).includes() );
		}
		try ( var session = factory.withOptions().atChangeset( changed ).openSession() ) {
			assertEquals( List.of( "second" ), session.find( Task.class, 1 ).seeds.get( 0 ).includes() );
		}
	}

	@Audited
	@Entity(name = "Task")
	static class Task {
		@Id
		int id;
		@ElementCollection
		@OrderColumn
		List<Seed> seeds = new ArrayList<>();
		@ElementCollection
		List<Seed> bag = new ArrayList<>();
	}

	@Embeddable
	record Seed(@JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "json") List<String> includes) {
	}
}
