/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.mapping.basic;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.engine.spi.PersistentAttributeInterceptable;

import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.Hibernate.isInitialized;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// @author Steve Ebersole
@DomainModel(annotatedClasses = {
		FinalFieldTest.EntityWithLazyFinalField.class,
		FinalFieldTest.EntityWithInheritedLazyFinalField.class,
		FinalFieldTest.Car.class,
		FinalFieldTest.Person.class
})
@SessionFactory
@BytecodeEnhanced(runNotEnhancedAsWell = true)
public class FinalFieldTest {

	@BeforeAll
	static void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new Person( "person", "Ada" );
			session.persist( owner );
			session.persist( new Car( "car", "Roadster", owner ) );
		} );
	}

	@AfterAll
	static void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	public void finalLazyFieldIsLoaded(SessionFactoryScope scope) {
		var entityId = scope.fromTransaction( session -> {
			var entity = new EntityWithLazyFinalField( "foo" );
			session.persist( entity );
			return entity.getId();
		} );

		scope.inTransaction( session -> {
			var entity = session.find( EntityWithLazyFinalField.class, entityId );
			assertEquals( "foo", entity.getDescription() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	public void inheritedFinalLazyFieldIsLoaded(SessionFactoryScope scope) {
		var entityId = scope.fromTransaction( session -> {
			var entity = new EntityWithInheritedLazyFinalField( "foo" );
			session.persist( entity );
			return entity.getId();
		} );

		scope.inTransaction( session -> {
			var entity = session.find( EntityWithInheritedLazyFinalField.class, entityId );
			assertEquals( "foo", entity.getDescription() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	public void readingModelInitializesReference(SessionFactoryScope scope) {
		assumeTrue( PersistentAttributeInterceptable.class.isAssignableFrom( Car.class ) );
		scope.inTransaction( session -> {
			var car = session.getReference( Car.class, "car" );
			assertFalse( isInitialized( car ) );
			assertEquals( "Roadster", car.getModel() );
			assertTrue( isInitialized( car ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	public void readingOwnerInitializesReference(SessionFactoryScope scope) {
		assumeTrue( PersistentAttributeInterceptable.class.isAssignableFrom( Car.class ) );
		scope.inTransaction( session -> {
			var car = session.getReference( Car.class, "car" );
			assertFalse( isInitialized( car ) );
			var owner = car.getOwner();
			assertNotNull( owner );
			assertEquals( "Ada", owner.getName() );
			assertTrue( isInitialized( car ) );
		} );
	}

	@Entity(name = "EntityWithLazyFinalField")
	public static class EntityWithLazyFinalField {
		@Id
		@GeneratedValue
		private Long id;

		@Basic(fetch = LAZY)
		private final String description;

		protected EntityWithLazyFinalField() {
			this.description = null;
		}

		public EntityWithLazyFinalField(String description) {
			this.description = description;
		}

		public Long getId() {
			return id;
		}

		public String getDescription() {
			return description;
		}
	}

	@MappedSuperclass
	public abstract static class MappedSuperclassWithLazyFinalField {
		@Id
		@GeneratedValue
		private Long id;

		@Basic(fetch = LAZY)
		private final String description;

		protected MappedSuperclassWithLazyFinalField() {
			this.description = null;
		}

		protected MappedSuperclassWithLazyFinalField(String description) {
			this.description = description;
		}

		public Long getId() {
			return id;
		}

		public String getDescription() {
			return description;
		}
	}

	@Entity(name = "EntityWithInheritedLazyFinalField")
	public static class EntityWithInheritedLazyFinalField extends MappedSuperclassWithLazyFinalField {
		protected EntityWithInheritedLazyFinalField() {
		}

		public EntityWithInheritedLazyFinalField(String description) {
			super( description );
		}
	}

	@Entity(name = "Person")
	public static final class Person {
		@Id
		private final String id;
		private final String name;

		protected Person() {
			this( null, null );
		}

		public Person(String id, String name) {
			this.id = id;
			this.name = name;
		}

		public final String getName() {
			return name;
		}
	}

	@Entity(name = "Car")
	public static final class Car {
		@Id
		private final String id;
		private final String model;
		@ManyToOne
		private final Person owner;

		protected Car() {
			this( null, null, null );
		}

		public Car(
				String id,
				String model,
				Person owner
		) {
			this.id = id;
			this.model = model;
			this.owner = owner;
		}

		public final String getModel() {
			return model;
		}

		public final Person getOwner() {
			return owner;
		}
	}
}
