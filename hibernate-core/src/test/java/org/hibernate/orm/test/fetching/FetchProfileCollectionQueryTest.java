package org.hibernate.orm.test.fetching;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.internal.scrollable.ListScrollableResults;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.query.internal.SelectionQueryImpl;
import org.hibernate.query.sqm.sql.internal.StandardSqmTranslator;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.annotations.FetchMode.JOIN;
import static org.hibernate.annotations.FetchMode.SELECT;
import static org.hibernate.annotations.FetchMode.SUBSELECT;

@DomainModel(annotatedClasses = {
		FetchProfileCollectionQueryTest.Parent.class,
		FetchProfileCollectionQueryTest.Child.class
})
@SessionFactory(useCollectingStatementInspector = true, generateStatistics = true)
@ServiceRegistry(settings = @Setting(name = "hibernate.cache.use_query_cache", value = "true"))
@JiraKey("HHH-21313")
@JiraKey("HHH-21314")
@JiraKey("HHH-21316")
class FetchProfileCollectionQueryTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1;
			session.persist( parent );
			for ( int i = 1; i <= 3; i++ ) {
				var child = new Child();
				child.id = i;
				child.parent = parent;
				parent.children.add( child );
				session.persist( child );
			}
			var emptyParent = new Parent();
			emptyParent.id = 2;
			session.persist( emptyParent );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "lazy", "eager", "join", "select", "subselect" })
	void testResultList(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			if ( profile != null ) {
				session.enableFetchProfile( profile );
			}
			var parents = session.createQuery( "from Parent p order by p.id", Parent.class ).getResultList();
			assertThat( parents ).extracting( p -> p.id ).containsExactly( 1, 2 );
			assertFetching( parents.get( 0 ), profile );
			assertThat( parents.get( 1 ).children ).isEmpty();
		} );
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "lazy", "eager", "join", "select", "subselect" })
	void testSingleResult(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			if ( profile != null ) {
				session.enableFetchProfile( profile );
			}
			var parent = session.createQuery( "from Parent p where p.id = :id", Parent.class )
					.setParameter( "id", 1 )
					.getSingleResult();
			assertFetching( parent, profile );
		} );
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "lazy", "eager", "join", "select", "subselect" })
	void testCriteria(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			if ( profile != null ) {
				session.enableFetchProfile( profile );
			}
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Parent.class );
			var root = criteria.from( Parent.class );
			criteria.select( root ).where( builder.equal( root.get( "id" ), 1 ) );
			var parents = session.createQuery( criteria ).getResultList();
			assertThat( parents ).hasSize( 1 );
			assertFetching( parents.get( 0 ), profile );
		} );
	}

	@Test
	void testLazyDoesNotJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "lazy" );
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			session.createQuery( "from Parent", Parent.class ).getResultList();
			inspector.assertExecutedCount( 1 );
			inspector.assertNumberOfJoins( 0, 0 );
		} );
	}

	@Test
	void testChangingProfile(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery( "from Parent p order by p.id", Parent.class );
			for ( String profile : new String[] { "lazy", "eager", "lazy", "eager" } ) {
				session.clear();
				session.enableFetchProfile( profile );
				var parents = query.getResultList();
				assertThat( parents ).hasSize( 2 );
				assertFetching( parents.get( 0 ), profile );
				session.disableFetchProfile( profile );
			}
		} );
	}

	@Test
	void testNestedCollectionFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "parent" );
			session.enableFetchProfile( "eager" );
			var children = session.createQuery( "from Child c order by c.id", Child.class ).getResultList();
			assertThat( children ).extracting( c -> c.id ).containsExactly( 1, 2, 3 );
			assertThat( Hibernate.isInitialized( children.get( 0 ).parent ) ).isTrue();
			assertFetching( children.get( 0 ).parent, "eager" );
		} );
	}

	@Test
	void testScalarDuplicates(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			assertThat( session.createQuery( "select p.id from Parent p join p.children c", Integer.class )
					.getResultList() ).containsExactly( 1, 1, 1 );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "lazy", "eager", "join", "select", "subselect" })
	void testPagination(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( profile );
			var parents = session.createQuery( "from Parent p order by p.id", Parent.class )
					.setMaxResults( 1 ).getResultList();
			assertThat( parents ).extracting( p -> p.id ).containsExactly( 1 );
			assertFetching( parents.get( 0 ), profile );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "lazy", "eager", "join", "select", "subselect" })
	void testPaginationWithOffset(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( profile );
			var parents = session.createQuery( "from Parent p order by p.id", Parent.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).getResultList();
			assertThat( parents ).extracting( p -> p.id ).containsExactly( 2 );
			assertThat( parents.get( 0 ).children ).isEmpty();
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "eager", "join" })
	void testScrollPagination(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( profile );
			try ( var results = session.createQuery( "from Parent p order by p.id", Parent.class )
					.setMaxResults( 1 ).scroll() ) {
				assertThat( results.next() ).isTrue();
				assertThat( results.get().id ).isEqualTo( 1 );
				assertFetching( results.get(), profile );
				assertThat( results.next() ).isFalse();
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "eager", "join" })
	void testCriteriaPagination(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Parent.class );
			var root = criteria.from( Parent.class );
			criteria.select( root ).orderBy( builder.asc( root.get( "id" ) ) );
			var parents = session.createQuery( criteria ).enableFetchProfile( profile )
					.setMaxResults( 1 ).getResultList();
			assertThat( parents ).hasSize( 1 );
			assertFetching( parents.get( 0 ), profile );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "eager", "join" })
	void testHqlLimit(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parents = session.createQuery( "from Parent p order by p.id limit 1", Parent.class )
					.enableFetchProfile( profile ).getResultList();
			assertThat( parents ).hasSize( 1 );
			assertFetching( parents.get( 0 ), profile );
		} );
	}

	@Test
	void testScrollOffset(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			try ( var results = session.createQuery( "from Parent p order by p.id", Parent.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).scroll() ) {
				assertThat( results.next() ).isTrue();
				assertThat( results.get().id ).isEqualTo( 2 );
				assertThat( results.get().children ).isEmpty();
				assertThat( results.next() ).isFalse();
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void testNestedPagination(boolean explicitJoin, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			if ( !explicitJoin ) {
				session.enableFetchProfile( "parent" );
			}
			var children = session.createQuery( explicitJoin
					? "from Child c join fetch c.parent order by c.id"
					: "from Child c order by c.id", Child.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).getResultList();
			assertThat( children ).extracting( c -> c.id ).containsExactly( 2 );
			assertFetching( children.get( 0 ).parent, "eager" );
		} );
	}

	@Test
	void testProfileDoesNotAffectSelectedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var children = session.createQuery( "from Child c order by c.id", Child.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).getResultList();
			assertThat( children ).extracting( c -> c.id ).containsExactly( 2 );
			assertThat( Hibernate.isInitialized( children.get( 0 ).parent ) ).isFalse();
		} );
	}

	@Test
	void testScalarPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			assertThat( session.createQuery( "select p.id from Parent p order by p.id", Integer.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).getResultList() ).containsExactly( 2 );
		} );
	}

	@Test
	void testGraphOverridesProfile(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var parents = session.createQuery( "from Parent p order by p.id", Parent.class )
					.setEntityGraph( session.createEntityGraph( Parent.class ), GraphSemantic.FETCH )
					.setMaxResults( 1 ).getResultList();
			assertThat( parents ).hasSize( 1 );
			assertFetching( parents.get( 0 ), "lazy" );
		} );
	}

	@Test
	void testPaginatedQueryWithChangingProfile(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery( "from Parent p order by p.id", Parent.class ).setMaxResults( 1 );
			for ( String profile : new String[] { "lazy", "eager", "lazy", "eager" } ) {
				session.clear();
				session.enableFetchProfile( profile );
				var parents = query.getResultList();
				assertThat( parents ).hasSize( 1 );
				assertFetching( parents.get( 0 ), profile );
				session.disableFetchProfile( profile );
			}
		} );
	}

	@Test
	void testPaginationFallback(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var parents = session.createQuery(
					"from Parent p where p.id = 1 union all from Parent p where p.id = 1",
					Parent.class ).setMaxResults( 1 ).getResultList();
			assertThat( parents ).extracting( p -> p.id ).containsExactly( 1 );
			assertFetching( parents.get( 0 ), "eager" );
		} );
	}

	@Test
	void testChangingPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var query = session.createQuery( "from Parent p order by p.id", Parent.class );
			assertThat( query.getResultList() ).hasSize( 2 );
			session.clear();
			var parents = query.setMaxResults( 1 ).getResultList();
			assertThat( parents ).hasSize( 1 );
			assertFetching( parents.get( 0 ), "eager" );
			session.clear();
			assertThat( query.setFirstResult( 1 ).getResultList() ).extracting( p -> p.id ).containsExactly( 2 );
			session.clear();
			assertThat( session.createQuery( "from Parent p order by p.id", Parent.class ).getResultList() )
					.hasSize( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void testScrollSetOperationWithCollectionProfileMaterializes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			var query = session.createQuery(
					"from Parent p where p.id = 1 union all from Parent p where p.id = 1", Parent.class ).setMaxResults( 1 );
			try ( var rows = query.scroll() ) {
				assertThat( rows ).isInstanceOf( ListScrollableResults.class );
				assertThat( rows.next() ).isTrue();
				assertFetching( rows.get(), "eager" );
				assertThat( rows.next() ).isFalse();
			}
			inspector.assertExecutedCount( 1 );
		} );
	}

	private static void assertFetching(Parent parent, String profile) {
		assertThat( Hibernate.isInitialized( parent.children ) )
				.isEqualTo( profile != null && !profile.equals( "lazy" ) );
		assertThat( parent.children ).hasSize( 3 );
	}

	@ParameterizedTest
	@ValueSource(strings = { "eager", "join" })
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleRows(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( profile );
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			var rows = session.createQuery( "select p, p.id from Parent p order by p.id", Object[].class )
					.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows.get( 0 ) ).hasSize( 2 );
			assertFetching( (Parent) rows.get( 0 )[0], profile );
			inspector.assertExecutedCount( 1 );
			inspector.assertNumberOfJoins( 0, 1 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class, reverse = true)
	void testTupleRowsWithoutRowNumbering(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery( "select p, p.id from Parent p order by p.id", Object[].class )
					.getResultList();
			// Without row numbering, rows which repeat the selected entity are merged.
			assertThat( rows ).extracting( row -> row[1] ).containsExactly( 1, 2 );
			assertFetching( (Parent) rows.get( 0 )[0], "eager" );
		} );
	}

	@ParameterizedTest
	@CsvSource({ "false,false", "true,false", "false,true", "true,true" })
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleDerivedTableOrdering(boolean distinct, boolean limited, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var query = (SelectionQueryImpl<Object[]>) session.createQuery(
					"select " + ( distinct ? "distinct " : "" ) + "p, p.id from Parent p order by p.id desc",
					Object[].class );
			if ( limited ) {
				query.setMaxResults( 1 );
			}
			var translation = new StandardSqmTranslator<SelectStatement>( new SqmTranslationRequest.Select(
					query.getSqmStatement(), query.getQueryOptions(), query.getDomainParameterXref(),
					query.getParameterBindings(), session.getLoadQueryInfluencers(),
					session.getFactory().getSqlTranslationEngine(), true, Object[].class ) ).translate();
			assertThat( translation.getSqlAst().getQuerySpec().hasSortSpecifications() ).isTrue();
			translation.getSqlAst().accept( new AbstractSqlAstWalker() {
				@Override
				public void visitQuerySpec(QuerySpec querySpec) {
					if ( !querySpec.isRoot() ) {
						assertThat( querySpec.hasSortSpecifications() )
								.as( "Only paginated derived tables need ordering" )
								.isEqualTo( querySpec.hasOffsetOrFetchClause() );
					}
					super.visitQuerySpec( querySpec );
				}
			} );
			var rows = query.getResultList();
			assertThat( rows ).extracting( row -> row[1] )
					.containsExactly( limited ? new Integer[] { 2 } : new Integer[] { 2, 1 } );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "eager", "join" })
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTuplePagination(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( profile );
			var query = session.createQuery( "select p, p.id from Parent p order by p.id", Object[].class );
			assertThat( query.getResultList() ).hasSize( 2 );
			session.clear();
			var rows = query.setMaxResults( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertFetching( (Parent) rows.get( 0 )[0], profile );
			session.clear();
			rows = query.setFirstResult( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 )[1] ).isEqualTo( 2 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleQueryDuplicates(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery(
					"select p, p.id from Parent p join p.children c order by c.id", Object[].class )
					.getResultList();
			assertThat( rows ).hasSize( 3 );
			for ( var row : rows ) {
				assertFetching( (Parent) row[0], "eager" );
			}
			var distinctRows = session.createQuery(
					"select distinct p, p.id from Parent p join p.children c", Object[].class )
					.getResultList();
			assertThat( distinctRows ).hasSize( 1 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testConstructorRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Wrapper.class );
			var root = criteria.from( Parent.class );
			criteria.select( builder.construct( Wrapper.class, root ) ).orderBy( builder.asc( root.get( "id" ) ) );
			Wrapper.constructions = 0;
			var rows = session.createQuery( criteria ).setMaxResults( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( Wrapper.constructions ).isEqualTo( 1 );
			assertFetching( rows.get( 0 ).parent, "eager" );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleScrollDuplicates(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			try ( var rows = session.createQuery(
					"select p, c.id from Parent p join p.children c order by c.id", Object[].class ).scroll() ) {
				for ( int i = 1; i <= 3; i++ ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get()[1] ).isEqualTo( i );
					assertFetching( (Parent) rows.get()[0], "eager" );
				}
				assertThat( rows.next() ).isFalse();
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testSingleEntityTuple(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery( "select p from Parent p order by p.id", jakarta.persistence.Tuple.class )
					.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows.get( 0 ).getElements() ).hasSize( 1 );
			assertFetching( rows.get( 0 ).get( 0, Parent.class ), "eager" );
		} );
	}

	@Test
	void testUntypedSelectionsWithProfileAndPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			assertThat( session.createQuery( "select null from Parent p order by p.id", Object.class )
					.setMaxResults( 1 ).getResultList() ).containsExactly( (Object) null );
			assertThat( session.createQuery( "select :value from Parent p order by p.id", Object.class )
					.setParameter( "value", 7 ).setMaxResults( 1 ).getResultList() ).containsExactly( 7 );
		} );
	}

	@ParameterizedTest
	@CsvSource({ "false, false", "true, false", "false, true", "true, true" })
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleTransformerPlanCache(boolean transformerFirst, boolean duplicateRows, SessionFactoryScope scope) {
		scope.getSessionFactory().getQueryEngine().getInterpretationCache().close();
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			final String hql = duplicateRows
					? "select p from Parent p join p.children c order by c.id"
					: "select p from Parent p order by p.id";
			for ( int execution = 0; execution < 4; execution++ ) {
				session.clear();
				var query = session.createQuery( hql, Parent.class );
				if ( ( execution % 2 == 0 ) == transformerFirst ) {
					var rows = query.setTupleTransformer( (tuple, aliases) -> new Wrapper( (Parent) tuple[0] ) )
							.getResultList();
					assertThat( rows ).extracting( row -> row.parent.id )
							.containsExactly( duplicateRows ? new Integer[] { 1, 1, 1 } : new Integer[] { 1, 2 } );
					assertFetching( rows.get( 0 ).parent, "eager" );
				}
				else {
					var rows = query.getResultList();
					assertThat( rows ).extracting( parent -> parent.id )
							.containsExactly( duplicateRows ? new Integer[] { 1 } : new Integer[] { 1, 2 } );
					assertFetching( rows.get( 0 ), "eager" );
				}
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testAggregateTuple(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery(
					"select p, count(c) from Parent p left join p.children c group by p order by p.id", Object[].class )
					.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows.get( 0 )[1] ).isEqualTo( 3L );
			assertThat( rows.get( 1 )[1] ).isEqualTo( 0L );
			assertFetching( (Parent) rows.get( 0 )[0], "eager" );
		} );
	}

	@Test
	void testTupleExplicitFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery(
					"select p, p.id from Parent p left join fetch p.children order by p.id", Object[].class )
					.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertFetching( (Parent) rows.get( 0 )[0], "eager" );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleMultipleRoots(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery(
					"select p, q from Parent p, Parent q order by p.id, q.id", Object[].class ).getResultList();
			assertThat( rows ).hasSize( 4 );
			assertFetching( (Parent) rows.get( 0 )[0], "eager" );
			assertFetching( (Parent) rows.get( 0 )[1], "eager" );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleInMemoryPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var rows = session.createQuery( "select p, p.id from Parent p order by p.id", Object[].class )
					.setHint( org.hibernate.jpa.HibernateHints.HINT_LIMIT_IN_MEMORY, true )
					.setFirstResult( 1 ).setMaxResults( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 )[1] ).isEqualTo( 2 );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "query", "graph", "both" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void testOrdinaryJoinWithFetchedSet(String fetching, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// One parent with three children: the ordinary join produces three tuples.
			var query = session.createSelectionQuery(
					"select p, p.id from Parent p join p.children c"
							+ ( fetching.equals( "graph" ) ? "" : " left join fetch p.children" )
							+ " order by c.id",
					Object[].class
			);
			if ( !fetching.equals( "query" ) ) {
				var graph = session.createEntityGraph( Parent.class );
				graph.addAttributeNodes( "children" );
				query.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph );
			}
			var rows = query.getResultList();
			assertThat( rows ).hasSize( 3 );
			assertThat( rows ).allSatisfy( row -> {
				var parent = (Parent) row[0];
				assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
				assertThat( parent.children ).extracting( child -> child.id ).containsExactlyInAnyOrder( 1, 2, 3 );
			} );
		} );
	}

	@Test
	void testCachedTuples(SessionFactoryScope scope) {
		var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		for ( int execution = 0; execution < 2; execution++ ) {
			scope.inTransaction( session -> {
				session.enableFetchProfile( "eager" );
				var rows = session.createQuery(
						"select p, p.id from Parent p join p.children c order by c.id", Object[].class )
						.setCacheable( true ).getResultList();
				assertThat( rows ).hasSize( 3 );
				assertFetching( (Parent) rows.get( 0 )[0], "eager" );
			} );
		}
		assertThat( statistics.getQueryCacheHitCount() ).isEqualTo( 1 );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testTupleScrollBackwards(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			try ( var rows = session.createQuery(
					"select p, c.id from Parent p join p.children c order by c.id", Object[].class )
					.scroll( org.hibernate.ScrollMode.SCROLL_INSENSITIVE ) ) {
					for ( int i = 0; i < 3; i++ ) {
						assertThat( rows.next() ).isTrue();
					}
				assertThat( rows.get()[1] ).isEqualTo( 3 );
				assertThat( rows.previous() ).isTrue();
				assertThat( rows.get()[1] ).isEqualTo( 2 );
				assertFetching( (Parent) rows.get()[0], "eager" );
				assertThat( rows.first() ).isTrue();
				assertThat( rows.get()[1] ).isEqualTo( 1 );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void testConstructorStream(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Wrapper.class );
			var root = criteria.from( Parent.class );
			criteria.select( builder.construct( Wrapper.class, root ) ).orderBy( builder.asc( root.get( "id" ) ) );
			Wrapper.constructions = 0;
			try ( var stream = session.createQuery( criteria ).setMaxResults( 1 ).getResultStream() ) {
				var rows = stream.toList();
				assertThat( rows ).hasSize( 1 );
				assertThat( Wrapper.constructions ).isEqualTo( 1 );
				assertFetching( rows.get( 0 ).parent, "eager" );
			}
		} );
	}

	public static class SupportsRowNumbering implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getWindowFunctionSupport().supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS )
					|| DialectFeatureChecks.definesFunction( dialect, "rownum" );
		}
	}

	public record Wrapper(Parent parent) {
		static int constructions;

		public Wrapper {
			constructions++;
		}
	}

	@Entity(name = "Parent")
	@FetchProfile(name = "lazy")
	@FetchProfile(name = "eager")
	@FetchProfile(name = "join")
	@FetchProfile(name = "select")
	@FetchProfile(name = "subselect")
	static class Parent {
		@Id
		Integer id;

		@OneToMany(mappedBy = "parent")
		@FetchProfileOverride(profile = "lazy", fetch = LAZY)
		@FetchProfileOverride(profile = "eager")
		@FetchProfileOverride(profile = "join", mode = JOIN)
		@FetchProfileOverride(profile = "select", mode = SELECT)
		@FetchProfileOverride(profile = "subselect", mode = SUBSELECT)
		Set<Child> children = new HashSet<>();
	}

	@Entity(name = "Child")
	@FetchProfile(name = "parent")
	static class Child {
		@Id
		Integer id;

		@ManyToOne(fetch = LAZY)
		@FetchProfileOverride(profile = "parent")
		Parent parent;
	}
}
