package org.hibernate.orm.test.embeddable;

import java.io.Serializable;
import java.util.Objects;

import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The database snapshot of an entity holds the state of its embedded attributes,
 * and it can be read, and used by its consumers, when an embeddable holds an
 * association to an entity with a composite key or a polymorphic embeddable.
 */
@DomainModel(
		annotatedClasses = {
				EmbeddedAttributeSnapshotTest.Item.class,
				EmbeddedAttributeSnapshotTest.Owner.class,
				EmbeddedAttributeSnapshotTest.Holder.class,
				EmbeddedAttributeSnapshotTest.Shelf.class,
				EmbeddedAttributeSnapshotTest.Inner.class,
				EmbeddedAttributeSnapshotTest.SubInner.class,
				EmbeddedAttributeSnapshotTest.Account.class
		}
)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@SessionFactory
@JiraKey("HHH-21328")
public class EmbeddedAttributeSnapshotTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testPersistReferenceToDetachedEntityWithEmbeddedCompositeForeignKey(SessionFactoryScope scope) {
		final Owner owner = scope.fromTransaction( session -> {
			final Item item = new Item( new ItemId( "A", 1 ), "lamp" );
			session.persist( item );
			final Owner o = new Owner( 1L, new Detail( "note", item ) );
			session.persist( o );
			return o;
		} );

		scope.inTransaction( session -> session.persist( new Holder( 1L, owner ) ) );

		scope.inTransaction( session -> {
			final Object[] snapshot = snapshot( session, Owner.class, 1L );
			final int detailIndex = attributeIndex( session, Owner.class, "detail" );
			assertThat( (Object[]) snapshot[detailIndex] ).hasSize( 2 ).contains( "note" );

			final Holder holder = session.find( Holder.class, 1L );
			assertThat( holder.owner.detail.note ).isEqualTo( "note" );
			assertThat( holder.owner.detail.item.id ).isEqualTo( new ItemId( "A", 1 ) );
		} );
	}

	@Test
	@JiraKey("HHH-21357")
	public void testSnapshotOfPolymorphicEmbeddableNestedInEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Shelf( 1L, new Outer( "top", new SubInner( "red", 3 ) ) ) ) );

		scope.inTransaction( session -> {
			final Object[] snapshot = snapshot( session, Shelf.class, 1L );
			final Object[] outer = (Object[]) snapshot[attributeIndex( session, Shelf.class, "outer" )];
			assertThat( outer ).hasSize( 2 ).contains( "top" );
			assertThat( (Object[]) outer[0] ).containsExactly( "red", 3, SubInner.class );

			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Shelf.class );
			final Shelf shelf = session.find( Shelf.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( shelf ), shelf, session ) ).isNull();
			((SubInner) shelf.outer.inner).thickness = 4;
			assertThat( persister.findModified( snapshot, persister.getValues( shelf ), shelf, session ) )
					.containsExactly( attributeIndex( session, Shelf.class, "outer" ) );
		} );
	}

	@Test
	@JiraKey("HHH-21357")
	public void testSnapshotDetectsPolymorphicSubtypeChange(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Shelf( 1L, new Outer( "top", new SubInner( "red", null ) ) ) ) );
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Shelf.class );
			final Object[] snapshot = snapshot( session, Shelf.class, 1L );
			final int outerIndex = attributeIndex( session, Shelf.class, "outer" );
			assertThat( (Object[]) ((Object[]) snapshot[outerIndex])[0] )
					.containsExactly( "red", null, SubInner.class );
			final Shelf shelf = session.find( Shelf.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( shelf ), shelf, session ) ).isNull();
			// The values are unchanged, but the concrete subtype is different.
			shelf.outer.inner = new Inner( "red" );
			assertThat( persister.findModified( snapshot, persister.getValues( shelf ), shelf, session ) )
					.containsExactly( outerIndex );
		} );
	}

	@Test
	@JiraKey("HHH-21357")
	public void testSnapshotIgnoresAttributesOfOtherSubtype(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Shelf( 1L, new Outer( "top", new Inner( "red" ) ) ) ) );
		scope.inTransaction( session -> session.createNativeMutationQuery( "update SNAPSHOT_SHELF set thickness=7 where id=1" ).executeUpdate() );
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Shelf.class );
			final Object[] snapshot = snapshot( session, Shelf.class, 1L );
			final Object[] outer = (Object[]) snapshot[attributeIndex( session, Shelf.class, "outer" )];
			assertThat( (Object[]) outer[0] ).containsExactly( "red", null, Inner.class );
			final Shelf shelf = session.find( Shelf.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( shelf ), shelf, session ) ).isNull();
		} );
	}

	@Test
	public void testRemoveDetachedEntityWithCachedMutableEmbeddedNaturalId(SessionFactoryScope scope) {
		final Account account = scope.fromTransaction( session -> {
			final Account a = new Account( 1L, new Handle( "example.org", "jane" ) );
			session.persist( a );
			return a;
		} );

		scope.inTransaction( session -> session.remove( account ) );

		scope.inTransaction( session -> assertThat( session.find( Account.class, 1L ) ).isNull() );
	}

	private static Object[] snapshot(
			SessionImplementor session, Class<?> entityClass, Object id) {
		final EntityPersister persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( entityClass );
		return session.getPersistenceContextInternal().getDatabaseSnapshot( id, persister );
	}

	private static int attributeIndex(
			SessionImplementor session, Class<?> entityClass, String attributeName) {
		return session.getFactory().getMappingMetamodel().getEntityDescriptor( entityClass )
				.findAttributeMapping( attributeName ).getStateArrayPosition();
	}


	@Embeddable
	public static class ItemId implements Serializable {
		String code;
		Integer variant;

		public ItemId() {
		}

		public ItemId(String code, Integer variant) {
			this.code = code;
			this.variant = variant;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof ItemId other
				&& Objects.equals( code, other.code )
				&& Objects.equals( variant, other.variant );
		}

		@Override
		public int hashCode() {
			return Objects.hash( code, variant );
		}
	}

	@Entity(name = "Item")
	@Table(name = "SNAPSHOT_ITEM")
	public static class Item {
		@EmbeddedId
		ItemId id;

		String name;

		public Item() {
		}

		public Item(ItemId id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Embeddable
	public static class Detail {
		String note;

		@ManyToOne
		Item item;

		public Detail() {
		}

		public Detail(String note, Item item) {
			this.note = note;
			this.item = item;
		}
	}

	@Entity(name = "Owner")
	@Table(name = "SNAPSHOT_OWNER")
	public static class Owner {
		@Id
		Long id;

		@Embedded
		Detail detail;

		public Owner() {
		}

		public Owner(Long id, Detail detail) {
			this.id = id;
			this.detail = detail;
		}
	}

	@Entity(name = "Holder")
	@Table(name = "SNAPSHOT_HOLDER")
	public static class Holder {
		@Id
		Long id;

		@ManyToOne
		Owner owner;

		public Holder() {
		}

		public Holder(Long id, Owner owner) {
			this.id = id;
			this.owner = owner;
		}
	}

	@Embeddable
	@DiscriminatorValue("inner")
	@DiscriminatorColumn(name = "inner_type")
	public static class Inner {
		String color;

		public Inner() {
		}

		public Inner(String color) {
			this.color = color;
		}
	}

	@Embeddable
	@DiscriminatorValue("sub")
	public static class SubInner extends Inner {
		Integer thickness;

		public SubInner() {
		}

		public SubInner(String color, Integer thickness) {
			super( color );
			this.thickness = thickness;
		}
	}

	@Embeddable
	public static class Outer {
		String label;

		@Embedded
		Inner inner;

		public Outer() {
		}

		public Outer(String label, Inner inner) {
			this.label = label;
			this.inner = inner;
		}
	}

	@Entity(name = "Shelf")
	@Table(name = "SNAPSHOT_SHELF")
	public static class Shelf {
		@Id
		Long id;

		@Embedded
		Outer outer;

		public Shelf() {
		}

		public Shelf(Long id, Outer outer) {
			this.id = id;
			this.outer = outer;
		}
	}

	@Embeddable
	public static class Handle {
		String host;
		String name;

		public Handle() {
		}

		public Handle(String host, String name) {
			this.host = host;
			this.name = name;
		}
	}

	@Entity(name = "Account")
	@Table(name = "SNAPSHOT_ACCOUNT")
	@NaturalIdCache
	public static class Account {
		@Id
		Long id;

		@NaturalId(mutable = true)
		@Embedded
		Handle handle;

		public Account() {
		}

		public Account(Long id, Handle handle) {
			this.id = id;
			this.handle = handle;
		}
	}
}
