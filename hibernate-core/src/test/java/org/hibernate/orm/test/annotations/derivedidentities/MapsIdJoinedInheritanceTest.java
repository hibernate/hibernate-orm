package org.hibernate.orm.test.annotations.derivedidentities;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Adapted from Christian Beikov's reproducer in pull request #9610.
@JiraKey("HHH-7135")
@DomainModel(annotatedClasses = {
		MapsIdJoinedInheritanceTest.Holder.class,
		MapsIdJoinedInheritanceTest.Thing.class,
		MapsIdJoinedInheritanceTest.FirstThing.class,
		MapsIdJoinedInheritanceTest.SecondThing.class
})
@SessionFactory
class MapsIdJoinedInheritanceTest {
	@Test
	void persistOwningMapsId(SessionFactoryScope scope) {
		final var holder = new Holder();
		scope.inTransaction( session -> {
			session.persist( holder );
			final var first = new FirstThing();
			first.holder = holder;
			first.description = "first";
			session.persist( first );
		} );
		scope.inTransaction( session -> {
			final var first = session.createQuery( "from MapsIdFirstThing", FirstThing.class ).getSingleResult();
			assertEquals( holder.id, first.id );
			assertEquals( holder.id, first.holder.id );
			assertEquals( "first", first.description );
		} );
	}

	@Entity(name = "MapsIdThing")
	@Inheritance(strategy = InheritanceType.JOINED)
	public abstract static class Thing {
		@Id
		Integer id;

		@MapsId
		@OneToOne
		@JoinColumn(name = "id")
		Holder holder;
	}

	@Entity(name = "MapsIdHolder")
	public static class Holder {
		@Id
		@GeneratedValue
		Integer id;

		@OneToOne
		Thing thing;
	}

	@Entity(name = "MapsIdFirstThing")
	public static class FirstThing extends Thing {
		String description;
	}

	@Entity(name = "MapsIdSecondThing")
	public static class SecondThing extends Thing {
		Integer amount;
	}
}
