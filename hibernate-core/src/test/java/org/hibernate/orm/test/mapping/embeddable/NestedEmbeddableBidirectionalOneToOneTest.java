/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.mapping.embeddable;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A bidirectional one-to-one whose owning side is nested two embeddables deep.
 * Resolving the circular fetch from the unowned side used to loop forever while
 * the {@code SessionFactory} was being built.
 */
@JiraKey("HHH-17819")
@DomainModel(annotatedClasses = {
		NestedEmbeddableBidirectionalOneToOneTest.Person.class,
		NestedEmbeddableBidirectionalOneToOneTest.Passport.class
})
@SessionFactory
public class NestedEmbeddableBidirectionalOneToOneTest {

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var person = new Person();
			person.id = 1L;
			person.name = "Gavin";
			final var passport = new Passport();
			passport.id = 2L;
			passport.details = new Details();
			passport.details.holder = new Holder();
			passport.details.holder.person = person;
			person.passport = passport;
			session.persist( person );
			session.persist( passport );
		} );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void findUnownedSide(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var person = session.find( Person.class, 1L );
			assertThat( person.passport ).isNotNull();
			assertThat( person.passport.id ).isEqualTo( 2L );
			assertThat( person.passport.details.holder.person ).isSameAs( person );
		} );
	}

	@Test
	void findOwningSide(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var passport = session.find( Passport.class, 2L );
			final var person = passport.details.holder.person;
			assertThat( person.name ).isEqualTo( "Gavin" );
			assertThat( person.passport ).isSameAs( passport );
		} );
	}

	@Test
	void queryUnownedSide(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var person = session.createSelectionQuery( "from Person", Person.class ).getSingleResult();
			assertThat( person.passport.details.holder.person ).isSameAs( person );
		} );
	}

	@Entity(name = "Person")
	static class Person {
		@Id
		Long id;
		String name;
		@OneToOne(mappedBy = "details.holder.person")
		Passport passport;
	}

	@Entity(name = "Passport")
	static class Passport {
		@Id
		Long id;
		@Embedded
		Details details;
	}

	@Embeddable
	static class Details {
		@Embedded
		Holder holder;
	}

	@Embeddable
	static class Holder {
		@OneToOne
		Person person;
	}
}
