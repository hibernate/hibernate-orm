package org.hibernate.orm.test.refresh;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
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
		CascadeRefreshCachedElementCollectionTest.Folder.class,
		CascadeRefreshCachedElementCollectionTest.Document.class
})
@ServiceRegistry(settings = @Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@SessionFactory(generateStatistics = true)
class CascadeRefreshCachedElementCollectionTest {
	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void cascadedRefreshBypassesStaleCollectionCache(SessionFactoryScope scope) {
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
		// Warm the collection region before the transaction that performs the refresh.
		scope.inTransaction( session -> assertThat( session.find( Document.class, 1L ).commits )
				.containsExactly( "first" ) );
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			final Folder folder = session.find( Folder.class, 1L );
			final Document document = folder.documents.get( 0 );
			assertThat( document.commits ).containsExactly( "first" );
			assertThat( statistics.getSecondLevelCacheHitCount() ).isPositive();
			// Direct JDBC deliberately avoids the ORM's collection-cache invalidation.
			scope.inTransaction( updater -> updater.doWork( connection -> {
				try (var statement = connection.prepareStatement(
						"insert into refresh_cached_document_commits (document_id, commit_name) values (?, ?)")) {
					statement.setLong( 1, 1L );
					statement.setString( 2, "second" );
					assertThat( statement.executeUpdate() ).isEqualTo( 1 );
				}
			} ) );
			assertThat( document.commits ).containsExactly( "first" );

			session.refresh( folder );

			assertThat( folder.documents.get( 0 ) ).isSameAs( document );
			assertThat( document.commits ).containsExactlyInAnyOrder( "first", "second" );
		} );
		scope.inTransaction( session -> assertThat( session.find( Document.class, 1L ).commits )
				.containsExactlyInAnyOrder( "first", "second" ) );
	}

	@Entity(name = "CachedRefreshFolder")
	@Table(name = "refresh_cached_folder")
	static class Folder {
		@Id
		Long id;

		@OneToMany(mappedBy = "folder", cascade = CascadeType.ALL)
		List<Document> documents = new ArrayList<>();
	}

	@Entity(name = "CachedRefreshDocument")
	@Table(name = "refresh_cached_document")
	static class Document {
		@Id
		Long id;

		@ManyToOne(fetch = FetchType.LAZY)
		Folder folder;

		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "refresh.cached.commits")
		@CollectionTable(name = "refresh_cached_document_commits", joinColumns = @JoinColumn(name = "document_id"))
		@Column(name = "commit_name")
		Set<String> commits = new LinkedHashSet<>();
	}
}
