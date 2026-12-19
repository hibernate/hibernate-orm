package org.hibernate.orm.test.querycache;

import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.Hibernate.isInitialized;

@DomainModel(annotatedClasses = {
		QueryCachePreloadedCollectionTest.Shelf.class,
		QueryCachePreloadedCollectionTest.Book.class,
		QueryCachePreloadedCollectionTest.Novel.class
})
@ServiceRegistry(settings = @Setting(name = AvailableSettings.USE_QUERY_CACHE, value = "true"))
@SessionFactory(generateStatistics = true)
class QueryCachePreloadedCollectionTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var book = new Book();
			book.id = 1;
			session.persist( book );
			var novel = new Novel();
			novel.id = 2;
			novel.title = "Persuasion";
			session.persist( novel );
			var shelf = new Shelf();
			shelf.id = 1;
			shelf.books.addAll( List.of( book, novel ) );
			shelf.tags.addAll( List.of( "a", "a", "b" ) );
			session.persist( shelf );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19067")
	void polymorphicElements(SessionFactoryScope scope) {
		verifyCacheHit(
				scope,
				"select s from Shelf s join fetch s.books b order by b.id",
				shelf -> {
					assertThat( isInitialized( shelf.books ) ).isTrue();
					assertThat( shelf.books ).hasSize( 2 );
					assertThat( shelf.books.get( 1 ) ).isInstanceOfSatisfying(
							Novel.class,
							novel -> assertThat( novel.title ).isEqualTo( "Persuasion" )
					);
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19067")
	void identifiedBag(SessionFactoryScope scope) {
		verifyCacheHit(
				scope,
				"select s from Shelf s join fetch s.tags",
				shelf -> {
					assertThat( isInitialized( shelf.tags ) ).isTrue();
					assertThat( shelf.tags ).containsExactlyInAnyOrder( "a", "a", "b" );
				}
		);
	}

	private static void verifyCacheHit(
			SessionFactoryScope scope,
			String hql,
			Consumer<Shelf> check
	) {
		var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			check.accept( session.createQuery( hql, Shelf.class ).setCacheable( false ).getSingleResult() );
			check.accept( session.createQuery( hql, Shelf.class ).setCacheable( true ).getSingleResult() );
		} );
		assertThat( statistics.getQueryCachePutCount() ).isOne();
		scope.inTransaction( session -> {
			var shelf = session.createQuery( hql, Shelf.class ).setCacheable( true ).getSingleResult();
			assertThat( statistics.getQueryCacheHitCount() ).isOne();
			check.accept( shelf );
		} );
	}

	@Entity(name = "Shelf")
	static class Shelf {
		@Id
		int id;

		@OneToMany
		@OrderColumn
		List<Book> books = new ArrayList<>();

		@ElementCollection
		@CollectionId(column = @Column(name = "tag_id"), generator = "increment")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<String> tags = new ArrayList<>();
	}

	@Entity(name = "Book")
	static class Book {
		@Id
		int id;
	}

	@Entity(name = "Novel")
	static class Novel extends Book {
		String title;
	}
}
