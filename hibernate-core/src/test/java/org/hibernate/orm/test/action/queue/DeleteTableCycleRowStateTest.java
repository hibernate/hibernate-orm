package org.hibernate.orm.test.action.queue;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.Hibernate;
import org.hibernate.action.queue.internal.constraint.ForeignKey;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.Immutable;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;

/// The root tables reach every child table through the hub, so each child's foreign key to its root is on a cycle and
/// the deletes are ordered by the rows they reference. These rows don't expose their references through the entity
/// state, so each child must still be deleted before its root.
@JiraKey("HHH-21334")
@DomainModel(annotatedClasses = {
		DeleteTableCycleRowStateTest.Root.class,
		DeleteTableCycleRowStateTest.Child.class,
		DeleteTableCycleRowStateTest.CodeChild.class,
		DeleteTableCycleRowStateTest.IdentifiedChild.class,
		DeleteTableCycleRowStateTest.TypedChild.class,
		DeleteTableCycleRowStateTest.FrozenChild.class,
		DeleteTableCycleRowStateTest.LiteChild.class,
		DeleteTableCycleRowStateTest.Box.class,
		DeleteTableCycleRowStateTest.Thing.class,
		DeleteTableCycleRowStateTest.BaseChild.class,
		DeleteTableCycleRowStateTest.RootedChild.class,
		DeleteTableCycleRowStateTest.PlainChild.class,
		DeleteTableCycleRowStateTest.LinkChild.class,
		DeleteTableCycleRowStateTest.PairRoot.class,
		DeleteTableCycleRowStateTest.PairAlias.class,
		DeleteTableCycleRowStateTest.PairChild.class,
		DeleteTableCycleRowStateTest.Hub.class
})
@SessionFactory
public class DeleteTableCycleRowStateTest {

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void removesUninitializedProxies(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "one" );
			session.persist( root );
			session.persist( new Child( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.getReference( Root.class, 1L );
			final Child child = session.getReference( Child.class, 2L );
			session.remove( root );
			session.remove( child );
			assertThat( Hibernate.isInitialized( root ) ).isFalse();
			assertThat( Hibernate.isInitialized( child ) ).isFalse();
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesUninitializedProxiesReferencedByUniqueKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "one" );
			session.persist( root );
			session.persist( new CodeChild( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.getReference( Root.class, 1L );
			final CodeChild child = session.getReference( CodeChild.class, 2L );
			session.remove( root );
			session.remove( child );
			assertThat( Hibernate.isInitialized( root ) ).isFalse();
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void takesARowForNullOnlyWhenNeitherItsTypeNorASubtypeWritesTheKey(SessionFactoryScope scope) {
		final List<ForeignKey> foreignKeys = scope.getSessionFactory().getMappingMetamodel().getConstraintModel()
				.getOutboundForeignKeysForTable( "row_state_base_child" );
		assertThat( foreignKeys ).singleElement()
				.satisfies( foreignKey -> assertThat( foreignKey.nullKeyEntityNames() ).containsExactly( PlainChild.class.getName() ) );
	}

	@Test
	void removesAChildAfterItsRootChangedTheReferencedUniqueKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "old" );
			session.persist( root );
			session.persist( new CodeChild( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.find( Root.class, 1L );
			final CodeChild child = session.find( CodeChild.class, 2L );
			root.code = "new";
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesAChildAfterItsRootChangedTheUniqueKeyAnEmbeddableReferences(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "old" );
			session.persist( root );
			session.persist( new LinkChild( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.find( Root.class, 1L );
			final LinkChild child = session.find( LinkChild.class, 2L );
			root.code = "new";
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesAChildWhoseRootAFilterHides(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( -1L, "hidden" );
			session.persist( root );
			session.persist( new Child( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			session.enableFilter( "visibleRoots" );
			final Child child = session.find( Child.class, 2L );
			assertThat( child.root ).isNull();
			session.disableFilter( "visibleRoots" );
			final Root root = session.find( Root.class, -1L );
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, -1L ) ).isNull() );
	}

	@Test
	void removesAChildIdentifiedByItsRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "one" );
			session.persist( root );
			final IdentifiedChild child = new IdentifiedChild( root );
			session.persist( child );
			session.flush();

			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesAChildMappingItsKeyColumnTwiceWithDifferentTypes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Root( 1L, "one" ) );
			session.persist( new TypedChild( 2L, 1 ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.find( Root.class, 1L );
			final TypedChild child = session.find( TypedChild.class, 2L );
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesAThingOwnedThroughAUnidirectionalOneToMany(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Box box = new Box( 1L );
			final Thing thing = new Thing( 2L );
			box.things.add( thing );
			session.persist( box );
			session.persist( thing );
		} );

		scope.inTransaction( session -> {
			final Box box = session.find( Box.class, 1L );
			final Thing thing = session.find( Thing.class, 2L );
			session.remove( box );
			session.remove( thing );
		} );

		scope.inTransaction( session -> assertThat( session.find( Box.class, 1L ) ).isNull() );
	}

	@Test
	void removesAnImmutableChildAfterItsRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "one" );
			session.persist( root );
			session.persist( new FrozenChild( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.find( Root.class, 1L );
			final FrozenChild child = session.find( FrozenChild.class, 2L );
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesAReadOnlyChildWhoseRootWasUnset(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "one" );
			session.persist( root );
			session.persist( new Child( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			session.setDefaultReadOnly( true );
			final Root root = session.find( Root.class, 1L );
			final Child child = session.find( Child.class, 2L );
			child.root = null;
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesAnotherEntityMappedToTheChildTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Root root = new Root( 1L, "one" );
			session.persist( root );
			session.persist( new Child( 2L, root ) );
		} );

		scope.inTransaction( session -> {
			final Root root = session.find( Root.class, 1L );
			final LiteChild child = session.find( LiteChild.class, 2L );
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( Root.class, 1L ) ).isNull() );
	}

	@Test
	void removesARootThroughAnotherEntityOrderingItsKeyColumnsDifferently(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final PairRoot root = new PairRoot( new PairId( 1L, 2L ) );
			session.persist( root );
			session.persist( new PairChild( 3L, root ) );
		} );

		scope.inTransaction( session -> {
			final PairAlias root = session.find( PairAlias.class, new SwappedId( 2L, 1L ) );
			final PairChild child = session.find( PairChild.class, 3L );
			session.remove( root );
			session.remove( child );
		} );

		scope.inTransaction( session -> assertThat( session.find( PairRoot.class, new PairId( 1L, 2L ) ) ).isNull() );
	}

	@Entity(name = "Root")
	@Table(name = "row_state_root")
	@FilterDef(name = "visibleRoots", applyToLoadByKey = true)
	@Filter(name = "visibleRoots", condition = "id > 0")
	public static class Root {
		@Id
		Long id;

		@Column(unique = true)
		String code;

		@ManyToOne(fetch = LAZY)
		Hub hub;

		Root() {
		}

		Root(Long id, String code) {
			this.id = id;
			this.code = code;
		}
	}

	@Entity(name = "Child")
	@Table(name = "row_state_child")
	public static class Child {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		Root root;

		Child() {
		}

		Child(Long id, Root root) {
			this.id = id;
			this.root = root;
		}
	}

	@Entity(name = "CodeChild")
	@Table(name = "row_state_code_child")
	public static class CodeChild {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "root_code", referencedColumnName = "code", updatable = false)
		Root root;

		CodeChild() {
		}

		CodeChild(Long id, Root root) {
			this.id = id;
			this.root = root;
		}
	}

	@Entity(name = "IdentifiedChild")
	@Table(name = "row_state_identified_child")
	public static class IdentifiedChild {
		@Id
		@ManyToOne(fetch = LAZY)
		Root root;

		IdentifiedChild() {
		}

		IdentifiedChild(Root root) {
			this.root = root;
		}
	}

	@Entity(name = "TypedChild")
	@Table(name = "row_state_typed_child")
	public static class TypedChild {
		@Id
		Long id;

		@ManyToOne(optional = false)
		@JoinColumn(name = "root_id", insertable = false, updatable = false)
		Root root;

		@Column(name = "root_id", nullable = false)
		Integer rootId;

		TypedChild() {
		}

		TypedChild(Long id, Integer rootId) {
			this.id = id;
			this.rootId = rootId;
		}
	}

	@Immutable
	@Entity(name = "FrozenChild")
	@Table(name = "row_state_frozen_child")
	public static class FrozenChild {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		Root root;

		FrozenChild() {
		}

		FrozenChild(Long id, Root root) {
			this.id = id;
			this.root = root;
		}
	}

	@Entity(name = "LiteChild")
	@Table(name = "row_state_child")
	public static class LiteChild {
		@Id
		Long id;
	}

	@Entity(name = "Box")
	@Table(name = "row_state_box")
	public static class Box {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		Hub hub;

		@OneToMany
		@JoinColumn(name = "box_id", nullable = false)
		List<Thing> things = new ArrayList<>();

		Box() {
		}

		Box(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Thing")
	@Table(name = "row_state_thing")
	public static class Thing {
		@Id
		Long id;

		Thing() {
		}

		Thing(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "BaseChild")
	@Table(name = "row_state_base_child")
	public static class BaseChild {
		@Id
		Long id;
	}

	@Entity(name = "RootedChild")
	public static class RootedChild extends BaseChild {
		@ManyToOne(fetch = LAZY)
		Root root;
	}

	@Entity(name = "PlainChild")
	public static class PlainChild extends BaseChild {
	}

	@Embeddable
	public static class RootLink {
		@ManyToOne
		@JoinColumn(name = "root_code", referencedColumnName = "code", updatable = false)
		Root root;
	}

	@Entity(name = "LinkChild")
	@Table(name = "row_state_link_child")
	public static class LinkChild {
		@Id
		Long id;

		@Embedded
		RootLink link = new RootLink();

		LinkChild() {
		}

		LinkChild(Long id, Root root) {
			this.id = id;
			this.link.root = root;
		}
	}

	@Embeddable
	public record PairId(@Column(name = "id_a") Long a, @Column(name = "id_b") Long b) {
	}

	@Embeddable
	public record SwappedId(@Column(name = "id_b") Long b, @Column(name = "id_a") Long a) {
	}

	@Entity(name = "PairRoot")
	@Table(name = "row_state_pair_root")
	public static class PairRoot {
		@EmbeddedId
		PairId id;

		@ManyToOne(fetch = LAZY)
		Hub hub;

		PairRoot() {
		}

		PairRoot(PairId id) {
			this.id = id;
		}
	}

	@Entity(name = "PairAlias")
	@Table(name = "row_state_pair_root")
	public static class PairAlias {
		@EmbeddedId
		SwappedId id;
	}

	@Entity(name = "PairChild")
	@Table(name = "row_state_pair_child")
	public static class PairChild {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		@JoinColumns({
				@JoinColumn(name = "root_a", referencedColumnName = "id_a"),
				@JoinColumn(name = "root_b", referencedColumnName = "id_b")
		})
		PairRoot root;

		PairChild() {
		}

		PairChild(Long id, PairRoot root) {
			this.id = id;
			this.root = root;
		}
	}

	@Entity(name = "Hub")
	@Table(name = "row_state_hub")
	public static class Hub {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		Child child;

		@ManyToOne(fetch = LAZY)
		CodeChild codeChild;

		@ManyToOne(fetch = LAZY)
		IdentifiedChild identifiedChild;

		@ManyToOne(fetch = LAZY)
		TypedChild typedChild;

		@ManyToOne(fetch = LAZY)
		FrozenChild frozenChild;

		@ManyToOne(fetch = LAZY)
		Thing thing;

		@ManyToOne(fetch = LAZY)
		LinkChild linkChild;

		@ManyToOne(fetch = LAZY)
		PairChild pairChild;
	}
}
