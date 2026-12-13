package org.hibernate.orm.test.bulkid;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/// Deletes of entities with collection tables, some of them joined
/// to columns of the entity which are not its primary key.
@DomainModel(
		annotatedClasses = {
				InlineMutationStrategyCollectionTableTest.Shop.class,
				InlineMutationStrategyCollectionTableTest.Depot.class,
				InlineMutationStrategyCollectionTableTest.Stall.class
		}
)
@ServiceRegistry(
		settingProviders = @SettingProvider(
				settingName = AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY,
				provider = InlineMutationStrategyIdTest.QueryMultyTableMutationStrategyProvider.class
		)
)
@SessionFactory
public class InlineMutationStrategyCollectionTableTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the code of each entity is the id of the other one
			session.persist( new Shop( 1, 2, "a" ) );
			session.persist( new Shop( 2, 1, "b" ) );
			session.persist( new Depot( 1, "x", 2, "a" ) );
			session.persist( new Depot( 2, "x", 1, "b" ) );
			session.persist( new Stall( 1, 2, "a" ) );
			session.persist( new Stall( 2, 1, "b" ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21444")
	public void testDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Shop where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertThat( elements( scope, "select t from Shop s join s.tags t" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select a from Shop s join s.aliases a" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select p from Shop s join s.contact.phones p" ) ).containsExactly( "b" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21444")
	public void testDeleteCompositeId(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Depot where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertThat( elements( scope, "select t from Depot d join d.tags t" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select a from Depot d join d.aliases a" ) ).containsExactly( "b" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21444")
	public void testDeleteCascadingCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Stall where id = 1" ).executeUpdate()
		).isEqualTo( 1 ) );
		assertThat( elements( scope, "select b from Stall s join s.badges b" ) ).containsExactly( "b" );
		assertThat( elements( scope, "select n from Stall s join s.notes n" ) ).containsExactly( "b" );
	}

	private static List<String> elements(SessionFactoryScope scope, String hql) {
		return scope.fromTransaction( session -> session.createSelectionQuery( hql, String.class ).getResultList() );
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

		public Shop(Integer id, Integer code, String element) {
			this.id = id;
			this.code = code;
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

		public Depot() {
		}

		public Depot(Integer id, String company, Integer branch, String element) {
			this.id = id;
			this.company = company;
			location = new Location( branch, company );
			tags.add( element );
			aliases.add( element );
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
}
