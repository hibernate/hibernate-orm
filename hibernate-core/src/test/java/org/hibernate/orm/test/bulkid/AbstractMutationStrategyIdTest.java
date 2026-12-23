package org.hibernate.orm.test.bulkid;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaUpdate;
import jakarta.persistence.criteria.Root;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.testing.jdbc.CollectingStatementObserver;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.locking.ConcurrencyTestSupport.assertLockConflict;
import static org.hibernate.orm.test.locking.ConcurrencyTestSupport.boundedLockWait;
import static org.hibernate.orm.test.locking.ConcurrencyTestSupport.supportsNativeLockWait;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * @author Vlad Mihalcea
 */
@DomainModel(
		annotatedClasses = {
				AbstractMutationStrategyIdTest.Person.class,
				AbstractMutationStrategyIdTest.Doctor.class,
				AbstractMutationStrategyIdTest.Engineer.class,
				AbstractMutationStrategyIdTest.Badge.class,
				AbstractMutationStrategyIdTest.Clinic.class,
				AbstractMutationStrategyIdTest.Shop.class,
				AbstractMutationStrategyIdTest.Stall.class,
				AbstractMutationStrategyIdTest.Vehicle.class,
				AbstractMutationStrategyIdTest.Truck.class,
				AbstractMutationStrategyIdTest.Car.class,
				AbstractMutationStrategyIdTest.Animal.class,
				AbstractMutationStrategyIdTest.Dog.class,
				AbstractMutationStrategyIdTest.Puppy.class,
				AbstractMutationStrategyIdTest.Cat.class
		}
)
@SessionFactory(useCollectingStatementObserver = true)
public abstract class AbstractMutationStrategyIdTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 0; i < entityCount(); i++ ) {
				Doctor doctor = new Doctor();
				doctor.setId( i + 1 );
				doctor.setEmployed( (i % 2) == 0 );
				session.persist( doctor );
			}

			for ( int i = 0; i < entityCount(); i++ ) {
				Engineer engineer = new Engineer();
				engineer.setId( i + 1 + entityCount() );
				engineer.setEmployed( (i % 2) == 0 );
				engineer.setFellow( (i % 2) == 1 );
				session.persist( engineer );
			}

			// the first clinic has no row in the secondary table
			session.persist( new Clinic( 1, "Clinic", null, "111" ) );
			session.persist( new Clinic( 2, "Clinic", "Berlin", "222", "333" ) );

			// the code of each entity is the id of the other one
			session.persist( new Shop( 1, 2, "Paris", "a" ) );
			session.persist( new Shop( 2, 1, "Rome", "b" ) );
			session.persist( new Stall( 1, 2, "a" ) );
			session.persist( new Stall( 2, 1, "b" ) );
			session.persist( new Truck( 1, 2, "a" ) );
			session.persist( new Truck( 2, 1, "b" ) );
			session.persist( new Car( 3 ) );
			// Dog and Cat have independent licence numbers.
			session.persist( new Dog( 1, 2, 10, "a" ) );
			session.persist( new Dog( 2, 1, 20, "b" ) );
			session.persist( new Cat( 3, 3, 20, "c" ) );
			session.persist( new Puppy( 4, 4, 40, "d" ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}


	protected int entityCount() {
		return 10;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	public void testUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			int updateCount = session.createMutationQuery( "update Person set name = :name where employed = :employed" )
					.setParameter( "name", "John Doe" )
					.setParameter( "employed", true )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( entityCount() );
			assertDirectUpdate( observer );

			observer.clear();
			assertThat( session.createMutationQuery( "update Person set name = 'Everyone'" ).executeUpdate() )
					.isEqualTo( 2 * entityCount() );
			assertDirectUpdate( observer );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateWithTreatRestriction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"update Person p set p.name = 'Fellow' where treat(p as Engineer).fellow = true"
			).executeUpdate() ).isEqualTo( entityCount() / 2 );
			assertThat( session.createSelectionQuery(
					"select count(*) from Engineer where fellow = true and name = 'Fellow'",
					Long.class
			).getSingleResult() ).isEqualTo( entityCount() / 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateWithTreatInDisjunction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// The doctor matches only the second branch of the disjunction.
			assertThat( session.createMutationQuery(
					"update Person p set p.name = 'Staff' where treat(p as Engineer).fellow = true or p.id = 1"
			).executeUpdate() ).isEqualTo( entityCount() / 2 + 1 );
			assertThat( session.find( Doctor.class, 1 ).getName() ).isEqualTo( "Staff" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateJoiningTreatedRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"update Vehicle v join treat(v as Truck).drivers d set v.name = 'Delivery' where d = 'a'"
			).executeUpdate() ).isOne();
			assertThat( session.createSelectionQuery(
					"select id from Vehicle where name = 'Delivery'",
					Integer.class
			).getResultList() ).containsExactly( 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateRestrictedByJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// The join alone restricts the update, even though neither SET nor WHERE refers to the clinic.
			assertThat( session.createMutationQuery(
					"update Person p join Clinic c on c.id = p.id set p.name = 'Staff'"
			).executeUpdate() ).isEqualTo( 2 );
			assertThat( session.createSelectionQuery(
					"select id from Person where name = 'Staff' order by id",
					Integer.class
			).getResultList() ).containsExactly( 1, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateWithMultipleMatchingJoinRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// Both phone numbers belong to the same clinic.
			assertThat( session.createMutationQuery(
					"update Clinic c join c.phones p set c.name = 'Hospital' where p in ('222', '333')"
			).executeUpdate() ).isOne();
			assertThat( session.createSelectionQuery(
					"select name from Clinic order by id",
					String.class
			).getResultList() ).containsExactly( "Clinic", "Hospital" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateWithOptionalSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			final var update = session.createMutationQuery( "update Clinic set name = lower(name) where id = :id" );
			for ( int id = 1; id <= 2; id++ ) {
				observer.clear();
				assertThat( update.setParameter( "id", id ).executeUpdate() ).isOne();
				assertDirectUpdate( observer );
			}
			// A restriction on the secondary table still needs the join.
			assertThat( session.createMutationQuery(
					"update Clinic set name = 'Hospital' where name = 'clinic' and city = :city"
			).setParameter( "city", "Berlin" ).executeUpdate() ).isOne();
			assertThat( session.createSelectionQuery(
					"select name from Clinic order by id",
					String.class
			).getResultList() )
					.containsExactly( "clinic", "Hospital" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateInheritedAttributeOfSubclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery( "update Engineer set name = 'Engineer'" ).executeUpdate() )
					.isEqualTo( entityCount() );
			assertThat( session.createSelectionQuery(
					"select count(*) from Doctor where name is not null",
					Long.class
			).getSingleResult() ).isZero();
		} );
	}

	private static void assertDirectUpdate(CollectingStatementObserver observer) {
		observer.assertQueries().hasSize( 1 );
		observer.assertQuery( 0 ).startsWithIgnoringCase( "update " )
				.doesNotContainIgnoringCase( "select " )
				.doesNotContainIgnoringCase( " join " );
	}

	@Test
	@Jira(value = "HHH-18373")
	public void testNullValueUpdateWithCriteria(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			EntityManager entityManager = session.unwrap( EntityManager.class );

			CriteriaBuilder cb = entityManager.getCriteriaBuilder();
			CriteriaUpdate<Person> update = cb.createCriteriaUpdate( Person.class ).set( "name", null );
			Root<Person> person = update.from( Person.class );
			update.where( cb.equal( person.get( "employed" ), true ) );
			int updateCount = entityManager.createQuery( update ).executeUpdate();

			assertThat( updateCount ).isEqualTo( entityCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(OracleDialect.class)
	void concurrentSecondaryTableInsert(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var competed = new AtomicBoolean();
		final UnaryOperator<String> inspector = sql -> {
			final var statement = sql.toLowerCase( Locale.ROOT );
			if ( ( statement.startsWith( "update clinicaddress " ) || statement.startsWith( "insert into clinicaddress" ) )
					&& competed.compareAndSet( false, true ) ) {
				factory.inTransaction( other -> assertThat( other.createNativeMutationQuery(
						"insert into ClinicAddress (clinic_id,city) values (1,'London')"
				).executeUpdate() ).isOne() );
			}
			return sql;
		};
		try ( var session = factory.withOptions().statementInspector( inspector ).openSession() ) {
			// Both transactions saw an absent row. The primary key must arbitrate
			// their inserts, even if the other transaction commits before our first write.
			assertThatThrownBy( () -> session.inTransaction( tx -> session.createMutationQuery(
					"update Clinic set name = 'Hospital', city = 'Paris' where id = 1 and city is null"
			).executeUpdate() ) ).isInstanceOf( ConstraintViolationException.class );
		}
		assertThat( competed ).isTrue();
		scope.inSession( session -> {
			final var row = session.createSelectionQuery(
					"select name, city from Clinic where id = 1",
					Object[].class
			).getSingleResult();
			assertThat( row ).containsExactly( "Clinic", "London" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsMutationLocking.class)
	void lockRowUsedOnlyByPredicate(SessionFactoryScope scope) {
		// The UPDATE itself only locks Clinic. Only the identifier selection
		// could have locked the row in ClinicAddress, and vice versa.
		checkMutationLock(
				scope,
				"update Clinic set name = 'Hospital' where city = :value",
				"Berlin",
				"ClinicAddress",
				"city",
				"clinic_id = 2"
		);
		checkMutationLock(
				scope,
				"update Clinic set city = 'Paris' where name = :value",
				"Hospital",
				"Clinic",
				"name",
				"id = 2"
		);
	}

	protected static void checkMutationLock(
			SessionFactoryScope scope,
			String hql,
			Object value,
			String table,
			String column,
			String restriction
	) {
		final var checked = new AtomicBoolean();
		final UnaryOperator<String> inspector = sql -> {
			// Probe after ID selection, before the first physical update or any DDL cleanup.
			if ( sql.toLowerCase( Locale.ROOT ).startsWith( "update " ) && checked.compareAndSet( false, true ) ) {
				assertLocked( scope, table, column, restriction );
			}
			return sql;
		};
		try (var session = scope.getSessionFactory().withOptions().statementInspector( inspector ).openSession()) {
			session.inTransaction( tx -> {
				assertThat( session.createMutationQuery( hql ).setParameter( "value", value ).executeUpdate() ).isOne();
				if ( !checked.get() ) {
					// A data-modifying CTE selects and updates in one statement.
					assertLocked( scope, table, column, restriction );
				}
			} );
		}
	}

	private static void assertLocked(
			SessionFactoryScope scope,
			String table,
			String column,
			String restriction
	) {
		final var factory = scope.getSessionFactory();
		try ( var other = factory.openSession() ) {
			final var transaction = other.beginTransaction();
			try {
				other.doWork( connection -> {
					final boolean bounded = supportsNativeLockWait( factory );
					final var sql = bounded
							? "update " + table + " set " + column + " = " + column + " where " + restriction
							: "select " + column + " from " + table + " where " + restriction + " for update nowait";
					try ( var wait = bounded ? boundedLockWait( connection, factory ) : null;
							var statement = connection.createStatement() ) {
						statement.setQueryTimeout( 30 );
						try {
							assertLockConflict( assertThrows( SQLException.class, () -> statement.execute( sql ) ), factory );
						}
						finally {
							connection.rollback();
						}
					}
				} );
			}
			finally {
				transaction.rollback();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21443")
	public void testUpdateSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			int updateCount = session.createMutationQuery( "update Clinic set name = :name, city = :city" )
					.setParameter( "name", "Hospital" )
					.setParameter( "city", "Vienna" )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( 2 );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select name from Clinic order by id", String.class )
					.getResultList() ).containsExactly( "Hospital", "Hospital" );
			assertThat( session.createSelectionQuery( "select city from Clinic order by id", String.class )
					.getResultList() ).containsExactly( "Vienna", "Vienna" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21443")
	public void testDeleteFromPerson(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			int updateCount = session.createMutationQuery(
							"delete from Person where employed = :employed" )
					.setParameter( "employed", false )
					.executeUpdate();
			assertThat( updateCount ).isEqualTo( entityCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-17945")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCascadeDeleteCheck.class)
	public void testDeleteWithCascadingForeignKey(SessionFactoryScope scope) {
		final int engineerId = entityCount() + 1;
		scope.inTransaction( session -> {
			final var badge = new Badge();
			badge.id = 1;
			badge.engineer = session.getReference( Engineer.class, engineerId );
			session.persist( badge );
		} );

		// Deleting the Engineer row cascades to Badge before the Person row is deleted.
		scope.inTransaction( session -> {
			final int deleted = session.createMutationQuery(
					"""
					delete from Person p
					where exists (select 1 from Badge b where b.engineer.id = p.id)
					"""
			).executeUpdate();
			assertThat( deleted ).isEqualTo( 1 );
			assertThat( session.createSelectionQuery( "select p.id from Person p", Integer.class )
					.getResultList() ).hasSize( 2 * entityCount() - 1 ).doesNotContain( engineerId );
			assertThat( session.createSelectionQuery( "from Badge", Badge.class ).getResultList() ).isEmpty();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21443")
	public void testDeleteFromEngineer(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			int updateCount = session.createMutationQuery( "delete from Engineer where fellow = :fellow" )
					.setParameter( "fellow", true )
					.executeUpdate();
			assertThat( updateCount ).isEqualTo( entityCount() / 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21444")
	public void testDeleteWithCollectionTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			int updateCount = session.createMutationQuery( "delete from Clinic where id = :id" )
					.setParameter( "id", 2 )
					.executeUpdate();
			assertThat( updateCount ).isEqualTo( 1 );
		} );
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select p from Clinic c join c.phones p", String.class )
						.getResultList()
		).containsExactly( "111" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21444")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromShop(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Shop where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertShopElements( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromShopByCity(SessionFactoryScope scope) {
		// the city is in the secondary table
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Shop where city = 'Paris'" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertShopElements( scope );
	}

	private static void assertShopElements(SessionFactoryScope scope) {
		assertThat( elements( scope, "select t from Shop s join s.tags t" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select a from Shop s join s.aliases a" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select p from Shop s join s.contact.phones p" ) ).containsExactly( "b" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testUpdateShop(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "update Shop set city = 'Vienna' where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertThat( elements( scope, "select city from Shop order by id" ) ).containsExactly( "Vienna", "Rome" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21444")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromStall(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Stall where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertThat( elements( scope, "select b from Stall s join s.badges b" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select n from Stall s join s.notes n" ) ).containsExactly( "b" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromVehicle(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Vehicle where id in (1, 3)" ).executeUpdate()
		).isEqualTo( 2 ) );
		assertTruckElements( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromTruck(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Truck where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertTruckElements( scope );
	}

	private static void assertTruckElements(SessionFactoryScope scope) {
		assertThat( elements( scope, "select d from Truck t join t.drivers d" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select p from Truck t join t.permits p" ) ).containsExactly( "b" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromAnimal(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Animal where id in (1, 3)" ).executeUpdate()
		).isEqualTo( 2 ) );
		assertThat( elements( scope, "select n from Animal a join a.names n" ) )
				.containsExactlyInAnyOrder( "b", "d" );
		assertThat( elements( scope, "select t from Dog d join d.tricks t" ) )
				.containsExactlyInAnyOrder( "b", "d" );
		// there is no foreign key from the names to the tables of the subclasses
		scope.inTransaction( session -> assertThat(
				session.createNativeQuery( "select name from Animal_names", String.class ).getResultList()
		).containsExactlyInAnyOrder( "b", "d" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteWithSameKeyInSiblingTable(SessionFactoryScope scope) {
		// Deleting the cat must leave the awards of the dog with the same licence intact.
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Animal where id in (3, 4)" ).executeUpdate()
		).isEqualTo( 2 ) );
		scope.inTransaction( session -> assertThat(
				session.createNativeQuery( "select award from Dog_awards", String.class ).getResultList()
		).containsExactlyInAnyOrder( "a", "b" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromDog(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Dog where id in (1, 4)" ).executeUpdate()
		).isEqualTo( 2 ) );
		assertThat( elements( scope, "select n from Animal a join a.names n" ) )
				.containsExactlyInAnyOrder( "b", "c" );
		assertThat( elements( scope, "select t from Dog d join d.tricks t" ) ).containsExactly( "b" );
		scope.inTransaction( session -> assertThat(
				session.createNativeQuery( "select name from Animal_names", String.class ).getResultList()
		).containsExactlyInAnyOrder( "b", "c" ) );
	}

	private static List<String> elements(SessionFactoryScope scope, String hql) {
		return scope.fromTransaction( session -> session.createSelectionQuery( hql, String.class ).getResultList() );
	}

	@Test
	public void testInsert(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery(
							"insert into Engineer(id, name, employed, fellow) values (0, :name, :employed, false)" )
					.setParameter( "name", "John Doe" )
					.setParameter( "employed", true )
					.executeUpdate();

			final Engineer engineer = session.find( Engineer.class, 0 );
			assertThat( engineer.getName() ).isEqualTo( "John Doe" );
			assertThat( engineer.isEmployed() ).isTrue();
			assertThat( engineer.isFellow() ).isFalse();
		} );
	}

	@Test
	public void testInsertSelect(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final int insertCount = session.createQuery( "insert into Engineer(id, name, employed, fellow) "
														+ "select d.id + " + (entityCount() * 2) + ", 'John Doe', true, false from Doctor d" )
					.executeUpdate();
			final AbstractMutationStrategyIdTest.Engineer engineer =
					session.find( AbstractMutationStrategyIdTest.Engineer.class, entityCount() * 2 + 1 );
			assertThat( insertCount ).isEqualTo( entityCount() );
			assertThat( engineer.getName() ).isEqualTo( "John Doe" );
			assertThat( engineer.isEmployed() ).isTrue();
			assertThat( engineer.isFellow() ).isFalse();
		} );
	}

	@Entity(name = "Person")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Person {

		@Id
		private Integer id;

		private String name;

		private boolean employed;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public boolean isEmployed() {
			return employed;
		}

		public void setEmployed(boolean employed) {
			this.employed = employed;
		}
	}
	//end::batch-bulk-hql-temp-table-base-class-example[]

	//tag::batch-bulk-hql-temp-table-sub-classes-example[]
	@Entity(name = "Doctor")
	public static class Doctor extends Person {
	}

	@Entity(name = "Engineer")
	@PrimaryKeyJoinColumn(name = "person_id")
	public static class Engineer extends Person {

		private boolean fellow;

		public boolean isFellow() {
			return fellow;
		}

		public void setFellow(boolean fellow) {
			this.fellow = fellow;
		}
	}
	//end::batch-bulk-hql-temp-table-sub-classes-example[]

	@Entity(name = "Badge")
	public static class Badge {
		@Id
		private int id;

		@ManyToOne
		@OnDelete(action = OnDeleteAction.CASCADE)
		private Engineer engineer;
	}

	@Entity(name = "Clinic")
	@SecondaryTable(name = "ClinicAddress", pkJoinColumns = @PrimaryKeyJoinColumn(name = "clinic_id"))
	public static class Clinic {

		@Id
		private Integer id;

		private String name;

		@Column(table = "ClinicAddress")
		private String city;

		@ElementCollection
		private Set<String> phones = new HashSet<>();

		public Clinic() {
		}

		public Clinic(Integer id, String name, String city, String... phones) {
			this.id = id;
			this.name = name;
			this.city = city;
			this.phones.addAll( Arrays.asList( phones ) );
		}
	}

	@Entity(name = "Shop")
	@SecondaryTable(name = "ShopAddress")
	public static class Shop implements Serializable {

		@Id
		private Integer id;

		@Column(unique = true, nullable = false)
		private Integer code;

		@Column(table = "ShopAddress")
		private String city;

		@ElementCollection
		private Set<String> tags = new HashSet<>();

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "shop_code", referencedColumnName = "code"))
		private Set<String> aliases = new HashSet<>();

		@Embedded
		private Contact contact = new Contact();

		public Shop() {
		}

		public Shop(Integer id, Integer code, String city, String element) {
			this.id = id;
			this.code = code;
			this.city = city;
			tags.add( element );
			aliases.add( element );
			contact.phones.add( element );
		}
	}

	@Embeddable
	public static class Contact {

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "shop_code", referencedColumnName = "code"))
		private Set<String> phones = new HashSet<>();
	}

	@Entity(name = "Stall")
	@SecondaryTable(name = "StallAddress")
	public static class Stall implements Serializable {

		@Id
		private Integer id;

		@Column(unique = true, nullable = false)
		private Integer code;

		@Column(unique = true, nullable = false)
		private String sku;

		@Column(table = "StallAddress")
		private String city;

		// the rows of this collection table are left to the database to delete
		@ElementCollection
		@OnDelete(action = OnDeleteAction.CASCADE)
		@CollectionTable(joinColumns = @JoinColumn(name = "stall_code", referencedColumnName = "code"))
		private Set<String> badges = new HashSet<>();

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "stall_sku", referencedColumnName = "sku"))
		private Set<String> notes = new HashSet<>();

		public Stall() {
		}

		public Stall(Integer id, Integer code, String element) {
			this.id = id;
			this.code = code;
			sku = "sku" + code;
			badges.add( element );
			notes.add( element );
		}
	}

	// only a subclass has collections
	@Entity(name = "Vehicle")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Vehicle implements Serializable {

		@Id
		private Integer id;

		private String name;

		public Vehicle() {
		}

		public Vehicle(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Truck")
	public static class Truck extends Vehicle {

		@Column(unique = true, nullable = false)
		private Integer plate;

		@ElementCollection
		private Set<String> drivers = new HashSet<>();

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "truck_plate", referencedColumnName = "plate"))
		private Set<String> permits = new HashSet<>();

		public Truck() {
		}

		public Truck(Integer id, Integer plate, String element) {
			super( id );
			this.plate = plate;
			drivers.add( element );
			permits.add( element );
		}
	}

	@Entity(name = "Car")
	public static class Car extends Vehicle {

		public Car() {
		}

		public Car(Integer id) {
			super( id );
		}
	}

	@Entity(name = "Animal")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	public abstract static class Animal implements Serializable {

		@Id
		private Integer id;

		@Column(unique = true, nullable = false)
		private Integer chip;

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "animal_chip", referencedColumnName = "chip"))
		@Column(name = "name")
		private Set<String> names = new HashSet<>();

		public Animal() {
		}

		public Animal(Integer id, Integer chip, String element) {
			this.id = id;
			this.chip = chip;
			names.add( element );
		}
	}

	@Entity(name = "Dog")
	public static class Dog extends Animal {

		@Column(unique = true, nullable = false)
		private Integer licence;

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "dog_licence", referencedColumnName = "licence"))
		@Column(name = "award")
		private Set<String> awards = new HashSet<>();

		@ElementCollection
		private Set<String> tricks = new HashSet<>();

		public Dog() {
		}

		public Dog(Integer id, Integer chip, Integer licence, String element) {
			super( id, chip, element );
			this.licence = licence;
			awards.add( element );
			tricks.add( element );
		}
	}

	@Entity(name = "Puppy")
	public static class Puppy extends Dog {

		public Puppy() {
		}

		public Puppy(Integer id, Integer chip, Integer licence, String element) {
			super( id, chip, licence, element );
		}
	}

	@Entity(name = "Cat")
	public static class Cat extends Animal {

		@Column(unique = true, nullable = false)
		private Integer licence;

		public Cat() {
		}

		public Cat(Integer id, Integer chip, Integer licence, String element) {
			super( id, chip, element );
			this.licence = licence;
		}
	}
}
