package org.hibernate.orm.test.mapping.duplicate;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The accepted shapes in which a class and its superclass have members with
/// the same name, of which only one is a persistent attribute. State is stored
/// to and loaded from that one declaration, and the other is left alone.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = {
		SameNameMemberRuntimeTest.PropertyBase.class,
		SameNameMemberRuntimeTest.Delegating.class,
		SameNameMemberRuntimeTest.Backed.class,
		SameNameMemberRuntimeTest.LabelBase.class,
		SameNameMemberRuntimeTest.TransientHider.class,
		SameNameMemberRuntimeTest.PlainSub.class,
		SameNameMemberRuntimeTest.TransientAccessorBase.class,
		SameNameMemberRuntimeTest.MappedBySubtype.class,
		SameNameMemberRuntimeTest.PlainAccessorSub.class,
		SameNameMemberRuntimeTest.NamedEntity.class,
		SameNameMemberRuntimeTest.SiblingRoot.class,
		SameNameMemberRuntimeTest.SiblingOne.class,
		SameNameMemberRuntimeTest.SiblingTwo.class,
		SameNameMemberRuntimeTest.Overriding.class,
		SameNameMemberRuntimeTest.GenericBase.class,
		SameNameMemberRuntimeTest.Specialized.class,
		SameNameMemberRuntimeTest.Node.class,
		SameNameMemberRuntimeTest.SpecialNode.class
})
@SessionFactory
public class SameNameMemberRuntimeTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overriddenAccessor(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new Delegating();
			entity.setId( 1 );
			entity.setName( "name" );
			session.persist( entity );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Delegating.class, 1 ).getName() ).isEqualTo( "name" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overriddenAccessorWithBackingField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new Backed();
			entity.setId( 1 );
			entity.setName( "sub" );
			entity.baseName( "base" );
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			final var entity = session.find( Backed.class, 1 );
			assertThat( entity.getName() ).isEqualTo( "sub" );
			assertThat( entity.baseName() ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void transientFieldHidingInheritedField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new TransientHider();
			entity.id = 1;
			entity.baseLabel( "persistent" );
			entity.label = "transient";
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			final var entity = session.find( TransientHider.class, 1 );
			assertThat( entity.baseLabel() ).isEqualTo( "persistent" );
			assertThat( entity.label ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldHidingNonManagedSuperclassField(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new PlainSub();
			entity.id = 1;
			entity.name = "persistent";
			entity.plainName( "plain" );
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			final var entity = session.find( PlainSub.class, 1 );
			assertThat( entity.name ).isEqualTo( "persistent" );
			assertThat( entity.plainName() ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void accessorOverridingTransientAccessor(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new MappedBySubtype();
			entity.setId( 1 );
			entity.setName( "name" );
			session.persist( entity );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( MappedBySubtype.class, 1 ).getName() ).isEqualTo( "name" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void accessorOverridingNonManagedAccessor(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new PlainAccessorSub();
			entity.setId( 1 );
			entity.setName( "name" );
			session.persist( entity );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( PlainAccessorSub.class, 1 ).getName() ).isEqualTo( "name" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void accessorImplementingInterfaceMethod(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new NamedEntity();
			entity.setId( 1 );
			entity.setName( "name" );
			session.persist( entity );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( NamedEntity.class, 1 ).getName() ).isEqualTo( "name" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void siblingSubclasses(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var one = new SiblingOne();
			one.id = 1;
			one.code = "one";
			session.persist( one );
			final var two = new SiblingTwo();
			two.id = 2;
			two.code = "two";
			session.persist( two );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( SiblingOne.class, 1 ).code ).isEqualTo( "one" );
			assertThat( session.find( SiblingTwo.class, 2 ).code ).isEqualTo( "two" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void attributeOverride(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new Overriding();
			entity.id = 1;
			entity.baseLabel( "label" );
			session.persist( entity );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Overriding.class, 1 ).baseLabel() ).isEqualTo( "label" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void specializedGenericAttribute(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new Specialized();
			entity.id = 1;
			entity.content = "content";
			session.persist( entity );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Specialized.class, 1 ).content ).isEqualTo( "content" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void covariantOverride(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new SpecialNode();
			parent.setId( 1 );
			session.persist( parent );
			final var child = new SpecialNode();
			child.setId( 2 );
			child.setParent( parent );
			session.persist( child );
		} );
		scope.inTransaction( session -> {
			final var child = session.find( SpecialNode.class, 2 );
			assertThat( child.getParent().getId() ).isEqualTo( 1 );
		} );
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class PropertyBase {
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

		public String baseName() {
			return name;
		}

		public void baseName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Delegating")
	@Access(AccessType.PROPERTY)
	public static class Delegating extends PropertyBase {
		@Override
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	@Entity(name = "Backed")
	@Access(AccessType.PROPERTY)
	public static class Backed extends PropertyBase {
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

	@MappedSuperclass
	public static class LabelBase {
		@Id
		Integer id;
		private String label;

		public String baseLabel() {
			return label;
		}

		public void baseLabel(String label) {
			this.label = label;
		}
	}

	@Entity(name = "TransientHider")
	public static class TransientHider extends LabelBase {
		@Transient
		String label;
	}

	public static class Plain {
		private String name;

		public String plainName() {
			return name;
		}

		public void plainName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "PlainSub")
	public static class PlainSub extends Plain {
		@Id
		Integer id;
		String name;
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class TransientAccessorBase {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@Transient
		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "MappedBySubtype")
	@Access(AccessType.PROPERTY)
	public static class MappedBySubtype extends TransientAccessorBase {
		@Override
		@Column(name = "sub_name")
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	public static class PlainAccessors {
		private String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "PlainAccessorSub")
	@Access(AccessType.PROPERTY)
	public static class PlainAccessorSub extends PlainAccessors {
		private Integer id;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@Override
		@Column(name = "plain_name")
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	public interface Named {
		String getName();
	}

	@Entity(name = "NamedEntity")
	@Access(AccessType.PROPERTY)
	public static class NamedEntity implements Named {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@Override
		@Column(name = "the_name")
		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "SiblingRoot")
	public static class SiblingRoot {
		@Id
		Integer id;
	}

	@Entity(name = "SiblingOne")
	public static class SiblingOne extends SiblingRoot {
		String code;
	}

	@Entity(name = "SiblingTwo")
	public static class SiblingTwo extends SiblingRoot {
		String code;
	}

	@Entity(name = "Overriding")
	@AttributeOverride(name = "label", column = @Column(name = "overridden_label"))
	public static class Overriding extends LabelBase {
	}

	@MappedSuperclass
	public static class GenericBase<T> {
		@Id
		Integer id;
		T content;
	}

	@Entity(name = "Specialized")
	public static class Specialized extends GenericBase<String> {
	}

	@Entity(name = "Node")
	@Access(AccessType.PROPERTY)
	public static class Node {
		private Integer id;
		private Node parent;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@ManyToOne
		public Node getParent() {
			return parent;
		}

		public void setParent(Node parent) {
			this.parent = parent;
		}
	}

	@Entity(name = "SpecialNode")
	@Access(AccessType.PROPERTY)
	public static class SpecialNode extends Node {
		@Override
		public SpecialNode getParent() {
			return (SpecialNode) super.getParent();
		}
	}
}
