package org.hibernate.orm.test.id;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.OneToOne;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@JiraKey("HHH-12394")
@DomainModel(annotatedClasses = {
		DerivedKeyToNonPkTest.Assignee.class, DerivedKeyToNonPkTest.Task.class,
		DerivedKeyToNonPkTest.PrimaryAssignee.class, DerivedKeyToNonPkTest.PrimaryTask.class,
		DerivedKeyToNonPkTest.ConstraintAssignee.class, DerivedKeyToNonPkTest.UnconstrainedAssignee.class
})
@SessionFactory
public class DerivedKeyToNonPkTest {
	@Test
	void loadsTaskByNonPrimaryKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Task task = new Task();
			task.name = "task";
			task.project = "p1";
			task.tid = "t1";
			session.persist( task );
			Assignee assignee = new Assignee();
			assignee.pid = "p1";
			assignee.tid = "t1";
			session.persist( assignee );
		} );
		scope.inTransaction( session -> {
			Assignee assignee = session.find( Assignee.class, new AssigneeId( "p1", "t1" ) );
			assertNotNull( assignee );
			assertNotNull( assignee.task, "task not loaded" );
			assertEquals( "task", assignee.task.name );
		} );
	}

	@Test
	void matchesBothAlternateKeyColumns(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( task( "cross1", "p2", "t2" ) );
			session.persist( task( "cross2", "p2", "t3" ) );
			session.persist( task( "cross3", "p3", "t2" ) );
			Assignee first = new Assignee();
			first.pid = "p2";
			first.tid = "t2";
			session.persist( first );
			Assignee second = new Assignee();
			second.pid = "p2";
			second.tid = "t3";
			session.persist( second );
			Assignee third = new Assignee();
			third.pid = "p3";
			third.tid = "t2";
			session.persist( third );
		} );
		scope.inTransaction( session -> {
			assertEquals( "cross1", session.find( Assignee.class, new AssigneeId( "p2", "t2" ) ).task.name );
			assertEquals( "cross2", session.find( Assignee.class, new AssigneeId( "p2", "t3" ) ).task.name );
			assertEquals( "cross3", session.find( Assignee.class, new AssigneeId( "p3", "t2" ) ).task.name );
		} );
	}

	@Test
	void preservesSharedPrimaryKeyBinding(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			PrimaryTask task = new PrimaryTask();
			task.name = "primary";
			session.persist( task );
			PrimaryAssignee assignee = new PrimaryAssignee();
			assignee.name = "primary";
			session.persist( assignee );
		} );
		scope.inTransaction( session -> {
			assertEquals( "primary", session.find( PrimaryAssignee.class, "primary" ).task.name );
		} );
		assertInstanceOf( org.hibernate.mapping.OneToOne.class, scope.getMetadataImplementor()
				.getEntityBinding( PrimaryAssignee.class.getName() ).getProperty( "task" ).getValue() );
	}

	@Test
	void bindsReadOnlyLogicalAssociationAndPreservesForeignKeyMetadata(SessionFactoryScope scope) {
		final var metadata = scope.getMetadataImplementor();
		final var property = metadata.getEntityBinding( Assignee.class.getName() ).getProperty( "task" );
		assertFalse( property.isInsertable() );
		assertFalse( property.isUpdatable() );
		final var value = assertInstanceOf( org.hibernate.mapping.ManyToOne.class, property.getValue() );
		assertTrue( value.isLogicalOneToOne() );
		assertFalse( value.isReferenceToPrimaryKey() );
		assertNotNull( value.getReferencedPropertyName() );
		final var targetColumns = metadata.getEntityBinding( Task.class.getName() )
				.getProperty( value.getReferencedPropertyName() ).getValue().getColumns();
		final var sourceColumns = value.getColumns();
		assertEquals( 2, sourceColumns.size() );
		assertEquals( 2, targetColumns.size() );
		Map<String, String> pairs = new HashMap<>();
		for ( int i = 0; i < sourceColumns.size(); i++ ) {
			pairs.put( sourceColumns.get( i ).getName(), targetColumns.get( i ).getName() );
		}
		assertEquals( Map.of( "pid", "project", "tid", "tid" ), pairs );
		final var constrained = assertInstanceOf( org.hibernate.mapping.ManyToOne.class, metadata
				.getEntityBinding( ConstraintAssignee.class.getName() ).getProperty( "task" ).getValue() );
		assertTrue( constrained.isForeignKeyEnabled() );
		assertEquals( "fk_hhh12394_alt", constrained.getForeignKeyName() );
		final var unconstrained = assertInstanceOf( org.hibernate.mapping.ManyToOne.class, metadata
				.getEntityBinding( UnconstrainedAssignee.class.getName() ).getProperty( "task" ).getValue() );
		assertFalse( unconstrained.isForeignKeyEnabled() );
	}

	private static Task task(String name, String project, String tid) {
		Task task = new Task();
		task.name = name;
		task.project = project;
		task.tid = tid;
		return task;
	}

	public static class AssigneeId implements Serializable {
		String pid;
		String tid;

		public AssigneeId() {
		}

		public AssigneeId(String pid, String tid) {
			this.pid = pid;
			this.tid = tid;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof AssigneeId id && Objects.equals( pid, id.pid ) && Objects.equals( tid, id.tid );
		}

		@Override
		public int hashCode() {
			return Objects.hash( pid, tid );
		}
	}

	@Entity(name = "Assignee_HHH12394")
	@IdClass(AssigneeId.class)
	public static class Assignee {
		@Id
		String pid;
		@Id
		String tid;

		@OneToOne(cascade = CascadeType.ALL)
		@JoinColumns({
				@JoinColumn(name = "pid", referencedColumnName = "project", insertable = false, updatable = false),
				@JoinColumn(name = "tid", referencedColumnName = "tid", insertable = false, updatable = false)
		})
		Task task;
	}

	@Entity(name = "PrimaryAssignee_HHH12394")
	public static class PrimaryAssignee {
		@Id
		String name;
		@OneToOne
		@JoinColumn(name = "name", referencedColumnName = "name", insertable = false, updatable = false)
		PrimaryTask task;
	}

	@Entity(name = "PrimaryTask_HHH12394")
	public static class PrimaryTask {
		@Id
		String name;
	}

	@Entity(name = "ConstraintAssignee_HHH12394")
	@IdClass(AssigneeId.class)
	public static class ConstraintAssignee {
		@Id
		String pid;
		@Id
		String tid;
		@OneToOne
		@JoinColumns(value = {
				@JoinColumn(name = "pid", referencedColumnName = "project", insertable = false, updatable = false),
				@JoinColumn(name = "tid", referencedColumnName = "tid", insertable = false, updatable = false)
		}, foreignKey = @ForeignKey(name = "fk_hhh12394_alt"))
		Task task;
	}

	@Entity(name = "UnconstrainedAssignee_HHH12394")
	@IdClass(AssigneeId.class)
	public static class UnconstrainedAssignee {
		@Id
		String pid;
		@Id
		String tid;
		@OneToOne
		@JoinColumns(value = {
				@JoinColumn(name = "pid", referencedColumnName = "project", insertable = false, updatable = false),
				@JoinColumn(name = "tid", referencedColumnName = "tid", insertable = false, updatable = false)
		}, foreignKey = @ForeignKey(value = ConstraintMode.NO_CONSTRAINT))
		Task task;
	}

	@Entity(name = "Task_HHH12394")
	public static class Task {
		@Id
		String name;
		String project;
		String tid;
	}
}
