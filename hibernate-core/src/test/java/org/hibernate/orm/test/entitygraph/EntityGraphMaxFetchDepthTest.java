package org.hibernate.orm.test.entitygraph;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.graph.GraphSemantic;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		EntityGraphMaxFetchDepthTest.Company.class,
		EntityGraphMaxFetchDepthTest.Factory.class,
		EntityGraphMaxFetchDepthTest.CarFactory.class,
		EntityGraphMaxFetchDepthTest.Car.class
})
@ServiceRegistry(settings = @Setting(name = AvailableSettings.MAX_FETCH_DEPTH, value = "2"))
@SessionFactory(useCollectingStatementInspector = true)
@JiraKey("HHH-16205")
class EntityGraphMaxFetchDepthTest {

	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var carFactory = new CarFactory();
			carFactory.id = 1L;
			session.persist( carFactory );

			final var factory = new Factory();
			factory.id = 1L;
			factory.carFactory = carFactory;
			session.persist( factory );

			final var company = new Company();
			company.id = 1L;
			company.factory = factory;
			session.persist( company );

			final var car = new Car();
			car.id = 1L;
			car.carFactory = carFactory;
			carFactory.cars.add( car );
			session.persist( car );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void fetchCollectionOfPreviouslyLoadedOwner(boolean readOnly, SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		final var company = scope.fromTransaction( session -> {
			session.setDefaultReadOnly( readOnly );
			final var loaded = session.createQuery(
						"select c from Company c join fetch c.factory f join fetch f.carFactory where c.id = :id",
						Company.class
					)
					.setParameter( "id", 1L )
					.getSingleResult();
			assertThat( Hibernate.isInitialized( loaded.factory ) ).isTrue();
			assertThat( Hibernate.isInitialized( loaded.factory.carFactory ) ).isTrue();
			final var cars = loaded.factory.carFactory.cars;
			assertThat( Hibernate.isInitialized( cars ) ).isFalse();
			inspector.clear();

			final var graph = session.createEntityGraph( Company.class );
			graph.addSubgraph( "factory" ).addSubgraph( "carFactory" ).addAttributeNodes( "cars" );
			final var result = session.createQuery( "select c from Company c where c in :company", Company.class )
					.setParameter( "company", loaded )
					.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph )
					.getSingleResult();

			assertThat( result ).isSameAs( loaded );
			assertThat( result.factory.carFactory.cars ).isSameAs( cars );
			assertThat( Hibernate.isInitialized( cars ) ).isTrue();
			// The depth limit requires a secondary select for the collection, even though its owner is already managed.
			inspector.assertExecutedCount( 2 );
			inspector.assertNumberOfJoins( 0, 2 );
			inspector.assertNumberOfJoins( 1, 0 );
			return result;
		} );
		assertThat( company.factory.carFactory.cars ).extracting( car -> car.id ).containsExactly( 1L );
	}

	@Entity(name = "Company")
	static class Company {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Factory factory;
	}

	@Entity(name = "Factory")
	static class Factory {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		CarFactory carFactory;
	}

	@Entity(name = "CarFactory")
	static class CarFactory {
		@Id
		Long id;
		@OneToMany(mappedBy = "carFactory")
		Set<Car> cars = new HashSet<>();
	}

	@Entity(name = "Car")
	static class Car {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		CarFactory carFactory;
	}
}
