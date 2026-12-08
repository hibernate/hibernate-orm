package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.JoinType;

import org.hibernate.Hibernate;
import org.hibernate.HibernateException;
import org.hibernate.ScrollMode;
import org.hibernate.Session;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfile.FetchOverride;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.dialect.sql.ast.spi.SubquerySupport;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.graph.RootGraph;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.internal.scrollable.ListScrollableResults;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DialectFeatureCheck;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pagination of a query which joins a collection, when an entity graph or
 * fetch profile fetches that very collection. The join of the query decides
 * which rows the query has, and so the limit applies to a row for each element
 * of the collection, just as it does when nothing fetches the collection. The
 * collection is fetched by a join of its own, outside the derived table which
 * limits those rows, and every entity returned comes with each element of its
 * collection exactly once.
 */
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationAppliedGraphTest.Parent.class,
		CollectionFetchPaginationAppliedGraphTest.Child.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
class CollectionFetchPaginationAppliedGraphTest {

	static final String LEFT_JOIN = "select p from Parent p left join p.children c order by p.id";
	static final String INNER_JOIN = "select p from Parent p join p.children c order by p.id";
	static final String RESTRICTED_JOIN = "select p from Parent p left join p.children c where c.id > 0 order by p.id";
	static final String PARENT_AND_CHILD = "select p, c from Parent p left join p.children c order by p.id, c.id";

	static final List<Integer> PARENT_IDS = List.of( 1, 2, 3, 4 );
	// the parent of each row of the query, which has a row for each child
	static final List<Integer> ROW_PARENT_IDS = List.of( 1, 1, 2, 2, 3, 3, 4, 4 );

	static final List<Case> CASES = List.of(
			new Case(
					"left join with a fetch graph",
					session -> session.createSelectionQuery( LEFT_JOIN, Parent.class )
							.setEntityGraph( children( session ), GraphSemantic.FETCH )
			),
			new Case(
					"inner join with a fetch graph",
					session -> session.createSelectionQuery( INNER_JOIN, Parent.class )
							.setEntityGraph( children( session ), GraphSemantic.FETCH )
			),
			new Case(
					"left join with a load graph",
					session -> session.createSelectionQuery( LEFT_JOIN, Parent.class )
							.setEntityGraph( children( session ), GraphSemantic.LOAD )
			),
			new Case(
					"criteria left join with a fetch graph",
					session -> {
						final var builder = session.getCriteriaBuilder();
						final var criteria = builder.createQuery( Parent.class );
						final var root = criteria.from( Parent.class );
						root.join( "children", JoinType.LEFT );
						criteria.select( root ).orderBy( builder.asc( root.get( "id" ) ) );
						return session.createSelectionQuery( criteria )
								.setEntityGraph( children( session ), GraphSemantic.FETCH );
					}
			),
			new Case(
					"left join with a fetch profile",
					session -> {
						session.enableFetchProfile( "parent-children" );
						return session.createSelectionQuery( LEFT_JOIN, Parent.class );
					}
			)
	);

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id : PARENT_IDS ) {
				final var parent = new Parent();
				parent.id = id;
				// a bag may legitimately hold an element twice
				parent.tags.add( "tag" );
				parent.tags.add( "tag" );
				session.persist( parent );
				for ( int i = 1; i <= 2; i++ ) {
					final var child = new Child();
					child.id = id * 10 + i;
					child.parent = parent;
					parent.children.add( child );
					session.persist( child );
				}
			}
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void unpaginated(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		for ( var testCase : CASES ) {
			inspector.clear();
			scope.inTransaction( session -> assertParents(
					testCase.name,
					testCase.query.apply( session ).getResultList(),
					PARENT_IDS
			) );
			// The complete collection is fetched in the same statement as the query.
			assertThat( inspector.getSqlQueries() ).as( testCase.name ).hasSize( 1 );
		}
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void maxResults(SessionFactoryScope scope) {
		// both rows belong to the first parent
		assertPage( scope, query -> query.setMaxResults( 2 ), 0, 2 );
		assertPage( scope, query -> query.setMaxResults( 3 ), 0, 3 );
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void firstResult(SessionFactoryScope scope) {
		assertPage( scope, query -> query.setFirstResult( 3 ), 3, Integer.MAX_VALUE );
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void firstResultAndMaxResults(SessionFactoryScope scope) {
		assertPage( scope, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
		assertPage( scope, query -> query.setFirstResult( 2 ).setMaxResults( 4 ), 2, 4 );
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void paginatesInDerivedTable(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		for ( var testCase : CASES ) {
			inspector.clear();
			scope.inTransaction( session -> testCase.query.apply( session ).setMaxResults( 2 ).getResultList() );
			// the collection is joined in the derived table, and fetched outside it
			assertThat( inspector.getSqlQueries() ).as( testCase.name ).hasSize( 1 );
			final String sql = inspector.getSqlQueries().get( 0 );
			assertThat( sql ).as( testCase.name ).contains( " from (select " );
			assertThat( sql.split( "graph_child", -1 ) ).as( testCase.name ).hasSize( 3 );
		}
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void joinRestrictedInWhereClause(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertParents(
				"join restricted in the where clause",
				session.createSelectionQuery( RESTRICTED_JOIN, Parent.class )
						.setEntityGraph( children( session ), GraphSemantic.FETCH )
						.setFirstResult( 1 )
						.setMaxResults( 4 )
						.getResultList(),
				List.of( 1, 2, 3 )
		) );
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void repeatedElementsOfBag(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Parent.class );
			graph.addAttributeNodes( "tags" );
			final var parents =
					session.createSelectionQuery( "select p from Parent p join p.tags t order by p.id", Parent.class )
							.setEntityGraph( graph, GraphSemantic.FETCH )
							.setFirstResult( 1 )
							.setMaxResults( 2 )
							.getResultList();
			assertThat( parents ).extracting( parent -> parent.id ).containsExactly( 1, 2 );
			// each element occurs as often as the bag holds it, and not once for each row of the query
			assertThat( parents ).allSatisfy( parent -> {
				assertThat( Hibernate.isInitialized( parent.tags ) ).isTrue();
				assertThat( parent.tags ).containsExactly( "tag", "tag" );
			} );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class, reverse = true)
	void failsInsteadOfPaginatingInMemory(SessionFactoryScope scope) {
		// with no derived table to limit, or no way to number its rows, the join of the
		// query fetches the collection, and the limit could only be applied in memory
		for ( var testCase : CASES ) {
			scope.inTransaction( session -> assertThatThrownBy(
					() -> testCase.query.apply( session ).setMaxResults( 2 ).getResultList() )
					.as( testCase.name )
					.isInstanceOf( HibernateException.class )
					.hasMessageContaining( QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH ) );
		}
	}

	@Test
	void paginatedInMemory(SessionFactoryScope scope) {
		// the join of the query fetches the collection, and the limit applies to the parents
		for ( var testCase : CASES ) {
			final Function<Session, SelectionQuery<Parent>> query =
					session -> testCase.query.apply( session )
							.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true )
							.setFirstResult( 1 )
							.setMaxResults( 2 );
			assertResults( scope, testCase.name + ", in memory", query, List.of( 2, 3 ) );
		}
	}

	@Test
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void parentAndChild(SessionFactoryScope scope) {
		// every row of the query is a result, and so nothing merges the rows of a parent
		final Function<Session, SelectionQuery<Object[]>> query =
				session -> session.createSelectionQuery( PARENT_AND_CHILD, Object[].class )
						.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) )
						.setFirstResult( 1 )
						.setMaxResults( 3 );
		scope.inTransaction( session -> assertRows( "list", query.apply( session ).getResultList() ) );
		scope.inTransaction( session -> {
			try ( var results = query.apply( session ).getResultStream() ) {
				assertRows( "stream", results.toList() );
			}
		} );
		scope.inTransaction( session -> {
			final List<Object[]> scrolled = new ArrayList<>();
			try ( var results = query.apply( session ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( results.next() ) {
					scrolled.add( results.get() );
				}
			}
			assertRows( "scroll", scrolled );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void explicitFetchHasSameSemantics(SessionFactoryScope scope) {
		final List<Case> explicitCases = List.of(
				new Case(
						"HQL fetch join",
						session -> session.createSelectionQuery(
								"select p from Parent p left join p.children c left join fetch p.children order by p.id",
								Parent.class
						)
				),
				new Case(
						"criteria fetch join",
						session -> {
						var builder = session.getCriteriaBuilder();
						var criteria = builder.createQuery( Parent.class );
						var root = criteria.from( Parent.class );
						root.join( "children", JoinType.LEFT );
						root.fetch( "children", JoinType.LEFT );
						criteria.select( root ).orderBy( builder.asc( root.get( "id" ) ) );
						return session.createSelectionQuery( criteria );
					}
				)
		);
		for ( var testCase : explicitCases ) {
			assertResults( scope, testCase.name, testCase.query, PARENT_IDS );
			assertResults(
					scope,
					testCase.name + ", limited",
					session -> testCase.query.apply( session ).setMaxResults( 2 ),
					List.of( 1 )
			);
			assertResults(
					scope,
					testCase.name + ", offset",
					session -> testCase.query.apply( session ).setFirstResult( 1 ).setMaxResults( 2 ),
					List.of( 1, 2 )
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void unrelatedJoinPreservesDuplicateTuples(SessionFactoryScope scope) {
		for ( var fetching : Fetching.values() ) {
			final Function<Session, SelectionQuery<Object[]>> query = session -> fetching.query(
					session,
					"select p, t from Parent p join p.tags t",
					Object[].class
			);
			scope.inTransaction( session -> assertTupleParents(
					query.apply( session ).getResultList(), ROW_PARENT_IDS
			) );
			scope.inTransaction( session -> assertTupleParents(
					query.apply( session ).setMaxResults( 3 ).getResultList(), List.of( 1, 1, 2 )
			) );
			scope.inTransaction( session -> {
				try ( var stream = query.apply( session ).setMaxResults( 3 ).getResultStream() ) {
					assertTupleParents( stream.toList(), List.of( 1, 1, 2 ) );
				}
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void joinedOwnerHasSameSemantics(SessionFactoryScope scope) {
		for ( var fetching : Fetching.values() ) {
			assertResults(
					scope,
					fetching.name(),
					session -> fetching.query( session, "select p from Child c join c.parent p", Parent.class )
							.setMaxResults( 3 ),
					List.of( 1, 2 )
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void restrictedOrdinaryJoinHasSameSemantics(SessionFactoryScope scope) {
		for ( var fetching : Fetching.values() ) {
			assertResults(
					scope,
					fetching.name(),
					session -> fetching.query(
							session,
							"select p from Parent p left join p.children c on c.id > 0",
							Parent.class
					).setMaxResults( 3 ),
					List.of( 1, 2 )
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void restrictedFetchRetainsExistingSemantics(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parents = session.createSelectionQuery(
					"select p from Parent p left join fetch p.children c where c.id = 11",
					Parent.class
			).getResultList();
			assertThat( parents ).hasSize( 1 );
			assertThat( parents.get( 0 ).children ).extracting( child -> child.id ).containsExactly( 11 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void joinedOwnerTuplesHaveSameSemantics(SessionFactoryScope scope) {
		for ( var fetching : Fetching.values() ) {
			scope.inTransaction( session -> {
				var query = fetching.query( session, "select p, p.id from Child c join c.parent p", Object[].class )
						.setMaxResults( 3 );
				var rows = query.getResultList();
				assertParents( fetching.name(), rows.stream().map( row -> (Parent) row[0] ).toList(), List.of( 1, 2 ) );
				session.clear();
				try ( var stream = query.getResultStream() ) {
					assertParents(
							fetching.name(),
							stream.map( row -> (Parent) row[0] ).toList(),
							List.of( 1, 2 )
					);
				}
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void tupleScrollsUseNumberedRows(SessionFactoryScope scope) {
		for ( var fetching : Fetching.values() ) {
			scope.inTransaction( session -> {
				var inspector = scope.getCollectingStatementInspector();
				inspector.clear();
				var query = fetching.query( session, "select p from Parent p", Object[].class ).setMaxResults( 2 );
				var parents = new ArrayList<Parent>();
				try ( var rows = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
					assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
					while ( rows.next() ) {
						parents.add( (Parent) rows.get()[0] );
					}
				}
				assertParents( fetching.name(), parents, List.of( 1, 2 ) );
				assertThat( inspector.getSqlQueries() ).hasSize( 1 );
				assertThat( inspector.getSqlQueries().get( 0 ) ).contains( "hibernate_row_nr" );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@RequiresDialectFeature(feature = PaginatesNumberedRows.class)
	void duplicateBagElementsHaveSameSemantics(SessionFactoryScope scope) {
		for ( var fetching : Fetching.values() ) {
			scope.inTransaction( session -> {
				var parents = fetching.query(
						session,
						"select p from Parent p left join p.tags t",
						Parent.class,
						"tags"
				).setMaxResults( 3 ).getResultList();
				assertThat( parents ).extracting( parent -> parent.id ).containsExactly( 1, 2 );
				assertThat( parents ).allSatisfy( parent -> assertThat( parent.tags ).containsExactly( "tag", "tag" ) );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void groupedSubqueryDoesNotRestrictFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertParents(
				"grouped subquery",
				session.createSelectionQuery(
						"select p from Parent p left join fetch p.children "
								+ "where p.id in (select c.parent.id as pid from Child c group by pid) order by p.id",
						Parent.class
				).getResultList(),
				PARENT_IDS
		) );
	}

	private static void assertTupleParents(List<Object[]> rows, List<Integer> ids) {
		assertParents( "tuple results", rows.stream().map( row -> (Parent) row[0] ).toList(), ids );
		assertThat( rows ).allSatisfy( row -> assertThat( row[1] ).isEqualTo( "tag" ) );
	}

	enum Fetching {
		GRAPH, LOAD_GRAPH, PROFILE, EXPLICIT;

		<T> SelectionQuery<T> query(Session session, String from, Class<T> resultType) {
			return query( session, from, resultType, "children" );
		}

		<T> SelectionQuery<T> query(Session session, String from, Class<T> resultType, String attribute) {
			if ( this == PROFILE ) {
				session.enableFetchProfile( "parent-" + attribute );
			}
			var query = session.createSelectionQuery(
					from + ( this == EXPLICIT ? " left join fetch p." + attribute : "" ) + " order by p.id",
					resultType
			);
			if ( this == GRAPH || this == LOAD_GRAPH ) {
				var graph = session.createEntityGraph( Parent.class );
				graph.addAttributeNodes( attribute );
				query.setHint(
						( this == GRAPH ? GraphSemantic.FETCH : GraphSemantic.LOAD ).getJakartaHintName(),
						graph
				);
			}
			return query;
		}
	}

	private static void assertRows(String description, List<Object[]> rows) {
		assertThat( rows ).as( description ).extracting( row -> ( (Child) row[1] ).id ).containsExactly( 12, 21, 22 );
		assertParents( description, rows.stream().map( row -> (Parent) row[0] ).toList(), List.of( 1, 2, 2 ) );
	}

	private static void assertPage(
			SessionFactoryScope scope,
			UnaryOperator<SelectionQuery<Parent>> pagination,
			int first,
			int max) {
		// a parent which occurs in several rows of the page is returned once
		final var expectedIds = ROW_PARENT_IDS.stream().skip( first ).limit( max ).distinct().toList();
		for ( var testCase : CASES ) {
			assertResults( scope, testCase.name, session -> pagination.apply( testCase.query.apply( session ) ), expectedIds );
		}
	}

	private static void assertResults(
			SessionFactoryScope scope,
			String description,
			Function<Session, SelectionQuery<Parent>> query,
			List<Integer> expectedIds) {
		scope.inTransaction( session ->
				assertParents( description + ", list", query.apply( session ).getResultList(), expectedIds ) );
		scope.inTransaction( session -> {
			try ( var results = query.apply( session ).getResultStream() ) {
				assertParents( description + ", stream", results.toList(), expectedIds );
			}
		} );
		scope.inTransaction( session -> {
			final List<Parent> scrolled = new ArrayList<>();
			try ( var results = query.apply( session ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( results.next() ) {
					scrolled.add( results.get() );
				}
			}
			assertParents( description + ", scroll", scrolled, expectedIds );
		} );
	}

	private static void assertParents(String description, List<Parent> parents, List<Integer> expectedIds) {
		assertThat( parents ).as( description ).extracting( parent -> parent.id ).containsExactlyElementsOf( expectedIds );
		assertThat( parents ).as( description ).allSatisfy( parent -> {
			assertThat( parent.nextId ).isEqualTo( parent.id + 1 );
			assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
			// the collection is a bag, which would hold a child once for each time it was read
			assertThat( parent.children )
					.extracting( child -> child.id )
					.containsExactlyInAnyOrder( parent.id * 10 + 1, parent.id * 10 + 2 );
		} );
	}

	private static RootGraph<Parent> children(Session session) {
		final var graph = session.createEntityGraph( Parent.class );
		graph.addAttributeNodes( "children" );
		return graph;
	}

	record Case(String name, Function<Session, SelectionQuery<Parent>> query) {
	}

	/**
	 * The rows of the query are limited in a derived table, where they are also
	 * numbered, so that just one row of a parent contributes its children.
	 */
	public static class PaginatesNumberedRows implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.OFFSET )
				&& ( dialect.getWindowFunctionSupport().supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS )
						|| DialectFeatureChecks.definesFunction( dialect, "rownum" ) );
		}
	}

	@Entity(name = "Parent")
	@Table(name = "graph_parent")
	@FetchProfile(
			name = "parent-children",
			fetchOverrides = @FetchOverride(entity = Parent.class, association = "children", mode = FetchMode.JOIN)
	)
	@FetchProfile(
			name = "parent-tags",
			fetchOverrides = @FetchOverride(entity = Parent.class, association = "tags", mode = FetchMode.JOIN)
	)
	static class Parent {
		@Id
		Integer id;
		@Formula("id + 1")
		Integer nextId;
		@OneToMany(mappedBy = "parent")
		List<Child> children = new ArrayList<>();
		@ElementCollection
		@CollectionTable(name = "graph_parent_tag")
		List<String> tags = new ArrayList<>();
	}

	@Entity(name = "Child")
	@Table(name = "graph_child")
	static class Child {
		@Id
		Integer id;
		@ManyToOne
		Parent parent;
	}
}
