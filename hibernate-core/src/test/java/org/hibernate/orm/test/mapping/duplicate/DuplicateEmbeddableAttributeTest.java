package org.hibernate.orm.test.mapping.duplicate;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.AnnotationException;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Property;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// An embeddable may not declare or inherit two persistent attributes with the
/// same name, however it is used. Since every subtype of an embeddable is
/// stored in the one embedded value, that includes its sibling subtypes.
///
/// @author Steve Ebersole
@ServiceRegistry
public class DuplicateEmbeddableAttributeTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredFromMappedSuperclass(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", Base.class, Value.class, EmbeddedHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredInElementCollection(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", Base.class, Value.class, ElementHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredInEmbeddedId(ServiceRegistryScope scope) {
		assertDuplicate( scope, "code", KeyBase.class, Key.class, KeyHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredBySubtype(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", Shape.class, Circle.class, ShapeHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredBySiblingSubtypes(ServiceRegistryScope scope) {
		final String message = bootFailure( scope, Animal.class, Cat.class, Dog.class, AnimalHolder.class );
		assertThat( message ).contains( "named 'sound'" );
		assertThat( message ).contains( "'" + Cat.class.getName() + ".sound'" );
		assertThat( message ).contains( "'" + Dog.class.getName() + ".sound'" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredBySubtypeInElementCollection(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", Shape.class, Circle.class, ShapesHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void redeclaredBySiblingSubtypesInElementCollection(ServiceRegistryScope scope) {
		final String message = bootFailure( scope, Animal.class, Cat.class, Dog.class, AnimalsHolder.class );
		assertThat( message ).contains( "named 'sound'" );
		assertThat( message ).contains( "'" + Cat.class.getName() + ".sound'" );
		assertThat( message ).contains( "'" + Dog.class.getName() + ".sound'" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void siblingPropertyAccessorsAreDistinct(ServiceRegistryScope scope) {
		final var message = bootFailure(
				scope,
				Animal.class,
				PropertyCat.class,
				PropertyDog.class,
				AnimalHolder.class
		);
		assertThat( message ).contains(
				"named 'sound'",
				PropertyCat.class.getName() + ".getSound",
				PropertyDog.class.getName() + ".getSound"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void siblingPropertyAccessorsInElementCollectionAreDistinct(ServiceRegistryScope scope) {
		final var message = bootFailure(
				scope,
				Animal.class,
				PropertyCat.class,
				PropertyDog.class,
				AnimalsHolder.class
		);
		assertThat( message ).contains(
				"named 'sound'",
				PropertyCat.class.getName() + ".getSound",
				PropertyDog.class.getName() + ".getSound"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overriddenAccessorIsOneAttribute(ServiceRegistryScope scope) {
		final var sources = new MappingSources().addManagedClasses(
				PropertyBase.class,
				PropertyValue.class,
				PropertyHolder.class
		);
		final var metadata = MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources );
		final var component = (Component) metadata.getEntityBinding( PropertyHolder.class.getName() )
				.getProperty( "value" )
				.getValue();
		assertThat( component.getProperties().stream().map( Property::getName ).toList() )
				.containsExactly( "name" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void annotatedOverridingAccessor(ServiceRegistryScope scope) {
		final String message = bootFailure( scope, PropertyBase.class, AnnotatedValue.class, AnnotatedHolder.class );
		assertThat( message ).contains( "'" + AnnotatedValue.class.getName() + ".getName'" );
		assertThat( message ).contains( "'@Column'" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldHidingNonManagedSuperclassField(ServiceRegistryScope scope) {
		final var sources = new MappingSources().addManagedClasses( PlainValue.class, PlainHolder.class );
		final var metadata = MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources );
		final var component = (Component) metadata.getEntityBinding( PlainHolder.class.getName() )
				.getProperty( "value" )
				.getValue();
		assertThat( component.getProperties().stream().map( Property::getName ).toList() )
				.containsExactly( "name" );
	}

	private static void assertDuplicate(
			ServiceRegistryScope scope,
			String attribute,
			Class<?> first,
			Class<?> second,
			Class<?> holder) {
		final String message = bootFailure( scope, first, second, holder );
		assertThat( message ).contains( "Embeddable '" );
		assertThat( message ).contains( "named '" + attribute + "'" );
		assertThat( message ).contains( "'" + first.getName() + "." + attribute + "'" );
		assertThat( message ).contains( "'" + second.getName() + "." + attribute + "'" );
	}

	private static String bootFailure(ServiceRegistryScope scope, Class<?>... classes) {
		final var sources = new MappingSources().addManagedClasses( classes );
		return assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		).getMessage();
	}

	@MappedSuperclass
	public static class Base {
		String name;
	}

	@Embeddable
	public static class Value extends Base {
		String name;
	}

	@Entity(name = "EmbeddedHolder")
	public static class EmbeddedHolder {
		@Id
		Integer id;
		@Embedded
		Value value;
	}

	@Entity(name = "ElementHolder")
	public static class ElementHolder {
		@Id
		Integer id;
		@ElementCollection
		List<Value> values;
	}

	@MappedSuperclass
	public static class KeyBase implements Serializable {
		Integer code;
	}

	@Embeddable
	public static class Key extends KeyBase {
		Integer code;
	}

	@Entity(name = "KeyHolder")
	public static class KeyHolder {
		@EmbeddedId
		Key id;
	}

	@Embeddable
	public static class Shape {
		String name;
	}

	@Embeddable
	public static class Circle extends Shape {
		String name;
	}

	@Entity(name = "ShapeHolder")
	public static class ShapeHolder {
		@Id
		Integer id;
		@Embedded
		Shape shape;
	}

	@Embeddable
	public static class Animal {
		String kind;
	}

	@Embeddable
	public static class Cat extends Animal {
		String sound;
	}

	@Embeddable
	public static class Dog extends Animal {
		String sound;
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	public static class PropertyCat extends Animal {
		private String sound;

		public String getSound() {
			return sound;
		}

		public void setSound(String sound) {
			this.sound = sound;
		}
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	public static class PropertyDog extends Animal {
		private String sound;

		public String getSound() {
			return sound;
		}

		public void setSound(String sound) {
			this.sound = sound;
		}
	}

	@Entity(name = "AnimalHolder")
	public static class AnimalHolder {
		@Id
		Integer id;
		@Embedded
		Animal animal;
	}

	@Entity(name = "ShapesHolder")
	public static class ShapesHolder {
		@Id
		Integer id;
		@ElementCollection
		List<Shape> shapes;
	}

	@Entity(name = "AnimalsHolder")
	public static class AnimalsHolder {
		@Id
		Integer id;
		@ElementCollection
		List<Animal> animals;
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class PropertyBase {
		private String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	public static class PropertyValue extends PropertyBase {
		@Override
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "PropertyHolder")
	public static class PropertyHolder {
		@Id
		Integer id;
		@Embedded
		PropertyValue value;
	}

	@Embeddable
	@Access(AccessType.PROPERTY)
	public static class AnnotatedValue extends PropertyBase {
		@Override
		@Column(name = "the_name")
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "AnnotatedHolder")
	public static class AnnotatedHolder {
		@Id
		Integer id;
		@Embedded
		AnnotatedValue value;
	}

	public static class Plain {
		String name;
	}

	@Embeddable
	public static class PlainValue extends Plain {
		String name;
	}

	@Entity(name = "PlainHolder")
	public static class PlainHolder {
		@Id
		Integer id;
		@Embedded
		PlainValue value;
	}
}
