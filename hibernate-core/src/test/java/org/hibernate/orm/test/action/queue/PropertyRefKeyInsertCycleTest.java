package org.hibernate.orm.test.action.queue;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;

/// The not-null foreign key `keyed_owner.target_code` references a unique column rather than the primary key, so the
/// owning side counts as optional. The insert cycle must still be broken at the nullable `keyed_target.back_id`.
/// The class names make the owning side visited before the inverse side.
@JiraKey("HHH-21327")
@DomainModel(annotatedClasses = {
		PropertyRefKeyInsertCycleTest.Owner.class,
		PropertyRefKeyInsertCycleTest.Target.class
})
@SessionFactory
public class PropertyRefKeyInsertCycleTest {

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void insertsAnOwnerAndTheTargetItReferencesByCodeInOneFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Target target = new Target( 1L, "one" );
			final Owner owner = new Owner( 2L, target );
			target.back = owner;
			session.persist( target );
			session.persist( owner );
		} );

		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select o.target.id from Owner o where o.id = 2", Long.class )
					.getSingleResult() ).isEqualTo( 1L );
			assertThat( session.createSelectionQuery( "select t.back.id from Target t where t.id = 1", Long.class )
					.getSingleResult() ).isEqualTo( 2L );
		} );
	}

	@Entity(name = "Owner")
	@Table(name = "keyed_owner")
	public static class Owner {
		@Id
		Long id;

		@OneToOne(optional = false)
		@JoinColumn(name = "target_code", referencedColumnName = "code", nullable = false)
		Target target;

		Owner() {
		}

		Owner(Long id, Target target) {
			this.id = id;
			this.target = target;
		}
	}

	@Entity(name = "Target")
	@Table(name = "keyed_target")
	public static class Target {
		@Id
		Long id;

		@Column(nullable = false, unique = true)
		String code;

		@OneToOne(mappedBy = "target", fetch = LAZY)
		Owner owner;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "back_id")
		Owner back;

		Target() {
		}

		Target(Long id, String code) {
			this.id = id;
			this.code = code;
		}
	}
}
