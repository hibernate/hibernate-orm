package org.hibernate.orm.test.bytecode.enhancement.basic;

import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import jakarta.persistence.Basic;
import jakarta.persistence.FetchType;
import org.hibernate.Hibernate;
import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A class and its superclass may each have a field with the same name while
/// the mapping has only one attribute of that name: under property access with
/// overriding accessors both fields are just backing fields. Enhanced code must
/// keep reading and writing the field it was compiled against.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = {
		SameNameFieldDispatchTest.Base.class,
		SameNameFieldDispatchTest.Thing.class,
		SameNameFieldDispatchTest.Root.class,
		SameNameFieldDispatchTest.Leaf.class,
		SameNameFieldDispatchTest.LabelBase.class,
		SameNameFieldDispatchTest.TransientHider.class,
		SameNameFieldDispatchTest.PlainSub.class,
		SameNameFieldDispatchTest.FinalBase.class,
		SameNameFieldDispatchTest.FinalHider.class
})
@SessionFactory
@BytecodeEnhanced
@EnhancementOptions(lazyLoading = true, inlineDirtyChecking = true, extendedEnhancement = true)
public class SameNameFieldDispatchTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	void lazyFinalInheritedFieldKeepsItsDeclaration(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new FinalHider( 1, "persistent" ) ) );
		scope.inTransaction( session -> {
			final var entity = session.find( FinalHider.class, 1 );
			assertThat( Hibernate.isPropertyInitialized( entity, "label" ) ).isFalse();
			assertThat( entity.label ).isEqualTo( "hidden" );
			assertThat( ((FinalBase) entity).label ).isEqualTo( "persistent" );
			assertThat( entity.label ).isEqualTo( "hidden" );
			assertThat( Hibernate.isPropertyInitialized( entity, "label" ) ).isTrue();
		} );
	}

	@MappedSuperclass
	@Access(AccessType.FIELD)
	static class FinalBase {
		@Id
		Integer id;
		@Basic(fetch = FetchType.LAZY)
		final String label;

		FinalBase() {
			label = null;
		}

		FinalBase(Integer id, String label) {
			this.id = id;
			this.label = label;
		}
	}

	@Entity(name = "FinalHider")
	static class FinalHider extends FinalBase {
		@Transient
		final String label = "hidden";

		FinalHider() {
		}

		FinalHider(Integer id, String label) {
			super( id, label );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void mappedSuperclassBackingField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var thing = new Thing();
			thing.setId( 1 );
			thing.setName( "thing" );
			thing.baseName( "base" );
			assertThat( thing.getName() ).isEqualTo( "thing" );
			assertThat( thing.baseName() ).isEqualTo( "base" );
			session.persist( thing );
		} );
		scope.inTransaction( session -> {
			final var thing = session.find( Thing.class, 1 );
			assertThat( thing.getName() ).isEqualTo( "thing" );
			// the field of the superclass is not persistent state
			assertThat( thing.baseName() ).isNull();
			thing.baseName( "other" );
			assertThat( thing.getName() ).isEqualTo( "thing" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void entitySuperclassBackingField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var leaf = new Leaf();
			leaf.setId( 1 );
			leaf.setName( "leaf" );
			leaf.rootName( "root" );
			assertThat( leaf.getName() ).isEqualTo( "leaf" );
			assertThat( leaf.rootName() ).isEqualTo( "root" );
			session.persist( leaf );
		} );
		scope.inTransaction( session -> {
			final var leaf = session.find( Leaf.class, 1 );
			assertThat( leaf.getName() ).isEqualTo( "leaf" );
			assertThat( leaf.rootName() ).isNull();
			leaf.setName( "changed" );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( Leaf.class, 1 ).getName() ).isEqualTo( "changed" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void transientFieldHidingInheritedField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hider = new TransientHider();
			hider.id = 1;
			// client access to the public field of each declaration
			hider.label = "transient";
			( (LabelBase) hider ).label = "persistent";
			assertThat( hider.label ).isEqualTo( "transient" );
			assertThat( ( (LabelBase) hider ).label ).isEqualTo( "persistent" );
			session.persist( hider );
		} );
		scope.inTransaction( session -> {
			final var hider = session.find( TransientHider.class, 1 );
			assertThat( ( (LabelBase) hider ).label ).isEqualTo( "persistent" );
			assertThat( hider.label ).isNull();
			hider.label = "ignored";
			( (LabelBase) hider ).label = "changed";
		} );
		scope.inTransaction( session -> {
			final var hider = session.find( TransientHider.class, 1 );
			assertThat( ( (LabelBase) hider ).label ).isEqualTo( "changed" );
			assertThat( hider.label ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldHidingNonManagedSuperclassField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var sub = new PlainSub();
			sub.id = 1;
			sub.name = "persistent";
			( (Plain) sub ).name = "plain";
			assertThat( sub.name ).isEqualTo( "persistent" );
			session.persist( sub );
		} );
		scope.inTransaction( session -> {
			final var sub = session.find( PlainSub.class, 1 );
			assertThat( sub.name ).isEqualTo( "persistent" );
			assertThat( ( (Plain) sub ).name ).isNull();
			( (Plain) sub ).name = "ignored";
			sub.name = "changed";
		} );
		scope.inTransaction( session -> {
			final var sub = session.find( PlainSub.class, 1 );
			assertThat( sub.name ).isEqualTo( "changed" );
			assertThat( ( (Plain) sub ).name ).isNull();
		} );
	}

	@MappedSuperclass
	public static class LabelBase {
		@Id
		public Integer id;
		public String label;
	}

	@Entity(name = "TransientHider")
	public static class TransientHider extends LabelBase {
		@Transient
		public String label;
	}

	public static class Plain {
		public String name;
	}

	@Entity(name = "PlainSub")
	public static class PlainSub extends Plain {
		@Id
		public Integer id;
		public String name;
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class Base {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		@Transient
		public String baseName() {
			return name;
		}

		public void baseName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Thing")
	@Access(AccessType.PROPERTY)
	public static class Thing extends Base {
		private String name;

		@Override
		public String getName() {
			return name;
		}

		@Override
		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Root")
	@Access(AccessType.PROPERTY)
	public static class Root {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public String rootName() {
			return name;
		}

		public void rootName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Leaf")
	@Access(AccessType.PROPERTY)
	public static class Leaf extends Root {
		private String name;

		@Override
		public String getName() {
			return name;
		}

		@Override
		public void setName(String name) {
			this.name = name;
		}
	}
}
