package org.hibernate.orm.test.query.hql.set;


import java.util.List;

import org.hibernate.community.dialect.FirebirdDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.spi.SqmStatementAccess;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.domain.StandardDomainModel;
import org.hibernate.testing.orm.domain.gambit.Component;
import org.hibernate.testing.orm.domain.gambit.EntityOfComposites;
import org.hibernate.testing.orm.domain.gambit.EntityOfLists;
import org.hibernate.testing.orm.domain.gambit.EntityWithManyToOneSelfReference;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Tuple;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.isIn;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 *
 * @author Christian Beikov
 */
@DomainModel( standardModels = StandardDomainModel.GAMBIT )
@ServiceRegistry
@SessionFactory
public class SetOperationTest {
	@BeforeEach
	public void createTestData(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					session.persist( new EntityOfLists( 1, "first" ) );
					session.persist( new EntityOfLists( 2, "second" ) );
					session.persist( new EntityOfLists( 3, "third" ) );
					EntityWithManyToOneSelfReference first = new EntityWithManyToOneSelfReference( 1, "first", 123 );
					EntityWithManyToOneSelfReference second = new EntityWithManyToOneSelfReference( 2, "second", 123 );
					session.persist( first );
					first.setOther( first );
					session.persist( second );
					second.setOther( second );
				}
		);
	}

	@AfterEach
	public void dropTestData(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	@JiraKey("HHH-21320")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testNestedOrderedUnionPagination(int offset, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var result = session.createQuery(
					"select e.id from EntityOfLists e where e.id = 3 union all "
							+ "(select e.id from EntityOfLists e where e.id = 1 union all "
							+ "select e.id from EntityOfLists e where e.id = 2) "
							+ "order by 1 offset :offset rows fetch first 1 row only",
					Integer.class
			).setParameter( "offset", offset ).getResultList();
			assertThat( result, offset < 2 ? containsInAnyOrder( offset + 1, 3 ) : containsInAnyOrder( 3 ) );
		} );
	}

	@Test
	@JiraKey( value = "HHH-14704")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllWithManyToOne(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					List<EntityWithManyToOneSelfReference> list = session.createQuery(
							"from EntityWithManyToOneSelfReference e where e.id = 1 " +
									"union all " +
									"from EntityWithManyToOneSelfReference e where e.id = 2",
							EntityWithManyToOneSelfReference.class
					).list();
					assertThat( list.size(), is( 2 ) );
				}
		);
	}

	@Test
	@JiraKey( value = "HHH-14704")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllWithManyToOneFetch(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					List<EntityWithManyToOneSelfReference> list = session.createQuery(
							"from EntityWithManyToOneSelfReference e join fetch e.other where e.id = 1 " +
									"union all " +
									"from EntityWithManyToOneSelfReference e join fetch e.other where e.id = 2",
							EntityWithManyToOneSelfReference.class
					).list();
					assertThat( list.size(), is( 2 ) );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllWithManyToOneFetchJustOne(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					try {
						session.createQuery(
								"from EntityWithManyToOneSelfReference e join fetch e.other where e.id = 1 " +
										"union all " +
										"from EntityWithManyToOneSelfReference e where e.id = 2",
								EntityWithManyToOneSelfReference.class
						);
						Assertions.fail( "Expected exception to be thrown!" );
					}
					catch (Exception e) {
						Assertions.assertEquals( IllegalArgumentException.class, e.getClass() );
						Assertions.assertEquals( SemanticException.class, e.getCause().getClass() );
					}
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllWithManyToOneFetchDifferentAttributes(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					try {
						session.createQuery(
								"from EntityOfLists e join fetch e.listOfOneToMany where e.id = 1 " +
										"union all " +
										"from EntityOfLists e join fetch e.listOfManyToMany where e.id = 2",
								EntityOfLists.class
						);
						Assertions.fail( "Expected exception to be thrown!" );
					}
					catch (Exception e) {
						Assertions.assertEquals( IllegalArgumentException.class, e.getClass() );
						Assertions.assertEquals( SemanticException.class, e.getCause().getClass() );
					}
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllWithManyToOneFetchDifferentOrder(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					try {
						session.createQuery(
								"from EntityOfLists e join fetch e.listOfOneToMany join fetch e.listOfManyToMany where e.id = 1 " +
										"union all " +
										"from EntityOfLists e join fetch e.listOfManyToMany join fetch e.listOfOneToMany where e.id = 2",
								EntityOfLists.class
						);
						Assertions.fail( "Expected exception to be thrown!" );
					}
					catch (Exception e) {
						Assertions.assertEquals( IllegalArgumentException.class, e.getClass() );
						Assertions.assertEquals( SemanticException.class, e.getCause().getClass() );
					}
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAll(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					List<EntityOfLists> list = session.createQuery(
							"select e from EntityOfLists e where e.id = 1 " +
									"union all " +
									"select e from EntityOfLists e where e.id = 2",
							EntityOfLists.class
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
					List<Tuple> list = session.createQuery(
							"(select e.id, e from EntityOfLists e where e.id = 1 " +
									"union all " +
									"select e.id, e from EntityOfLists e where e.id = 2) " +
									"order by 1 fetch first 1 row only",
							Tuple.class
					).list();
					assertThat( list.size(), is( 1 ) );
				}
		);
	}

	@ParameterizedTest
	@CsvSource({
			"UNION, e.id = 1, e.id = 2",
			"UNION_ALL, e.id = 1, e.id = 2",
			"INTERSECT, e.id <= 3, e.id <= 2",
			"EXCEPT, e.id <= 3, e.id = 3"
	})
	@JiraKey("HHH-21320")
	public void testUnorderedSetOperationPagination(
			SetOperator operator, String leftPredicate, String rightPredicate, SessionFactoryScope scope) {
		assumeTrue( DialectContext.getDialect().getSetOperationSupport().supports( operator ) );
		scope.inSession( session -> {
			final var query = session.createQuery(
					"from EntityOfLists e where " + leftPredicate + " " + operator.sqlString()
							+ " from EntityOfLists e where " + rightPredicate,
					EntityOfLists.class
			);
			assertThat( query.getResultList().stream().map( EntityOfLists::getId ).toList(), containsInAnyOrder( 1, 2 ) );
			assertThat( query.setFirstResult( 1 ).getResultList().size(), is( 1 ) );
			for ( int offset = 0; offset < 2; offset++ ) {
				final var page = query.setFirstResult( offset ).setMaxResults( 1 ).getResultList();
				assertThat( page.size(), is( 1 ) );
				assertThat( page.get( 0 ).getId(), isIn( List.of( 1, 2 ) ) );
			}
			assertThat( query.setFirstResult( 2 ).getResultList().size(), is( 0 ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "union", "union all" })
	@JiraKey("HHH-21320")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnorderedUnionHqlPagination(String operator, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final String hql = "(select e.id from EntityOfLists e where e.id = 1 " + operator
					+ " select e.id from EntityOfLists e where e.id = 2)";
			final var firstPage = session.createQuery( hql + " fetch first 1 row only", Integer.class ).getResultList();
			assertThat( firstPage.size(), is( 1 ) );
			assertThat( firstPage.get( 0 ), isIn( List.of( 1, 2 ) ) );
			for ( int offset = 0; offset <= 2; offset++ ) {
				final var page = session.createQuery(
							hql + " offset :offset rows fetch first 1 row only", Integer.class )
						.setParameter( "offset", offset )
						.getResultList();
				assertThat( page.size(), is( offset < 2 ? 1 : 0 ) );
				if ( !page.isEmpty() ) {
					assertThat( page.get( 0 ), isIn( List.of( 1, 2 ) ) );
				}
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@SkipForDialect( dialectClass = FirebirdDialect.class, reason = "Dialect requires distinct column names in parenthesized subquery (treats it as a derived table)" )
	public void testUnionAllLimitSubquery(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					List<Tuple> list = session.createQuery(
							"select e.id, e from EntityOfLists e where e.id = 1 " +
									"union all " +
									"select e.id, e from EntityOfLists e where e.id = 2 " +
									"order by 1 fetch first 1 row only",
							Tuple.class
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
					List<Tuple> list = session.createQuery(
							"(select e.id, e from EntityOfLists e where e.id = 1 " +
									"union all " +
									"(select e.id, e from EntityOfLists e where e.id = 2 order by 1 fetch first 1 row only)) " +
									"order by 1 fetch first 1 row only",
							Tuple.class
					).list();
					assertThat( list.size(), is( 1 ) );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@SkipForDialect(dialectClass = OracleDialect.class, reason = "Bug in BasicFormatterImpl causes exception during formatting of the SQL string")
	public void testAlternatingSetOperator(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					List<Integer> list = session.createQuery(
							"(SELECT e.id FROM EntityOfLists e WHERE e.id = 1\n"
									+ "UNION\n"
									+ "SELECT e.id FROM EntityOfLists e WHERE e.id = 2\n"
									+ "UNION ALL\n"
									+ "SELECT e.id FROM EntityOfLists e WHERE e.id = 3)\n"
									+ "ORDER BY 1 DESC"
									+ " LIMIT 1",
							Integer.class
					).list();
					assertThat( list.size(), is( 1 ) );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21525")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	public void testUnionAllOrderByEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					session.persist( new EntityOfComposites( 1, new Component( 2, 2L, 2, "second", null ) ) );
					session.persist( new EntityOfComposites( 2, new Component( 1, 1L, 1, "first", null ) ) );
				}
		);
		final String union = "(select e from EntityOfComposites e union all select e from EntityOfComposites e)";
		scope.inSession(
				session -> {
					assertThat(
							session.createQuery( union + " order by component", EntityOfComposites.class )
									.list().stream().map( EntityOfComposites::getId ).toList(),
							is( List.of( 2, 2, 1, 1 ) )
					);
					assertThat(
							session.createQuery( union + " order by component desc, id", EntityOfComposites.class )
									.list().stream().map( EntityOfComposites::getId ).toList(),
							is( List.of( 1, 1, 2, 2 ) )
					);
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	public void testUnionAllOrderByAttribute(SessionFactoryScope scope) {
		scope.inSession(
				session -> {
					List<EntityOfLists> list = session.createQuery(
							"(SELECT e FROM EntityOfLists e WHERE e.id = 1\n"
									+ "UNION ALL\n"
									+ "SELECT e FROM EntityOfLists e WHERE e.id = 2)\n"
									+ "ORDER BY name DESC"
									+ " LIMIT 1",
							EntityOfLists.class
					).list();
					assertThat( list.size(), is( 1 ) );
				}
		);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"(select e.id from EntityOfLists e) order by 1 desc | 3,2,1",
			"(select e.id as x from EntityOfLists e) order by x desc | 3,2,1",
			"((select e.id from EntityOfLists e)) order by 1 desc limit 2 | 3,2",
			"(select e.id, e.name from EntityOfLists e) order by 2 | 1,2,3",
			"(select e.id from EntityOfLists e order by e.id desc) order by 1 | 1,2,3",
			"(select e.id from EntityOfLists e order by e.id desc) limit 1 | 3",
			"(select e.id from EntityOfLists e order by e.id limit 2) order by 1 desc | 2,1",
			"(select e.id from EntityOfLists e order by e.id desc limit 2) offset 1 | 2",
			"(select e.id from EntityOfLists e order by e.id desc limit 2) limit 3 | 3,2",
			"(select e.id from EntityOfLists e order by e.id offset 1) order by 1 desc limit 1 | 3",
			"((select e.id from EntityOfLists e order by e.id limit 2) order by 1 desc) limit 1 | 2",
			"(select e.id, s.id from EntityOfLists e join EntityWithManyToOneSelfReference s on s.id = e.id"
					+ " order by e.id limit 2) order by 1 desc | 2,1",
			"((select e.id from EntityOfLists e union all select s.id from EntityWithManyToOneSelfReference s)"
					+ " order by 1 desc limit 2) order by 1 | 2,3",
			"((select e.id from EntityOfLists e union all select s.id from EntityWithManyToOneSelfReference s)"
					+ " order by 1 desc limit 3) offset 1 | 2,2",
			"(((select e.id from EntityOfLists e order by e.id limit 2) order by 1 desc limit 1)"
					+ " union all select e.id from EntityOfLists e where e.id = 3) order by 1 | 2,3",
			"(select e.id from EntityOfLists e order by e.id offset 2147483647) offset 1 | "
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testClausesOfParenthesizedQuery(String hql, String expectedIds, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var ids = session.createSelectionQuery( hql, Object.class ).getResultList().stream()
					.map( result -> String.valueOf( result instanceof Object[] row ? row[0] : result ) )
					.toList();
			Assertions.assertEquals( expectedIds == null ? List.of() : List.of( expectedIds.split( "," ) ), ids );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testParameterLimitOfParenthesizedQuery(SessionFactoryScope scope) {
		scope.inSession( session -> Assertions.assertEquals(
				List.of( 3, 2 ),
				session.createSelectionQuery(
								"(select e.id from EntityOfLists e order by e.id desc limit :limit) limit 3",
								Integer.class
						)
						.setParameter( "limit", 2 )
						.getResultList()
		) );
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"(select e.id from EntityOfLists e order by e.name desc limit :limit) limit 1 | 3 | 3",
			"((select e.id from EntityOfLists e order by e.name desc limit :limit) limit 2) offset 1 | 2 | 2",
			"(select e.id from EntityOfLists e order by upper(e.name) desc limit :limit) offset 1 | 2 | 2,1",
			"select ((select s.id from EntityOfLists s order by s.name desc limit :limit) limit 1)"
					+ " from EntityOfLists e where e.id = 1 | 3 | 3"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSubqueryInSelect.class)
	public void testInheritedOrdering(
			String hql,
			String expectedWithTwo,
			String expectedWithThree,
			SessionFactoryScope scope
	) {
		scope.inSession( session -> {
			final var query = session.createSelectionQuery( hql, Integer.class );
			Assertions.assertEquals(
					List.of( expectedWithTwo.split( "," ) ),
					query.setParameter( "limit", 2 ).getResultList().stream().map( String::valueOf ).toList()
			);
			Assertions.assertEquals(
					List.of( expectedWithThree.split( "," ) ),
					query.setParameter( "limit", 3 ).getResultList().stream().map( String::valueOf ).toList()
			);
		} );
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"((select e.id from EntityOfLists e union all select s.id from EntityWithManyToOneSelfReference s)"
					+ " order by 1 desc limit :limit) offset 1 | 2,2,1",
			"((select e.id, e.name from EntityOfLists e"
					+ " union all select s.id, s.name from EntityWithManyToOneSelfReference s)"
					+ " order by 2 desc, 1 desc limit :limit) offset 1 | 2,2,1",
			"(((select e.id from EntityOfLists e union all select s.id from EntityWithManyToOneSelfReference s)"
					+ " order by 1 desc limit :limit) offset 1) limit 2 | 2,2",
			"((select e.id from EntityOfLists e order by e.name desc limit :limit) order by 1 limit :limit) offset 1 | 2,3",
			"((select e.id as x from EntityOfLists e order by e.name desc limit :limit) order by x limit :limit)"
					+ " offset 1 | 2,3"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testInheritedOrderingOfSelectItems(String hql, String expectedIds, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var ids = session.createSelectionQuery( hql, Object.class )
					.setParameter( "limit", 4 )
					.getResultList().stream()
					.map( result -> String.valueOf( result instanceof Object[] row ? row[0] : result ) )
					.toList();
			Assertions.assertEquals( List.of( expectedIds.split( "," ) ), ids );
		} );
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"(select e from EntityOfLists e order by e.id limit 2) order by id desc | 2,1",
			"(select e from EntityOfLists e order by e.id limit 2) order by name desc | 2,1",
			"(select e from EntityOfLists e where e.id < 3 union all select e from EntityOfLists e where e.id = 3)"
					+ " order by id desc | 3,2,1",
			"((select e from EntityOfLists e where e.id < 3 union all select e from EntityOfLists e where e.id = 3)"
					+ " order by name desc limit :limit) offset 1 | 2,1",
			"((select e from EntityOfLists e where e.id < 3 union all select e from EntityOfLists e where e.id = 3)"
					+ " order by 1 desc limit :limit) offset 1 | 2,1",
			"((select e from EntityOfLists e where e.id < 3 union all select e from EntityOfLists e where e.id = 3)"
					+ " order by name limit :limit) order by id desc | 3,2,1",
			"((select e from EntityOfLists e where e.id < 3 union all select e from EntityOfLists e where e.id = 3)"
					+ " order by 1 limit :limit) order by name desc | 3,2,1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testOrderingOfParenthesizedEntityQuery(String hql, String expectedIds, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var query = session.createSelectionQuery( hql, EntityOfLists.class );
			if ( hql.contains( ":limit" ) ) {
				query.setParameter( "limit", 4 );
			}
			Assertions.assertEquals(
					List.of( expectedIds.split( "," ) ),
					query.getResultList().stream().map( entity -> String.valueOf( entity.getId() ) ).toList()
			);
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"(select e.id from EntityOfLists e order by e.id limit 2) offset 1",
			"((select e.id from EntityOfLists e order by e.id limit 2) offset 1)",
			"(select e.id from EntityOfLists e order by e.id limit :limit) offset 1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testQueryOptionsLimitOfParenthesizedQuery(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var query = session.createSelectionQuery( hql, Integer.class );
			if ( hql.contains( ":limit" ) ) {
				query.setParameter( "limit", 2 );
			}
			// replaces the 'offset', but not the 'limit' of the parenthesized query
			Assertions.assertEquals( List.of( 1, 2 ), query.setMaxResults( 3 ).getResultList() );
			Assertions.assertEquals( List.of( 2 ), query.setFirstResult( 1 ).getResultList() );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"((select e.id from EntityOfLists e order by e.id limit :limit) offset 1) limit 1",
			"((select e.id from EntityOfLists e order by e.id limit 3) offset 1) limit 1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testQueryOptionsLimitOfNestedParenthesizedQuery(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var query = session.createSelectionQuery( hql, Integer.class );
			if ( hql.contains( ":limit" ) ) {
				query.setParameter( "limit", 3 );
			}
			Assertions.assertEquals( List.of( 2 ), query.getResultList() );
			Assertions.assertEquals( List.of( 2, 3 ), query.setMaxResults( 2 ).getResultList() );
			Assertions.assertEquals( List.of( 3 ), query.setFirstResult( 1 ).getResultList() );
			query.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true );
			Assertions.assertEquals( List.of( 3 ), query.getResultList() );
			Assertions.assertEquals( List.of( 2, 3 ), query.setFirstResult( 0 ).getResultList() );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"(select e.id from EntityOfLists e order by e.name desc limit :limit) offset 1",
			"((select e.id from EntityOfLists e order by e.name desc limit :limit) offset 1) limit 1",
			"((select e.id from EntityOfLists e union all select s.id from EntityWithManyToOneSelfReference s)"
					+ " order by 1 desc limit :limit) offset 1",
			"(select e.id from EntityOfLists e where e.id = 3"
					+ " union all ((select e.id from EntityOfLists e order by e.name limit :limit) offset 1)) order by 1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testRenderedParenthesizedQuery(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var query = session.createSelectionQuery( hql, Integer.class ).setParameter( "limit", 2 );
			final String rendered = query.unwrap( SqmStatementAccess.class ).getSqmStatement().toHqlString();
			Assertions.assertEquals(
					query.getResultList(),
					session.createSelectionQuery( rendered, Integer.class ).setParameter( "limit", 2 ).getResultList()
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	public void testLimitedParenthesizedOperand(SessionFactoryScope scope) {
		scope.inSession( session -> Assertions.assertEquals(
				List.of( 1, 3 ),
				session.createSelectionQuery(
								"((select e.id from EntityOfLists e order by e.id limit :limit) limit 1)"
										+ " union all select e.id from EntityOfLists e where e.id = 3",
								Integer.class
						)
						.setParameter( "limit", 2 )
						.getResultList().stream().sorted().toList()
		) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select e.id from EntityOfLists e where e.id in ((select e.id from EntityOfLists e) order by 1 desc limit 2)",
			"select e.id from EntityOfLists e where e.id in ((select e.id as x from EntityOfLists e) order by x limit 2)"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	public void testOrderByOfParenthesizedSubquery(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> session.createSelectionQuery( hql, Integer.class ) );
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"select e.id from EntityOfLists e order by 2 | order by",
			"select e.id from EntityOfLists e group by 2 | group by"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	public void testPositionOutOfRange(String hql, String clause, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var exception = Assertions.assertThrows(
					SemanticException.class,
					() -> session.createSelectionQuery( hql, Integer.class )
			);
			assertThat( exception.getMessage(), containsString( "used in '" + clause + "' does not match" ) );
		} );
	}
}
