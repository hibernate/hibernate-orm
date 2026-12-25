package org.hibernate.orm.test.id;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.CascadeType;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;

@JiraKey("HHH-12394")
@DomainModel(annotatedClasses = { DerivedKeyToNonPkTest.Assignee.class, DerivedKeyToNonPkTest.Task.class })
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

	@Entity(name = "Task_HHH12394")
	public static class Task {
		@Id
		String name;
		String project;
		String tid;
	}
}
