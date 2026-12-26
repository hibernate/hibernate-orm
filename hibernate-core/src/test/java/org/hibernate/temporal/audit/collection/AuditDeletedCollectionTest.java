package org.hibernate.temporal.audit.collection;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLog;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@AuditedTest
@DomainModel(annotatedClasses = { AuditDeletedCollectionTest.Item.class, AuditDeletedCollectionTest.Tag.class })
@SessionFactory
@JiraKey("HHH-21144")
class AuditDeletedCollectionTest {
	@Test
	void deletedRecordKeepsCollections(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var tag = new Tag();
			tag.id = 1L;
			session.persist( tag );
			var other = new Tag();
			other.id = 2L;
			session.persist( other );
			var item = new Item();
			item.id = 1L;
			item.labels.addAll( Set.of( "kept", "removed" ) );
			item.tags.add( tag );
			item.tags.add( other );
			session.persist( item );
			var surviving = new Item();
			surviving.id = 2L;
			surviving.labels.addAll( Set.of( "kept", "removed" ) );
			surviving.tags.add( tag );
			surviving.tags.add( other );
			session.persist( surviving );
		} );
		scope.inTransaction( session -> {
			var item = session.find( Item.class, 1L );
			item.labels.remove( "removed" );
			item.tags.remove( session.find( Tag.class, 2L ) );
		} );
		scope.inTransaction( session -> {
			session.remove( session.find( Item.class, 1L ) );
			var surviving = session.find( Item.class, 2L );
			surviving.labels.remove( "removed" );
			surviving.tags.remove( session.find( Tag.class, 2L ) );
		} );
		scope.inTransaction( session -> session.find( Item.class, 2L ).labels.add( "later" ) );

		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			var changesets = log.getChangesets( Item.class, 1L );
			assertEquals( 3, changesets.size() );
			var beforeDeletion = log.find( Item.class, 1L, changesets.get( 1 ), false );
			assertNotNull( beforeDeletion );
			assertEquals( Set.of( "kept" ), beforeDeletion.labels );
			assertEquals( Set.of( 1L ), beforeDeletion.tags.stream().map( Tag::getId ).collect( Collectors.toSet() ) );
			var deletion = changesets.get( 2 );
			assertNull( log.find( Item.class, 1L, deletion, false ) );
			var deleted = log.find( Item.class, 1L, deletion, true );
			assertNotNull( deleted );
			assertCollections( deleted );
			assertCollections( log.find( Item.class, 2L, deletion, true ) );
			var laterChangesets = log.getChangesets( Item.class, 2L );
			assertCollections( log.find( Item.class, 1L, laterChangesets.get( laterChangesets.size() - 1 ), true ) );
			assertCollections( log.getHistory( Item.class, 1L ).get( 2 ).entity() );
			try (var session = scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).open()) {
				var fetched = session.createSelectionQuery(
						"from DeletedCollectionItem i left join fetch i.labels left join fetch i.tags "
								+ "where i.id = 1 and changesetId(i) = :revision", Item.class )
						.setParameter( "revision", deletion ).getSingleResult();
				assertCollections( fetched );
				assertEquals( List.of( "kept" ), session.createSelectionQuery(
						"select label from DeletedCollectionItem i right join i.labels label "
								+ "where i.id = 1 and changesetId(i) = :revision", String.class )
						.setParameter( "revision", deletion ).getResultList() );
				assertEquals( List.of(), session.createSelectionQuery(
						"select label from DeletedCollectionItem i right join i.labels label "
								+ "where i.id is null and label = 'removed'", String.class ).getResultList() );
			}
		}
	}

	private static void assertCollections(Item item) {
		assertNotNull( item );
		assertAll(
				() -> assertEquals( Set.of( "kept" ), item.labels ),
				() -> assertEquals( Set.of( 1L ), item.tags.stream().map( Tag::getId ).collect( Collectors.toSet() ) )
		);
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Audited
	@Entity(name = "DeletedCollectionItem")
	static class Item {
		@Id
		Long id;
		@ElementCollection
		Set<String> labels = new HashSet<>();
		@ManyToMany
		Set<Tag> tags = new HashSet<>();
	}

	@Audited
	@Entity(name = "DeletedCollectionTag")
	static class Tag {
		@Id
		Long id;

		public Long getId() {
			return id;
		}
	}
}
