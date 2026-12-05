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
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest
@DomainModel(annotatedClasses = AuditCollectionRemovalTest.Owner.class)
@SessionFactory
@JiraKey("HHH-21304")
class AuditCollectionRemovalTest {

	@Audited
	@Entity(name = "RemovalOwner")
	static class Owner {
		@Id long id;
		@ElementCollection Set<String> tags = new HashSet<>();
		@ElementCollection @OrderColumn List<String> labels = new ArrayList<>();
		@ElementCollection Map<String, String> attributes = new HashMap<>();
		@ElementCollection @OrderColumn String[] codes;
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	private void createOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( newOwner() ) );
	}

	private Owner newOwner() {
		var owner = new Owner();
		owner.id = 1L;
		owner.tags.addAll( Set.of( "kept", "removed" ) );
		owner.labels.addAll( List.of( "removed", "kept" ) );
		owner.attributes.putAll( Map.of( "a", "removed", "b", "kept" ) );
		owner.codes = new String[] { "removed", "kept" };
		return owner;
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void deleteOwner(boolean initialize, SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			if ( initialize ) {
				owner.tags.size();
				owner.labels.size();
				owner.attributes.size();
			}
			session.remove( owner );
		} );
		assertDeleted( scope );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void modifyThenDeleteOwner(boolean sharedSession, SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( parent -> {
			var owner = parent.find( Owner.class, 1L );
			owner.tags.remove( "removed" );
			owner.tags.add( "temporary" );
			owner.labels.remove( 0 );
			owner.labels.add( "temporary" );
			owner.attributes.remove( "a" );
			owner.attributes.put( "c", "temporary" );
			owner.codes = new String[] { "kept", "temporary" };
			parent.flush();
			if ( sharedSession ) {
				try (var child = parent.sessionWithOptions().connection().openSession()) {
					child.remove( child.find( Owner.class, 1L ) );
					child.flush();
				}
			}
			else {
				parent.remove( owner );
			}
		} );
		assertDeleted( scope );
	}

	@Test
	void insertAndDeleteCancel(SessionFactoryScope scope) {
		scope.inTransaction( parent -> {
			parent.persist( newOwner() );
			parent.flush();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.remove( child.find( Owner.class, 1L ) );
				child.flush();
			}
		} );
		scope.inTransaction( session -> {
			assertEquals( 0L, session.createNativeQuery( "select count(*) from RemovalOwner_AUD", Long.class ).getSingleResult() );
			for ( var property : List.of( "tags", "labels", "attributes", "codes" ) ) {
				assertEquals( 0L, session.createNativeQuery(
						"select count(*) from RemovalOwner_" + property + "_AUD", Long.class ).getSingleResult() );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void clearOrReplaceCollections(boolean replace, SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1L );
			if ( replace ) {
				owner.tags = new HashSet<>( Set.of( "replacement" ) );
				owner.labels = new ArrayList<>( List.of( "replacement" ) );
				owner.attributes = new HashMap<>( Map.of( "c", "replacement" ) );
				owner.codes = new String[] { "replacement" };
			}
			else {
				owner.tags.clear();
				owner.labels.clear();
				owner.attributes.clear();
				owner.codes = new String[0];
			}
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = log.getHistory( Owner.class, 1L );
			assertEquals( 2, history.size() );
			assertEquals( Set.of( "kept", "removed" ), history.get( 0 ).entity().tags );
			var latest = history.get( 1 ).entity();
			assertEquals( replace ? Set.of( "replacement" ) : Set.of(), latest.tags );
			assertEquals( replace ? List.of( "replacement" ) : List.of(), latest.labels );
			assertEquals( replace ? Map.of( "c", "replacement" ) : Map.of(), latest.attributes );
			assertEquals( replace ? List.of( "replacement" ) : List.of(), List.of( latest.codes ) );
		}
	}

	@Test
	void deleteAndRecreateUsesFinalCollection(SessionFactoryScope scope) {
		createOwner( scope );
		scope.inTransaction( parent -> {
			parent.remove( parent.find( Owner.class, 1L ) );
			parent.flush();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var owner = newOwner();
				owner.tags.remove( "removed" );
				owner.tags.add( "replacement" );
				owner.labels.set( 0, "replacement" );
				owner.attributes.put( "a", "replacement" );
				owner.codes[0] = "replacement";
				child.persist( owner );
				child.flush();
			}
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = log.getHistory( Owner.class, 1L );
			assertEquals( 2, history.size() );
			assertEquals( Set.of( "kept", "removed" ), history.get( 0 ).entity().tags );
			var latest = history.get( 1 ).entity();
			assertEquals( Set.of( "kept", "replacement" ), latest.tags );
			assertEquals( List.of( "replacement", "kept" ), latest.labels );
			assertEquals( Map.of( "a", "replacement", "b", "kept" ), latest.attributes );
			assertEquals( List.of( "replacement", "kept" ), List.of( latest.codes ) );
		}
	}

	private void assertDeleted(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( var property : List.of( "tags", "labels", "attributes", "codes" ) ) {
				var table = "RemovalOwner_" + property + "_AUD";
				assertEquals( List.of( "kept", "removed" ), session.createNativeQuery(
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
				assertEquals( 4L, session.createNativeQuery( "select count(*) from " + table, Long.class ).getSingleResult(), property );
				if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
					assertEquals( 0L, session.createNativeQuery(
							"select count(*) from " + table + " where REVTYPE = 0 and REVEND is null", Long.class ).getSingleResult(), property );
				}
			}
		} );
	}
}
