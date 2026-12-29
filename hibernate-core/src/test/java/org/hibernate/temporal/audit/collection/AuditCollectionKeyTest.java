package org.hibernate.temporal.audit.collection;

import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.SequenceGenerator;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest
@DomainModel(annotatedClasses = { AuditCollectionKeyTest.Owner.class, DefaultChangelog.class })
@SessionFactory
class AuditCollectionKeyTest {
	private static final Item FIRST = new Item( 1, null );
	private static final Item SECOND = new Item( 1, "other" );

	private Object created;
	private Object removed;
	private Object added;
	private Object cleared;
	private Object deleted;

	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		created = scope.fromTransaction( session -> {
			var owner = new Owner();
			owner.id = 1;
			owner.entries.put( "a", FIRST );
			owner.entries.put( "absent", null );
			owner.items.add( FIRST );
			owner.parts.addAll( List.of( FIRST, SECOND ) );
			owner.bag.addAll( List.of( FIRST, SECOND, FIRST ) );
			owner.identified.add( FIRST );
			session.persist( owner );
			return session.getCurrentChangesetIdentifier();
		} );
		removed = scope.fromTransaction( session -> {
			var owner = session.find( Owner.class, 1 );
			owner.entries.put( "a", SECOND );
			owner.items.set( 0, SECOND );
			owner.parts.remove( FIRST );
			owner.bag.remove( FIRST );
			owner.identified.clear();
			return session.getCurrentChangesetIdentifier();
		} );
		added = scope.fromTransaction( session -> {
			var owner = session.find( Owner.class, 1 );
			owner.bag.clear();
			session.flush();
			owner.bag.addAll( List.of( FIRST, FIRST, SECOND ) );
			return session.getCurrentChangesetIdentifier();
		} );
		cleared = scope.fromTransaction( session -> {
			session.find( Owner.class, 1 ).bag.clear();
			return session.getCurrentChangesetIdentifier();
		} );
		deleted = scope.fromTransaction( session -> {
			session.createMutationQuery( "delete from CollectionOwner" ).executeUpdate();
			return session.getCurrentChangesetIdentifier();
		} );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void auditKeys(SessionFactoryScope scope) {
		var metadata = scope.getMetadataImplementor();
		var prefix = Owner.class.getName() + ".";
		for ( var role : List.of( "entries", "items", "identified" ) ) {
			var collection = metadata.getCollectionBinding( prefix + role );
			var columns = new ArrayList<>( collection.getCollectionTable().getPrimaryKey().getColumns() );
			columns.add( collection.getAuxiliaryColumn( "changesetId" ) );
			columns.add( collection.getAuxiliaryColumn( "modificationType" ) );
			assertThat( collection.getAuxiliaryTable().getPrimaryKey().getColumns() )
					.as( role )
					.containsExactlyInAnyOrderElementsOf( columns );
		}

		var codes = metadata.getCollectionBinding( prefix + "codes" );
		var columns = new ArrayList<>( codes.getCollectionTable().getPrimaryKey().getColumns() );
		columns.add( codes.getAuxiliaryColumn( "changesetId" ) );
		assertThat( codes.getAuxiliaryTable().getPrimaryKey().getColumns() )
				.containsExactlyInAnyOrderElementsOf( columns );

		for ( var role : List.of( "parts", "bag" ) ) {
			var collection = metadata.getCollectionBinding( prefix + role );
			var audit = collection.getAuxiliaryTable();
			assertThat( audit.getPrimaryKey() ).as( role ).isNull();
			assertThat( audit.getIndexes().values() ).as( role ).singleElement().satisfies( index -> {
				assertThat( index.isUnique() ).isFalse();
				assertThat( index.getSelectables() ).containsExactly(
						collection.getKey().getColumns().get( 0 ),
						collection.getAuxiliaryColumn( "changesetId" )
				);
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void nullableElementColumns(SessionFactoryScope scope) {
		var factory = scope.getSessionFactory();
		try ( var session = factory.withOptions().atChangeset( created ).openSession() ) {
			var owner = session.find( Owner.class, 1 );
			assertEquals( Map.of( "a", FIRST ), owner.entries );
			assertEquals( List.of( FIRST ), owner.items );
			assertEquals( Set.of( FIRST, SECOND ), owner.parts );
			assertEquals( List.of( FIRST ), owner.identified );
		}
		try ( var session = factory.withOptions().atChangeset( removed ).openSession() ) {
			var owner = session.find( Owner.class, 1 );
			assertEquals( Map.of( "a", SECOND ), owner.entries );
			assertEquals( List.of( SECOND ), owner.items );
			assertEquals( Set.of( SECOND ), owner.parts );
			assertThat( owner.identified ).isEmpty();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void duplicateElements(SessionFactoryScope scope) {
		assertBag( scope, created, FIRST, FIRST, SECOND );
		assertBag( scope, removed, FIRST, SECOND );
		assertBag( scope, added, FIRST, FIRST, SECOND );
		assertBag( scope, cleared );
		scope.inSession( session -> assertEquals( 2L, session.createNativeQuery(
				"select count(*) from bag_items_AUD where detail = 'other'",
				Long.class
		).getSingleResult() ) );
	}

	private static void assertBag(SessionFactoryScope scope, Object revision, Item... items) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( revision ).openSession() ) {
			assertThat( session.find( Owner.class, 1 ).bag ).containsExactlyInAnyOrder( items );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void bulkDeleteSkipsPreviouslyRemovedElements(SessionFactoryScope scope) {
		scope.inSession( session -> {
			for ( var table : List.of( "bag_items", "set_items", "identified_items" ) ) {
				assertEquals( 0L, session.createNativeQuery(
						"select count(*) from " + table + "_AUD where REV = :rev and detail is null",
						Long.class
				).setParameter( "rev", deleted ).getSingleResult(), table );
			}
		} );
	}

	@Embeddable
	record Item(int quantity, String detail) {
	}

	@Audited
	@Entity(name = "CollectionOwner")
	@SequenceGenerator(name = "item_ids", sequenceName = "item_ids")
	static class Owner {
		@Id
		int id;

		@ElementCollection
		@MapKeyColumn(name = "item_key")
		Map<String, Item> entries = new HashMap<>();

		@ElementCollection
		@OrderColumn(name = "item_index")
		List<Item> items = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "set_items")
		Set<Item> parts = new HashSet<>();

		@ElementCollection
		@Column(name = "code", nullable = false)
		Set<String> codes = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "bag_items")
		List<Item> bag = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "identified_items")
		@CollectionId(column = @Column(name = "item_id"), generator = "item_ids")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<Item> identified = new ArrayList<>();
	}
}
