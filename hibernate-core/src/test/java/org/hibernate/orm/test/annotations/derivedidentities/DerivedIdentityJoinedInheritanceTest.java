package org.hibernate.orm.test.annotations.derivedidentities;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Adapted from Christian Beikov's reproducer in pull request #9610.
@JiraKey("HHH-7135")
@DomainModel(annotatedClasses = {
		DerivedIdentityJoinedInheritanceTest.Holder.class,
		DerivedIdentityJoinedInheritanceTest.Thing.class,
		DerivedIdentityJoinedInheritanceTest.FirstThing.class,
		DerivedIdentityJoinedInheritanceTest.SecondThing.class,
		DerivedIdentityJoinedInheritanceTest.ThirdThing.class
})
@SessionFactory
class DerivedIdentityJoinedInheritanceTest {
	@Test
	void persistDerivedIdentity(SessionFactoryScope scope) {
		final var holder = new Holder();
		scope.inTransaction( session -> {
			session.persist( holder );
			final var first = new FirstThing();
			first.holder = holder;
			first.description = "first";
			session.persist( first );
		} );
		scope.inTransaction( session -> {
			final var first = session.createQuery( "from DerivedFirstThing", FirstThing.class ).getSingleResult();
			assertEquals( holder.id, first.holder.id );
			assertEquals( "first", first.description );
		} );
	}

	@Test
	void persistExplicitMultilevelDerivedIdentity(SessionFactoryScope scope) {
		final var holder = new Holder();
		scope.inTransaction( session -> {
			session.persist( holder );
			final var third = new ThirdThing();
			third.holder = holder;
			third.amount = 12;
			third.label = "third";
			session.persist( third );
		} );
		scope.inTransaction( session -> {
			final var third = session.createQuery( "from DerivedThirdThing", ThirdThing.class ).getSingleResult();
			assertEquals( holder.id, third.holder.id );
			assertEquals( 12, third.amount );
			assertEquals( "third", third.label );
		} );
	}

	@Entity(name = "DerivedThing")
	@Inheritance(strategy = InheritanceType.JOINED)
	public abstract static class Thing {
		@Id
		@OneToOne
		@JoinColumn(name = "id")
		Holder holder;
	}

	@Entity(name = "DerivedHolder")
	public static class Holder {
		@Id
		@GeneratedValue
		Integer id;

		@OneToOne
		Thing thing;
	}

	@Entity(name = "DerivedFirstThing")
	public static class FirstThing extends Thing {
		String description;
	}

	@Entity(name = "DerivedSecondThing")
	@PrimaryKeyJoinColumn(name = "second_id", referencedColumnName = "id")
	public static class SecondThing extends Thing {
		Integer amount;
	}

	@Entity(name = "DerivedThirdThing")
	@PrimaryKeyJoinColumn(name = "third_id", referencedColumnName = "second_id")
	public static class ThirdThing extends SecondThing {
		String label;
	}
}
