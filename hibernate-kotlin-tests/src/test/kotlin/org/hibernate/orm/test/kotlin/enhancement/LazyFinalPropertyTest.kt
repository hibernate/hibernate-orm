package org.hibernate.orm.test.kotlin.enhancement

import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.ManyToOne
import org.hibernate.Hibernate.isInitialized
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced
import org.hibernate.testing.orm.junit.DomainModel
import org.hibernate.testing.orm.junit.Jira
import org.hibernate.testing.orm.junit.SessionFactory
import org.hibernate.testing.orm.junit.SessionFactoryScope
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@BytecodeEnhanced(testEnhancedClasses = [LazyFinalPropertyTest.Car::class, LazyFinalPropertyTest.Person::class])
@DomainModel(annotatedClasses = [LazyFinalPropertyTest.Car::class, LazyFinalPropertyTest.Person::class])
@SessionFactory
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LazyFinalPropertyTest {

	@BeforeAll
	fun setUp(scope: SessionFactoryScope) {
		scope.inTransaction { session ->
			val owner = Person("person", "Ada")
			session.persist(owner)
			session.persist(Car("car", "Roadster", owner))
		}
	}

	@AfterAll
	fun tearDown(scope: SessionFactoryScope) {
		scope.dropData()
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	fun readingModelInitializesReference(scope: SessionFactoryScope) {
		scope.inTransaction { session ->
			val car = session.getReference(Car::class.java, "car")
			assertFalse(isInitialized(car))
			assertEquals("Roadster", car.model)
			assertTrue(isInitialized(car))
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18047")
	fun readingOwnerInitializesReference(scope: SessionFactoryScope) {
		scope.inTransaction { session ->
			val car = session.getReference(Car::class.java, "car")
			assertFalse(isInitialized(car))
			val owner = car.owner
			assertNotNull(owner)
			assertEquals("Ada", owner.name)
			assertTrue(isInitialized(car))
		}
	}

	@Entity(name = "Person")
	class Person(
		@Id
		val id: String,
		val name: String,
	)

	@Entity(name = "Car")
	class Car(
		@Id
		val id: String,
		val model: String,
		@ManyToOne
		val owner: Person,
	)
}
