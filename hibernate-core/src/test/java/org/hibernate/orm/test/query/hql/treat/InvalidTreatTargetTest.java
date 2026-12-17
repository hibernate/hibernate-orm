package org.hibernate.orm.test.query.hql.treat;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import org.hibernate.query.SemanticException;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = {
		InvalidTreatTargetTest.Road.class, InvalidTreatTargetTest.SpecialRoad.class,
		InvalidTreatTargetTest.Incidence.class
})
@SessionFactory
@JiraKey("HHH-9395")
class InvalidTreatTargetTest {
	@ParameterizedTest
	@ValueSource(strings = {
			"from Incidence i join treat(i.road as Incidence) r",
			"from Incidence i where treat(i.road as Incidence).id = 1",
			"from Road r where treat(r as Incidence).id = 1",
			"from SpecialRoad r where treat(r as Road).id = 1",
			"from Incidence i join treat(i.specialRoad as Road) r"
	})
	void rejectsInvalidTarget(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var exception = assertThrows( IllegalArgumentException.class,
					() -> session.createQuery( hql, Object.class ) );
			assertThat( exception.getCause() ).isInstanceOf( SemanticException.class )
					.hasMessageContaining( "Cannot treat path '" )
					.hasMessageContaining( "is not a subtype of" )
					.hasMessageContaining( "Road" );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select r from Incidence i join treat(i.road as Road) r",
			"select r from Incidence i join treat(i.road as SpecialRoad) r",
			"from Road r where treat(r as Road).id = 1",
			"from Road r where treat(r as SpecialRoad).id = 1"
	})
	void acceptsSameTypeAndSubtype(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createQuery( hql, Road.class ).getResultList() );
	}

	@Entity(name = "Road")
	static class Road {
		@Id long id;
	}

	@Entity(name = "SpecialRoad")
	static class SpecialRoad extends Road {
	}

	@Entity(name = "Incidence")
	static class Incidence {
		@Id long id;
		@ManyToOne Road road;
		@ManyToOne SpecialRoad specialRoad;
	}
}
