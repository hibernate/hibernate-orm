package org.hibernate.orm.test.query.hql;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.criteria.JoinType;

import org.hibernate.Hibernate;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = { EmbeddableJoinFetchTest.Owner.class, EmbeddableJoinFetchTest.Country.class })
@SessionFactory(useCollectingStatementObserver = true)
class EmbeddableJoinFetchTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 2; id++ ) {
				final var country = new Country();
				country.id = id;
				country.name = "Country " + id;
				session.persist( country );
				final var owner = new Owner();
				owner.id = id;
				owner.address = new Address();
				owner.address.city = "City " + id;
				owner.address.country = country;
				owner.address.phones.addAll( Set.of( "123", "456" ) );
				owner.address.details = new Details();
				owner.address.details.country = country;
				session.persist( owner );
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"join o.address a left join fetch a.country",
			"left join o.address a left join fetch a.country",
			"join fetch o.address a left join fetch a.country",
			"left join fetch o.address.country",
			"join o.address unused join o.address a left join fetch a.country"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21377")
	void fetchToOne(String joins, SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o " + joins + " order by o.id",
					Owner.class
			).getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 2 );
			assertThat( owners ).allSatisfy( owner -> {
				assertThat( Hibernate.isInitialized( owner.address.country ) ).isTrue();
				assertThat( owner.address.country.getName() ).isEqualTo( "Country " + owner.id );
			} );
		} );
		observer.assertStatements().hasSize( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21377")
	void criteriaFetchToOne(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var query = builder.createQuery( Owner.class );
			final var owner = query.from( Owner.class );
			owner.join( "address" ).fetch( "country", JoinType.LEFT );
			query.select( owner );
			assertThat( session.createSelectionQuery( query ).getResultList() )
					.hasSize( 2 )
					.allSatisfy( result -> assertThat( Hibernate.isInitialized( result.address.country ) ).isTrue() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21377")
	void fetchThroughNestedEmbeddableJoins(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.address a join a.details d left join fetch d.country order by o.id",
					Owner.class
			).getResultList();
			assertThat( owners ).hasSize( 2 ).allSatisfy( owner -> {
				assertThat( Hibernate.isInitialized( owner.address.details.country ) ).isTrue();
				assertThat( owner.address.details.country.getName() ).isEqualTo( "Country " + owner.id );
			} );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21377")
	void fetchThroughDifferentEmbeddableAliases(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.address a join o.address b "
							+ "left join fetch a.country left join fetch b.phones order by o.id",
					Owner.class
			).getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 2 );
			assertThat( owners ).allSatisfy( owner -> {
				assertThat( Hibernate.isInitialized( owner.address.country ) ).isTrue();
				assertThat( Hibernate.isInitialized( owner.address.phones ) ).isTrue();
				assertThat( owner.address.phones ).containsExactlyInAnyOrder( "123", "456" );
			} );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21377")
	void preserveEntityAliases(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var row = session.createSelectionQuery(
					"select o, p from Owner o join Owner p on p.id = o.id + 1 "
							+ "join o.address a join p.address b left join fetch a.country where o.id = 1",
					Object[].class
			).getSingleResult();
			assertThat( Hibernate.isInitialized( ( (Owner) row[0] ).address.country ) ).isTrue();
			assertThat( Hibernate.isInitialized( ( (Owner) row[1] ).address.country ) ).isFalse();
		} );
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Integer id;
		@Embedded
		Address address;
	}

	@Embeddable
	static class Address {
		String city;
		@ManyToOne(fetch = FetchType.LAZY)
		Country country;
		@ElementCollection
		Set<String> phones = new HashSet<>();
		@Embedded
		Details details;
	}

	@Embeddable
	static class Details {
		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "details_country_id")
		Country country;
	}

	@Entity(name = "Country")
	static class Country {
		@Id
		Integer id;
		String name;

		public String getName() {
			return name;
		}
	}
}
