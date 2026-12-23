package org.hibernate.orm.test.bulkid;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;


/**
 * @author Vlad Mihalcea
 */
@DomainModel(
		annotatedClasses = {
				AbstractMutationStrategyCompositeIdTest.Person.class,
				AbstractMutationStrategyCompositeIdTest.Doctor.class,
				AbstractMutationStrategyCompositeIdTest.Engineer.class,
				AbstractMutationStrategyCompositeIdTest.Clinic.class,
				AbstractMutationStrategyCompositeIdTest.Depot.class,
				AbstractMutationStrategyCompositeIdTest.Pharmacy.class,
				AbstractMutationStrategyCompositeIdTest.Supplier.class,
				AbstractMutationStrategyCompositeIdTest.Warehouse.class
		}
)
@SessionFactory
public abstract class AbstractMutationStrategyCompositeIdTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 0; i < entityCount(); i++ ) {
				Doctor doctor = new Doctor();
				doctor.setId( i + 1 );
				doctor.setCompanyName( "Red Hat USA" );
				doctor.setEmployed( (i % 2) == 0 );
				session.persist( doctor );
			}

			for ( int i = 0; i < entityCount(); i++ ) {
				Engineer engineer = new Engineer();
				engineer.setId( i + 1 + entityCount() );
				engineer.setCompanyName( "Red Hat Europe" );
				engineer.setEmployed( (i % 2) == 0 );
				engineer.setFellow( (i % 2) == 1 );
				session.persist( engineer );
			}

			// the first clinic has no row in the secondary table
			session.persist( new Clinic( 1, "Red Hat USA", "Clinic", null ) );
			session.persist( new Clinic( 2, "Red Hat USA", "Clinic", "Berlin" ) );

			// the branch of each depot is the id of the other one
			session.persist( new Depot( 1, "x", 2, "Paris", "a" ) );
			session.persist( new Depot( 2, "x", 1, "Rome", "b" ) );

			// the first pharmacy has no row in the secondary table
			session.persist( new Pharmacy( 1, "Pharmacy", null, "111" ) );
			session.persist( new Pharmacy( 2, "Pharmacy", "Berlin", "222", "333" ) );

			// the first warehouse has no row in the secondary table
			var supplier1 = new Supplier( 1, "NZ" );
			var supplier2 = new Supplier( 2, "DE" );
			session.persist( supplier1 );
			session.persist( supplier2 );
			session.persist( new Warehouse( supplier1, "Warehouse", null ) );
			session.persist( new Warehouse( supplier2, "Warehouse", "Berlin" ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	protected int entityCount() {
		return 4;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21447")
	public void testUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			int updateCount = session.createMutationQuery( "update Person set name = :name where employed = :employed" )
					.setParameter( "name", "John Doe" )
					.setParameter( "employed", true )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( entityCount() );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select count(*) from Person where name = :name", Long.class )
					.setParameter( "name", "John Doe" )
					.getSingleResult() ).isEqualTo( entityCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21447")
	public void testUpdateSubclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			int updateCount = session.createMutationQuery(
							"update Engineer set name = :name, fellow = true where id = :id" )
					.setParameter( "name", "John Doe" )
					.setParameter( "id", entityCount() + 1 )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( 1 );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select count(*) from Person where name = :name", Long.class )
					.setParameter( "name", "John Doe" )
					.getSingleResult() ).isEqualTo( 1 );
			assertThat( session.createSelectionQuery( "select count(*) from Engineer where fellow = true", Long.class )
					.getSingleResult() ).isEqualTo( entityCount() / 2 + 1 );
		} );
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21446")
	public void testUpdateSingleColumnEmbeddedId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var updateCount = session.createMutationQuery( "update Pharmacy set name = :name, city = :city" )
					.setParameter( "name", "Drugstore" )
					.setParameter( "city", "Vienna" )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( 2 );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select name from Pharmacy order by id.licence", String.class )
					.getResultList() ).containsExactly( "Drugstore", "Drugstore" );
			assertThat( session.createSelectionQuery( "select city from Pharmacy order by id.licence", String.class )
					.getResultList() ).containsExactly( "Vienna", "Vienna" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21446")
	public void testDeleteSingleColumnEmbeddedId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var updateCount = session.createMutationQuery( "delete from Pharmacy where id.licence = :licence" )
					.setParameter( "licence", 2 )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( 1 );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select id.licence from Pharmacy", Integer.class )
					.getResultList() ).containsExactly( 1 );
			assertThat( session.createSelectionQuery( "select p from Pharmacy ph join ph.phones p", String.class )
					.getResultList() ).containsExactly( "111" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21446")
	public void testUpdateSingleAssociationId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var updateCount = session.createMutationQuery( "update Warehouse set name = :name, city = :city" )
					.setParameter( "name", "Depot" )
					.setParameter( "city", "Vienna" )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( 2 );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select name from Warehouse order by supplier.id", String.class )
					.getResultList() ).containsExactly( "Depot", "Depot" );
			assertThat( session.createSelectionQuery( "select city from Warehouse order by supplier.id", String.class )
					.getResultList() ).containsExactly( "Vienna", "Vienna" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3352")
	void updateWithImplicitJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"update Warehouse w set w.name = 'Depot', w.city = 'Auckland' where w.supplier.region = 'NZ'"
			).executeUpdate() ).isOne();
			assertThat( session.createSelectionQuery(
					"select name from Warehouse order by supplier.id",
					String.class
			).getResultList() ).containsExactly( "Depot", "Warehouse" );
			assertThat( session.createSelectionQuery(
					"select city from Warehouse order by supplier.id",
					String.class
			).getResultList() ).containsExactly( "Auckland", "Berlin" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21446")
	public void testDeleteSingleAssociationId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var updateCount = session.createMutationQuery( "delete from Warehouse where supplier.id = :id" )
					.setParameter( "id", 2 )
					.executeUpdate();

			assertThat( updateCount ).isEqualTo( 1 );
		} );
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select supplier.id from Warehouse", Integer.class ).getResultList()
		).containsExactly( 1 ) );
	}

	@Test
	public void testDeleteFromPerson(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			//tag::batch-bulk-hql-temp-table-delete-query-example[]
			int updateCount = session.createMutationQuery(
							"delete from Person where employed = :employed" )
					.setParameter( "employed", false )
					.execute();
			//end::batch-bulk-hql-temp-table-delete-query-example[]
			assertThat( updateCount ).isEqualTo( entityCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-17945")
	public void testDeleteFromPersonWithSubclassSubquery(SessionFactoryScope scope) {
		final int deleted = scope.fromTransaction( session -> session.createMutationQuery(
				"""
				delete from Person p
				where exists (
					select 1 from Engineer e
					where e.id = p.id and e.companyName = p.companyName
				)
				"""
		).executeUpdate() );
		assertThat( deleted ).isEqualTo( entityCount() );

		scope.inTransaction( session -> {
			final var survivors = session.createSelectionQuery( "from Person", Person.class ).getResultList();
			assertThat( survivors ).hasSize( entityCount() ).hasOnlyElementsOfType( Doctor.class );
		} );
	}

	@Test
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromDepot(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Depot where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertDepotElements( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteFromDepotByCity(SessionFactoryScope scope) {
		// the city is in the secondary table
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Depot where city = 'Paris'" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertDepotElements( scope );
	}

	private static void assertDepotElements(SessionFactoryScope scope) {
		assertThat( elements( scope, "select t from Depot d join d.tags t" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select a from Depot d join d.aliases a" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select l from Depot d join d.labels l" ) ).containsExactly( "b" );
	}

	private static List<String> elements(SessionFactoryScope scope, String hql) {
		return scope.fromTransaction( session -> session.createSelectionQuery( hql, String.class ).getResultList() );
	}

	@Test
	public void testInsert(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery(
							"insert into Engineer(id, companyName, name, employed, fellow) values (0, 'Red Hat', :name, :employed, false)" )
					.setParameter( "name", "John Doe" )
					.setParameter( "employed", true )
					.executeUpdate();
			final Engineer engineer = session.find( Engineer.class,
					new AbstractMutationStrategyCompositeIdTest_.Person_.Id( 0, "Red Hat" ) );
			assertThat( engineer.getName() ).isEqualTo( "John Doe" );
			assertThat( engineer.isEmployed() ).isTrue();
			assertThat( engineer.isFellow() ).isFalse();
		} );
	}

	@Test
	public void testInsertSelect(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final int insertCount = session.createMutationQuery(
							"insert into Engineer(id, companyName, name, employed, fellow) "
							+ "select d.id + " + (entityCount() * 2) + ", 'Red Hat', 'John Doe', true, false from Doctor d" )
					.executeUpdate();
			final Engineer engineer = session.find( Engineer.class,
					new AbstractMutationStrategyCompositeIdTest_.Person_.Id( entityCount() * 2 + 1, "Red Hat" ) );
			assertThat( insertCount ).isEqualTo( entityCount() );
			assertThat( engineer.getName() ).isEqualTo( "John Doe" );
			assertThat( engineer.isEmployed() ).isTrue();
			assertThat( engineer.isFellow() ).isFalse();
		} );
	}

	//tag::batch-bulk-hql-temp-table-base-class-example[]
	@Entity(name = "Person")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Person implements Serializable {

		@Id
		private Integer id;

		@Id
		private String companyName;

		private String name;

		private boolean employed;

		//Getters and setters are omitted for brevity

		//end::batch-bulk-hql-temp-table-base-class-example[]

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getCompanyName() {
			return companyName;
		}

		public void setCompanyName(String companyName) {
			this.companyName = companyName;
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

		@Override
		public boolean equals(Object o) {
			if ( this == o ) {
				return true;
			}
			if ( !(o instanceof Person) ) {
				return false;
			}
			Person person = (Person) o;
			return Objects.equals( getId(), person.getId() ) &&
				Objects.equals( getCompanyName(), person.getCompanyName() );
		}

		@Override
		public int hashCode() {
			return Objects.hash( getId(), getCompanyName() );
		}
		//tag::batch-bulk-hql-temp-table-base-class-example[]
	}
	//end::batch-bulk-hql-temp-table-base-class-example[]

	//tag::batch-bulk-hql-temp-table-sub-classes-example[]
	@Entity(name = "Doctor")
	public static class Doctor extends Person {
	}

	@Entity(name = "Engineer")
	public static class Engineer extends Person {

		private boolean fellow;

		//Getters and setters are omitted for brevity

		//end::batch-bulk-hql-temp-table-sub-classes-example[]

		public boolean isFellow() {
			return fellow;
		}

		public void setFellow(boolean fellow) {
			this.fellow = fellow;
		}
		//tag::batch-bulk-hql-temp-table-sub-classes-example[]
	}
	//end::batch-bulk-hql-temp-table-sub-classes-example[]

	@Entity(name = "Clinic")
	@SecondaryTable(
			name = "ClinicAddress",
			pkJoinColumns = {
					@PrimaryKeyJoinColumn(name = "clinic_id", referencedColumnName = "id"),
					@PrimaryKeyJoinColumn(name = "clinic_company", referencedColumnName = "companyName")
			}
	)
	public static class Clinic implements Serializable {

		@Id
		private Integer id;

		@Id
		private String companyName;

		private String name;

		@Column(table = "ClinicAddress")
		private String city;

		public Clinic() {
		}

		public Clinic(Integer id, String companyName, String name, String city) {
			this.id = id;
			this.companyName = companyName;
			this.name = name;
			this.city = city;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Clinic clinic
				&& Objects.equals( id, clinic.id )
				&& Objects.equals( companyName, clinic.companyName );
		}

		@Override
		public int hashCode() {
			return Objects.hash( id, companyName );
		}
	}

	@Entity(name = "Depot")
	@Table(name = "Depot", uniqueConstraints = @UniqueConstraint(columnNames = {"branch", "region"}))
	@SecondaryTable(name = "DepotAddress")
	public static class Depot implements Serializable {

		@Id
		private Integer id;

		@Id
		private String company;

		@Embedded
		private Location location;

		@Column(unique = true, nullable = false)
		private Integer code;

		@Column(table = "DepotAddress")
		private String city;

		@ElementCollection
		private Set<String> tags = new HashSet<>();

		@ElementCollection
		@CollectionTable(
				joinColumns = {
						@JoinColumn(name = "depot_branch", referencedColumnName = "branch"),
						@JoinColumn(name = "depot_region", referencedColumnName = "region")
				}
		)
		private Set<String> aliases = new HashSet<>();

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "depot_code", referencedColumnName = "code"))
		private Set<String> labels = new HashSet<>();

		public Depot() {
		}

		public Depot(Integer id, String company, Integer branch, String city, String element) {
			this.id = id;
			this.company = company;
			location = new Location( branch, company );
			code = branch;
			this.city = city;
			tags.add( element );
			aliases.add( element );
			labels.add( element );
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Depot depot
				&& Objects.equals( id, depot.id )
				&& Objects.equals( company, depot.company );
		}

		@Override
		public int hashCode() {
			return Objects.hash( id, company );
		}
	}

	@Embeddable
	public static class Location implements Serializable {

		@Column(nullable = false)
		private Integer branch;

		@Column(nullable = false)
		private String region;

		public Location() {
		}

		public Location(Integer branch, String region) {
			this.branch = branch;
			this.region = region;
		}
	}

	@Embeddable
	public static class PharmacyId implements Serializable {

		private Integer licence;

		public PharmacyId() {
		}

		public PharmacyId(Integer licence) {
			this.licence = licence;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof PharmacyId pharmacyId
				&& Objects.equals( licence, pharmacyId.licence );
		}

		@Override
		public int hashCode() {
			return Objects.hash( licence );
		}
	}

	@Entity(name = "Pharmacy")
	@SecondaryTable(name = "PharmacyAddress", pkJoinColumns = @PrimaryKeyJoinColumn(name = "pharmacy_licence"))
	public static class Pharmacy {

		@EmbeddedId
		private PharmacyId id;

		private String name;

		@Column(table = "PharmacyAddress")
		private String city;

		@ElementCollection
		private Set<String> phones = new HashSet<>();

		public Pharmacy() {
		}

		public Pharmacy(Integer licence, String name, String city, String... phones) {
			this.id = new PharmacyId( licence );
			this.name = name;
			this.city = city;
			this.phones.addAll( List.of( phones ) );
		}
	}

	@Entity(name = "Supplier")
	public static class Supplier {

		@Id
		private Integer id;

		private String region;

		public Supplier() {
		}

		public Supplier(Integer id, String region) {
			this.id = id;
			this.region = region;
		}
	}

	@Entity(name = "Warehouse")
	@SecondaryTable(name = "WarehouseAddress", pkJoinColumns = @PrimaryKeyJoinColumn(name = "warehouse_supplier"))
	public static class Warehouse implements Serializable {

		@Id
		@OneToOne
		private Supplier supplier;

		private String name;

		@Column(table = "WarehouseAddress")
		private String city;

		public Warehouse() {
		}

		public Warehouse(Supplier supplier, String name, String city) {
			this.supplier = supplier;
			this.name = name;
			this.city = city;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Warehouse warehouse
				&& Objects.equals( supplier.id, warehouse.supplier.id );
		}

		@Override
		public int hashCode() {
			return Objects.hash( supplier.id );
		}
	}
}
