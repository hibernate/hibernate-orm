package org.hibernate.orm.test.mapping.duplicate;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.internal.log.DeprecationLogger;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Hibernate 9.0 rejects two persistent attributes with the same name in one
/// inheritance hierarchy. Until then such mappings keep working, with a warning.
///
/// @author Steve Ebersole
@MessageKeyInspection(
		messageKey = "HHH90000049",
		logger = @Logger(loggerName = DeprecationLogger.CATEGORY)
)
public class DuplicatePersistentAttributeWarningTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {FieldBase.class, FieldEntity.class})
	void mappedSuperclassFieldRedeclared(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertWarnedOnce( watcher, "'name'", FieldBase.class, FieldEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {FieldRoot.class, FieldSub.class})
	void superEntityFieldRedeclared(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertWarnedOnce( watcher, "'name'", FieldRoot.class, FieldSub.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {FieldBase.class, MixedAccessEntity.class})
	void fieldRedeclaredAsProperty(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertWarnedOnce( watcher, "'name'", FieldBase.class, MixedAccessEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {ValueBase.class, Value.class, ValueHolder.class})
	void embeddableSuperclassFieldRedeclared(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertWarnedOnce( watcher, "'amount'", ValueBase.class, Value.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	@DomainModel(annotatedClasses = {Shape.class, Circle.class, Square.class, ShapeHolder.class})
	void siblingEmbeddableSubclasses(MessageKeyWatcher watcher, DomainModelScope scope) {
		scope.getDomainModel();
		assertWarnedOnce( watcher, "'size'", Circle.class, Square.class );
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

	private static void assertWarnedOnce(MessageKeyWatcher watcher, String attribute, Class<?>... declarers) {
		assertThat( watcher.getTriggeredMessages() ).hasSize( 1 );
		final String message = watcher.getFirstTriggeredMessage();
		assertThat( message ).contains( attribute );
		for ( var declarer : declarers ) {
			assertThat( message ).contains( declarer.getName() + "." );
		}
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
