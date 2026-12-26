package org.hibernate.orm.test.query.hql;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;

import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		MultiValuedParameterPlanCacheTest.Author.class,
		MultiValuedParameterPlanCacheTest.Book.class
})
@SessionFactory(generateStatistics = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-21549")
class MultiValuedParameterPlanCacheTest {

	static final boolean HIT = true;
	static final boolean MISS = false;

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var first = new Author( 1L );
			var second = new Author( 2L );
			session.persist( first );
			session.persist( second );
			session.persist( new Book( 1L, "a", "x", new BigDecimal( "1.2" ), first ) );
			session.persist( new Book( 2L, "b", "a", new BigDecimal( "3.14" ), first ) );
			session.persist( new Book( 3L, "c", "y", new BigDecimal( "5.0" ), second ) );
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@BeforeEach
	void clearPlans(SessionFactoryScope scope) {
		scope.getSessionFactory().getQueryEngine().getInterpretationCache().close();
	}

	@Test
	void listsOfSameSizeSharePlan(SessionFactoryScope scope) {
		var hql = "select b.id from Book b where b.title in (:titles) order by b.id";
		assertIds( scope, hql, "titles", List.of( "a", "b" ), MISS, 1L, 2L );
		assertIds( scope, hql, "titles", List.of( "c", "b" ), HIT, 2L, 3L );
		assertIds( scope, hql, "titles", List.of( "a", "b", "c" ), MISS, 1L, 2L, 3L );
		assertIds( scope, hql, "titles", List.of( "c", "z", "a" ), HIT, 1L, 3L );
		assertIds( scope, hql, "titles", List.of( "z", "a" ), HIT, 1L );
	}

	@Test
	void emptyListsSharePlan(SessionFactoryScope scope) {
		var hql = "select b.id from Book b where b.title not in (:titles) order by b.id";
		assertIds( scope, hql, "titles", List.of(), MISS, 1L, 2L, 3L );
		assertIds( scope, hql, "titles", List.of(), HIT, 1L, 2L, 3L );
		assertIds( scope, hql, "titles", List.of( "a" ), MISS, 2L, 3L );
	}

	@Test
	void repeatedParameterSharesPlan(SessionFactoryScope scope) {
		var hql = "select b.id from Book b where b.title in (:names) or b.subtitle in (:names) order by b.id";
		assertIds( scope, hql, "names", List.of( "a", "z" ), MISS, 1L, 2L );
		assertIds( scope, hql, "names", List.of( "y", "x" ), HIT, 1L, 3L );
	}

	@Test
	void criteriaQueriesSharePlan(SessionFactoryScope scope) {
		assertThat( idsByTitles( scope, List.of( "a", "b" ), MISS ) ).containsExactly( 1L, 2L );
		assertThat( idsByTitles( scope, List.of( "b", "c" ), HIT ) ).containsExactly( 2L, 3L );
		assertThat( idsByTitles( scope, List.of( "c" ), MISS ) ).containsExactly( 3L );
	}

	@Test
	void listsOfDifferentTypesDoNotSharePlan(SessionFactoryScope scope) {
		assertThat( idsIfContained( scope, 1, List.of( 1, 2 ), MISS ) ).containsExactly( 1L, 2L );
		assertThat( idsIfContained( scope, 1, List.of( 3, 4 ), HIT ) ).isEmpty();
		assertThat( idsIfContained( scope, "a", List.of( "a", "b" ), MISS ) ).containsExactly( 1L, 2L );
		assertThat( idsIfContained( scope, "a", List.of( "c", "d" ), HIT ) ).isEmpty();
	}

	@Test
	void decimalsAreTranslatedForEachExecution(SessionFactoryScope scope) {
		var hql = "select b.id from Book b where b.price in (:prices) order by b.id";
		assertIds( scope, hql, "prices", List.of( new BigDecimal( "1.2" ) ), MISS, 1L );
		assertIds( scope, hql, "prices", List.of( new BigDecimal( "3.14" ) ), MISS, 2L );
	}

	@Test
	void entitiesAreTranslatedForEachExecution(SessionFactoryScope scope) {
		var hql = "select b.id from Book b where b.author in (:authors) order by b.id";
		for ( int i = 0; i < 2; i++ ) {
			assertThat( execute( scope, MISS, session ->
					session.createSelectionQuery( hql, Long.class )
							.setParameterList( "authors", List.of( session.getReference( Author.class, 1L ) ) ) ) )
					.containsExactly( 1L, 2L );
		}
	}

	static void assertIds(
			SessionFactoryScope scope,
			String hql,
			String parameter,
			List<?> values,
			boolean cacheHit,
			Long... expected) {
		assertThat( execute( scope, cacheHit, session ->
				session.createSelectionQuery( hql, Long.class ).setParameterList( parameter, values ) ) )
				.containsExactly( expected );
	}

	private static <T> List<Long> idsIfContained(
			SessionFactoryScope scope,
			T value,
			List<T> values,
			boolean cacheHit) {
		return execute( scope, cacheHit, session ->
				session.createSelectionQuery(
								"select a.id from Author a where :value in (:values) order by a.id",
								Long.class
						)
						.setParameter( "value", value )
						.setParameterList( "values", values ) );
	}

	private static List<Long> idsByTitles(SessionFactoryScope scope, List<String> titles, boolean cacheHit) {
		return execute( scope, cacheHit, session -> {
			session.setCriteriaPlanCacheEnabled( true );
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Long.class );
			var book = query.from( Book.class );
			var parameter = builder.parameter( List.class, "titles" );
			query.select( book.get( "id" ) )
					.where( book.get( "title" ).in( parameter ) )
					.orderBy( builder.asc( book.get( "id" ) ) );
			return session.createSelectionQuery( query ).setParameterList( "titles", titles );
		} );
	}

	static <T> List<T> execute(
			SessionFactoryScope scope,
			boolean cacheHit,
			Function<SessionImplementor, SelectionQuery<T>> creation) {
		return scope.fromTransaction( session -> {
			var query = creation.apply( session );
			var statistics = scope.getSessionFactory().getStatistics();
			statistics.clear();
			var results = query.getResultList();
			assertThat( statistics.getQueryPlanCacheHitCount() ).isEqualTo( cacheHit ? 1 : 0 );
			return results;
		} );
	}

	@Entity(name = "Author")
	static class Author {
		@Id
		Long id;

		Author() {
		}

		Author(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Book")
	static class Book {
		@Id
		Long id;
		String title;
		String subtitle;
		BigDecimal price;
		@ManyToOne
		Author author;

		Book() {
		}

		Book(Long id, String title, String subtitle, BigDecimal price, Author author) {
			this.id = id;
			this.title = title;
			this.subtitle = subtitle;
			this.price = price;
			this.author = author;
		}
	}
}
