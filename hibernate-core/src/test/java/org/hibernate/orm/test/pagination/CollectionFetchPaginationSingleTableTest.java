package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Version;

import org.hibernate.Hibernate;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Formula;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.jpa.HibernateHints;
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

import static java.util.stream.Collectors.toSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Regression based on the reproducer by Simon Juresa.
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationSingleTableTest.Item.class,
		CollectionFetchPaginationSingleTableTest.Video.class,
		CollectionFetchPaginationSingleTableTest.PremiumVideo.class,
		CollectionFetchPaginationSingleTableTest.Source.class,
		CollectionFetchPaginationSingleTableTest.Tag.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory(useCollectingStatementObserver = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
class CollectionFetchPaginationSingleTableTest {
	private static final String FETCH_QUERY =
			"select i from Item i join fetch i.source s left join fetch s.tags";

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var source = new Source();
			source.id = 1L;
			session.persist( source );
			for ( long id = 1; id <= 2; id++ ) {
				var tag = new Tag();
				tag.id = id;
				tag.source = source;
				source.tags.add( tag );
				session.persist( tag );
			}
			for ( long id = 1; id <= 4; id++ ) {
				final Item item;
				if ( id <= 3 ) {
					final Video video;
					if ( id == 2 ) {
						var premium = new PremiumVideo();
						premium.quality = "high";
						video = premium;
					}
					else {
						video = new Video();
					}
					video.channelId = "channel-" + id;
					video.duration = (int) id * 7;
					item = video;
				}
				else {
					item = new Item();
				}
				item.id = id;
				item.status = id % 2 == 0 ? Status.ARCHIVED : Status.ACTIVE;
				item.source = source;
				session.persist( item );
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void paginatedRootIncludesSubclassColumns(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var items = session.createSelectionQuery( FETCH_QUERY + " order by i.id", Item.class )
					.setMaxResults( 2 )
					.getResultList();
			assertItems( items, 1L, 2L );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void offsetPageIncludesPlainRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery( FETCH_QUERY + " order by i.id", Item.class )
						.setFirstResult( 2 ).setMaxResults( 2 ).getResultList(),
				3L,
				4L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void limitOneLookupIncludesSubclassColumns(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery( FETCH_QUERY + " where i.id = :id", Item.class )
						.setParameter( "id", 2L ).setMaxResults( 1 ).getResultList(),
				2L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void subclassRootIncludesDescendantColumns(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery(
						"select v from Video v join fetch v.source s left join fetch s.tags order by v.id",
						Video.class
				).setFirstResult( 1 ).setMaxResults( 2 ).getResultList(),
				2L,
				3L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void leafLookupPreservesInheritedState(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery(
						"select v from PremiumVideo v join fetch v.source s left join fetch s.tags where v.id = :id",
						PremiumVideo.class
				).setParameter( "id", 2L ).setMaxResults( 1 ).getResultList(),
				2L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void unlimitedQueryPreservesHierarchyState(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery( FETCH_QUERY + " order by i.id", Item.class ).getResultList(),
				1L,
				2L,
				3L,
				4L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void inMemoryLimitPreservesHierarchyState(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery( FETCH_QUERY + " order by i.id", Item.class )
						.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true )
						.setFirstResult( 1 ).setMaxResults( 2 ).getResultList(),
				2L,
				3L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void transformedAttributeOrdering(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertItems(
				session.createSelectionQuery(
						FETCH_QUERY + " order by treat(i as Video).duration desc nulls last",
						Item.class
				).setFirstResult( 1 ).setMaxResults( 2 ).getResultList(),
				2L,
				1L
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void streamedPagePreservesTransformedAttributes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			try ( var stream = session.createSelectionQuery( FETCH_QUERY + " order by i.id", Item.class )
					.setFirstResult( 1 ).setMaxResults( 2 ).getResultStream() ) {
				assertItems( stream.toList(), 2L, 3L );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void columnMappedTwiceIsSelectedOnce(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			assertItems(
					session.createSelectionQuery( FETCH_QUERY + " order by i.id", Item.class )
							.setMaxResults( 2 ).getResultList(),
					1L,
					2L
			);
			assertEquals( 1, sql.getSqlQueries().size() );
			var query = sql.getSqlQueries().get( 0 ).toLowerCase( Locale.ROOT );
			// The outer query refers to the columns of the derived table by generated names
			assertEquals( query.indexOf( "kind" ), query.lastIndexOf( "kind" ) );
			assertEquals( query.indexOf( "status" ), query.lastIndexOf( "status" ) );
		} );
	}

	private static void assertItems(List<? extends Item> items, Long... ids) {
		assertEquals( List.of( ids ), items.stream().map( item -> item.id ).toList() );
		for ( var item : items ) {
			assertEquals( 0, item.version );
			assertEquals( item.getClass().getSimpleName(), item.kind );
			assertEquals( item.id % 2 == 0 ? Status.ARCHIVED : Status.ACTIVE, item.status );
			assertEquals( item.status.name(), item.statusName );
			if ( item.id <= 3 ) {
				var video = assertInstanceOf( Video.class, item );
				assertEquals( "channel-" + item.id, video.channelId );
				assertEquals( item.id * 7, video.duration );
				assertEquals( item.id * 70, video.storedDuration );
				assertEquals( item.id * 70 + 1, video.computedDuration );
				assertEquals( "CHANNEL-" + item.id, video.upperChannelId );
				if ( item.id == 2 ) {
					assertEquals( "high", assertInstanceOf( PremiumVideo.class, item ).quality );
				}
			}
			else {
				assertEquals( Item.class, item.getClass() );
			}
			assertTrue( Hibernate.isInitialized( item.source ) );
			assertTrue( Hibernate.isInitialized( item.source.tags ) );
			assertEquals( Set.of( 1L, 2L ), item.source.tags.stream().map( tag -> tag.id ).collect( toSet() ) );
		}
	}

	enum Status {
		ACTIVE,
		ARCHIVED
	}

	@Entity(name = "Item")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	@DiscriminatorColumn(name = "kind")
	static class Item {
		@Id
		Long id;

		@Version
		int version;

		@Column(name = "kind", insertable = false, updatable = false)
		String kind;

		@Enumerated(EnumType.STRING)
		Status status;

		@Column(name = "status", insertable = false, updatable = false)
		String statusName;

		@ManyToOne(optional = false)
		Source source;
	}

	@Entity(name = "Video")
	@DiscriminatorValue("Video")
	static class Video extends Item {
		@ColumnTransformer(read = "duration / 10", write = "? * 10")
		int duration;

		@Formula("duration")
		int storedDuration;

		@Formula("duration + 1")
		int computedDuration;

		@Column(name = "channel_id")
		String channelId;

		@Formula("upper(channel_id)")
		String upperChannelId;
	}

	@Entity(name = "PremiumVideo")
	@DiscriminatorValue("PremiumVideo")
	static class PremiumVideo extends Video {
		String quality;
	}

	@Entity(name = "Source")
	static class Source {
		@Id
		Long id;

		@OneToMany(mappedBy = "source")
		Set<Tag> tags = new HashSet<>();
	}

	@Entity(name = "Tag")
	static class Tag {
		@Id
		Long id;

		@ManyToOne
		Source source;
	}
}
