package org.hibernate.orm.test.refresh;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-21295")
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = {
		CascadeRefreshElementCollectionTest.Folder.class,
		CascadeRefreshElementCollectionTest.Document.class
})
@SessionFactory
class CascadeRefreshElementCollectionTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Folder folder = new Folder();
			folder.id = 1L;
			final Document document = new Document();
			document.id = 1L;
			document.folder = folder;
			document.commits.add( "first" );
			folder.documents.add( document );
			session.persist( folder );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void refreshParentReloadsManagedChildElementCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Folder folder = session.find( Folder.class, 1L );
			final Document document = folder.documents.get( 0 );
			assertThat( Hibernate.isInitialized( document.commits ) ).isTrue();
			assertThat( document.commits ).containsExactly( "first" );
			insertSecondCommit( scope );
			assertThat( session.createNativeQuery( "select count(*) from refresh_document_commits", Long.class ).getSingleResult() )
					.isEqualTo( 2L );
			assertThat( document.commits ).containsExactly( "first" );

			session.refresh( folder );

			assertThat( folder.documents.get( 0 ) ).isSameAs( document );
			assertThat( document.commits ).containsExactlyInAnyOrder( "first", "second" );
		} );
	}

	@Test
	void directChildRefreshReloadsElementCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Document document = session.find( Document.class, 1L );
			assertThat( Hibernate.isInitialized( document.commits ) ).isTrue();
			assertThat( document.commits ).containsExactly( "first" );
			insertSecondCommit( scope );
			assertThat( document.commits ).containsExactly( "first" );

			session.refresh( document );

			assertThat( document.commits ).containsExactlyInAnyOrder( "first", "second" );
		} );
	}

	@Test
	void ordinaryQueryKeepsManagedElementCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Folder folder = session.find( Folder.class, 1L );
			final Document document = folder.documents.get( 0 );
			final Set<String> commits = document.commits;
			assertThat( commits ).containsExactly( "first" );
			insertSecondCommit( scope );

			final Document queried = session.createSelectionQuery(
					"select d from RefreshDocument d join fetch d.commits where d.id = 1", Document.class
			).getSingleResult();

			assertThat( queried ).isSameAs( document );
			assertThat( queried.commits ).isSameAs( commits ).containsExactly( "first" );
		} );
	}

	@Test
	void cascadedRefreshDiscardsLocalCollectionChanges(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Folder folder = session.find( Folder.class, 1L );
			final Document document = folder.documents.get( 0 );
			assertThat( document.commits ).containsExactly( "first" );
			insertSecondCommit( scope );
			document.commits.add( "local" );

			session.refresh( folder );

			assertThat( document.commits ).containsExactlyInAnyOrder( "first", "second" );
			session.flush();
		} );
		scope.inTransaction( session -> assertThat( session.find( Document.class, 1L ).commits )
				.containsExactlyInAnyOrder( "first", "second" ) );
	}

	@Test
	void refreshMultipleChildrenIncludingReadOnlyChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Folder folder = session.find( Folder.class, 1L );
			folder.documents.get( 0 ).commits.add( "older" );
			final Document other = new Document();
			other.id = 2L;
			other.folder = folder;
			other.commits.add( "other-first" );
			other.commits.add( "other-older" );
			folder.documents.add( other );
			session.persist( other );
		} );
		scope.inTransaction( session -> {
			final Folder folder = session.find( Folder.class, 1L );
			assertThat( folder.documents ).hasSize( 2 );
			final Document first = session.find( Document.class, 1L );
			final Document other = session.find( Document.class, 2L );
			assertThat( first.commits ).containsExactlyInAnyOrder( "first", "older" );
			assertThat( other.commits ).containsExactlyInAnyOrder( "other-first", "other-older" );
			session.setReadOnly( first, true );
			scope.inTransaction( updater -> {
				updater.find( Document.class, 1L ).commits.add( "second" );
				updater.find( Document.class, 2L ).commits.add( "other-second" );
			} );

			session.refresh( folder );

			assertThat( folder.documents ).containsExactlyInAnyOrder( first, other );
			assertThat( first.commits ).containsExactlyInAnyOrder( "first", "older", "second" );
			assertThat( other.commits ).containsExactlyInAnyOrder( "other-first", "other-older", "other-second" );
			session.flush();
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( Document.class, 1L ).commits )
					.containsExactlyInAnyOrder( "first", "older", "second" );
			assertThat( session.find( Document.class, 2L ).commits )
					.containsExactlyInAnyOrder( "other-first", "other-older", "other-second" );
		} );
	}

	private static void insertSecondCommit(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Document.class, 1L ).commits.add( "second" ) );
	}

	@Entity(name = "RefreshFolder")
	@Table(name = "refresh_folder")
	static class Folder {
		@Id
		Long id;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.ALL)
		List<Document> documents = new ArrayList<>();
	}

	@Entity(name = "RefreshDocument")
	@Table(name = "refresh_document")
	static class Document {
		@Id
		Long id;

		@ManyToOne(fetch = FetchType.LAZY)
		Folder folder;

		@ElementCollection(fetch = FetchType.EAGER)
		@CollectionTable(name = "refresh_document_commits", joinColumns = @JoinColumn(name = "document_id"))
		@Column(name = "commit_name")
		Set<String> commits = new LinkedHashSet<>();
	}
}
