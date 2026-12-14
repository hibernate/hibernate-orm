package org.hibernate.orm.test.bytecode.enhancement.callbacks;

import jakarta.persistence.Basic;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.LazyGroup;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A change that a {@link PreUpdate @PreUpdate} callback makes to a field of an embedded value
 * must be written when the entity has lazy basic attributes.
 */
@JiraKey("HHH-21318")
@DomainModel(annotatedClasses = {
		PreUpdateEmbeddedValueLazyTest.TwoGroups.class,
		PreUpdateEmbeddedValueLazyTest.OneGroup.class
})
@SessionFactory
@BytecodeEnhanced
public class PreUpdateEmbeddedValueLazyTest {

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void twoLazyGroups(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			TwoGroups entity = new TwoGroups();
			entity.id = 1L;
			entity.name = "initial";
			session.persist( entity );
		} );
		scope.inTransaction( session -> session.find( TwoGroups.class, 1L ).name = "changed" );
		scope.inTransaction( session -> {
			TwoGroups entity = session.find( TwoGroups.class, 1L );
			assertThat( entity.name ).isEqualTo( "changed" );
			assertThat( entity.audit.stamp ).isEqualTo( "pre-update" );
		} );
	}

	@Test
	void oneLazyGroup(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			OneGroup entity = new OneGroup();
			entity.id = 1L;
			entity.name = "initial";
			session.persist( entity );
		} );
		scope.inTransaction( session -> session.find( OneGroup.class, 1L ).name = "changed" );
		scope.inTransaction( session -> {
			OneGroup entity = session.find( OneGroup.class, 1L );
			assertThat( entity.name ).isEqualTo( "changed" );
			assertThat( entity.audit.stamp ).isEqualTo( "pre-update" );
		} );
	}

	@Test
	void twoLazyGroupsAutoFlushBeforeQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			TwoGroups entity = new TwoGroups();
			entity.id = 1L;
			entity.name = "initial";
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			session.find( TwoGroups.class, 1L ).name = "changed";
			assertThat( session.createSelectionQuery( "select e.audit.stamp from TwoGroups e where e.id = 1", String.class )
					.getSingleResult() ).isEqualTo( "pre-update" );
		} );
		scope.inTransaction( session -> {
			TwoGroups entity = session.find( TwoGroups.class, 1L );
			assertThat( entity.name ).isEqualTo( "changed" );
			assertThat( entity.audit.stamp ).isEqualTo( "pre-update" );
		} );
	}

	@Test
	void oneLazyGroupAutoFlushBeforeQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			OneGroup entity = new OneGroup();
			entity.id = 1L;
			entity.name = "initial";
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			session.find( OneGroup.class, 1L ).name = "changed";
			assertThat( session.createSelectionQuery( "select e.audit.stamp from OneGroup e where e.id = 1", String.class )
					.getSingleResult() ).isEqualTo( "pre-update" );
		} );
		scope.inTransaction( session -> {
			OneGroup entity = session.find( OneGroup.class, 1L );
			assertThat( entity.name ).isEqualTo( "changed" );
			assertThat( entity.audit.stamp ).isEqualTo( "pre-update" );
		} );
	}

	@Embeddable
	public static class Audit {
		String stamp = "initial";

		public void setStamp(String stamp) {
			this.stamp = stamp;
		}
	}

	@Entity(name = "TwoGroups")
	@Table(name = "two_groups")
	public static class TwoGroups {
		@Id
		Long id;
		String name;
		@Basic(fetch = FetchType.LAZY)
		@LazyGroup("a")
		String lazy1;
		@Basic(fetch = FetchType.LAZY)
		String lazy2;
		@Embedded
		Audit audit = new Audit();

		@PreUpdate
		void preUpdate() {
			audit.setStamp( "pre-update" );
		}
	}

	@Entity(name = "OneGroup")
	@Table(name = "one_group")
	public static class OneGroup {
		@Id
		Long id;
		String name;
		@Basic(fetch = FetchType.LAZY)
		String lazy1;
		@Basic(fetch = FetchType.LAZY)
		String lazy2;
		@Embedded
		Audit audit = new Audit();

		@PreUpdate
		void preUpdate() {
			audit.setStamp( "pre-update" );
		}
	}
}
