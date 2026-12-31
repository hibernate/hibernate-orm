package org.hibernate.orm.test.lazyonetoone;

import java.util.List;
import java.util.Locale;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@JiraKey("HHH-21485")
@DomainModel(annotatedClasses = {
		InverseOneToOneMissingLookupTest.City.class,
		InverseOneToOneMissingLookupTest.Country.class,
		InverseOneToOneMissingLookupTest.Rating.class
})
@SessionFactory(useCollectingStatementInspector = true)
class InverseOneToOneMissingLookupTest {

	@Test
	void missingRatingWithFiveCities(SessionFactoryScope scope) {
		verifyFetch( scope, 5, false );
	}

	@Test
	void missingRatingWithFiftyCities(SessionFactoryScope scope) {
		verifyFetch( scope, 50, false );
	}

	@Test
	void existingRatingWithFiftyCities(SessionFactoryScope scope) {
		verifyFetch( scope, 50, true );
	}

	@Test
	void mixedCountriesAndSubsequentLoad(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long i = 1; i <= 3; i++ ) {
				final var country = new Country();
				country.id = i;
				session.persist( country );
				if ( i == 2 ) {
					final var rating = new Rating();
					rating.id = 2L;
					rating.country = country;
					session.persist( rating );
				}
				for ( long j = 1; j <= 2; j++ ) {
					final var city = new City();
					city.id = ( j - 1 ) * 3 + i;
					city.country = country;
					session.persist( city );
				}
			}
		} );
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			final List<City> cities = session.createSelectionQuery(
					"select c from LookupCity c join fetch c.country co where co.id >= :minCountry order by c.id",
					City.class
			).setParameter( "minCountry", 1L ).getResultList();
			assertEquals( 6, cities.size() );
			for ( int i = 0; i < 3; i++ ) {
				assertSame( cities.get( i ).country, cities.get( i + 3 ).country );
			}
			assertNull( cities.get( 0 ).country.rating );
			assertEquals( 2L, cities.get( 1 ).country.rating.id );
			assertNull( cities.get( 2 ).country.rating );
			assertEquals( 4, inspector.getSqlQueries().size(), () -> inspector.getSqlQueries().toString() );

			final var rating = new Rating();
			rating.id = 3L;
			rating.country = cities.get( 2 ).country;
			session.persist( rating );
			session.flush();
			session.clear();
			final List<City> reloaded = session.createSelectionQuery(
					"select c from LookupCity c join fetch c.country co where co.id >= :minCountry order by c.id",
					City.class
			).setParameter( "minCountry", 3L ).getResultList();
			assertEquals( 2, reloaded.size() );
			assertEquals( 3L, reloaded.get( 0 ).country.rating.id );
			assertSame( reloaded.get( 0 ).country, reloaded.get( 1 ).country );
		} );
	}

	private void verifyFetch(SessionFactoryScope scope, int cityCount, boolean rated) {
		scope.inTransaction( session -> {
			final var country = new Country();
			country.id = 1L;
			session.persist( country );
			if ( rated ) {
				final var rating = new Rating();
				rating.id = 2L;
				rating.country = country;
				session.persist( rating );
			}
			for ( long i = 1; i <= cityCount; i++ ) {
				final var city = new City();
				city.id = i;
				city.country = country;
				session.persist( city );
			}
		} );
		scope.inTransaction( session -> {
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			final List<City> cities = session.createSelectionQuery(
					"select c from LookupCity c join fetch c.country co where co.id = :id",
					City.class
			).setParameter( "id", 1L ).getResultList();

			assertEquals( cityCount, cities.size() );
			final Country country = cities.get( 0 ).country;
			for ( City city : cities ) {
				assertSame( country, city.country );
			}
			if ( rated ) {
				assertNotNull( country.rating );
				assertEquals( 2L, country.rating.id );
			}
			else {
				assertNull( country.rating );
			}
			final var sqlQueries = inspector.getSqlQueries();
			final long ratingLookups = sqlQueries.stream()
					.map( sql -> sql.toLowerCase( Locale.ROOT ) )
					.filter( sql -> sql.contains( "lookup_rating" ) )
					.count();
			assertEquals( 2, sqlQueries.size(), () -> "Expected one city query and one inverse rating lookup: " + sqlQueries );
			assertEquals( 1L, ratingLookups, () -> "Expected one inverse rating lookup for the shared country: " + sqlQueries );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from LookupCity" ).executeUpdate();
			session.createMutationQuery( "delete from LookupRating" ).executeUpdate();
			session.createMutationQuery( "delete from LookupCountry" ).executeUpdate();
		} );
	}

	@Entity(name = "LookupCity")
	@Table(name = "lookup_city")
	static class City {
		@Id
		Long id;

		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "country_id")
		Country country;
	}

	@Entity(name = "LookupCountry")
	@Table(name = "lookup_country")
	static class Country {
		@Id
		Long id;

		@OneToOne(mappedBy = "country", fetch = FetchType.LAZY)
		Rating rating;
	}

	@Entity(name = "LookupRating")
	@Table(name = "lookup_rating")
	static class Rating {
		@Id
		Long id;

		@OneToOne
		@JoinColumn(name = "country_id", unique = true)
		Country country;
	}
}
