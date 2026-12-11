package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Formula;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		CollectionFetchPaginationLazySingleTableTest.Item.class,
		CollectionFetchPaginationLazySingleTableTest.Video.class,
		CollectionFetchPaginationLazySingleTableTest.Tag.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory(useCollectingStatementObserver = true)
@BytecodeEnhanced
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
public class CollectionFetchPaginationLazySingleTableTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 2; id++ ) {
				var video = new Video();
				video.id = id;
				video.denominator = id == 1 ? 0 : 2;
				video.text = "text";
				session.persist( video );
				for ( long tagId = 1; tagId <= 2; tagId++ ) {
					var tag = new Tag();
					tag.id = id * 10 + tagId;
					tag.item = video;
					video.tags.add( tag );
					session.persist( tag );
				}
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void lazyFormula(SessionFactoryScope scope) {
		unneededLazyFormula( false, scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void distinctLazyFormula(SessionFactoryScope scope) {
		unneededLazyFormula( true, scope );
	}

	private void unneededLazyFormula(boolean distinct, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			var items = session.createSelectionQuery(
					"select " + ( distinct ? "distinct " : "" )
							+ "i from LazyItem i left join fetch i.tags order by i.id",
					Item.class
			).setMaxResults( 1 ).getResultList();
			assertEquals( 1, items.size() );
			assertFalse( Hibernate.isPropertyInitialized( items.get( 0 ), "ratio" ) );
			assertFalse( Hibernate.isPropertyInitialized( items.get( 0 ), "text" ) );
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).contains( "lazy_text" ) );
			// A division by zero is not an error on every database
			assertFalse( sql.getSqlQueries().get( 0 ).contains( "100 /" ) );
			assertTrue( Hibernate.isInitialized( items.get( 0 ).tags ) );
			assertEquals( 2, items.get( 0 ).tags.size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void explicitlySelectedLazyFormula(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var rows = session.createSelectionQuery(
					"select i, treat(i as LazyVideo).ratio from LazyItem i"
							+ " left join fetch i.tags where i.id = 2",
					Object[].class
			).setMaxResults( 1 ).getResultList();
			assertEquals( 1, rows.size() );
			assertEquals( 50, rows.get( 0 )[1] );
			var item = (Item) rows.get( 0 )[0];
			assertTrue( Hibernate.isInitialized( item.tags ) );
			assertEquals( 2, item.tags.size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void guardedLazyFormula(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			var rows = session.createSelectionQuery(
					"select v, case when v.denominator <> 0 then v.ratio end from LazyVideo v"
							+ " left join fetch v.tags order by v.id",
					Object[].class
			).setMaxResults( 2 ).getResultList();
			assertEquals( 2, rows.size() );
			assertNull( rows.get( 0 )[1] );
			assertEquals( 50, rows.get( 1 )[1] );
			for ( var row : rows ) {
				var video = (Video) row[0];
				assertTrue( Hibernate.isInitialized( video.tags ) );
				assertEquals( 2, video.tags.size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFormulaIsGuarded( sql.getSqlQueries().get( 0 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void orderByGuardedLazyFormula(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			var videos = session.createSelectionQuery(
					"select v from LazyVideo v left join fetch v.tags"
							+ " order by case when v.denominator <> 0 then v.ratio else 0 end desc, v.id",
					Video.class
			).setMaxResults( 2 ).getResultList();
			assertEquals( 2, videos.size() );
			assertEquals( 2L, videos.get( 0 ).id );
			assertEquals( 1L, videos.get( 1 ).id );
			for ( var video : videos ) {
				assertTrue( Hibernate.isInitialized( video.tags ) );
				assertEquals( 2, video.tags.size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFormulaIsGuarded( sql.getSqlQueries().get( 0 ) );
		} );
	}

	/// A division by zero is not an error on every database, and so we also
	/// check that the formula is only evaluated by the case expression.
	private static void assertFormulaIsGuarded(String sql) {
		int index = sql.indexOf( "100 /" );
		assertTrue( index >= 0 );
		while ( index >= 0 ) {
			assertEquals( "then ", sql.substring( index - 5, index ) );
			index = sql.indexOf( "100 /", index + 1 );
		}
	}

	@Entity(name = "LazyItem")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	static class Item {
		@Id
		Long id;
		int denominator;
		@OneToMany(mappedBy = "item")
		Set<Tag> tags = new HashSet<>();
	}

	@Entity(name = "LazyVideo")
	static class Video extends Item {
		@Basic(fetch = FetchType.LAZY)
		@Formula("100 / denominator")
		Integer ratio;

		@Basic(fetch = FetchType.LAZY)
		@Column(name = "lazy_text")
		String text;
	}

	@Entity(name = "LazyTag")
	static class Tag {
		@Id
		Long id;
		@ManyToOne
		Item item;
	}
}
