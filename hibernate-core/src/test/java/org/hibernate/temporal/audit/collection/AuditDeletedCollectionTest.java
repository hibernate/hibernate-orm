package org.hibernate.temporal.audit.collection;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;

import org.hibernate.annotations.Audited;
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
		} );
		scope.inTransaction( session -> {
			var item = session.find( Item.class, 1L );
			item.labels.remove( "removed" );
			item.tags.remove( session.find( Tag.class, 2L ) );
		} );
		scope.inTransaction( session -> session.remove( session.find( Item.class, 1L ) ) );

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
			assertAll(
					() -> assertEquals( Set.of( "kept" ), deleted.labels ),
					() -> assertEquals( Set.of( 1L ), deleted.tags.stream().map( Tag::getId ).collect( Collectors.toSet() ) )
			);
		}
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
