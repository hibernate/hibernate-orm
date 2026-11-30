package org.hibernate.orm.test.set;

import java.util.List;

import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaRoot;

import org.hibernate.testing.orm.domain.StandardDomainModel;
import org.hibernate.testing.orm.domain.gambit.EntityOfLists;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.anyOf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;

/**
 *
 * @author Christian Beikov
 */
@DomainModel( standardModels = StandardDomainModel.GAMBIT )
@ServiceRegistry
@SessionFactory
public class SetOperationJpaCriteriaTest {
	@BeforeEach
	public void createTestData(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					session.persist( new EntityOfLists( 1, "first" ) );
					session.persist( new EntityOfLists( 2, "second" ) );
					session.persist( new EntityOfLists( 3, "third" ) );
				}
		);
	}

	@AfterEach
	public void dropTestData(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAll(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

					JpaCriteriaQuery<EntityOfLists> query1 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root1 = query1.from( EntityOfLists.class );
					query1.where( cb.equal( root1.get( "id" ), 1 ) );

					JpaCriteriaQuery<EntityOfLists> query2 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root2 = query2.from( EntityOfLists.class );
					query2.where( cb.equal( root2.get( "id" ), 2 ) );

					List<EntityOfLists> list = session.createQuery(
							cb.unionAll( query1, query2 )
					).list();
					assertThat( list.size(), is( 2 ) );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllLimit(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

					JpaCriteriaQuery<EntityOfLists> query1 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root1 = query1.from( EntityOfLists.class );
					query1.where( cb.equal( root1.get( "id" ), 1 ) );

					JpaCriteriaQuery<EntityOfLists> query2 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root2 = query2.from( EntityOfLists.class );
					query2.where( cb.equal( root2.get( "id" ), 2 ) );

					List<EntityOfLists> list = session.createQuery(
							cb.unionAll( query1, query2 )
								.orderBy( cb.asc( cb.literal( 1 ) ) )
								.fetch( 1 )
					).list();
					assertThat( list.size(), is( 1 ) );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	public void testUnionAllLimitSubquery(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

					JpaCriteriaQuery<EntityOfLists> query1 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root1 = query1.from( EntityOfLists.class );
					query1.where( cb.equal( root1.get( "id" ), 1 ) );

					JpaCriteriaQuery<EntityOfLists> query2 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root2 = query2.from( EntityOfLists.class );
					query2.where( cb.equal( root2.get( "id" ), 2 ) );

					List<EntityOfLists> list = session.createQuery(
							cb.unionAll(
									query1,
									query2.orderBy( cb.asc( cb.literal( 1 ) ) )
											.fetch( 1 )
							)
					).list();
					assertThat( list.size(), is( 2 ) );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	public void testUnionAllLimitNested(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

					JpaCriteriaQuery<EntityOfLists> query1 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root1 = query1.from( EntityOfLists.class );
					query1.where( cb.equal( root1.get( "id" ), 1 ) );

					JpaCriteriaQuery<EntityOfLists> query2 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root2 = query2.from( EntityOfLists.class );
					query2.where( cb.equal( root2.get( "id" ), 2 ) );

					List<EntityOfLists> list = session.createQuery(
							cb.unionAll(
									query1,
									query2.orderBy( cb.asc( cb.literal( 1 ) ) )
											.fetch( 1 )
							).orderBy( cb.asc( cb.literal( 1 ) ) )
									.fetch( 1 )
					).list();
					assertThat( list.size(), is( 1 ) );
				}
		);
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	@JiraKey("HHH-21320")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testNestedUnorderedUnionPagination(int offset, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var cb = session.getCriteriaBuilder();
			final var first = cb.createQuery( Integer.class );
			final var firstRoot = first.from( EntityOfLists.class );
			first.select( firstRoot.get( "id" ) ).where( cb.equal( firstRoot.get( "id" ), 1 ) );

			final var second = cb.createQuery( Integer.class );
			final var secondRoot = second.from( EntityOfLists.class );
			second.select( secondRoot.get( "id" ) ).where( cb.equal( secondRoot.get( "id" ), 2 ) );

			final var third = cb.createQuery( Integer.class );
			final var thirdRoot = third.from( EntityOfLists.class );
			third.select( thirdRoot.get( "id" ) ).where( cb.equal( thirdRoot.get( "id" ), 3 ) );

			final var nested = cb.unionAll( first, second ).offset( offset ).fetch( 1 );
			final var result = session.createQuery( cb.unionAll( third, nested ) ).getResultList();
			if ( offset < 2 ) {
				assertThat( result, anyOf( containsInAnyOrder( 1, 3 ), containsInAnyOrder( 2, 3 ) ) );
			}
			else {
				assertThat( result, contains( 3 ) );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@Jira( "https://hibernate.atlassian.net/browse/HHH-16754" )
	public void testUnionAllSubqueryOrderByPath(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

					JpaCriteriaQuery<EntityOfLists> query1 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root1 = query1.from( EntityOfLists.class );
					query1.where( cb.equal( root1.get( "id" ), 1 ) );

					JpaCriteriaQuery<EntityOfLists> query2 = cb.createQuery( EntityOfLists.class );
					JpaRoot<EntityOfLists> root2 = query2.from( EntityOfLists.class );
					query2.where( cb.equal( root2.get( "id" ), 2 ) );

					List<EntityOfLists> list = session.createQuery(
							cb.unionAll(
									query1,
									query2.orderBy( cb.asc( root2.get("name") ) )
											.fetch( 1 )
							)
					).list();
					assertThat( list.size(), is( 2 ) );
				}
		);
	}
}
