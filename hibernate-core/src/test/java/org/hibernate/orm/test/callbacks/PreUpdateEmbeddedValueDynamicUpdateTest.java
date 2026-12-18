package org.hibernate.orm.test.callbacks;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A change that a {@link PreUpdate @PreUpdate} callback makes to a field of an embedded value
 * must be written when only the dirty columns are updated.
 */
@JiraKey("HHH-21318")
@DomainModel(annotatedClasses = PreUpdateEmbeddedValueDynamicUpdateTest.Stamped.class)
@SessionFactory
public class PreUpdateEmbeddedValueDynamicUpdateTest {

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void dynamicUpdate(SessionFactoryScope scope) {
		persist( scope );
		scope.inTransaction( session -> session.find( Stamped.class, 1L ).name = "changed" );
		scope.inTransaction( session -> {
			Stamped entity = session.find( Stamped.class, 1L );
			assertThat( entity.name ).isEqualTo( "changed" );
			assertThat( entity.audit.stamp ).isEqualTo( "pre-update" );
		} );
	}

	@Test
	void callbackUndoesTheChange(SessionFactoryScope scope) {
		persist( scope );
		// the callback sets the stamp back, in place
		scope.inTransaction( session -> session.find( Stamped.class, 1L ).audit.stamp = "changed" );
		scope.inTransaction( session -> {
			Stamped entity = session.find( Stamped.class, 1L );
			assertThat( entity.name ).isEqualTo( "initial" );
			assertThat( entity.audit.stamp ).isEqualTo( "initial" );
		} );
	}

	@Test
	void autoFlushBeforeQuery(SessionFactoryScope scope) {
		persist( scope );
		scope.inTransaction( session -> {
			session.find( Stamped.class, 1L ).name = "changed";
			final String stamp = session.createSelectionQuery(
					"select e.audit.stamp from Stamped e where e.id = 1",
					String.class
			).getSingleResult();
			assertThat( stamp ).isEqualTo( "pre-update" );
		} );
		scope.inTransaction( session -> {
			Stamped entity = session.find( Stamped.class, 1L );
			assertThat( entity.name ).isEqualTo( "changed" );
			assertThat( entity.audit.stamp ).isEqualTo( "pre-update" );
		} );
	}

	private static void persist(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Stamped entity = new Stamped();
			entity.id = 1L;
			entity.name = "initial";
			session.persist( entity );
		} );
	}

	@Embeddable
	public static class Audit {
		String stamp = "initial";
	}

	@Entity(name = "Stamped")
	@Table(name = "stamped")
	@DynamicUpdate
	public static class Stamped {
		@Id
		Long id;
		String name;
		@Embedded
		Audit audit = new Audit();

		@PreUpdate
		void preUpdate() {
			if ( "changed".equals( audit.stamp ) ) {
				// don't allow a change of the stamp: set it back
				audit.stamp = "initial";
			}
			else {
				audit.stamp = "pre-update";
			}
		}
	}
}
