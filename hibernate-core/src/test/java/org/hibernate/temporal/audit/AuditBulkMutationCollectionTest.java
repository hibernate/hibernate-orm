package org.hibernate.temporal.audit;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Audit logging of the collections of entities removed by HQL delete statements.
@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
@AuditedTest
@DomainModel(annotatedClasses = {
		AuditBulkMutationCollectionTest.Owner.class,
		AuditBulkMutationCollectionTest.CodedOwner.class
})
@SessionFactory(useCollectingStatementObserver = true)
class AuditBulkMutationCollectionTest {
	private static final List<String> PROPERTIES = List.of( "tags", "labels", "attributes", "codes" );

	@Audited
	@Entity(name = "BulkOwner")
	static class Owner {
		@Id
		long id;
		@ElementCollection
		Set<String> tags = new HashSet<>();
		@ElementCollection
		@OrderColumn
		List<String> labels = new ArrayList<>();
		@ElementCollection
		Map<String, String> attributes = new HashMap<>();
		@ElementCollection
		@OrderColumn
		String[] codes;
	}

	@Audited
	@Entity(name = "CodedOwner")
	static class CodedOwner implements Serializable {
		@Id
		int id;
		@Column(unique = true)
		int code;
		@ElementCollection
		@CollectionTable(
				name = "OwnerTags",
				joinColumns = @JoinColumn(name = "owner_code", referencedColumnName = "code")
		)
		Set<String> tags = new HashSet<>();

		CodedOwner() {
		}

		CodedOwner(int id, int code) {
			this.id = id;
			this.code = code;
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void collectionKeyReusedByAnotherOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new CodedOwner( 1, 33 ) ) );
		scope.inTransaction( session -> session.createMutationQuery(
				"update CodedOwner set code = 44 where id = 1"
		).executeUpdate() );
		scope.inTransaction( session -> {
			final var second = new CodedOwner( 2, 33 );
			second.tags.add( "keep" );
			session.persist( second );
		} );
		scope.inTransaction( session -> session.createMutationQuery( "delete CodedOwner where id = 1" ).executeUpdate() );
		scope.inSession( session -> {
			assertEquals( Set.of( "keep" ), session.find( CodedOwner.class, 2 ).tags );
			assertEquals( 1L, session.createNativeQuery( "select count(*) from OwnerTags_AUD", Long.class )
					.getSingleResult() );
			if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
				assertEquals( 0L, session.createNativeQuery( "select count(REVEND) from OwnerTags_AUD", Long.class )
						.getSingleResult() );
			}
		} );
		scope.inTransaction( session -> session.createMutationQuery( "delete CodedOwner where id = 2" ).executeUpdate() );
		scope.inSession( session -> assertEquals( 1L, session.createNativeQuery(
				"select count(*) from OwnerTags_AUD where owner_code = 33 and REVTYPE = 2",
				Long.class
		).getSingleResult() ) );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static Owner newOwner(long id) {
		var owner = new Owner();
		owner.id = id;
		owner.tags.addAll( Set.of( "kept", "removed" ) );
		owner.labels.addAll( List.of( "removed", "kept" ) );
		owner.attributes.putAll( Map.of( "a", "removed", "b", "kept" ) );
		owner.codes = new String[] {"removed", "kept"};
		return owner;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void bulkDeleteThenRecreateOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( newOwner( 1 ) ) );
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from BulkOwner" ).executeUpdate();
			final var replacement = new Owner();
			replacement.labels.add( "changed" );
			replacement.attributes.put( "b", "updated" );
			replacement.attributes.put( "c", "added" );
			replacement.id = 1;
			session.persist( replacement );
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var history = log.getHistory( Owner.class, 1L );
			assertEquals( 2, history.size() );
			assertEquals( Set.of( "kept", "removed" ), history.get( 0 ).entity().tags );
			final var replacement = history.get( 1 ).entity();
			assertEquals( Set.of(), replacement.tags );
			assertEquals( List.of( "changed" ), replacement.labels );
			assertEquals( Map.of( "b", "updated", "c", "added" ), replacement.attributes );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void deleteOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( newOwner( 1 ) );
			session.persist( newOwner( 2 ) );
		} );
		deleteAndCheckAuditStatements( scope, false );
		assertDeleted( scope, List.of( "kept", "removed" ), 6 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void deleteOwnerWithEmptyCollections(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = 1;
			session.persist( owner );
		} );
		deleteAndCheckAuditStatements( scope, true );
		scope.inSession( session -> {
			for ( var property : PROPERTIES ) {
				assertEquals( 0L, session.createNativeQuery(
						"select count(*) from BulkOwner_" + property + "_AUD", Long.class
				).getSingleResult(), property );
			}
		} );
	}

	private static void deleteAndCheckAuditStatements(SessionFactoryScope scope, boolean empty) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var delete = session.createMutationQuery( "delete from BulkOwner where id = 1" );
			assertEquals( 1, delete.executeUpdate() );
			observer.clear();
		} );
		final var strategy = scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy();
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		if ( new DialectFeatureChecks.SupportsCombinedMutations().apply( dialect ) ) {
			final var combined = observer.assertQueries()
					.filteredOn( sql -> sql.toLowerCase( Locale.ROOT ).contains( "bulkowner_" ) )
					.singleElement().asString().startsWith( "with " ).containsIgnoringCase( "BulkOwner_AUD" );
			for ( var property : PROPERTIES ) {
				combined.containsIgnoringCase( "BulkOwner_" + property + "_AUD" );
			}
			if ( strategy == AuditStrategy.VALIDITY ) {
				combined.containsIgnoringCase( "returning" ).doesNotContainIgnoringCase( "exists" );
			}
			return;
		}
		for ( var property : PROPERTIES ) {
			final var table = "bulkowner_" + property + "_aud";
			final var statements = observer.assertQueries()
					.filteredOn( sql -> sql.toLowerCase( Locale.ROOT ).contains( table ) );
			statements.noneMatch( sql -> sql.startsWith( "delete " ) );
			if ( strategy == AuditStrategy.VALIDITY ) {
				statements.filteredOn( sql -> sql.startsWith( "update " ) ).hasSize( 1 );
				final var inserts = statements.filteredOn( sql -> sql.startsWith( "insert " ) );
				if ( empty ) {
					inserts.isEmpty();
				}
				else {
					inserts.singleElement().asString()
							.containsIgnoringCase( "revend" )
							.doesNotContainIgnoringCase( "exists" );
				}
			}
			else {
				statements.singleElement().asString().startsWith( "insert " );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void changeCollectionsThenDeleteOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( newOwner( 1 ) ) );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			owner.tags.remove( "removed" );
			owner.tags.add( "added" );
			owner.labels.add( "added" );
			owner.attributes.put( "c", "added" );
			owner.codes = new String[] {"removed", "kept", "added"};
			session.flush();
			session.createMutationQuery( "delete from BulkOwner" ).executeUpdate();
			observer.clear();
		} );
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		if ( new DialectFeatureChecks.SupportsCombinedMutations().apply( dialect ) ) {
			// Discard the session's rows, then copy the preceding elements.
			observer.assertQueries().filteredOn( sql -> sql.startsWith( "with " ) ).hasSize( 2 );
		}
		// the elements present when the transaction began are recorded as removed
		assertDeleted( scope, List.of( "kept", "removed" ), 4 );
	}

	@Test
	void deleteOwnerChangedInEarlierChangeset(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( newOwner( 1 ) ) );
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			owner.tags.remove( "removed" );
			owner.tags.add( "added" );
		} );
		scope.inTransaction( session -> session.createMutationQuery( "delete from BulkOwner" ).executeUpdate() );
		scope.inTransaction( session -> {
			assertEquals( List.of( "added", "kept" ), session.createNativeQuery(
					"select tags from BulkOwner_tags_AUD where REVTYPE = 2 and REV = (select max(REV) from BulkOwner_tags_AUD) order by tags",
					String.class ).getResultList() );
			assertEquals( 6L, session.createNativeQuery( "select count(*) from BulkOwner_tags_AUD", Long.class )
					.getSingleResult() );
		} );
	}

	@Test
	void persistThenDeleteOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( newOwner( 1 ) );
			session.createMutationQuery( "delete from BulkOwner" ).executeUpdate();
		} );
		scope.inTransaction( session -> {
			for ( var property : PROPERTIES ) {
				assertEquals( 0L, session.createNativeQuery(
						"select count(*) from BulkOwner_" + property + "_AUD", Long.class ).getSingleResult(), property );
			}
			assertEquals( 0L, session.createNativeQuery(
					"select count(*) from BulkOwner_AUD", Long.class ).getSingleResult() );
		} );
	}

	private static void assertDeleted(SessionFactoryScope scope, List<String> deleted, long rowCount) {
		scope.inTransaction( session -> {
			for ( var property : PROPERTIES ) {
				var table = "BulkOwner_" + property + "_AUD";
				assertEquals( deleted, session.createNativeQuery(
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
				assertEquals( rowCount, session.createNativeQuery( "select count(*) from " + table, Long.class )
						.getSingleResult(), property );
				if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
					assertEquals( 0L, session.createNativeQuery(
							"select count(*) from " + table + " t where REVTYPE = 0 and REVEND is null"
									+ " and exists (select 1 from " + table + " d where d.BulkOwner_id = t.BulkOwner_id and d.REVTYPE = 2)",
							Long.class ).getSingleResult(), property );
				}
			}
		} );
	}
}
