package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.testing.orm.junit.AuditedTest;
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
@DomainModel(annotatedClasses = AuditBulkMutationCollectionTest.Owner.class)
@SessionFactory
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
	void deleteOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( newOwner( 1 ) );
			session.persist( newOwner( 2 ) );
		} );
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "delete from BulkOwner where id = 1" ).executeUpdate() ) );
		assertDeleted( scope, List.of( "kept", "removed" ), 6 );
	}

	@Test
	void changeCollectionsThenDeleteOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( newOwner( 1 ) ) );
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			owner.tags.remove( "removed" );
			owner.tags.add( "added" );
			owner.labels.add( "added" );
			owner.attributes.put( "c", "added" );
			owner.codes = new String[] {"removed", "kept", "added"};
			session.flush();
			session.createMutationQuery( "delete from BulkOwner" ).executeUpdate();
		} );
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
