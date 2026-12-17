package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pagination of a query which fetches collections of more than one root. The
 * limit applies to the rows of the query without its fetched collections, and
 * every result comes with the complete collections of both of its entities.
 */
@DomainModel(annotatedClasses = {
		CollectionFetchSeveralRootsPaginationTest.Writer.class,
		CollectionFetchSeveralRootsPaginationTest.Novel.class,
		CollectionFetchSeveralRootsPaginationTest.Imprint.class,
		CollectionFetchSeveralRootsPaginationTest.Editor.class
})
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
public class CollectionFetchSeveralRootsPaginationTest {

	// each writer with the imprint of the same number
	private static final String MATCHED =
			"select w, i from Writer w join fetch w.novels, Imprint i join fetch i.editors"
					+ " where i.id = w.id order by w.id";

	// every writer with every imprint
	private static final String CROSS =
			"select w, i from Writer w left join fetch w.novels, Imprint i left join fetch i.editors"
					+ " order by w.id, i.id";

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 4; id++ ) {
				final var writer = new Writer( id );
				session.persist( writer );
				for ( int number = 1; number <= novelCount( id ); number++ ) {
					session.persist( new Novel( id * 10 + number, writer ) );
				}
				final var imprint = new Imprint( id );
				session.persist( imprint );
				for ( int number = 1; number <= editorCount( id ); number++ ) {
					session.persist( new Editor( id * 10 + number, imprint ) );
				}
			}
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static int novelCount(int writerId) {
		return writerId % 2 + 1;
	}

	private static int editorCount(int imprintId) {
		return imprintId % 3 + 1;
	}

	@Test
	void matched(SessionFactoryScope scope) {
		assertPairs( scope, MATCHED, query -> query, "1-1", "2-2", "3-3", "4-4" );
		assertPairs( scope, MATCHED, query -> query.setMaxResults( 2 ), "1-1", "2-2" );
		assertPairs( scope, MATCHED, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), "2-2", "3-3" );
		assertPairs( scope, MATCHED, query -> query.setFirstResult( 3 ), "4-4" );
	}

	@Test
	void cross(SessionFactoryScope scope) {
		assertPairs( scope, CROSS, query -> query.setMaxResults( 3 ), "1-1", "1-2", "1-3" );
		assertPairs( scope, CROSS, query -> query.setFirstResult( 3 ).setMaxResults( 3 ), "1-4", "2-1", "2-2" );
		assertPairs( scope, CROSS, query -> query.setFirstResult( 14 ), "4-3", "4-4" );
	}

	@Test
	void resultCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( String hql : List.of(
					MATCHED,
					CROSS,
					"select distinct w, i from Writer w left join fetch w.novels, Imprint i left join fetch i.editors"
			) ) {
				assertEquals(
						session.createSelectionQuery( hql, Object[].class ).getResultList().size(),
						session.createSelectionQuery( hql, Object[].class ).getResultCount(),
						hql
				);
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void paginatesInDerivedTable(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		for ( String hql : List.of( MATCHED, CROSS ) ) {
			inspector.clear();
			scope.inTransaction( session ->
					session.createSelectionQuery( hql, Object[].class ).setMaxResults( 2 ).getResultList() );
			assertEquals( 1, inspector.getSqlQueries().size() );
			assertTrue( inspector.getSqlQueries().get( 0 ).contains( " from (select " ),
					inspector.getSqlQueries().get( 0 ) );
		}
	}

	private static void assertPairs(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Object[]>> pagination,
			String... expectedPairs) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				final var results = pagination.apply(
						session.createSelectionQuery( hql, Object[].class )
								.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
				).getResultList();
				assertPairs( results, inMemory, expectedPairs );
			} );
			scope.inTransaction( session -> {
				try ( var stream = pagination.apply(
						session.createSelectionQuery( hql, Object[].class )
								.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
				).getResultStream() ) {
					assertPairs( stream.toList(), inMemory, expectedPairs );
				}
			} );
		}
	}

	private static void assertPairs(List<Object[]> results, boolean inMemory, String... expectedPairs) {
		assertEquals(
				List.of( expectedPairs ),
				results.stream()
						.map( pair -> ( (Writer) pair[0] ).id + "-" + ( (Imprint) pair[1] ).id )
						.toList(),
				"inMemory=" + inMemory
		);
		for ( var pair : results ) {
			final var writer = (Writer) pair[0];
			final var imprint = (Imprint) pair[1];
			assertTrue( Hibernate.isInitialized( writer.novels ) );
			assertTrue( Hibernate.isInitialized( imprint.editors ) );
			assertEquals( novelCount( writer.id ), writer.novels.size() );
			assertEquals( editorCount( imprint.id ), imprint.editors.size() );
		}
	}

	@Entity(name = "Writer")
	public static class Writer {
		@Id
		Integer id;
		@OneToMany(mappedBy = "writer")
		Set<Novel> novels = new HashSet<>();

		Writer() {
		}

		Writer(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Novel")
	public static class Novel {
		@Id
		Integer id;
		@ManyToOne
		Writer writer;

		Novel() {
		}

		Novel(Integer id, Writer writer) {
			this.id = id;
			this.writer = writer;
		}
	}

	@Entity(name = "Imprint")
	public static class Imprint {
		@Id
		Integer id;
		@OneToMany(mappedBy = "imprint")
		Set<Editor> editors = new HashSet<>();

		Imprint() {
		}

		Imprint(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Editor")
	public static class Editor {
		@Id
		Integer id;
		@ManyToOne
		Imprint imprint;

		Editor() {
		}

		Editor(Integer id, Imprint imprint) {
			this.id = id;
			this.imprint = imprint;
		}
	}
}
