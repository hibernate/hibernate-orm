package org.hibernate.orm.test.generator.batch;

import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The identifier generator of an entity with a {@code @MapsId} association inserts a transient parent
 * on its own when it has no identifier yet, so {@code StatelessSession#insertMultiple} must not insert that
 * parent a second time, independent of the order of the entities in the list.
 * <p>
 * A child listed before a parent with a pre-generated identifier is not covered: no generator inserts the
 * parent early then, and the rows are inserted in the order of the list, which is the responsibility of the
 * caller.
 */
@SessionFactory
@DomainModel(annotatedClasses = {
		InsertMultipleMapsIdOrderTest.SeqParent.class,
		InsertMultipleMapsIdOrderTest.SeqChild.class,
		InsertMultipleMapsIdOrderTest.IdentityParent.class,
		InsertMultipleMapsIdOrderTest.IdentityChild.class,
})
class InsertMultipleMapsIdOrderTest {

	@Test
	void sequenceParentFirst(SessionFactoryScope scope) {
		final var parent = new SeqParent();
		parent.name = "parent";
		final var child = new SeqChild();
		child.name = "child";
		child.parent = parent;
		insertAndVerify( scope, List.of( parent, child ), "SeqParent", "SeqChild" );
	}

	@Test
	void identityParentFirst(SessionFactoryScope scope) {
		final var parent = new IdentityParent();
		parent.name = "parent";
		final var child = new IdentityChild();
		child.name = "child";
		child.parent = parent;
		insertAndVerify( scope, List.of( parent, child ), "IdentityParent", "IdentityChild" );
	}

	@Test
	void identityChildFirst(SessionFactoryScope scope) {
		final var parent = new IdentityParent();
		parent.name = "parent";
		final var child = new IdentityChild();
		child.name = "child";
		child.parent = parent;
		insertAndVerify( scope, List.of( child, parent ), "IdentityParent", "IdentityChild" );
	}

	private void insertAndVerify(SessionFactoryScope scope, List<?> entities, String parentName, String childName) {
		scope.getSessionFactory().getSchemaManager().truncateMappedObjects();
		scope.inStatelessTransaction( session -> session.insertMultiple( entities ) );
		scope.inTransaction( session -> {
			assertThat( session.createQuery( "select count(p) from " + parentName + " p", Long.class )
					.getSingleResult() ).isEqualTo( 1L );
			assertThat( session.createQuery( "select count(c) from " + childName + " c", Long.class )
					.getSingleResult() ).isEqualTo( 1L );
		} );
	}

	@Entity(name = "SeqParent")
	static class SeqParent {
		@Id
		@GeneratedValue
		Long id;
		String name;
	}

	@Entity(name = "SeqChild")
	static class SeqChild {
		@Id
		Long id;
		String name;
		@OneToOne
		@MapsId
		SeqParent parent;
	}

	@Entity(name = "IdentityParent")
	static class IdentityParent {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		String name;
	}

	@Entity(name = "IdentityChild")
	static class IdentityChild {
		@Id
		Long id;
		String name;
		@OneToOne
		@MapsId
		IdentityParent parent;
	}
}
