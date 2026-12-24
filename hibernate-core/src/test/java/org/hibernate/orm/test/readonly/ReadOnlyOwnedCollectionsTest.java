package org.hibernate.orm.test.readonly;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PersistenceException;
import org.hibernate.Session;
import org.hibernate.collection.spi.PersistentSet;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Jira("https://hibernate.atlassian.net/browse/HHH-21547")
@DomainModel(annotatedClasses = {
		ReadOnlyOwnedCollectionsTest.Owner.class,
		ReadOnlyOwnedCollectionsTest.IdentityOwner.class,
		ReadOnlyOwnedCollectionsTest.CodeOwner.class
})
@SessionFactory
class ReadOnlyOwnedCollectionsTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = 1L;
			owner.tags.add( "a" );
			owner.details = new Details();
			owner.details.notes.add( "x" );
			session.persist( owner );
			final var other = new Owner();
			other.id = 2L;
			other.tags.add( "o" );
			session.persist( other );
			final var codeOwner = new CodeOwner();
			codeOwner.id = 1L;
			codeOwner.region = "r";
			codeOwner.code = "c";
			codeOwner.tags.add( "a" );
			session.persist( codeOwner );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	// The check for an auto flush before the query sets the owner of new and moved collections
	private static void queryAnotherEntity(Session session) {
		session.createSelectionQuery( "from CodeOwner", CodeOwner.class ).getResultList();
	}

	@Test
	void modifiableAgainWritesCollectionChanges(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			session.setReadOnly( owner, true );
			session.setReadOnly( owner, false );
			owner.tags.add( "b" );
			owner.details.notes.add( "y" );
		} );
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			assertEquals( Set.of( "a", "b" ), owner.tags );
			assertEquals( Set.of( "x", "y" ), owner.details.notes );
		} );
	}

	@Test
	void readOnlyRejectsCollectionChanges(SessionFactoryScope scope) {
		assertThrows( PersistenceException.class, () -> scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			session.setReadOnly( owner, true );
			owner.tags.add( "b" );
		} ) );
		assertThrows( PersistenceException.class, () -> scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			session.setReadOnly( owner, true );
			owner.details.notes.add( "y" );
		} ) );
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			assertEquals( Set.of( "a" ), owner.tags );
			assertEquals( Set.of( "x" ), owner.details.notes );
		} );
	}

	@Test
	void modifiableAgainWritesReplacedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			session.setReadOnly( owner, true );
			owner.tags = new HashSet<>( Set.of( "new" ) );
			owner.details = null;
			session.setReadOnly( owner, false );
		} );
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			assertEquals( Set.of( "new" ), owner.tags );
			assertTrue( owner.details == null || owner.details.notes.isEmpty() );
		} );
	}

	@Test
	void movedCollectionIsNotSwitched(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			final var other = session.find( Owner.class, 2L );
			other.tags = owner.tags;
			owner.tags = new HashSet<>();
			queryAnotherEntity( session );
			session.setReadOnly( owner, true );
		} );
		scope.inTransaction( session -> {
			assertEquals( Set.of(), session.find( Owner.class, 1L ).tags );
			assertEquals( Set.of( "a" ), session.find( Owner.class, 2L ).tags );
		} );
	}

	@Test
	void newCollectionIsSwitchedToo(SessionFactoryScope scope) {
		assertThrows( PersistenceException.class, () -> scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = 3L;
			owner.tags.add( "a" );
			session.persist( owner );
			queryAnotherEntity( session );
			session.setReadOnly( owner, true );
			session.flush();
			owner.tags.add( "b" );
		} ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
	void replacedNewCollectionIsSwitchedToo(SessionFactoryScope scope) {
		assertThrows( PersistenceException.class, () -> scope.inTransaction( session -> {
			final var owner = new IdentityOwner();
			owner.tags.add( "a" );
			// inserts the owner, but not yet the elements of the collection
			session.persist( owner );
			queryAnotherEntity( session );
			owner.tags = new HashSet<>( Set.of( "b" ) );
			queryAnotherEntity( session );
			session.setReadOnly( owner, true );
			session.flush();
			owner.tags.add( "c" );
		} ) );
	}

	@Test
	void collectionWithAnotherKeyIsSwitchedToo(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( CodeOwner.class, 1L );
			session.setReadOnly( owner, true );
			session.setReadOnly( owner, false );
			owner.tags.add( "b" );
		} );
		scope.inTransaction( session -> {
			assertEquals( Set.of( "a", "b" ), session.find( CodeOwner.class, 1L ).tags );
		} );
		assertThrows( PersistenceException.class, () -> scope.inTransaction( session -> {
			final var owner = session.find( CodeOwner.class, 1L );
			session.setReadOnly( owner, true );
			owner.tags.add( "c" );
		} ) );
	}

	@Test
	void collectionsOfOtherEntitiesAreNotVisited(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var visits = new AtomicInteger();
			final var persister = session.getFactory().getMappingMetamodel()
					.getCollectionDescriptor( Owner.class.getName() + ".tags" );
			session.getPersistenceContext().addNewCollection(
					persister,
					new PersistentSet<String>( session, new HashSet<>() ) {
						@Override
						public Object getOwner() {
							visits.incrementAndGet();
							return super.getOwner();
						}
					}
			);
			final var owner = session.find( Owner.class, 1L );
			session.setReadOnly( owner, true );
			session.setReadOnly( owner, false );
			assertEquals( 0, visits.get() );
		} );
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Long id;
		@ElementCollection
		Set<String> tags = new HashSet<>();
		@Embedded
		Details details;
	}

	@Embeddable
	static class Details {
		@ElementCollection
		Set<String> notes = new HashSet<>();
	}

	@Entity(name = "IdentityOwner")
	static class IdentityOwner {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		@ElementCollection
		Set<String> tags = new HashSet<>();
	}

	@Entity(name = "CodeOwner")
	static class CodeOwner {
		@Id
		Long id;
		String region;
		String code;
		@ElementCollection
		@CollectionTable(joinColumns = {
				@JoinColumn(name = "owner_region", referencedColumnName = "region"),
				@JoinColumn(name = "owner_code", referencedColumnName = "code")
		})
		Set<String> tags = new HashSet<>();
	}
}
