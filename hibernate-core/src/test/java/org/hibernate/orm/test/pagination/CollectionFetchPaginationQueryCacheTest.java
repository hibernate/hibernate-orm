package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.Hibernate;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The key of a cached query result must tell the pages of a query apart when its
 * limit is applied by the database to a derived table, and hidden from the SQL
 * translator.
 */
@DomainModel( annotatedClasses = {
		CollectionFetchPaginationQueryCacheTest.Left.class,
		CollectionFetchPaginationQueryCacheTest.Right.class
} )
@SessionFactory( generateStatistics = true )
@ServiceRegistry( settings = {
		@Setting( name = AvailableSettings.USE_QUERY_CACHE, value = "true" ),
		@Setting( name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true" )
} )
@Jira( "https://hibernate.atlassian.net/browse/HHH-21384" )
class CollectionFetchPaginationQueryCacheTest {

	private static final String JOIN_FETCH = "from CachedPageLeft e left join fetch e.tags order by e.id";

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictQueryRegions();
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				session.persist( new Left( id ) );
			}
			for ( int id = 4; id <= 6; id++ ) {
				session.persist( new Right( id ) );
			}
		} );
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void joinFetch(SessionFactoryScope scope) {
		assertPages( scope, 3, session -> session.createSelectionQuery( JOIN_FETCH, Tagged.class ) );
	}

	@Test
	void entityGraph(SessionFactoryScope scope) {
		assertPages( scope, 3, session -> {
			final var graph = session.createEntityGraph( Left.class );
			graph.addAttributeNodes( "tags" );
			return session.createSelectionQuery( "from CachedPageLeft e order by e.id", Tagged.class )
					.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph );
		} );
	}

	@Test
	void polymorphicJoinFetch(SessionFactoryScope scope) {
		assertPages( scope, 6, session -> session.createSelectionQuery(
				"from " + Tagged.class.getName() + " e left join fetch e.tags order by e.id",
				Tagged.class
		) );
	}

	@Test
	void limitInMemorySharesTheCompleteResults(SessionFactoryScope scope) {
		assertPages( scope, 3, session -> session.createSelectionQuery( JOIN_FETCH, Tagged.class )
				.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ) );
		// every page is cut from the one cached list of all the results
		assertThat( scope.getSessionFactory().getStatistics().getQueryCachePutCount() ).isEqualTo( 1 );
	}

	private static void assertPages(
			SessionFactoryScope scope,
			int size,
			Function<SessionImplementor, SelectionQuery<Tagged>> queries) {
		final var statistics = scope.getSessionFactory().getStatistics();
		for ( int execution = 0; execution < 2; execution++ ) {
			for ( int first = 0; first < size; first++ ) {
				final int offset = first;
				final var ids = scope.fromTransaction( session -> {
					final var page = queries.apply( session )
							.setCacheable( true )
							.setFirstResult( offset )
							.setMaxResults( 2 )
							.getResultList();
					for ( var entity : page ) {
						assertThat( Hibernate.isInitialized( entity.getTags() ) ).isTrue();
						assertThat( entity.getTags() ).containsExactlyInAnyOrder( "a", "b" );
					}
					return page.stream().map( Tagged::getId ).toList();
				} );
				assertThat( ids ).isEqualTo( expectedIds( offset, size ) );
			}
		}
		// each page of the second round was already cached by the first
		assertThat( statistics.getQueryCacheHitCount() ).isGreaterThanOrEqualTo( size );
	}

	private static List<Integer> expectedIds(int first, int size) {
		return first + 1 < size ? List.of( first + 1, first + 2 ) : List.of( first + 1 );
	}

	interface Tagged {
		Integer getId();

		Set<String> getTags();
	}

	@Entity( name = "CachedPageLeft" )
	static class Left implements Tagged {
		@Id
		Integer id;
		@ElementCollection
		Set<String> tags = new HashSet<>();

		Left() {
		}

		Left(Integer id) {
			this.id = id;
			tags.add( "a" );
			tags.add( "b" );
		}

		@Override
		public Integer getId() {
			return id;
		}

		@Override
		public Set<String> getTags() {
			return tags;
		}
	}

	@Entity( name = "CachedPageRight" )
	static class Right implements Tagged {
		@Id
		Integer id;
		@ElementCollection
		Set<String> tags = new HashSet<>();

		Right() {
		}

		Right(Integer id) {
			this.id = id;
			tags.add( "a" );
			tags.add( "b" );
		}

		@Override
		public Integer getId() {
			return id;
		}

		@Override
		public Set<String> getTags() {
			return tags;
		}
	}
}
