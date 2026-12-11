package org.hibernate.orm.test.mapping.duplicate;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.AnnotationException;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.internal.log.DeprecationLogger;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// The 8.x duplicate-attribute warnings become bootstrap rejections in 9.0.
/// Genuine overrides and other valid models remain warning-free.
///
/// @author Steve Ebersole
@ServiceRegistry
@MessageKeyInspection(
		messageKey = "HHH90000049",
		logger = @Logger(loggerName = DeprecationLogger.CATEGORY)
)
public class DuplicatePersistentAttributeWarningTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void mappedSuperclassFieldRedeclared(ServiceRegistryScope scope) {
		assertRejected( scope, "name", FieldBase.class, FieldEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void superEntityFieldRedeclared(ServiceRegistryScope scope) {
		assertRejected( scope, "name", FieldRoot.class, FieldSub.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldRedeclaredAsProperty(ServiceRegistryScope scope) {
		assertRejected( scope, "name", FieldBase.class, MixedAccessEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void embeddableSuperclassFieldRedeclared(ServiceRegistryScope scope) {
		assertRejected( scope, "amount", ValueBase.class, Value.class, ValueHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void siblingEmbeddableSubclasses(ServiceRegistryScope scope) {
		assertRejected( scope, "size", Circle.class, Square.class, Shape.class, ShapeHolder.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {PropertyBase.class, PropertyEntity.class})
	void mappedSuperclassPropertyOverridden(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertThat( watcher.getTriggeredMessages() ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {PropertyRoot.class, PropertySub.class})
	void superEntityPropertyOverridden(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertThat( watcher.getTriggeredMessages() ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {SiblingRoot.class, SiblingOne.class, SiblingTwo.class})
	void siblingEntitySubclasses(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertThat( watcher.getTriggeredMessages() ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = PlainBaseEntity.class)
	void nonManagedSuperclassFieldHidden(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertThat( watcher.getTriggeredMessages() ).isEmpty();
	}

	private static void assertRejected(
			ServiceRegistryScope scope,
			String attribute,
			Class<?> first,
			Class<?> second,
			Class<?>... additionalTypes
	) {
		final var sources = new MappingSources().addManagedClasses( first, second ).addManagedClasses( additionalTypes );
		final var exception = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), sources )
		);
		assertThat( exception.getMessage() ).contains( attribute, first.getName(), second.getName() );
	}

	@MappedSuperclass
	public static class FieldBase {
		@Id
		protected Integer id;
		protected String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "FieldEntity")
	public static class FieldEntity extends FieldBase {
		private String name;
	}

	@Entity(name = "MixedAccessEntity")
	public static class MixedAccessEntity extends FieldBase {
		@Override
		@Access(AccessType.PROPERTY)
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	@Entity(name = "FieldRoot")
	public static class FieldRoot {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "FieldSub")
	public static class FieldSub extends FieldRoot {
		private String name;
	}

	@MappedSuperclass
	public static class ValueBase {
		protected Integer amount;
	}

	@Embeddable
	public static class Value extends ValueBase {
		private Integer amount;
	}

	@Entity(name = "ValueHolder")
	public static class ValueHolder {
		@Id
		private Integer id;
		@Embedded
		private Value value;
	}

	@Embeddable
	public static class Shape {
		private String label;
	}

	@Embeddable
	public static class Circle extends Shape {
		private Integer size;
	}

	@Embeddable
	public static class Square extends Shape {
		private Integer size;
	}

	@Entity(name = "ShapeHolder")
	public static class ShapeHolder {
		@Id
		private Integer id;
		@Embedded
		private Shape shape;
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
	}

	@Entity(name = "PropertyEntity")
	@Access(AccessType.PROPERTY)
	public static class PropertyEntity extends PropertyBase {
		@Override
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	@Entity(name = "PropertyRoot")
	@Access(AccessType.PROPERTY)
	public static class PropertyRoot {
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
	}

	@Entity(name = "PropertySub")
	@Access(AccessType.PROPERTY)
	public static class PropertySub extends PropertyRoot {
		@Override
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	@Entity(name = "SiblingRoot")
	public static class SiblingRoot {
		@Id
		private Integer id;
	}

	@Entity(name = "SiblingOne")
	public static class SiblingOne extends SiblingRoot {
		@Column(name = "code_one")
		private String code;
	}

	@Entity(name = "SiblingTwo")
	public static class SiblingTwo extends SiblingRoot {
		@Column(name = "code_two")
		private String code;
	}

	public static class PlainBase {
		protected String name;
	}

	@Entity(name = "PlainBaseEntity")
	public static class PlainBaseEntity extends PlainBase {
		@Id
		private Integer id;
		private String name;
	}
}
