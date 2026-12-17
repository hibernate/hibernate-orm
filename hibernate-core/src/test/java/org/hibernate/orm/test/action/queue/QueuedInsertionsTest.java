package org.hibernate.orm.test.action.queue;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.event.spi.EventSource;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Inserts that wait for the flush are kept once each, also when
/// the same entity is reached again by persist or by a cascade.
@DomainModel(annotatedClasses = {
		QueuedInsertionsTest.Parent.class,
		QueuedInsertionsTest.Child.class
})
@SessionFactory
@JiraKey("HHH-21319")
public class QueuedInsertionsTest {

	@Test
	void manyQueuedInsertions(SessionFactoryScope scope) {
		final int parents = 2_000;
		scope.inTransaction( session -> {
			for ( int i = 0; i < parents; i++ ) {
				final Parent parent = new Parent();
				final Child child = new Child();
				parent.addChild( child );
				session.persist( parent );
				// already managed, must not be queued a second time
				session.persist( parent );
				session.persist( child );
			}
			assertEquals( parents * 2,
					session.unwrap( EventSource.class ).getActionQueue().numberOfInsertions() );
		} );
		scope.inTransaction( session -> {
			assertEquals( (long) parents,
					session.createSelectionQuery( "select count(*) from Parent", Long.class ).getSingleResult() );
			assertEquals( (long) parents,
					session.createSelectionQuery( "select count(*) from Child", Long.class ).getSingleResult() );
		} );
	}

	@Test
	void insertionsAfterFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Parent first = new Parent();
			session.persist( first );
			session.flush();
			assertEquals( 0, session.unwrap( EventSource.class ).getActionQueue().numberOfInsertions() );

			final Parent second = new Parent();
			second.addChild( new Child() );
			session.persist( second );
			assertEquals( 2, session.unwrap( EventSource.class ).getActionQueue().numberOfInsertions() );
		} );
		scope.inTransaction( session -> assertEquals( 2L,
				session.createSelectionQuery( "select count(*) from Parent", Long.class ).getSingleResult() ) );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Entity(name = "Parent")
	public static class Parent {
		@Id
		@GeneratedValue
		Long id;

		@OneToMany(mappedBy = "parent", cascade = CascadeType.ALL)
		List<Child> children = new ArrayList<>();

		void addChild(Child child) {
			child.parent = this;
			children.add( child );
		}
	}

	@Entity(name = "Child")
	public static class Child {
		@Id
		@GeneratedValue
		Long id;

		@ManyToOne
		Parent parent;
	}
}
