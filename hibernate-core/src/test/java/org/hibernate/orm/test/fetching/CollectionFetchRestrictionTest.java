package org.hibernate.orm.test.fetching;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.query.SemanticException;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DomainModel(annotatedClasses = {
		CollectionFetchRestrictionTest.Book.class,
		CollectionFetchRestrictionTest.Author.class,
		CollectionFetchRestrictionTest.SpecialAuthor.class
})
@SessionFactory
class CollectionFetchRestrictionTest {
	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var first = new Author();
			first.id = 1;
			first.name = "First";
			var second = new Author();
			second.id = 2;
			second.name = "Second";
			second.mentor = first;
			var book = new Book();
			book.id = 1;
			book.labels.put( "first", "one" );
			book.labels.put( "second", "two" );
			book.authors.add( first );
			book.authors.add( second );
			second.favorites.add( book );
			session.persist( first );
			session.persist( second );
			session.persist( book );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	@ValueSource(strings = {
			"from Book b join fetch b.authors a where a.id = 1",
			"from Book b join fetch b.authors a where type(a) = SpecialAuthor",
			"select b from Book b left join fetch treat(b.authors as SpecialAuthor)",
			"from Book b left join fetch b.authors a where lower(a.name) = 'first'",
			"from Book b join fetch b.authors a where a.mentor is null",
			"from Book b join fetch b.authors a where fk(a.mentor) = 1",
			"from Book b join fetch b.authors a where exists (select 1 from Author other where other = a)",
			"from Book b join fetch b.authors a where exists (select 1 from a.books)",
			"from Book b join fetch b.authors a join fetch a.books",
			"select b, count(*) from Book b join fetch b.authors a group by b, a",
			"select b, a.name as name, count(*) from Book b join fetch b.authors a group by b, name",
			"select b, a.name, count(*) from Book b join fetch b.authors a group by b, 2",
			"select new list(b, a.name) from Book b join fetch b.authors a group by 1, 2",
			"select new list(b, new list(a.name)) from Book b join fetch b.authors a group by 1, 2",
			"select b, count(*) from Book b join fetch b.authors a group by b having count(a) > 0",
			"from Book b left join fetch b.authors union all from Book b left join fetch b.authors a where a.id = 1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void rejectsIncompleteFetch(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery( hql ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasCauseInstanceOf( SemanticException.class )
				.hasMessageContaining( "fetched collection" )
				.hasMessageContaining( "authors" )
				.hasMessageContaining( "incomplete" ) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	@ValueSource(strings = {
			"from Book b join fetch b.authors a where b.id = 1",
			"from Book b join fetch b.authors a order by b.id",
			"select b from Book b join fetch b.authors a order by 1",
			"select b from Book b join b.authors other left join fetch b.authors a order by other.name",
			"from Book b left join fetch b.authors a left join fetch a.books",
			"from Book b left join fetch b.authors a left join fetch a.mentor",
			"select b from Book b join b.authors restricted left join fetch b.authors a where restricted.id = 1",
			"from Book b left join fetch b.authors a where exists (select 1 from b.authors other where other.id = 1)",
			"from Book b left join fetch b.authors a where exists (select 1 from Author a where a.id = 1)"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void allowsCompleteFetch(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var books = session.createSelectionQuery( hql, Book.class ).getResultList();
			assertThat( books ).isNotEmpty();
			assertThat( books ).allSatisfy( book -> assertThat( book.authors ).hasSize( 2 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void rejectsCriteriaRestriction(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Book.class );
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors" );
			query.select( book ).where( builder.equal( author.get( "id" ), 1 ) );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasMessageContaining( "fetched collection" )
					.hasMessageContaining( "where clause" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void rejectsCriteriaJoinPredicate(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Book.class );
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors", JoinType.LEFT );
			author.on( builder.equal( author.get( "id" ), 1 ) );
			query.select( book );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasMessageContaining( "fetched collection" )
					.hasMessageContaining( "join predicate" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void rejectsCriteriaCorrelation(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Book.class );
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors" );
			var subquery = query.subquery( Integer.class );
			var correlated = subquery.correlate( author );
			subquery.select( builder.literal( 1 ) ).where( builder.equal( correlated.get( "id" ), 1 ) );
			query.select( book ).where( builder.exists( subquery ) );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasMessageContaining( "incomplete collection" );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	@ValueSource(strings = {
			"from Book b join fetch b.labels l order by key(l)",
			"from Book b join fetch b.labels l order by value(l)",
			"from Book b join fetch b.authors a order by a",
			"from Book b join fetch b.authors a where b.id = 1 order by a.name",
			"select b from Book b join b.authors other join fetch b.authors a order by other.id, a.name",
			"from Book b left join fetch b.authors a order by a.name",
			"from Book b join fetch b.authors a order by b.id, lower(a.name)",
			"from Book b join fetch b.authors a order by a.mentor.name",
			"from Book b join fetch b.authors a left join fetch a.mentor m order by m.name",
			"from Book b join fetch b.authors a order by element(a.favorites).id",
			"from Book b join fetch b.authors a order by (select count(*) from Book other where other.id = a.id)",
			"from Book b join fetch b.authors a order by fk(a.mentor)",
			"from Book b join fetch b.authors a order by type(a)",
			"from Book b join fetch b.authors a order by row_number() over(order by a.id)",
			"select b from Book b join fetch b.authors a group by b order by count(a)",
			"select distinct b from Book b join fetch b.authors a order by b.id, a.id limit 1",
			"from Book b join fetch b.authors union all (from Book b join fetch b.authors a order by a.id)"
	})
	void rejectsOrderingByFetchedElement(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery( hql ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasCauseInstanceOf( SemanticException.class )
				.hasMessageContaining( "order by clause" )
				.hasMessageContaining( "fetched collection" )
				.hasMessageContaining( "separate ordinary join" ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void rejectsCriteriaOrderingByFetchedElement(boolean union, SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Book.class );
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors" );
			query.select( book );
			var ordered = union ? builder.unionAll( query, query ) : query;
			ordered.orderBy( builder.asc( author.get( "name" ) ) );
			assertThatThrownBy( () -> session.createQuery( ordered ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasMessageContaining( "order by clause" )
					.hasMessageContaining( "fetched collection" );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@ValueSource(strings = {
			"select b, a.name from (select book.id as id from Book book) ids"
					+ " join Book b on b.id = ids.id left join fetch b.authors a",
			"select b, sum(a.id) from (select book.id as id from Book book) ids"
					+ " join Book b on b.id = ids.id left join fetch b.authors a group by b",
			"with ids as (select book.id as id from Book book)"
					+ " select b, a.name from ids x join Book b on b.id = x.id left join fetch b.authors a",
			"with ids as (select book.id as id from Book book)"
					+ " select b, sum(a.id) from ids x join Book b on b.id = x.id left join fetch b.authors a group by b",
			"select b, a from Book b left join fetch b.authors a",
			"select b, a.name from Book b left join fetch b.authors a",
			"select b, sum(a.id) from Book b left join fetch b.authors a",
			"select b, sum(a.id) from Book b left join fetch b.authors a group by b",
			"select b, lower(a.name) from Book b left join fetch b.authors a",
			"select b, case when a.id = 1 then 'first' else 'other' end from Book b left join fetch b.authors a",
			"select new list(b, new list(a.name)) from Book b left join fetch b.authors a",
			"select b, count(a) over () from Book b left join fetch b.authors a",
			"select b, fk(a.mentor) from Book b left join fetch b.authors a",
			"select b, type(a) from Book b left join fetch b.authors a",
			"select b, element(a.favorites).id from Book b join fetch b.authors a",
			"select b, a.mentor.id from Book b join fetch b.authors a",
			"select b, a.mentor.name from Book b join fetch b.authors a",
			"select b, a.mentor.name from Book b join fetch b.authors a left join fetch a.mentor",
			"select b, (select other.name from Author other where other = a.mentor)"
					+ " from Book b join fetch b.authors a",
			"select b, (select count(*) from a.books) from Book b join fetch b.authors a",
			"select b, key(l) from Book b left join fetch b.labels l",
			"select b, value(l) from Book b left join fetch b.labels l",
			"select b, b.id from Book b left join fetch b.authors a"
					+ " union all select b, a.id from Book b left join fetch b.authors a"
	})
	void rejectsFetchedElementSelection(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery( hql ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasCauseInstanceOf( SemanticException.class )
				.hasMessageContaining( "fetched collection" )
				.hasMessageContaining( "select clause" ) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@ValueSource(strings = {
			"select b from (select book.id as id from Book book) ids"
					+ " join Book b on b.id = ids.id left join fetch b.authors a left join a.books other",
			"select b from (select book.id as id from Book book) ids"
					+ " join Book b on b.id = ids.id left join fetch b.authors a left join Author other on other = a",
			"with ids as (select book.id as id from Book book)"
					+ " select b from ids x join Book b on b.id = x.id"
					+ " left join fetch b.authors a left join a.books other",
			"with ids as (select book.id as id from Book book)"
					+ " select b from ids x join Book b on b.id = x.id"
					+ " left join fetch b.authors a left join Author other on other = a",
			"select b from Book b left join fetch b.authors a join a.books other",
			"select b from Book b left join fetch b.authors a left join a.books other",
			"select b from Book b left join fetch b.authors a right join a.books other",
			"select b from Book b left join fetch b.authors a full join a.books other",
			"select b from Book b join fetch b.authors a join a.mentor m",
			"select b from Book b join fetch b.authors a left join a.mentor m join m.books other",
			"select b from Book b left join fetch b.authors a left join fetch a.mentor m left join m.books other",
			"select b from Book b left join fetch b.authors a join Author other on other = a",
			"select b from Book b left join fetch b.authors a left join Author other on other = a",
			"select b from Book b left join fetch b.authors a left join Author other on other.id = a.id",
			"select b from Book b left join fetch b.authors a left join Author other"
					+ " on exists (select 1 from Author x where x = a and x = other)",
			"select b from Book b join fetch b.authors a"
					+ " join lateral (select other.id as id from a.books other) x on true",
			"select b from Book b join fetch b.authors a"
					+ " left join lateral (select other.id as id from a.books other) x on true",
			"select a from Author a left join fetch a.mentor m left join m.books b",
			"select a from Author a left join fetch a.mentor m left join Book b on m member of b.authors",
			"select a from Author a left join fetch a.mentor m"
					+ " where exists (select 1 from Book b join Author other on other = m)",
			"select b from Book b left join fetch b.authors a left join treat(a as SpecialAuthor).books other"
	})
	void rejectsFetchJoinDependency(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery( hql ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasCauseInstanceOf( SemanticException.class )
				.hasMessageContaining( "ordinary join must not depend on fetch join" ) );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@ValueSource(strings = {
			"select b, a.name from Book b join b.authors a left join fetch b.authors order by a.id",
			"select b, element(b.authors).name from Book b left join fetch b.authors order by 2",
			"select b, (select a.name from Author a where a.id = b.id) from Book b left join fetch b.authors a",
			"select b, b.id from Book b left join fetch b.authors a left join Author other on other.id = b.id"
	})
	void allowsIndependentSelection(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var rows = session.createSelectionQuery( hql, Object[].class ).getResultList();
			assertThat( rows ).isNotEmpty();
			assertThat( rows ).allSatisfy( row -> assertThat( ( (Book) row[0] ).authors ).hasSize( 2 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void rejectsCriteriaFetchedElementSelection(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createTupleQuery();
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors", JoinType.LEFT );
			query.multiselect( book, builder.sum( author.<Integer>get( "id" ) ) ).groupBy( book );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasCauseInstanceOf( SemanticException.class )
					.hasMessageContaining( "select clause" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void rejectsCriteriaJoinBelowFetch(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Book.class );
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors", JoinType.LEFT );
			author.join( "mentor", JoinType.LEFT );
			query.select( book );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasCauseInstanceOf( SemanticException.class )
					.hasMessageContaining( "ordinary join must not depend on fetch join" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void rejectsCriteriaJoinDependingOnFetch(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Book.class );
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors", JoinType.LEFT );
			var other = book.join( "authors", JoinType.LEFT );
			other.on( builder.equal( other.get( "id" ), author.get( "id" ) ) );
			query.select( book );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasCauseInstanceOf( SemanticException.class )
					.hasMessageContaining( "ordinary join must not depend on fetch join" );
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	@ValueSource(strings = {
			"from Book b join fetch b.labels l where key(l) = 'first'",
			"from Book b join fetch b.labels l where value(l) = 'one'"
	})
	void rejectsElementCollectionRestriction(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery( hql ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasCauseInstanceOf( SemanticException.class )
				.hasMessageContaining( "labels" )
				.hasMessageContaining( "incomplete collection" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void allowsSessionFilter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "authorName" ).setParameter( "name", "First" );
			var book = session.createSelectionQuery( "from Book b join fetch b.authors", Book.class )
					.getSingleResult();
			assertThat( book.authors ).extracting( author -> author.name ).containsExactly( "First" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void rejectsCriteriaGrouping(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createTupleQuery();
			var book = query.from( Book.class );
			var author = (Join<Book, Author>) book.<Author>fetch( "authors" );
			query.multiselect( book, builder.count( book ) ).groupBy( book, author );
			assertThatThrownBy( () -> session.createQuery( query ) )
					.isInstanceOf( IllegalArgumentException.class )
					.hasMessageContaining( "group by clause" );
		} );
	}

	@Entity(name = "Book")
	@FilterDef(name = "authorName", parameters = @ParamDef(name = "name", type = String.class))
	static class Book {
		@Id
		Integer id;
		@ManyToMany
		@Filter(name = "authorName", condition = "name = :name")
		Set<Author> authors = new HashSet<>();
		@ElementCollection
		@MapKeyColumn(name = "label_key")
		Map<String, String> labels = new HashMap<>();
	}

	@Entity(name = "Author")
	static class Author {
		@Id
		Integer id;
		String name;
		@ManyToMany(mappedBy = "authors")
		Set<Book> books = new HashSet<>();
		@ManyToMany
		Set<Book> favorites = new HashSet<>();
		@ManyToOne(fetch = FetchType.LAZY)
		Author mentor;
	}

	@Entity(name = "SpecialAuthor")
	static class SpecialAuthor extends Author {
	}
}
