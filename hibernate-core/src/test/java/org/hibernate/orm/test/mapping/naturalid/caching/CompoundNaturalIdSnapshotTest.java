package org.hibernate.orm.test.mapping.naturalid.caching;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import org.hibernate.Hibernate;
import org.hibernate.annotations.NaturalId;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		CompoundNaturalIdSnapshotTest.Owner.class,
		CompoundNaturalIdSnapshotTest.Person.class
})
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-21328")
public class CompoundNaturalIdSnapshotTest {
	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void snapshotDoesNotInitializeLazyAssociation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Person person = new Person();
			person.id = 1L;
			person.name = "person";
			session.persist( person );
			final Owner owner = new Owner();
			owner.id = 1L;
			owner.code = "code";
			owner.person = person;
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Owner.class );
			final Object[] snapshot = (Object[]) persister.getNaturalIdentifierSnapshot( 1L, session );
			assertThat( snapshot[0] ).isEqualTo( "code" );
			assertThat( session.getIdentifier( snapshot[1] ) ).isEqualTo( 1L );
			assertThat( Hibernate.isInitialized( snapshot[1] ) ).isFalse();
			observer.assertQueries().hasSize( 1 );
			observer.assertQuery( 0 ).contains( "person_id" ).doesNotContain( " join ", ".name" );
		} );
	}

	@Entity(name = "CompoundLazySnapshotOwner")
	public static class Owner {
		@Id
		Long id;
		@NaturalId(mutable = true)
		String code;
		@NaturalId(mutable = true)
		@ManyToOne(fetch = FetchType.LAZY)
		Person person;
	}

	@Entity(name = "CompoundLazySnapshotPerson")
	public static class Person {
		@Id
		Long id;
		String name;
	}
}
