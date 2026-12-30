package org.hibernate.orm.test.columntransformer;

import java.util.List;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.hibernate.Hibernate;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.MySQLDialect;

import org.hibernate.community.dialect.TiDBDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.util.Arrays.asList;
import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.number.IsCloseTo.closeTo;
import static org.junit.Assert.assertThat;

/**
 * @author Emmanuel Bernard
 */
@DomainModel( annotatedClasses = Staff.class )
@SessionFactory
@SkipForDialect(dialectClass = MySQLDialect.class, reason = "MySQL doesn't support casting to a VARCHAR(255)")
@SkipForDialect(dialectClass = TiDBDialect.class, reason = "TiDB doesn't support casting to a VARCHAR(255)")
@SkipForDialect(dialectClass = SpannerDialect.class, reason = "Spanner doesn't support casting to a VARCHAR(255)")
@RequiresDialectFeature(feature = DialectFeatureChecks.NotGaussDBMMode.class, comment = "GaussDB M mode (MySQL-compatible) doesn't support casting to a VARCHAR(255), same as MySQLDialect; the Staff entity hardcodes `cast(kooky as VARCHAR(255))`. A mode (PG kernel) supports it.")
public class ColumnTransformerTest {
	public static final double ERROR = 0.01d;

	@BeforeEach
	public void createData(SessionFactoryScope scope) {
		// acts as creation validation
		scope.inTransaction(
				session -> {
					session.persist(
							new Staff( 1, 2, 3, 4 )
					);

					session.persist(
							new Staff( 5, 6, 7, 8 )
					);

					final Staff staffWithElements = new Staff( 12 );
					staffWithElements.setIntegers( asList( 1, 2, 3, 4 ) );
					session.persist( staffWithElements );

					final Staff staffWithElements2 = new Staff( 16 );
					staffWithElements2.setIntegers2( asList( 5, 6, 7, 8 ) );
					session.persist( staffWithElements2 );
				}
		);
	}

	@AfterEach
	public void dropData(SessionFactoryScope scope) {
		// acts as deletion validation
		scope.inTransaction(
				session -> {
					final List<Staff> list = session.createQuery( "from Staff", Staff.class ).list();
					list.forEach( session::remove );
				}
		);
	}

	@Test
	public void testBasicOperations(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final Staff first = session.get( Staff.class, 4 );
					assertThat( first, notNullValue() );
					validateModelValue( first, 1, 2, 3, 4 );

					final Staff second = session.get( Staff.class, 8 );
					assertThat( second, notNullValue() );
					validateModelValue( second, 5, 6, 7, 8 );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21503")
	void containsTransformedElement(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var integers = session.find( Staff.class, 12 ).getIntegers();
			assertThat( Hibernate.contains( integers, 1 ), is( true ) );
			assertThat( Hibernate.contains( integers, 1 - 20 ), is( false ) );
			assertThat( Hibernate.isInitialized( integers ), is( false ) );
		} );
	}

	@Test
	public void testCollectionTransformations(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final Staff staffWithElements = session
							.createQuery( "select s from Staff s join fetch s.integers where s.id = :id", Staff.class )
							.setParameter( "id", 12 )
							.uniqueResult();
					assertThat( staffWithElements.getIntegers(), containsInAnyOrder( 1, 2, 3, 4 ) );

					final Staff staffWithElements2 = session
							.createQuery( "select s from Staff s join fetch s.integers2 where s.id = :id", Staff.class )
							.setParameter( "id", 16 )
							.uniqueResult();
					assertThat( staffWithElements2.getIntegers2(), containsInAnyOrder( 5, 6, 7, 8 ) );
				}
		);
	}

	private void validateModelValue(Staff staff, double sizeInInches, double radius, double diameter, int id) {
		assertThat( staff.getSizeInInches(), closeTo( sizeInInches, ERROR ) );
		assertThat( staff.getRadiusS(), closeTo( radius, ERROR ) );
		assertThat( staff.getDiameter(), closeTo( diameter, ERROR ) );
		assertThat( staff.getId(), is( id ) );
	}

	@Test
	public void testStoredValues(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final String sqlString =
							// represents how each is mapped in the mappings - see their @ColumnTransformer#read
							"select size_in_cm / 2.54E0"
							+ ", radiusS / 2.54E0"
							+ ", diamet / 2.54E0"
							+ " from t_staff"
							+ " where t_staff.id = 4";

					final Object result = session
							.createNativeQuery( sqlString )
							.getSingleResult();
					assertThat( result, notNullValue() );
					assertThat( result, instanceOf( Object[].class ) );

					final Object[] values = (Object[]) result;
					assertThat( values.length, is( 3 ) );

					assertThat( ( (Number) values[0] ).doubleValue(), closeTo( 1, 0.01d ) );
					assertThat( ( (Number) values[1] ).doubleValue(), closeTo( 2, 0.01d ) );
					assertThat( ( (Number) values[2] ).doubleValue(), closeTo( 3, 0.01d ) );
				}
		);

		scope.inTransaction(
				session -> {
					final String sqlString =
							// represents how each is mapped in the mappings - see their @ColumnTransformer#read
							"select i.integer_val"
							+ " from t_staff s join integers i on s.id = i.Staff_id"
							+ " where s.id = 12";

					final List<?> results = session
							.createNativeQuery( sqlString )
							.getResultList();

					if (scope.getSessionFactory().getJdbcServices().getDialect() instanceof SpannerPostgreSQLDialect ) {
						assertThat( results, containsInAnyOrder( 1L - 20, 2L - 20, 3L - 20, 4L - 20 ) );
					}
					else {
						assertThat( results, contains( 1 - 20, 2 - 20, 3 - 20, 4 - 20 ) );
					}
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21501")
	void hqlMutationQueries(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"insert into Staff (id, sizeInInches, radiusS, diameter) values (20, :size, 2.0, 4.0)"
			).setParameter( "size", 5.0 ).executeUpdate(), is( 1 ) );
			assertThat( session.createMutationQuery(
					"update Staff set sizeInInches = sizeInInches + 1.0 where id = 20"
			).executeUpdate(), is( 1 ) );
			assertThat( session.createMutationQuery(
					"insert into Staff (id, sizeInInches, radiusS, diameter) "
					+ "select 21, sizeInInches + 1.0, radiusS, diameter from Staff where id = 20"
			).executeUpdate(), is( 1 ) );
		} );
		scope.inTransaction( session -> {
			validateModelValue( session.find( Staff.class, 20 ), 6, 2, 4, 20 );
			validateModelValue( session.find( Staff.class, 21 ), 7, 2, 4, 21 );
			assertThat( session.createNativeQuery(
					"select size_in_cm from t_staff where id = 21",
					Double.class
			).getSingleResult(), closeTo( 7 * 2.54, ERROR ) );
		} );
	}

	@Test
	public void testHqlProjection(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					Double sizeInInchesViaHql = session
							.createQuery( Double.class, "select s.sizeInInches from Staff s where s.id = :id" )
							.setParameter( "id", 4 )
							.uniqueResult();
					assertThat( sizeInInchesViaHql, notNullValue() );
					assertThat( sizeInInchesViaHql, closeTo( 1,0.01d ) );
				}
		);
	}

	@Test
	public void testHqlPredicateUse(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final Staff staff = session
							.createQuery( "from Staff s where s.sizeInInches between ?1 and ?2", Staff.class )
							.setParameter( 1, 5 - 0.01d )
							.setParameter( 2, 5 + 0.01d )
							.uniqueResult();

					validateModelValue( staff, 5, 6, 7, 8 );
				}
		);
	}

	@Test
	public void testCriteriaPredicateUse(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final CriteriaBuilder criteriaBuilder = session.getCriteriaBuilder();
					final CriteriaQuery<Staff> criteria = criteriaBuilder.createQuery( Staff.class );
					final Root<Staff> root = criteria.from( Staff.class );
					criteria.where(
							criteriaBuilder.between(
									root.get( "sizeInInches" ),
									1 - 0.01d,
									1 + 0.01d
							)
					);

					final Staff staff = session.createQuery( criteria ).uniqueResult();
					validateModelValue( staff, 1, 2, 3, 4 );
				}
		);
	}
}
