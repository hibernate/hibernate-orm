package org.hibernate.orm.test.polymorphic;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.Hibernate;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.jpa.SpecHints;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.query.sqm.sql.spi.SqmTranslator;
import org.hibernate.query.sqm.sql.spi.StandardSqmTranslatorFactory;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Tuple;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;

@DomainModel( annotatedClasses = {
		PolymorphicPaginationTest.Left.class,
		PolymorphicPaginationTest.Right.class,
		PolymorphicPaginationTest.Empty.class,
		PolymorphicPaginationTest.Parent.class
} )
@SessionFactory( generateStatistics = true, useCollectingStatementInspector = true )
@ServiceRegistry(settingProviders = @SettingProvider(
		settingName = QuerySettings.SEMANTIC_QUERY_TRANSLATOR,
		provider = PolymorphicPaginationTest.TranslatorProvider.class
))
@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
class PolymorphicPaginationTest {
	private static final String QUERY = "from " + Base.class.getName() + " e";

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parents = new Parent[3];
			for ( int i = 0; i < parents.length; i++ ) {
				parents[i] = new Parent();
				parents[i].id = i + 1;
				session.persist( parents[i] );
			}
			for ( int i = 1; i <= 4; i++ ) {
				final var entity = new Left();
				entity.id = i;
				entity.parent = parents[i <= 3 ? 0 : 1];
				session.persist( entity );
			}
			for ( int i = 5; i <= 6; i++ ) {
				final var entity = new Right();
				entity.id = i;
				entity.parent = parents[2];
				session.persist( entity );
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void apiPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery( QUERY, Base.class );
			for ( int first = 0; first <= 7; first++ ) {
				for ( int max = 0; max <= 7; max++ ) {
					assertPage( query.setFirstResult( first ).setMaxResults( max ).list(), first, max );
				}
			}
			assertPage( query.setFirstResult( 1 ).setMaxResults( Integer.MAX_VALUE ).list(), 1, 6 );
			assertPage( query.setFirstResult( Integer.MAX_VALUE ).setMaxResults( 2 ).list(), 7, 2 );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = { "", " left join fetch e.tags" } )
	void pagesAreSlicesOfAllResults(String fetch, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = QUERY + fetch + " order by e.id";
			final var all = ids( session.createSelectionQuery( hql, Base.class ).list() );
			assertThat( all ).containsExactlyInAnyOrder( 1, 2, 3, 4, 5, 6 );
			for ( int first = 0; first <= 7; first++ ) {
				for ( int max = 0; max <= 7; max++ ) {
					final var expected = all.subList( Math.min( first, 6 ), Math.min( first + max, 6 ) );
					assertThat( ids( session.createSelectionQuery( hql, Base.class )
							.setFirstResult( first ).setMaxResults( max ).list() ) )
							.isEqualTo( expected );
					assertThat( ids( session.createSelectionQuery(
							hql + " offset :first rows fetch first :max rows only", Base.class )
							.setParameter( "first", first ).setParameter( "max", max ).list() ) )
							.isEqualTo( expected );
					try ( var stream = session.createSelectionQuery( hql, Base.class )
							.setFirstResult( first ).setMaxResults( max ).getResultStream() ) {
						assertThat( ids( stream.toList() ) ).isEqualTo( expected );
					}
					try ( var stream = session.createSelectionQuery(
							hql + " offset :first rows fetch first :max rows only", Base.class )
							.setParameter( "first", first ).setParameter( "max", max ).getResultStream() ) {
						assertThat( ids( stream.toList() ) ).isEqualTo( expected );
					}
				}
				assertThat( ids( session.createSelectionQuery( hql, Base.class ).setFirstResult( first ).list() ) )
						.isEqualTo( all.subList( Math.min( first, 6 ), 6 ) );
			}
		} );
	}

	@Test
	void percentageOfAllResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = QUERY + " order by e.id";
			final var all = ids( session.createSelectionQuery( hql, Base.class ).list() );
			assertThat( ids( session.createSelectionQuery(
					hql + " fetch first 50 percent rows only", Base.class ).list() ) )
					.isEqualTo( all.subList( 0, 3 ) );
		} );
	}

	@Test
	void hqlPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertPage( session.createSelectionQuery( QUERY + " limit 10 offset 1", Base.class ).list(), 1, 10 );
		} );
	}

	@Test
	void parameterizedHqlPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery( QUERY + " limit :max offset :first", Base.class );
			for ( int first = 0; first <= 7; first++ ) {
				for ( int max = 0; max <= 7; max++ ) {
					assertPage( query.setParameter( "first", first ).setParameter( "max", max ).list(), first, max );
				}
			}
		} );
	}

	@ParameterizedTest
	@CsvSource( { "false,false", "false,true", "true,false", "true,true" } )
	void apiOverridesHqlPagination(boolean collectionFetch, boolean inMemory, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = QUERY + (collectionFetch ? " left join fetch e.tags" : "");
			final var query = session.createSelectionQuery( hql + " limit 1 offset 5", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory );
			assertPage( query.setFirstResult( 1 ).setMaxResults( 4 ).list(), 1, 4 );
			assertPage( session.createSelectionQuery( hql + " limit 2 offset 5", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
					.setFirstResult( 1 ).list(), 1, 6 );
			assertPage( session.createSelectionQuery( hql + " limit 1 offset 5", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
					.setMaxResults( 4 ).list(), 0, 4 );
			assertPage( session.createSelectionQuery( hql + " limit 0 offset 5", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
					.setMaxResults( 4 ).list(), 0, 4 );
			assertPage( session.createSelectionQuery( hql + " limit 2 offset 5", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
					.setFirstResult( 0 ).list(), 0, 6 );
			assertPage( session.createSelectionQuery( hql + " limit 1 offset 5", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
					.setMaxResults( 0 ).list(), 0, 0 );
		} );
	}

	@Test
	void offsetOrLimitOnly(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertPage( session.createSelectionQuery( QUERY, Base.class ).list(), 0, 6 );
			assertPage( session.createSelectionQuery( QUERY, Base.class ).setFirstResult( 1 ).list(), 1, 6 );
			assertPage( session.createSelectionQuery( QUERY, Base.class ).setMaxResults( 3 ).list(), 0, 3 );
			assertPage( session.createSelectionQuery( QUERY + " offset 1", Base.class ).list(), 1, 6 );
			assertPage( session.createSelectionQuery( QUERY + " limit 3", Base.class ).list(), 0, 3 );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void loadsOnlyRequestedPage(SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			assertPage( session.createSelectionQuery( QUERY, Base.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).list(), 1, 1 );
		} );
		assertThat( statistics.getEntityLoadCount() ).isEqualTo( 1 );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void hqlLoadsOnlyRequestedPage(SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			assertPage( session.createSelectionQuery( QUERY + " limit 1 offset 1", Base.class ).list(), 1, 1 );
		} );
		assertThat( statistics.getEntityLoadCount() ).isEqualTo( 1 );
	}

	@ParameterizedTest
	@MethodSource( "projections" )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void projectionLoadsOnlyRequestedPage(String hql, Class<?> resultType, SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( hql, resultType )
					.setFirstResult( 1 ).setMaxResults( 1 ).list() ).hasSize( 1 );
		} );
		assertThat( statistics.getQueryStatistics( hql ).getExecutionRowCount() ).isEqualTo( 1 );
	}

	static Stream<Arguments> projections() {
		return Stream.of(
				Arguments.of( "select e.id " + QUERY, Integer.class ),
				Arguments.of( "select e.id, e.id " + QUERY, Object[].class ),
				Arguments.of( "select e.id, e.id " + QUERY, Tuple.class ),
				Arguments.of( "select new " + IdView.class.getName() + "(e.id) " + QUERY, IdView.class ),
				Arguments.of( "select e.id, e.id " + QUERY, PairView.class ),
				Arguments.of( "select e " + QUERY + " join e.tags t", Object[].class ),
				Arguments.of( "select e " + QUERY + " join e.tags t", Tuple.class ),
				Arguments.of( "select new " + EntityView.class.getName() + "(e) " + QUERY, EntityView.class )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void entityAssociationProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the parent of each entity is a result, even when entities share a parent
			final var page = session.createSelectionQuery(
					"select e.parent " + QUERY + " order by e.id", Parent.class )
					.setFirstResult( 1 ).setMaxResults( 3 ).list();
			assertThat( page ).extracting( parent -> parent.id ).containsExactly( 1, 1, 2 );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void skipsWholeImplementorsWithoutLoading(SessionFactoryScope scope) {
		assertSkipsWholeImplementorsWithoutLoading( QUERY, scope );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void skipsWholeImplementorsWithoutLoadingFetchedCollections(SessionFactoryScope scope) {
		assertSkipsWholeImplementorsWithoutLoading( QUERY + " left join fetch e.tags", scope );
	}

	private static void assertSkipsWholeImplementorsWithoutLoading(String hql, SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		for ( int first : new int[] { 5, 6, 7 } ) {
			statistics.clear();
			scope.inTransaction( session -> {
				final var page = session.createSelectionQuery( hql, Base.class )
						.setFirstResult( first ).setMaxResults( 1 ).list();
				assertPage( page, first, 1 );
			} );
			assertThat( statistics.getEntityLoadCount() ).isEqualTo( first < 6 ? 1 : 0 );
		}
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void firstPageDoesNotCount(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> assertPage(
				session.createSelectionQuery( QUERY, Base.class ).setMaxResults( 1 ).list(),
				0,
				1
		) );
		assertThat( inspector.getSqlQueries() ).isNotEmpty()
				.noneMatch( PolymorphicPaginationTest::isCountQuery );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void offsetWithinImplementorDoesNotCountIt(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> assertPage(
				session.createSelectionQuery( QUERY, Base.class ).setFirstResult( 1 ).setMaxResults( 1 ).list(),
				1,
				1
		) );
		// An empty implementor might precede the page, but the populated ones need no count.
		assertThat( inspector.getSqlQueries() )
				.filteredOn( PolymorphicPaginationTest::isCountQuery )
				.allMatch( sql -> sql.contains( "PaginationEmpty" ) );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void countsUseCurrentParameterValues(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = QUERY + " where e.id >= :min order by e.id";
			final var query = session.createSelectionQuery( hql, Base.class ).setFirstResult( 1 ).setMaxResults( 1 );
			for ( int min : new int[] { 1, 5, 3, 6, 2 } ) {
				final var all = session.createSelectionQuery( hql, Base.class ).setParameter( "min", min ).list();
				assertThat( ids( query.setParameter( "min", min ).list() ) )
						.isEqualTo( ids( all.subList( 1, Math.min( 2, all.size() ) ) ) );
			}
		} );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void countsRespectInnerFetchJoins(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.find( Left.class, 2 ).tags.clear();
			session.find( Right.class, 5 ).tags.clear();
		} );
		final String hql = QUERY + " join fetch e.tags order by e.id";
		final var all = scope.fromTransaction( session -> ids( session.createSelectionQuery( hql, Base.class ).list() ) );
		assertThat( all ).containsExactlyInAnyOrder( 1, 3, 4, 6 );
		for ( int first = 0; first <= all.size(); first++ ) {
			final int offset = first;
			final var statistics = scope.getSessionFactory().getStatistics();
			statistics.clear();
			scope.inTransaction( session -> {
				final var page = session.createSelectionQuery( hql, Base.class )
						.setFirstResult( offset ).setMaxResults( 1 ).list();
				assertThat( ids( page ) ).isEqualTo( all.subList( offset, Math.min( offset + 1, all.size() ) ) );
				page.forEach( entity -> assertThat( entity.tags ).hasSize( 3 ) );
			} );
			assertThat( statistics.getEntityLoadCount() ).isEqualTo( offset < all.size() ? 1 : 0 );
		}
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void countsUseCurrentParameterLists(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = QUERY + " left join fetch e.tags where e.id in :ids order by e.id";
			final var query = session.createSelectionQuery( hql, Base.class ).setFirstResult( 1 ).setMaxResults( 1 );
			for ( var selectedIds : List.of( List.of( 1, 2, 3 ), List.of( 5, 6 ), List.of( 2, 4, 5, 6 ), List.of( 1 ) ) ) {
				final var all = session.createSelectionQuery( hql, Base.class )
						.setParameterList( "ids", selectedIds ).list();
				assertThat( ids( query.setParameterList( "ids", selectedIds ).list() ) )
						.isEqualTo( ids( all.subList( 1, Math.min( 2, all.size() ) ) ) );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = { "", " group by e.parent order by e.parent.id" } )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void aggregateResults(String grouping, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = "select count(*) " + QUERY + grouping;
			final var all = session.createSelectionQuery( hql, Long.class ).list();
			final var page = session.createSelectionQuery( hql, Long.class )
					.setFirstResult( 1 ).setMaxResults( 1 ).list();
			assertThat( page ).isEqualTo( all.subList( 1, 2 ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21409")
	void reusesInterpretationsWhenChildLimitsAreDiscarded(boolean fetch, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var factory = (CountingTranslatorFactory) session.getFactory()
					.getQueryEngine().getSqmTranslatorFactory();
			final String hql = (fetch ? "select e, t " : "select e ") + QUERY
					+ " join e.tags t" + (fetch ? " left join fetch e.tags" : "")
					+ " order by e.id, t";
			final Class<?> resultType = fetch ? Object[].class : Base.class;
			final var all = session.createSelectionQuery( hql, resultType ).list();
			final var query = session.createSelectionQuery( hql, resultType )
					.setFirstResult( 1 ).setMaxResults( 100 );
			for ( int i = 0; i < 4; i++ ) {
				final int before = factory.translations.get();
				assertThat( query.list() ).usingRecursiveComparison().isEqualTo( all.subList( 1, all.size() ) );
				if ( i > 0 ) {
					assertThat( factory.translations.get() ).isEqualTo( before );
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void collectionJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// each entity is a result for each of its tags
			final var page = session.createSelectionQuery( "select e " + QUERY + " join e.tags t", Base.class )
					.setFirstResult( 1 ).setMaxResults( 5 ).list();
			assertThat( page ).hasSize( 5 );
			assertThat( page ).extracting( entity -> entity.id ).isSubsetOf( 1, 2, 3, 4, 5, 6 );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void nullableAssociationProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Left.class, 2 ).parent = null );
		scope.inTransaction( session -> {
			final String hql = "select e.parent " + QUERY + " order by e.id";
			final var all = session.createSelectionQuery( hql, Object[].class ).list();
			final var query = session.createSelectionQuery( hql, Object[].class ).setMaxResults( 1 );
			for ( int first = 0; first <= all.size() + 1; first++ ) {
				final var page = query.setFirstResult( first ).list();
				assertThat( page ).usingRecursiveComparison().isEqualTo(
						all.subList( Math.min( first, all.size() ), Math.min( first + 1, all.size() ) )
				);
			}
		} );
	}

	@Test
	void explicitInMemoryPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertPage( session.createSelectionQuery( QUERY + " limit :max offset :first", Base.class )
					.setParameter( "max", 3 ).setParameter( "first", 1 )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).list(), 1, 3 );
			assertPage( session.createSelectionQuery( QUERY, Base.class )
					.setFirstResult( 1 ).setMaxResults( 3 )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).list(), 1, 3 );
		} );
	}

	@Test
	void parameterUsedInPredicateAndLimit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var page = session.createSelectionQuery(
					QUERY + " where e.id <= :max limit :max offset :first", Base.class )
					.setParameter( "max", 3 ).setParameter( "first", 1 ).list();
			assertThat( page ).hasSize( 2 ).extracting( entity -> entity.id )
					.doesNotHaveDuplicates().isSubsetOf( 1, 2, 3 );
		} );
	}

	@Test
	void listTransformer(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var page = session.createQuery( QUERY, Base.class )
					.setResultListTransformer( list -> list.stream().filter( e -> e.id % 2 == 0 ).toList() )
					.setFirstResult( 1 ).setMaxResults( 2 ).list();
			assertThat( page ).hasSize( 2 ).extracting( entity -> entity.id )
					.doesNotHaveDuplicates().isSubsetOf( 2, 4, 6 );
		} );
	}

	@Test
	void collectionFetchWithApiPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var page = session.createSelectionQuery( QUERY + " left join fetch e.tags", Base.class )
					.setFirstResult( 1 ).setMaxResults( 4 ).list();
			assertPage( page, 1, 4 );
			page.forEach( entity -> assertThat( entity.tags ).containsExactlyInAnyOrder( "a", "b", "c" ) );
		} );
	}

	@Test
	void collectionFetchWithHqlPagination(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var page = session.createSelectionQuery(
					QUERY + " left join fetch e.tags limit 4 offset 1", Base.class ).list();
			assertPage( page, 1, 4 );
			page.forEach( entity -> assertThat( entity.tags ).containsExactlyInAnyOrder( "a", "b", "c" ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21409")
	void emptyPageWithCollectionFetch(boolean inMemory, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			assertPage( session.createSelectionQuery( QUERY + " left join fetch e.tags", Base.class )
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
					.setFirstResult( 1 ).setMaxResults( 0 ).list(), 1, 0 );
			assertThat( inspector.getSqlQueries() ).isEmpty();
			assertPage( session.createSelectionQuery(
					QUERY + " left join fetch e.tags limit 0 offset 1", Base.class ).list(), 1, 0 );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = { "", " limit 1 offset 1", " limit 2 offset 3" } )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void collectionFetchLoadsOnlyRequestedPage(String clauses, SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		final var inspector = scope.getCollectingStatementInspector();
		statistics.clear();
		inspector.clear();
		final String hql = QUERY + " left join fetch e.tags" + clauses;
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery( hql, Base.class );
			final var page = clauses.isEmpty() ? query.setFirstResult( 1 ).setMaxResults( 1 ).list() : query.list();
			assertPage( page, clauses.endsWith( "3" ) ? 3 : 1, clauses.contains( "limit 2" ) ? 2 : 1 );
			page.forEach( entity -> assertThat( entity.tags ).containsExactlyInAnyOrder( "a", "b", "c" ) );
		} );
		// Data queries limit their root entities before fetching the tags of the page.
		assertThat( inspector.getSqlQueries() )
				.filteredOn( sql -> !isCountQuery( sql ) )
				.isNotEmpty().allMatch( sql -> sql.contains( " from (select " ) );
		assertThat( statistics.getEntityLoadCount() ).isEqualTo( clauses.endsWith( "3" ) ? 2 : 1 );
		assertThat( statistics.getCollectionFetchCount() ).isZero();
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void collectionFetchedByProfile(SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		scope.inTransaction( session -> {
			session.enableFetchProfile( "left-tags" );
			final String hql = QUERY + " order by e.id";
			final var all = ids( session.createSelectionQuery( hql, Base.class ).list() );
			for ( int first = 0; first <= 7; first++ ) {
				for ( int max = 0; max <= 7; max++ ) {
					final var expected = all.subList( Math.min( first, 6 ), Math.min( first + max, 6 ) );
					final var page = session.createSelectionQuery( hql, Base.class )
							.setFirstResult( first ).setMaxResults( max ).list();
					assertThat( ids( page ) ).isEqualTo( expected );
					assertThat( ids( session.createSelectionQuery(
							hql + " offset :first rows fetch first :max rows only", Base.class )
							.setParameter( "first", first ).setParameter( "max", max ).list() ) )
							.isEqualTo( expected );
					try ( var stream = session.createSelectionQuery( hql, Base.class )
							.setFirstResult( first ).setMaxResults( max ).getResultStream() ) {
						assertThat( ids( stream.toList() ) ).isEqualTo( expected );
					}
				}
			}
		} );
		statistics.clear();
		scope.inTransaction( session -> {
			session.enableFetchProfile( "left-tags" );
			final var page = session.createSelectionQuery( QUERY + " order by e.id", Base.class )
					.setFirstResult( 1 ).setMaxResults( 2 ).list();
			assertThat( ids( page ) ).hasSize( 2 );
			page.forEach( entity -> assertThat( entity.tags ).containsExactlyInAnyOrder( "a", "b", "c" ) );
		} );
		assertThat( statistics.getEntityLoadCount() ).isEqualTo( 2 );
	}

	@ParameterizedTest
	@ValueSource( classes = { Left.class, Right.class } )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void collectionFetchedByGraphOfOneImplementor(Class<? extends Base> implementor, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = QUERY + " order by e.id";
			final var all = ids( session.createSelectionQuery( hql, Base.class ).list() );
			final var graph = session.createEntityGraph( implementor );
			graph.addAttributeNodes( "tags" );
			for ( int first = 0; first <= 7; first++ ) {
				for ( int max = 1; max <= 2; max++ ) {
					final var page = session.createSelectionQuery( hql, Base.class )
							.setHint( SpecHints.HINT_SPEC_FETCH_GRAPH, graph )
							.setFirstResult( first ).setMaxResults( max ).list();
					assertThat( ids( page ) )
							.isEqualTo( all.subList( Math.min( first, 6 ), Math.min( first + max, 6 ) ) );
					page.forEach( entity -> assertThat( Hibernate.isInitialized( entity.tags ) )
							.isEqualTo( implementor.isInstance( entity ) ) );
				}
			}
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void graphOverridesProfileOfImplementor(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "left-tags" );
			final String hql = QUERY + " order by e.id";
			final var all = ids( session.createSelectionQuery( hql, Base.class ).list() );
			final var graph = session.createEntityGraph( Left.class );
			graph.addAttributeNodes( "parent" );
			for ( int first = 0; first <= 7; first++ ) {
				final var page = session.createSelectionQuery( hql, Base.class )
						.setHint( SpecHints.HINT_SPEC_FETCH_GRAPH, graph )
						.setFirstResult( first ).setMaxResults( 1 ).list();
				assertThat( ids( page ) ).isEqualTo( all.subList( Math.min( first, 6 ), Math.min( first + 1, 6 ) ) );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = { "", " offset :first rows" } )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void offsetOfCachedCollectionFetchPlan(String clause, SessionFactoryScope scope) {
		// no other test executes these queries, so the first execution of their plans skips nothing
		final String unpaginated = QUERY + " left join fetch e.tags where e.id > 0 order by e.id";
		final String hql = unpaginated + clause;
		final var all = scope.fromTransaction(
				session -> ids( session.createSelectionQuery( unpaginated + " ", Base.class ).list() )
		);
		assertThat( all ).containsExactlyInAnyOrder( 1, 2, 3, 4, 5, 6 );
		for ( int first : new int[] { 0, 1, 5, 0, 7, 2 } ) {
			scope.inTransaction( session -> {
				final var query = session.createSelectionQuery( hql, Base.class );
				final var page = clause.isEmpty()
						? query.setFirstResult( first ).list()
						: query.setParameter( "first", first ).list();
				assertThat( ids( page ) ).isEqualTo( all.subList( Math.min( first, 6 ), 6 ) );
				page.forEach( entity -> assertThat( entity.tags ).containsExactlyInAnyOrder( "a", "b", "c" ) );
			} );
		}
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void pagesOfCollectionFetchedByProfile(SessionFactoryScope scope) {
		// unlike collectionFetchedByProfile, this holds whether or not a derived table paginates
		scope.inTransaction( session -> {
			session.enableFetchProfile( "left-tags" );
			final String hql = QUERY + " where e.id > 0 order by e.id";
			final var all = ids( session.createSelectionQuery( hql, Base.class ).list() );
			assertThat( all ).containsExactlyInAnyOrder( 1, 2, 3, 4, 5, 6 );
			for ( int first = 0; first <= 7; first++ ) {
				final var page = session.createSelectionQuery( hql, Base.class )
						.setFirstResult( first ).setMaxResults( 2 ).list();
				assertThat( ids( page ) ).isEqualTo( all.subList( Math.min( first, 6 ), Math.min( first + 2, 6 ) ) );
			}
		} );
	}

	@ParameterizedTest
	@CsvSource( { "false,false", "true,false", "true,true" } )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-17986" )
	void rightJoinNullRoots(boolean collectionFetch, boolean inMemory, SessionFactoryScope scope) {
		final String hql = "select e " + QUERY + " right join e.parent p"
				+ ( collectionFetch ? " left join fetch e.tags" : "" )
				+ " order by p.id, e.id";
		final var all = scope.fromTransaction(
				session -> nullableRootIds( session.createSelectionQuery( hql, Object[].class ).list() )
		);
		// The empty implementor returns three null roots, which count(distinct e) would omit.
		assertThat( all ).hasSize( 12 );
		for ( int first = 0; first <= all.size(); first++ ) {
			final int offset = first;
			final var expected = all.subList( offset, Math.min( offset + 2, all.size() ) );
			scope.inTransaction( session -> {
				final var query = session.createSelectionQuery( hql, Object[].class )
						.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
						.setFirstResult( offset ).setMaxResults( 2 );
				assertThat( nullableRootIds( query.list() ) ).isEqualTo( expected );
				try ( var stream = query.getResultStream() ) {
					assertThat( nullableRootIds( stream.toList() ) ).isEqualTo( expected );
				}
				assertThat( nullableRootIds( session.createSelectionQuery(
							hql + " offset :first rows fetch first 2 rows only",
							Object[].class
						)
						.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
						.setParameter( "first", offset ).list() ) ).isEqualTo( expected );
			} );
		}
	}

	private static boolean isCountQuery(String sql) {
		// the count function is count_big() on SQL Server
		return sql.startsWith( "select count" );
	}

	private static List<Integer> nullableRootIds(List<Object[]> rows) {
		return rows.stream().map( row -> row[0] == null ? null : ( (Base) row[0] ).id ).toList();
	}

	private static List<Integer> ids(List<Base> entities) {
		return entities.stream().map( entity -> entity.id ).toList();
	}

	private static void assertPage(List<Base> page, int first, int max) {
		assertThat( page ).hasSize( Math.min( max, Math.max( 0, 6 - first ) ) );
		assertThat( page ).extracting( entity -> entity.id )
				.doesNotHaveDuplicates().isSubsetOf( 1, 2, 3, 4, 5, 6 );
	}

	public static class TranslatorProvider implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return CountingTranslatorFactory.class.getName();
		}
	}

	public static class CountingTranslatorFactory extends StandardSqmTranslatorFactory {
		private final AtomicInteger translations = new AtomicInteger();

		@Override
		public SqmTranslator<SelectStatement> createSelectTranslator(SqmTranslationRequest.Select request) {
			translations.incrementAndGet();
			return super.createSelectTranslator( request );
		}
	}

	@MappedSuperclass
	public static abstract class Base {
		@Id
		int id;

		@ManyToOne( fetch = LAZY )
		Parent parent;

		@ElementCollection
		Set<String> tags = new HashSet<>( Set.of( "a", "b", "c" ) );
	}

	@Entity( name = "PaginationLeft" )
	@FetchProfile(
			name = "left-tags",
			fetchOverrides = @FetchProfile.FetchOverride( entity = Left.class, association = "tags", mode = FetchMode.JOIN )
	)
	public static class Left extends Base {
	}

	@Entity( name = "PaginationRight" )
	public static class Right extends Base {
	}

	@Entity( name = "PaginationEmpty" )
	public static class Empty extends Base {
	}

	@Entity( name = "PaginationParent" )
	public static class Parent {
		@Id
		int id;
	}

	public record IdView(int id) {
	}

	public record EntityView(Base entity) {
	}

	public record PairView(int id, int copy) {
	}
}
