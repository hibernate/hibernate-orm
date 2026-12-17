package org.hibernate.orm.test.notfound;

import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import org.hibernate.FetchNotFoundException;
import org.hibernate.Hibernate;
import org.hibernate.ObjectNotFoundException;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = {
		MissingAssociationDiagnosticTest.Target.class,
		MissingAssociationDiagnosticTest.Owner.class,
		MissingAssociationDiagnosticTest.NotFoundOwner.class
})
@SessionFactory
@JiraKey("HHH-7604")
class MissingAssociationDiagnosticTest {
	@BeforeAll
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "insert into DiagnosticOwner (id, target_id) values (1, 42)" )
					.executeUpdate();
			session.createNativeMutationQuery( "insert into DiagnosticNotFoundOwner (id, target_id) values (1, 42)" )
					.executeUpdate();
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"from DiagnosticNotFoundOwner",
			"from DiagnosticNotFoundOwner o left join fetch o.target"
	})
	void identifiesAssociationForSelectAndJoinFetch(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var exception = assertThrows( FetchNotFoundException.class,
					() -> session.createQuery( hql, NotFoundOwner.class ).getResultList() );
			assertThat( exception ).hasMessage( "Association '" + NotFoundOwner.class.getName()
					+ ".target' references entity '" + Target.class.getName()
					+ "' with identifier '42', but no matching row was found" );
			assertThat( exception.getEntityName() ).isEqualTo( Target.class.getName() );
			assertThat( exception.getIdentifier() ).isEqualTo( 42L );
		} );
	}

	@Test
	void preservesOrdinaryLoadExceptionAndAddsAssociation(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var converted = assertThrows( EntityNotFoundException.class,
					() -> session.createQuery( "from DiagnosticOwner", Owner.class ).getResultList() );
			assertThat( converted.getCause() ).isInstanceOf( ObjectNotFoundException.class );
			final var exception = (ObjectNotFoundException) converted.getCause();
			assertThat( exception.getEntityName() ).isEqualTo( Target.class.getName() );
			assertThat( exception.getIdentifier() ).isEqualTo( 42L );
			assertThat( exception.getSuppressed() ).singleElement().satisfies(
					diagnostic -> assertThat( diagnostic ).hasMessage(
							"Could not fetch association '" + Owner.class.getName() + ".target'" )
			);
		} );
	}

	@Test
	void directProxyInitializationKeepsExistingException(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var proxy = session.getReference( Target.class, 42L );
			final var exception = assertThrows( ObjectNotFoundException.class, () -> Hibernate.initialize( proxy ) );
			assertThat( exception.getEntityName() ).isEqualTo( Target.class.getName() );
			assertThat( exception.getIdentifier() ).isEqualTo( 42L );
			assertThat( exception.getSuppressed() ).isEmpty();
		} );
	}

	@Entity(name = "DiagnosticTarget")
	static class Target {
		@Id Long id;
	}

	@Entity(name = "DiagnosticOwner")
	static class Owner {
		@Id Long id;
		@ManyToOne(optional = false)
		@JoinColumn(name = "target_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
		@Fetch(FetchMode.SELECT)
		Target target;
	}

	@Entity(name = "DiagnosticNotFoundOwner")
	static class NotFoundOwner {
		@Id Long id;
		@ManyToOne
		@JoinColumn(name = "target_id")
		@Fetch(FetchMode.SELECT)
		@NotFound(action = NotFoundAction.EXCEPTION)
		Target target;
	}
}
