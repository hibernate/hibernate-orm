package org.hibernate.orm.test.kotlin.inheritance

import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Inheritance
import jakarta.persistence.InheritanceType
import org.hibernate.testing.orm.junit.DomainModel
import org.hibernate.testing.orm.junit.Jira
import org.hibernate.testing.orm.junit.SessionFactory
import org.hibernate.testing.orm.junit.SessionFactoryScope
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

@SessionFactory
@DomainModel(
	annotatedClasses = [
		OverriddenPropertyFieldAccessTest.Order::class,
		OverriddenPropertyFieldAccessTest.PlaneOrder::class,
	]
)
class OverriddenPropertyFieldAccessTest {

	@BeforeAll
	fun setUp(scope: SessionFactoryScope) {
		scope.inTransaction { session ->
			session.persist(PlaneOrder("bar", "ididid"))
		}
	}

	@AfterAll
	fun tearDown(scope: SessionFactoryScope) {
		scope.dropData()
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15874")
	fun loadsOverriddenIdentifierInDataClass(scope: SessionFactoryScope) {
		scope.inTransaction { session ->
			val order = checkNotNull(session.find(PlaneOrder::class.java, "ididid"))
			assertEquals("ididid", order.oid)
			assertEquals("bar", order.foo)
		}
	}

	@Entity(name = "PurchaseOrder")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	abstract class Order(@Id open val oid: String)

	@Entity(name = "PlaneOrder")
	data class PlaneOrder(
		val foo: String,
		override val oid: String,
	) : Order(oid)
}
