package org.hibernate.orm.test.refresh;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.CacheMode;
import org.hibernate.LockMode;
import org.hibernate.Locking;
import org.hibernate.Session;
import org.hibernate.Timeouts;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.jpa.SpecHints;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.Version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Tests for HHH-21296: refresh(entity, LockModeType.PESSIMISTIC_*) with initialized cascaded collection
 * throws NullPointerException on dialects that cannot lock outer-join queries (H2, PostgreSQL).
 */
@DomainModel(
		annotatedClasses = {
				LockedRefreshWithCascadeTest.Folder.class,
				LockedRefreshWithCascadeTest.Document.class,
				LockedRefreshWithCascadeTest.PlainFolder.class,
				LockedRefreshWithCascadeTest.PlainDocument.class,
				LockedRefreshWithCascadeTest.RefreshOnlyFolder.class,
				LockedRefreshWithCascadeTest.RefreshOnlyDocument.class,
				LockedRefreshWithCascadeTest.PersistOnlyFolder.class,
				LockedRefreshWithCascadeTest.PersistOnlyDocument.class,
				LockedRefreshWithCascadeTest.AllNoOrphanFolder.class,
				LockedRefreshWithCascadeTest.AllNoOrphanDocument.class,
				LockedRefreshWithCascadeTest.OrphanOnlyFolder.class,
				LockedRefreshWithCascadeTest.OrphanOnlyDocument.class,
				LockedRefreshWithCascadeTest.VersionedFolder.class,
				LockedRefreshWithCascadeTest.VersionedDocument.class
		}
)
@SessionFactory
@JiraKey("HHH-21296")
public class LockedRefreshWithCascadeTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// Folder with cascade ALL
			Folder folder = new Folder();
			folder.name = "folder1";
			for ( int i = 0; i < 2; i++ ) {
				Document doc = new Document();
				doc.name = "doc" + i;
				doc.folder = folder;
				folder.documents.add( doc );
			}
			session.persist( folder );

			// PlainFolder without cascade
			PlainFolder plainFolder = new PlainFolder();
			plainFolder.name = "plainFolder1";
			session.persist( plainFolder );
			for ( int i = 0; i < 2; i++ ) {
				PlainDocument doc = new PlainDocument();
				doc.name = "plainDoc" + i;
				doc.folder = plainFolder;
				plainFolder.documents.add( doc );
				session.persist( doc );
			}

			// RefreshOnlyFolder with cascade REFRESH
			RefreshOnlyFolder refreshFolder = new RefreshOnlyFolder();
			refreshFolder.name = "refreshFolder1";
			session.persist( refreshFolder );
			for ( int i = 0; i < 2; i++ ) {
				RefreshOnlyDocument doc = new RefreshOnlyDocument();
				doc.name = "refreshDoc" + i;
				doc.folder = refreshFolder;
				refreshFolder.documents.add( doc );
				// Explicitly persist children since REFRESH does not cascade persistence
				session.persist( doc );
			}

			// PersistOnlyFolder with cascade PERSIST
			PersistOnlyFolder persistFolder = new PersistOnlyFolder();
			persistFolder.name = "persistFolder1";
			for ( int i = 0; i < 2; i++ ) {
				PersistOnlyDocument doc = new PersistOnlyDocument();
				doc.name = "persistDoc" + i;
				doc.folder = persistFolder;
				persistFolder.documents.add( doc );
			}
			session.persist( persistFolder );

			// AllNoOrphanFolder with cascade ALL (no orphanRemoval)
			AllNoOrphanFolder allNoOrphanFolder = new AllNoOrphanFolder();
			allNoOrphanFolder.name = "allNoOrphanFolder1";
			session.persist( allNoOrphanFolder );
			for ( int i = 0; i < 2; i++ ) {
				AllNoOrphanDocument doc = new AllNoOrphanDocument();
				doc.name = "allNoOrphanDoc" + i;
				doc.folder = allNoOrphanFolder;
				allNoOrphanFolder.documents.add( doc );
				session.persist( doc );
			}

			// OrphanOnlyFolder with orphanRemoval only (no cascade)
			OrphanOnlyFolder orphanFolder = new OrphanOnlyFolder();
			orphanFolder.name = "orphanFolder1";
			session.persist( orphanFolder );
			for ( int i = 0; i < 2; i++ ) {
				OrphanOnlyDocument doc = new OrphanOnlyDocument();
				doc.name = "orphanDoc" + i;
				doc.folder = orphanFolder;
				orphanFolder.documents.add( doc );
				session.persist( doc );
			}

			// VersionedFolder with cascade ALL and @Version
			VersionedFolder versionedFolder = new VersionedFolder();
			versionedFolder.name = "versionedFolder1";
			for ( int i = 0; i < 2; i++ ) {
				VersionedDocument doc = new VersionedDocument();
				doc.name = "versionedDoc" + i;
				doc.folder = versionedFolder;
				versionedFolder.documents.add( doc );
			}
			session.persist( versionedFolder );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testLockedRefreshWithInitializedCascadedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testPessimisticReadWithInitializedCascadedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_READ ) );
			} );
	}

	@Test
	public void testPessimisticForceIncrementWithInitializedCascadedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			VersionedFolder folder = session.createQuery( "from VersionedFolder", VersionedFolder.class )
					.getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );
			Long initialVersion = folder.version;

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_FORCE_INCREMENT ) );

			assertThat( folder.version ).isEqualTo( initialVersion + 1 );
			} );
	}

	@Test
	public void testNativeSessionRefreshWithLockMode(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			Session hibernateSession = session.unwrap( Session.class );
			assertDoesNotThrow( () -> hibernateSession.refresh( folder, LockMode.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testLockedRefreshWithUninitializedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();


			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testUnlockedRefreshWithInitializedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder ) );
			} );
	}

	@Test
	public void testLockedRefreshWithNoCascade(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			PlainFolder folder = session.createQuery( "from PlainFolder", PlainFolder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testLockedRefreshWithCascadeRefreshOnly(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			RefreshOnlyFolder folder = session.createQuery( "from RefreshOnlyFolder", RefreshOnlyFolder.class )
					.getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testLockedRefreshWithCascadePersistOnly(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			PersistOnlyFolder folder = session.createQuery( "from PersistOnlyFolder", PersistOnlyFolder.class )
					.getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testLockedRefreshWithCascadeAllNoOrphanRemoval(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			AllNoOrphanFolder folder = session.createQuery( "from AllNoOrphanFolder", AllNoOrphanFolder.class )
					.getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );


			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testLockedRefreshWithOrphanRemovalOnly(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			OrphanOnlyFolder folder = session.createQuery( "from OrphanOnlyFolder", OrphanOnlyFolder.class )
					.getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testLockedRefreshWithEmptyInitializedCollection(SessionFactoryScope scope) {
		Long folderId = scope.fromTransaction( session -> {
			Folder folder = new Folder();
			folder.name = "emptyFolder";
			// No documents added - empty collection
			session.persist( folder );
			return folder.id;
		} );

		scope.inTransaction( session -> {
			Folder folder = session.find( Folder.class, folderId );

			assertThat( folder.documents ).isEmpty();


			assertDoesNotThrow( () -> session.refresh( folder, LockModeType.PESSIMISTIC_WRITE ) );
			} );
	}

	@Test
	public void testRefreshActuallyRefreshesData(SessionFactoryScope scope) {
		Long folderId = scope.fromTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			return folder.id;
		} );

		scope.inTransaction( session -> {
			Folder folder = session.find( Folder.class, folderId );
			assertThat( folder.documents ).hasSize( 2 );
			Document doc = folder.documents.get( 0 );
			String originalFolderName = folder.name;
			String originalDocName = doc.name;

			session.createMutationQuery( "update Folder f set f.name = 'updated' where f.id = :id" )
					.setParameter( "id", folderId )
					.executeUpdate();
			session.createMutationQuery( "update Document d set d.name = 'updatedDoc' where d.id = :id" )
					.setParameter( "id", doc.id )
					.executeUpdate();

			session.refresh( folder, LockModeType.PESSIMISTIC_WRITE );

			assertThat( folder.name ).isEqualTo( "updated" );
			assertThat( folder.name ).isNotEqualTo( originalFolderName );
			assertThat( doc.name ).isEqualTo( "updatedDoc" );
			assertThat( doc.name ).isNotEqualTo( originalDocName );
		} );
	}

	@Test
	public void testRefreshSetsLockModeOnParent(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			session.refresh( folder, LockModeType.PESSIMISTIC_WRITE );

			assertThat( session.getCurrentLockMode( folder ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
		} );
	}

	@Test
	public void testRefreshWithFetchedScopeSetsLockModeOnChildren(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );
			folder.documents.get( 0 ).name.length(); // initialize collection

			session.refresh(
					folder,
					LockModeType.PESSIMISTIC_WRITE,
					Map.of( SpecHints.HINT_SPEC_LOCK_SCOPE, PessimisticLockScope.FETCHED )
			);

			assertThat( session.getCurrentLockMode( folder ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
			for ( Document doc : folder.documents ) {
				assertThat( session.getCurrentLockMode( doc ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
			}
		} );
	}

	@Test
	public void testRefreshSessionWithPessimisticLock(SessionFactoryScope scope) {
		Long folderId = scope.fromTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			return folder.id;
		} );

		scope.inTransaction( session -> {
			Folder folder = session.find( Folder.class, folderId );

			Folder refreshed = session.createQuery( "from Folder where id = :id", Folder.class )
					.setParameter( "id", folderId )
					.setCacheMode( CacheMode.REFRESH_SESSION )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.getSingleResult();

			assertThat( refreshed ).isSameAs( folder );
			assertThat( session.getCurrentLockMode( refreshed ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSelectLocking.class,
			comment = "A forced follow-on lock acquires nothing when the dialect has no pessimistic locking")
	public void testRefreshSessionWithFollowOnLockForce(SessionFactoryScope scope) {
		Long folderId = scope.fromTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			return folder.id;
		} );

		scope.inTransaction( session -> {
			Folder folder = session.find( Folder.class, folderId );

			Folder refreshed = session.createQuery( "from Folder where id = :id", Folder.class )
					.setParameter( "id", folderId )
					.setCacheMode( CacheMode.REFRESH_SESSION )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.setFollowOnStrategy( Locking.FollowOn.FORCE )
					.getSingleResult();

			assertThat( refreshed ).isSameAs( folder );
			assertThat( session.getCurrentLockMode( refreshed ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSkipLocked.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "READPAST does not reliably skip all locked rows")
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "PESSIMISTIC_WRITE takes a shared holdlock, which readpast does not skip")
	public void testForcedFollowOnRefreshWithInitializedCascadedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Folder folder = session.createQuery( "from Folder", Folder.class ).getSingleResult();
			assertThat( folder.documents ).hasSize( 2 );

			session.refresh( folder, LockModeType.PESSIMISTIC_WRITE, Locking.FollowOn.FORCE );

			assertThat( session.getCurrentLockMode( folder ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
			// the row must be locked in the database, so a second transaction skips it
			scope.inTransaction( reader -> {
				List<Folder> unlocked = reader.createQuery( "from Folder", Folder.class )
						.setLockMode( LockModeType.PESSIMISTIC_WRITE )
						.setFollowOnStrategy( Locking.FollowOn.DISALLOW )
						.setLockTimeout( Timeouts.SKIP_LOCKED )
						.getResultList();
				assertThat( unlocked ).isEmpty();
			} );
		} );
	}

	// ==================== Entity Classes ====================

	@Entity(name = "Folder")
	public static class Folder {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.ALL, orphanRemoval = true)
		List<Document> documents = new ArrayList<>();
	}

	@Entity(name = "Document")
	public static class Document {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@ManyToOne(optional = false)
		Folder folder;
	}

	@Entity(name = "PlainFolder")
	public static class PlainFolder {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@OneToMany(mappedBy = "folder")
		List<PlainDocument> documents = new ArrayList<>();
	}

	@Entity(name = "PlainDocument")
	public static class PlainDocument {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@ManyToOne(optional = false)
		PlainFolder folder;
	}

	@Entity(name = "RefreshOnlyFolder")
	public static class RefreshOnlyFolder {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.REFRESH)
		List<RefreshOnlyDocument> documents = new ArrayList<>();
	}

	@Entity(name = "RefreshOnlyDocument")
	public static class RefreshOnlyDocument {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@ManyToOne(optional = false)
		RefreshOnlyFolder folder;
	}

	@Entity(name = "PersistOnlyFolder")
	public static class PersistOnlyFolder {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.PERSIST)
		List<PersistOnlyDocument> documents = new ArrayList<>();
	}

	@Entity(name = "PersistOnlyDocument")
	public static class PersistOnlyDocument {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@ManyToOne(optional = false)
		PersistOnlyFolder folder;
	}

	@Entity(name = "AllNoOrphanFolder")
	public static class AllNoOrphanFolder {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.ALL)
		List<AllNoOrphanDocument> documents = new ArrayList<>();
	}

	@Entity(name = "AllNoOrphanDocument")
	public static class AllNoOrphanDocument {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@ManyToOne(optional = false)
		AllNoOrphanFolder folder;
	}

	@Entity(name = "OrphanOnlyFolder")
	public static class OrphanOnlyFolder {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@OneToMany(mappedBy = "folder", orphanRemoval = true)
		List<OrphanOnlyDocument> documents = new ArrayList<>();
	}

	@Entity(name = "OrphanOnlyDocument")
	public static class OrphanOnlyDocument {
		@Id
		@GeneratedValue
		Long id;

		String name;

		@ManyToOne(optional = false)
		OrphanOnlyFolder folder;
	}

	@Entity(name = "VersionedFolder")
	public static class VersionedFolder {
		@Id
		@GeneratedValue
		Long id;

		@Version
		Long version;

		String name;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.ALL, orphanRemoval = true)
		List<VersionedDocument> documents = new ArrayList<>();
	}

	@Entity(name = "VersionedDocument")
	public static class VersionedDocument {
		@Id
		@GeneratedValue
		Long id;

		@Version
		Long version;

		String name;

		@ManyToOne(optional = false)
		VersionedFolder folder;
	}
}
