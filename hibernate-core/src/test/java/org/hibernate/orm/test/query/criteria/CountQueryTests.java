package org.hibernate.orm.test.query.criteria;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.Imported;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SybaseDialect;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaCteCriteria;
import org.hibernate.query.criteria.JpaParameterExpression;
import org.hibernate.query.criteria.JpaRoot;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;

import org.hibernate.testing.orm.domain.StandardDomainModel;
import org.hibernate.testing.orm.domain.contacts.Address;
import org.hibernate.testing.orm.domain.contacts.Contact;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.Root;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * @author Christian Beikov
 */
@DomainModel(
		standardModels = StandardDomainModel.CONTACTS,
		annotatedClasses = {
				CountQueryTests.LogSupport.class,
				CountQueryTests.Contract.class,
				CountQueryTests.SimpleDto.class,
				CountQueryTests.BaseAttribs.class,
				CountQueryTests.IdBased.class,
				CountQueryTests.ParentEntity.class,
				CountQueryTests.SpecialParentEntity.class,
				CountQueryTests.ChildEntity.class,
		}
)
@SessionFactory
public class CountQueryTests {

	@Test
	@JiraKey( "HHH-17967" )
	public void testForHHH17967(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					JpaCriteriaQuery<Contract> cq = cb.createQuery( Contract.class );
					Root<Contract> root = cq.from( Contract.class );
					cq.select( root );
					TypedQuery<Long> countQuery = session.createQuery( cq.createCountQuery() );
					try {
						// Leads to NPE on pre-6.5 versions
						countQuery.getSingleResult();
					}
					catch (Exception e) {
						fail( e );
					}
					TypedQuery<Boolean> existsQuery = session.createQuery( cq.createExistsQuery() );
					try {
						existsQuery.getSingleResult();
					}
					catch (Exception e) {
						fail( e );
					}
				}
		);
	}

	@Test
	@JiraKey( "HHH-18850" )
	public void testForHHH18850(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					JpaCriteriaQuery<Contract> cq = cb.createQuery( Contract.class );
					cq.distinct( true );
					Root<Contract> root = cq.from( Contract.class );
					cq.select( root );
					cq.orderBy( cb.asc( root.get( "customerName" ) ) );
					TypedQuery<Long> countQuery = session.createQuery( cq.createCountQuery() );
					try {
						// Leads to NPE on pre-6.5 versions
						countQuery.getSingleResult();
					}
					catch (Exception e) {
						fail( e );
					}
					TypedQuery<Boolean> existsQuery = session.createQuery( cq.createExistsQuery() );
					try {
						existsQuery.getSingleResult();
					}
					catch (Exception e) {
						fail( e );
					}
				}
		);

		scope.inTransaction(
				session -> {
					HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					JpaCriteriaQuery<Contract> cq = cb.createQuery( Contract.class );
					cq.distinct( false );
					Root<Contract> root = cq.from( Contract.class );
					cq.select( root );
					cq.orderBy( cb.desc( root.get( "customerName" ) ) );
					TypedQuery<Long> countQuery = session.createQuery( cq.createCountQuery() );
					try {
						// Leads to NPE on pre-6.5 versions
						countQuery.getSingleResult();
					}
					catch (Exception e) {
						fail( e );
					}
					TypedQuery<Boolean> existsQuery = session.createQuery( cq.createExistsQuery() );
					try {
						existsQuery.getSingleResult();
					}
					catch (Exception e) {
						fail( e );
					}
				}
		);
	}

	@Test
	@JiraKey("HHH-17410")
	public void testBasic(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					verifyCount( session, cb.createQuery(
							"select e.id, e.name from Contact e where e.gender is null",
							Tuple.class
					) );
					verifyCount( session, cb.createQuery(
							"select e.id as id, e.name as name from Contact e where e.gender = FEMALE",
							Tuple.class
					) );
				}
		);
	}

	@Test
	@JiraKey("HHH-17410")
	public void testFetches(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					verifyCount( session, cb.createQuery(
							"select e from Contact e join fetch e.alternativeContact",
							Contact.class
					) );
					verifyCount( session, cb.createQuery(
							"select e from Contact e left join fetch e.addresses",
							Contact.class
					) );
				}
		);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select c from Contact c join fetch c.alternativeContact a join fetch a.alternativeContact",
			"select distinct c from Contact c join fetch c.alternativeContact a join fetch a.alternativeContact"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-19172")
	void nestedToOneFetchCount(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var criteria = session.getCriteriaBuilder().createQuery( hql, Contact.class );
			assertEquals( 4, session.createQuery( criteria ).getResultList().size() );
			assertEquals( 4L, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
		} );
	}

	@Test
	@JiraKey("HHH-17410")
	public void testConstructor(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					verifyCount( session, cb.createQuery(
							"select new " + Contact.class.getName() + "(e.id, e.name, e.gender, e.birthDay) from Contact e",
							Tuple.class
					) );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRecursiveCtes.class)
	@JiraKey("HHH-17410")
	public void testCte(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					verifyCount( session, cb.createQuery(
							"with alternativeContacts as (" +
									"select c.alternativeContact alt from Contact c where c.id = 1 " +
									"union all " +
									"select c.alt.alternativeContact alt from alternativeContacts c where c.alt.alternativeContact.id <> 1" +
									")" +
									"select ac from alternativeContacts c join c.alt ac order by ac.id",
							Tuple.class
					) );
				}
		);
	}

	@Test
	@JiraKey("HHH-17410")
	public void testValues(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					final JpaCriteriaQuery<Tuple> cq = cb.createTupleQuery();
					final JpaRoot<Contact> root = cq.from( Contact.class );
					cq.multiselect(
							root.get( "id" ),
							root.get( "name" )
					);
					cq.where(
							root.get( "gender" ).equalTo( Contact.Gender.FEMALE )
					);
					verifyCount( session, cq );
				}
		);
	}

	@Test
	@JiraKey("HHH-17410")
	public void testParameters(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					//tag::criteria-extensions-count-query-example[]
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					final JpaCriteriaQuery<Tuple> cq = cb.createTupleQuery();
					final JpaRoot<Contact> root = cq.from( Contact.class );
					final JpaParameterExpression<Contact.Gender> parameter = cb.parameter( Contact.Gender.class );

					cq.multiselect( root.get( "id" ), root.get( "name" ) );
					cq.where( root.get( "gender" ).equalTo( parameter ) );
					final Long count = session.createQuery( cq.createCountQuery() )
							.setParameter( parameter, Contact.Gender.FEMALE )
							.getSingleResult();
					//end::criteria-extensions-count-query-example[]

					final List<Tuple> resultList = session.createQuery( cq )
							.setParameter( parameter, Contact.Gender.FEMALE )
							.getResultList();
					assertEquals( resultList.size(), count.intValue() );
				}
		);
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-18121" )
	public void testDistinctDynamicInstantiation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
			final JpaCriteriaQuery<Tuple> cq = cb.createQuery( Tuple.class );
			final JpaRoot<Contact> root = cq.from( Contact.class );
			cq.multiselect(
					root.get( "name" ).get( "last" ),
					cb.construct(
							SimpleDto.class,
							root.get( "name" ).get( "last" )
					)
			).distinct( true );
			final Long count = session.createQuery( cq.createCountQuery() ).getSingleResult();
			final Boolean exists = session.createQuery( cq.createExistsQuery() ).getSingleResult();
			final List<Tuple> resultList = session.createQuery( cq ).getResultList();
			assertEquals( 1L, count );
			assertTrue( exists );
			assertEquals( resultList.size(), count.intValue() );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-18121" )
	public void testUnionQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

			final JpaCriteriaQuery<String> cq1 = cb.createQuery( String.class );
			final JpaRoot<Contact> root1 = cq1.from( Contact.class );
			cq1.multiselect( root1.get( "name" ).get( "first" ) ).where( cb.equal( root1.get( "id" ), 1 ) );

			final JpaCriteriaQuery<String> cq2 = cb.createQuery( String.class );
			final JpaRoot<Contact> root2 = cq2.from( Contact.class );
			cq2.select( root2.get( "name" ).get( "first" ) ).where( cb.equal( root2.get( "id" ), 2 ) );

			final JpaCriteriaQuery<String> union = cb.union( cq1, cq2 );
			if ( !(scope.getSessionFactory().getJdbcServices().getDialect() instanceof SybaseDialect) ) {
				final Boolean exists = session.createQuery( union.createExistsQuery() ).getSingleResult();
				assertTrue( exists );
			}
			final Long count = session.createQuery( union.createCountQuery() ).getSingleResult();
			final List<String> resultList = session.createQuery( union ).getResultList();
			assertEquals( 2L, count );
			assertEquals( resultList.size(), count.intValue() );
		} );
	}

	@Test
	@JiraKey("HHH-20550")
	public void testCteQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();

			final JpaCriteriaQuery<Integer> cteQuery = cb.createQuery( Integer.class );
			final JpaRoot<Contact> cteRoot = cteQuery.from( Contact.class );
			cteQuery.select( cteRoot.<Integer>get( "id" ).alias( "id" ) )
					.where( cb.equal( cteRoot.get( "name" ).get( "last" ), "Doe" ) );

			final JpaCriteriaQuery<String> cq = cb.createQuery( String.class );
			final JpaRoot<Contact> root = cq.from( Contact.class );
			final JpaCteCriteria<Integer> cteContactIds = cq.with( "cte_contact_ids", cteQuery );
			cq.select( root.get( "name" ).get( "first" ) )
					.where( root.get( "id" ).in( cq.from( cteContactIds ).get( "id" ) ) );
			cq.distinct( true );

			final Boolean exists = session.createQuery( cq.createExistsQuery() ).getSingleResult();
			final Long count = session.createQuery( cq.createCountQuery() ).getSingleResult();
			final List<String> resultList = session.createQuery( cq ).getResultList();
			assertTrue( exists );
			assertEquals( 8L, count );
			assertEquals( resultList.size(), count.intValue() );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.id from ChildEntity c order by 1",
			"select c.id as childId from ChildEntity c order by childId",
			"select c.id from ChildEntity c order by c.parent",
			"select c.id from ChildEntity c order by c.parent.id",
			"select c.addresses from Contact c",
			"select c.id, c.addresses from Contact c",
			"select elements(c.addresses) from Contact c",
			"select keys(p.parentsByChild) from ParentEntity p",
			"select max(c.id) as maximum from ChildEntity c order by maximum",
			"select max(c.id) from ChildEntity c order by 1"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-19065" )
	void selectionAndOrderingCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery( hql, Object[].class );
			final int size = query.getResultList().size();
			assertEquals( size, query.getResultCount() );
			final var criteria = session.getCriteriaBuilder().createQuery( hql, Object[].class );
			assertEquals( size, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
			assertEquals( size, query.getResultList().size() );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-18357" )
	public void testJoinedEntityPath(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
			verifyCount( session, cb.createQuery(
					"select c.id, c.parent from ChildEntity c",
					Tuple.class
			) );
			verifyCount( session, cb.createQuery(
					"select distinct c.id, c.parent from ChildEntity c",
					Tuple.class
			) );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select max(c.id) from Contact c",
			"select max(c.id) from Contact c where c.id < 0",
			"select count(*) from Contact c where c.id < 0",
			"select coalesce(max(c.id), 0) + 1 from Contact c",
			"select new list(max(c.id), count(*)) from Contact c"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21382" )
	void aggregateResultCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	@Test
	@SkipForDialect(
			dialectClass = MySQLDialect.class,
			reason = "MySQL rejects aggregate functions used only in ORDER BY"
	)
	@SkipForDialect(
			dialectClass = SpannerDialect.class,
			reason = "Spanner rejects aggregate functions used only in ORDER BY"
	)
	@SkipForDialect(
			dialectClass = DB2Dialect.class,
			matchSubTypes = true,
			reason = "DB2 rejects aggregate functions used only in ORDER BY"
	)
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21382" )
	void aggregateUsedOnlyInOrderByCounts(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount(
				session,
				"select 1 from Contact c order by max(c.id)"
		) );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsSubqueryInSelect.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21382" )
	void scalarSubqueryDoesNotAggregateOuterQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount(
				session,
				"select (select max(other.id) from Contact other) from Contact c"
		) );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select max(c.id) over () from Contact c",
			"select max(c.id) over () from Contact c where c.id < 0",
			"select sum(sum(c.id)) over () from Contact c",
			"select row_number() over (order by max(c.id)) from Contact c"
	} )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsWindowFunctions.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21382" )
	void windowResultCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	private static void assertResultCount(SessionImplementor session, String hql) {
		final var query = session.createSelectionQuery( hql, Object[].class );
		final int size = query.getResultList().size();
		assertEquals( size, query.getResultCount() );
		final var criteria = session.getCriteriaBuilder().createQuery( hql, Object[].class );
		assertEquals( size, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
		assertEquals( size, session.createQuery( criteria ).getResultList().size() );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.parent from ChildEntity c",
			"select treat(c.parent as SpecialParentEntity) from ChildEntity c",
			"select c.parent.description from ChildEntity c",
			"select upper(c.parent.description) from ChildEntity c",
			"select coalesce(c.parent.description, 'missing') from ChildEntity c",
			"select new list(c.id, c.parent.description) from ChildEntity c",
			"select new list(c.parent, c.id) from ChildEntity c",
			"select c.id, c.parent.id from ChildEntity c",
			"select c.id, p.description from ChildEntity c left join c.parent p",
			"select c.id from ChildEntity c order by c.parent.description",
			"select c.id from Contact c order by c.alternativeContact.alternativeContact",
			"select c.parent.description from ChildEntity c left join c.parent p",
			"select c.alternativeContact.alternativeContact from Contact c",
			"select c, c.alternativeContact.id from Contact c left join fetch c.addresses",
			"select p.children from ParentEntity p",
			"select c.parent.children from ChildEntity c",
			"select c.alternativeContact.addresses from Contact c"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-19065" )
	void implicitJoinCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-19065" )
	void collectionSelectionCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var criteria = builder.createQuery( Object.class );
			final var parent = criteria.from( ParentEntity.class );
			criteria.select( parent.get( "children" ) );
			final long size = session.createQuery( criteria ).getResultList().size();
			assertEquals( size, session.createQuery( criteria ).getResultCount() );
			assertEquals( size, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c from ParentEntity p join p.children c",
			"select distinct c from ParentEntity p join p.children c",
			"select c from ParentEntity p left join p.children c on c.id < 0",
			"select distinct key(m) from ParentEntity p left join p.parentsByChild m",
			"select element(p.children) from ParentEntity p",
			"select element(p.children).parent from ParentEntity p",
			"select element(p.children), element(p.children) from ParentEntity p",
			"select element(p.children) from ParentEntity p where element(p.children).id = 1",
			"select element(p.children).parent from ParentEntity p where element(p.children).id = 1",
			"select element(p.children).parent from ParentEntity p where element(p.children).id < 0",
			"select element(p.children) from ParentEntity p join p.children c",
			"select element(p.children).parent from ParentEntity p join p.children c",
			"select key(p.parentsByChild) from ParentEntity p",
			"select key(p.parentsByChild).parent from ParentEntity p",
			"select c.parent from ParentEntity p join p.children c",
			"select key(m) from ParentEntity p join p.parentsByChild m",
			"select value(m) from ParentEntity p join p.parentsByChild m",
			"select key(m).parent from ParentEntity p join p.parentsByChild m"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-19065" )
	void collectionPartCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertResultCount( session, hql );
			assertExists( session, hql );
			final var criteria = session.getCriteriaBuilder().createQuery( hql, Object[].class );
			// The count query of each part of a collection can be rendered
			assertTrue( ( (SqmSelectStatement<?>) criteria.createCountQuery() ).toHqlString().startsWith( "select count(*)" ) );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.id from ChildEntity c group by c.id order by max(c.parent.description)",
			"select max(c.id) from ChildEntity c group by c.id order by max(c.parent.description)",
			"select c.parent.id from ChildEntity c group by c.parent.id order by max(c.parent.description)"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21390" )
	void groupedOrderingCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	@Test
	@SkipForDialect(
			dialectClass = SpannerDialect.class,
			reason = "Spanner rejects ORDER BY of an aggregate function after SELECT DISTINCT"
	)
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21390" )
	void distinctGroupedOrderingCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount(
				session,
				"select distinct c.id, max(c.parent.description) from ChildEntity c group by c.id order by max(c.parent.description)"
		) );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.id from ChildEntity c fetch first 1 row only",
			"select c.id from ChildEntity c order by c.id offset 1 rows fetch first 2 rows only",
			"select c.id from ChildEntity c order by c.id offset 10 rows",
			"select max(c.id) from ChildEntity c fetch first 1 row only",
			"select count(*) from ChildEntity c offset 1 rows",
			"select distinct c.parent.id from ChildEntity c order by c.parent.id fetch first 2 rows only",
			"select c.id from ChildEntity c order by 1 fetch first 2 rows only",
			"select c.description as d, c.id from ChildEntity c order by d desc, 2 offset 1 rows",
			"select c.id, c.id from ChildEntity c order by 2 fetch first 2 rows only",
			"select c.id, c.description, c.id from ChildEntity c order by 3 fetch first 2 rows only"
	} )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21392" )
	void limitedResultCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	@Test
	@SkipForDialect( dialectClass = HSQLDialect.class, reason = "HSQLDB rejects a fetch clause with no rows" )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21392" )
	void emptyLimitResultCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount(
				session,
				"select c.id from ChildEntity c fetch first 0 rows only"
		) );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21392" )
	void queryLimitsArePreservedButExecutionLimitsAreIgnored(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select c.id from ChildEntity c order by c.id fetch first 2 rows only";
			final var query = session.createSelectionQuery( hql, Long.class )
					.setFirstResult( 1 ).setMaxResults( 1 );
			assertEquals( 2L, query.getResultCount() );

			final var builder = session.getCriteriaBuilder();
			final var criteria = builder.createQuery( Long.class );
			final var child = criteria.from( ChildEntity.class );
			criteria.select( child.get( "id" ) );
			criteria.orderBy( builder.asc( child.get( "id" ) ) );
			criteria.offset( 1 ).fetch( 2 );
			assertEquals( 2L, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
			assertEquals( 2, session.createQuery( criteria ).getResultList().size() );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select d.parent from (select c.parent as parent from ChildEntity c) d",
			"select d.parent.id from (select c.parent as parent from ChildEntity c) d",
			"select p from (select c.parent as parent from ChildEntity c) d join d.parent p",
			"select p from (select c.parent as parent from ChildEntity c) d left join d.parent p",
			"select d.parent.description from (select c.parent as parent from ChildEntity c) d",
			"select d.id from (select c.parent as parent, c.id as id from ChildEntity c) d order by d.parent"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21391" )
	void derivedEntityCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsRecursiveCtes.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21391" )
	void cteEntityCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertResultCount(
					session,
					"with parents as (select c.parent as parent from ChildEntity c) select d.parent from parents d"
			);
			assertResultCount(
					session,
					"with parents as (select c.parent as parent, c.id as id from ChildEntity c) "
							+ "select d.id from parents d order by d.parent"
			);
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21391" )
	void entityCountsPreserveLogicalRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "select d.parent from (select c.parent as parent from ChildEntity c) d";
			assertEquals( 3L, session.createSelectionQuery( hql, ParentEntity.class ).getResultCount() );
			assertEquals( 3L, session.createSelectionQuery( hql, Object[].class ).getResultCount() );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.parent from ChildEntity c where c.id = 3",
			"select c.parent.description from ChildEntity c where c.id = 3",
			"select max(c.id) from ChildEntity c where c.id < 0",
			"select count(*) from ChildEntity c where c.id < 0",
			"select coalesce(max(c.id), 0) + 1 from ChildEntity c where c.id < 0",
			"select (select max(other.id) from ChildEntity other) from ChildEntity c where c.id < 0",
			"select c.id from ChildEntity c where c.id = 3 group by c.id order by max(c.parent.description)",
			"select c.id from ChildEntity c group by c.id having count(*) > 1",
			"select d.parent from (select c.parent as parent from ChildEntity c where c.id = 3) d",
			"select d.id from (select c.parent as parent, c.id as id from ChildEntity c where c.id = 3) d order by d.parent"
	} )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsSubqueryInSelect.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21388" )
	void existsPreservesQuerySemantics(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertExists( session, hql ) );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.id from ChildEntity c order by c.id offset 10 rows",
			"select max(c.id) from ChildEntity c where c.id < 0 offset 1 rows",
			"select distinct c.parent.id from ChildEntity c order by c.parent.id offset 3 rows",
			"select distinct c.id from ChildEntity c order by c.id offset 1 rows",
			"select c.id from ChildEntity c group by c.id having count(*) > 1 order by 1 offset 1 rows",
			"select c.description, c.id from ChildEntity c order by 2 offset 1 rows",
			"select c.id, c.id from ChildEntity c order by 2 offset 10 rows"
	} )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21388" )
	void existsPreservesQueryLimits(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertExists( session, hql ) );
	}

	@Test
	@SkipForDialect( dialectClass = HSQLDialect.class, reason = "HSQLDB rejects a fetch clause with no rows" )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21388" )
	void existsPreservesEmptyLimit(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertExists( session, "select c.id from ChildEntity c fetch first 0 rows only" ) );
	}

	@Test
	@SkipForDialect(
			dialectClass = SQLServerDialect.class,
			reason = "SQL Server rejects the emulation of an offset for a distinct query which selects a literal"
	)
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21388" )
	void existsPreservesLimitOfDistinctLiteral(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertExists( session, "select distinct 1 from ChildEntity c offset 1 rows" ) );
	}

	private static void assertExists(SessionImplementor session, String hql) {
		final var criteria = session.getCriteriaBuilder().createQuery( hql, Object[].class );
		final boolean exists = !session.createQuery( criteria ).getResultList().isEmpty();
		assertEquals( exists, session.createQuery( criteria.createExistsQuery() ).getSingleResult() );
		assertEquals( exists, !session.createQuery( criteria ).getResultList().isEmpty() );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c from Contact c join fetch c.addresses",
			"select c from Contact c left join fetch c.addresses",
			"select p from ParentEntity p join fetch p.children",
			"select p from ParentEntity p left join fetch p.children",
			"select distinct p from ParentEntity p join fetch p.children",
			"select c from ChildEntity c join fetch c.parent p join fetch p.children",
			"select c from ChildEntity c left join fetch c.parent p left join fetch p.children",
			"select c from ChildEntity c left join fetch c.parent p join fetch p.children",
			"select p from ParentEntity p left join fetch p.children c left join fetch c.parent",
			"select c, p from ChildEntity c join c.parent p join fetch p.children",
			"select p, p.description from ParentEntity p join fetch p.children",
			"select new list(p, p.description) from ParentEntity p join fetch p.children",
			"select p from ParentEntity p join fetch p.children where p.id = 3",
			"select p from ParentEntity p join fetch p.parentsByChild",
			"select p from ParentEntity p left join fetch p.parentsByChild",
			"select p from ParentEntity p join fetch p.children "
					+ "where exists (select c.id from ChildEntity c where c.parent = p group by c.id)",
			"select p from ParentEntity p join fetch p.children join p.children c order by c.id",
			"select p from ParentEntity p left join fetch p.children left join p.children c order by p.id, c.id",
			"select p from ParentEntity p join fetch p.children join p.children c where c.id > 0",
			"select p, p.description from ParentEntity p join fetch p.children join p.children c where c.id > 0",
			"select new list(p, p.description) from ParentEntity p left join fetch p.children left join p.children c where c.id > 0 or p.id > 0",
			"select p from ParentEntity p left join fetch p.children left join p.children c where c.id > 0 or p.id > 0",
			"select p, c from ParentEntity p left join p.children c left join fetch p.children",
			"select p from ParentEntity p join fetch treat(p as SpecialParentEntity).children",
			"select p from ParentEntity p left join fetch treat(p as SpecialParentEntity).children",
			"select c from ChildEntity c left join fetch treat(c.parent as SpecialParentEntity) p",
			"select c from ChildEntity c join fetch treat(c.parent as SpecialParentEntity) p"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void collectionFetchCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertResultCount( session, hql );
			assertExists( session, hql );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select p from ParentEntity p join p.children c join fetch p.parentsByChild",
			"select p from ParentEntity p join fetch p.parentsByChild join p.children c"
	} )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	void fetchCountsPreserveOrdinaryJoinRows(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( 2, session.createSelectionQuery( hql, ParentEntity.class ).getResultList().size() );
			assertEquals( 2L, session.createSelectionQuery( hql, ParentEntity.class ).getResultCount() );
			final var criteria = session.getCriteriaBuilder().createQuery( hql, ParentEntity.class );
			assertEquals( 2L, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	void treatedCollectionFetchCounts(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// Children 1 and 4 belong to the special parent, which has those two children
			assertFetchCount( session, 2L,
					"select c from ChildEntity c join fetch treat(c.parent as SpecialParentEntity) p join fetch p.children" );
			assertFetchCount( session, 4L,
					"select c from ChildEntity c left join fetch treat(c.parent as SpecialParentEntity) p left join fetch p.children" );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select p, count(*) over () from ParentEntity p left join fetch p.children",
			"select p, row_number() over () from ParentEntity p join fetch p.children",
			"select distinct p, row_number() over () from ParentEntity p left join fetch p.children",
			"select c, count(*) over () from ChildEntity c join fetch c.parent p join fetch p.children"
	} )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsWindowFunctions.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	void windowedCollectionFetchCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertResultCount( session, hql );
			assertExists( session, hql );
		} );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsWindowFunctions.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	void windowedFetchCountsPreserveOrdinaryJoinRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// One result for each of the two entries of the map of the first parent
			final String hql = "select p, count(*) over () from ParentEntity p "
					+ "join p.parentsByChild m left join fetch p.children";
			assertEquals( 2, session.createSelectionQuery( hql, Object[].class ).getResultList().size() );
			assertEquals( 2L, session.createSelectionQuery( hql, Object[].class ).getResultCount() );
			final var criteria = session.getCriteriaBuilder().createQuery( hql, Object[].class );
			assertEquals( 2L, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
			assertTrue( session.createQuery( criteria.createExistsQuery() ).getSingleResult() );
		} );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select c.addresses[0].line1 from Contact c",
			"select c.id from Contact c order by c.addresses[0].line1"
	} )
	void indexedCollectionAccessCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertResultCount( session, hql ) );
	}

	private static void assertFetchCount(SessionImplementor session, long count, String hql) {
		assertEquals( count, session.createSelectionQuery( hql, ChildEntity.class ).getResultList().size() );
		assertEquals( count, session.createSelectionQuery( hql, ChildEntity.class ).getResultCount() );
		final var criteria = session.getCriteriaBuilder().createQuery( hql, ChildEntity.class );
		assertEquals( count, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
		assertTrue( session.createQuery( criteria.createExistsQuery() ).getSingleResult() );
	}

	@ParameterizedTest
	@ValueSource( strings = {
			"select p from ParentEntity p join fetch p.children order by p.id fetch first 1 row only",
			"select p from ParentEntity p left join fetch p.children order by p.id offset 1 rows fetch next 1 row only",
			"select p from ParentEntity p join fetch p.children order by p.id offset 2 rows",
			// the order by clause refers to a separate join of the collection
			"select p from ParentEntity p left join fetch p.children left join p.children c order by p.id, c.id offset 1 rows fetch next 10 rows only",
			"select p from ParentEntity p left join fetch p.children left join p.children c order by c.id, p.id fetch first 2 rows only",
			// the where clause refers to a separate join of the collection
			"select p from ParentEntity p left join fetch p.children left join p.children c where c.id <> 2"
	} )
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void limitedCollectionFetchCounts(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertResultCount( session, hql );
			assertExists( session, hql );
		} );
	}

	@Test
	@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsOffsetInSubquery.class )
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21389" )
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void limitedRestrictedCollectionFetchCount(SessionFactoryScope scope) {
		// Distinct keeps parent_1 once despite its two matching children, and the
		// separate fetch loads the complete collection.
		final String hql =
				"select distinct p from ParentEntity p left join fetch p.children left join p.children c where c.id <> 2"
						+ " order by p.id fetch first 5 rows only";
		scope.inTransaction( session -> {
			assertEquals( 1, session.createSelectionQuery( hql, ParentEntity.class ).getResultCount() );
			final var criteria = session.getCriteriaBuilder().createQuery( hql, ParentEntity.class );
			assertEquals( 1L, session.createQuery( criteria.createCountQuery() ).getSingleResult() );
		} );
	}

	@BeforeEach
	public void prepareTestData(SessionFactoryScope scope) {
		scope.inTransaction( (session) -> {
			final Contact contact = new Contact(
					1,
					new Contact.Name( "John", "Doe" ),
					Contact.Gender.MALE,
					LocalDate.of( 1970, 1, 1 )
			);
			final Contact alternativeContact = new Contact(
					2,
					new Contact.Name( "Jane", "Doe" ),
					Contact.Gender.FEMALE,
					LocalDate.of( 1970, 1, 1 )
			);
			final Contact alternativeContact2 = new Contact(
					3,
					new Contact.Name( "Granny", "Doe" ),
					Contact.Gender.FEMALE,
					LocalDate.of( 1970, 1, 1 )
			);
			alternativeContact.setAlternativeContact( alternativeContact2 );
			contact.setAlternativeContact( alternativeContact );
			contact.setAddresses(
					List.of(
							new Address( "Street 1", 1234 ),
							new Address( "Street 2", 5678 )
					)
			);
			session.persist( alternativeContact2 );
			session.persist( alternativeContact );
			session.persist( contact );
			alternativeContact2.setAlternativeContact( contact );

			final Contact c4 = new Contact(
					4,
					new Contact.Name( "C4", "Doe" ),
					Contact.Gender.OTHER,
					LocalDate.of( 1970, 1, 1 )
			);
			final Contact c5 = new Contact(
					5,
					new Contact.Name( "C5", "Doe" ),
					Contact.Gender.OTHER,
					LocalDate.of( 1970, 1, 1 )
			);
			final Contact c6 = new Contact(
					6,
					new Contact.Name( "C6", "Doe" ),
					Contact.Gender.OTHER,
					LocalDate.of( 1970, 1, 1 )
			);
			final Contact c7 = new Contact(
					7,
					new Contact.Name( "C7", "Doe" ),
					Contact.Gender.OTHER,
					LocalDate.of( 1970, 1, 1 )
			);
			final Contact c8 = new Contact(
					8,
					new Contact.Name( "C8", "Doe" ),
					Contact.Gender.OTHER,
					LocalDate.of( 1970, 1, 1 )
			);
			c4.setAlternativeContact( c5 );
			c5.setAlternativeContact( c6 );
			c7.setAlternativeContact( c8 );

			session.persist( c6 );
			session.persist( c5 );
			session.persist( c4 );
			session.persist( c8 );
			session.persist( c7 );

			final ParentEntity p1 = new SpecialParentEntity( "parent_1", 1L );
			final ParentEntity p2 = new ParentEntity( "parent_2", 2L );
			final ChildEntity c1 = new ChildEntity( "child_1", 1L, p1 );
			final ChildEntity c2 = new ChildEntity( "child_2", 2L, p2 );
			session.persist( p1 );
			session.persist( p2 );
			session.persist( new ParentEntity( "no_children", 3L ) );
			session.persist( c1 );
			session.persist( c2 );
			final var c3 = new ChildEntity( "no_parent", 3L, null );
			session.persist( c3 );
			session.persist( new ChildEntity( "another_child", 4L, p1 ) );
			p1.parentsByChild.put( c1, p2 );
			p1.parentsByChild.put( c3, p1 );
		} );
	}

	private <T> void verifyCount(SessionImplementor session, JpaCriteriaQuery<?> query) {
		final List<?> resultList = session.createQuery( query ).getResultList();
		final Long count = session.createQuery( query.createCountQuery() ).getSingleResult();
		assertEquals( resultList.size(), count.intValue() );
		final Boolean exists = session.createQuery(  query.createExistsQuery() ).getSingleResult();
		assertEquals( !resultList.isEmpty(), exists );
	}

	@AfterEach
	public void dropTestData(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@MappedSuperclass
	public static abstract class LogSupport {
		@Column(name = "SOMESTRING")
		private String s;
	}

	@Entity(name = "Contract")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	public static class Contract extends LogSupport {
		@Id
		@Column(name = "PK")
		@SequenceGenerator(name = "CONTRACT_GENERATOR", sequenceName = "CONTRACT_SEQ", allocationSize = 1)
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "CONTRACT_GENERATOR")
		private Long syntheticId;
		@Column(name = "CUSTOMER_NAME")
		private String customerName;
	}

	@Imported
	public static class SimpleDto {
		private String name;

		public SimpleDto(String name) {
			this.name = name;
		}
	}

	@MappedSuperclass
	static class BaseAttribs {
		private String description;

		public BaseAttribs() {
		}

		public BaseAttribs(String description) {
			this.description = description;
		}
	}

	@MappedSuperclass
	static class IdBased extends BaseAttribs {
		@Id
		private Long id;

		public IdBased() {
		}

		public IdBased(String description, Long id) {
			super( description );
			this.id = id;
		}
	}

	@Entity( name = "ParentEntity" )
	static class ParentEntity extends IdBased {
		@OneToMany( mappedBy = "parent" )
		private List<ChildEntity> children;

		@ManyToMany
		private Map<ChildEntity, ParentEntity> parentsByChild = new HashMap<>();

		public ParentEntity() {
		}

		public ParentEntity(String description, Long id) {
			super( description, id );
		}
	}

	@Entity( name = "SpecialParentEntity" )
	static class SpecialParentEntity extends ParentEntity {
		public SpecialParentEntity() {
		}

		public SpecialParentEntity(String description, Long id) {
			super( description, id );
		}
	}

	@Entity( name = "ChildEntity" )
	static class ChildEntity extends IdBased {
		@ManyToOne
		private ParentEntity parent;

		public ChildEntity() {
		}

		public ChildEntity(String description, Long id, ParentEntity parent) {
			super( description, id );
			this.parent = parent;
		}
	}
}
