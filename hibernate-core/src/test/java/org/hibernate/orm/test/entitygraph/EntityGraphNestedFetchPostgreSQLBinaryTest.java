package org.hibernate.orm.test.entitygraph;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.FetchMethod;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks {@link FetchMethod#NESTED} on PostgreSQL with the rows aggregated as a record of one
 * array per column, received in binary format.
 */
@DomainModel(
		annotatedClasses = {
				EntityGraphNestedFetchPostgreSQLBinaryTest.Shelf.class,
				EntityGraphNestedFetchPostgreSQLBinaryTest.Book.class
		}
)
@ServiceRegistry(settings = {
		@Setting(name = DialectSpecificSettings.POSTGRESQL_NESTED_BINARY_ARRAYS, value = "true"),
		@Setting(name = "hibernate.connection.binaryTransferEnable", value = "2249"),
		@Setting(name = "hibernate.connection.prepareThreshold", value = "-1")
})
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialect(PostgreSQLDialect.class)
class EntityGraphNestedFetchPostgreSQLBinaryTest {

	private static final int BOOKS = 3000;
	private static final String[] TITLES = { "Dune", "Emma", "Ulysses" };

	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "insert into ties_shelf (id) values (1), (2)" ).executeUpdate();
			// inserted in random order, so that the ties are not already ordered by id
			session.createNativeMutationQuery(
					"""
					insert into ties_book (id, shelf_id, title, description, pages)
					select id, 1, (array['Dune','Emma','Ulysses'])[id % 3 + 1], 'book ' || id || repeat('.', 2000), id * 7
					from generate_series(1, :books) id order by random()
					"""
			).setParameter( "books", BOOKS ).executeUpdate();
		} );
		scope.getCollectingStatementInspector().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	/**
	 * Before PostgreSQL 16, every aggregate sorts its input itself, and when the sort of the wide
	 * descriptions spills to disk, and the others do not, rows which tie on the title come out of
	 * the sorts in different orders, unless the ties are broken.
	 */
	@Test
	void tiesKeepTheValuesOfEachRowTogether(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "set local work_mem = '64kB'" ).executeUpdate();
			final var graph = session.createEntityGraph( Shelf.class );
			graph.addAttributeNode( "books" ).addOption( FetchMethod.NESTED );
			final var shelves = session.createSelectionQuery( "from Shelf order by id", graph ).getResultList();
			assertThat( scope.getCollectingStatementInspector().getSqlQueries() )
					.anyMatch( sql -> sql.contains( "row(array_agg(" ) );
			assertThat( shelves.get( 1 ).books ).isEmpty();
			final var books = shelves.get( 0 ).books;
			assertThat( books ).hasSize( BOOKS );
			assertThat( books.stream().map( book -> book.title ).toList() ).isSorted();
			for ( var book : books ) {
				assertThat( book.title ).isEqualTo( TITLES[(int) ( book.id % 3 )] );
				assertThat( book.description ).isEqualTo( "book " + book.id + ".".repeat( 2000 ) );
				assertThat( book.pages ).isEqualTo( book.id * 7 );
			}
		} );
	}

	@Entity(name = "Shelf")
	@Table(name = "ties_shelf")
	static class Shelf {
		@Id
		Long id;
		@OneToMany(mappedBy = "shelf")
		@OrderBy("title")
		List<Book> books = new ArrayList<>();
	}

	@Entity(name = "Book")
	@Table(name = "ties_book")
	static class Book {
		@Id
		Long id;
		String title;
		@Column(length = 3000)
		String description;
		int pages;
		@ManyToOne(fetch = FetchType.LAZY)
		Shelf shelf;
	}
}
