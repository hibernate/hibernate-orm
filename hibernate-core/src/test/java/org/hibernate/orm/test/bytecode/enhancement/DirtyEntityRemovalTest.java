package org.hibernate.orm.test.bytecode.enhancement;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		DirtyEntityRemovalTest.Parent.class,
		DirtyEntityRemovalTest.Child.class,
		DirtyEntityRemovalTest.CycleNode.class
})
@SessionFactory(useCollectingStatementInspector = true)
@BytecodeEnhanced(runNotEnhancedAsWell = true, testEnhancedClasses = {
		DirtyEntityRemovalTest.Parent.class,
		DirtyEntityRemovalTest.Child.class,
		DirtyEntityRemovalTest.CycleNode.class
})
@Jira("https://hibernate.atlassian.net/browse/HHH-20203")
class DirtyEntityRemovalTest {
	@Test
	void removeDirtyChildBeforeFlush(SessionFactoryScope scope) {
		persistParentAndChild( scope );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		try {
			scope.inTransaction( session -> {
				final var child = session.find( Child.class, "b1" );
				child.getParent().children.remove( child );
				child.setParent( null );
				session.remove( child );
			} );
			inspector.assertNoUpdate();
			scope.inTransaction( session -> {
				assertNull( session.find( Child.class, "b1" ) );
				assertTrue( session.find( Parent.class, "a1" ).children.isEmpty() );
			} );
		}
		finally {
			cleanUp( scope );
		}
	}

	@Test
	void flushDirtyChildBeforeRemoval(SessionFactoryScope scope) {
		persistParentAndChild( scope );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		try {
			scope.inTransaction( session -> {
				final var child = session.find( Child.class, "b1" );
				child.getParent().children.remove( child );
				child.setParent( null );
				session.flush();
				assertTrue( inspector.getSqlQueries().stream().anyMatch( sql -> sql.toLowerCase( Locale.ROOT ).startsWith( "update" ) ) );
				assertNull( session.createNativeQuery( "select parent_id from DirtyRemovalChild where id = :id", String.class )
						.setParameter( "id", child.id ).getSingleResult() );
				session.remove( child );
			} );
			scope.inTransaction( session -> assertNull( session.find( Child.class, "b1" ) ) );
		}
		finally {
			cleanUp( scope );
		}
	}

	@Test
	void removeCyclicReferencesRequiresNullification(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var first = new CycleNode( 1 );
			final var second = new CycleNode( 2 );
			session.persist( first );
			session.persist( second );
			session.flush();
			first.setPeer( second );
			second.setPeer( first );
		} );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		try {
			scope.inTransaction( session -> {
				final var first = session.find( CycleNode.class, 1 );
				final var second = session.find( CycleNode.class, 2 );
				session.remove( first );
				session.remove( second );
			} );
			final var queries = inspector.getSqlQueries().stream().map( sql -> sql.toLowerCase( Locale.ROOT ) ).toList();
			final int update = queries.indexOf( queries.stream().filter( sql -> sql.startsWith( "update" ) ).findFirst().orElseThrow() );
			final int delete = queries.indexOf( queries.stream().filter( sql -> sql.startsWith( "delete" ) ).findFirst().orElseThrow() );
			assertTrue( update < delete );
			scope.inTransaction( session -> assertEquals( 0L,
					session.createQuery( "select count(n) from DirtyRemovalCycleNode n", Long.class ).getSingleResult() ) );
		}
		finally {
			scope.inTransaction( session -> {
				session.createMutationQuery( "update DirtyRemovalCycleNode set peer = null" ).executeUpdate();
				session.createMutationQuery( "delete from DirtyRemovalCycleNode" ).executeUpdate();
			} );
		}
	}

	private void persistParentAndChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent();
			parent.id = "a1";
			final var child = new Child();
			child.id = "b1";
			parent.children.add( child );
			child.setParent( parent );
			session.persist( parent );
			session.persist( child );
		} );
	}

	private void cleanUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from DirtyRemovalChild" ).executeUpdate();
			session.createMutationQuery( "delete from DirtyRemovalParent" ).executeUpdate();
		} );
	}

	@Entity(name = "DirtyRemovalParent")
	static class Parent {
		@Id
		String id;

		@OneToMany(mappedBy = "parent", cascade = CascadeType.ALL)
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "DirtyRemovalChild")
	@Table(name = "DirtyRemovalChild")
	static class Child {
		@Id
		String id;

		@ManyToOne
		@JoinColumn(name = "parent_id")
		Parent parent;

		Parent getParent() {
			return parent;
		}

		void setParent(Parent parent) {
			this.parent = parent;
		}
	}
	@Entity(name = "DirtyRemovalCycleNode")
	static class CycleNode {
		@Id
		Integer id;

		@ManyToOne
		CycleNode peer;

		CycleNode() {
		}

		CycleNode(Integer id) {
			this.id = id;
		}

		void setPeer(CycleNode peer) {
			this.peer = peer;
		}
	}
}
