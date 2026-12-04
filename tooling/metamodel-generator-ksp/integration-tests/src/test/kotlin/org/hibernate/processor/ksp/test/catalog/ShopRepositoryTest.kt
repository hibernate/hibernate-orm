package org.hibernate.processor.ksp.test.catalog

import jakarta.data.Order
import jakarta.data.Sort
import jakarta.data.page.PageRequest
import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.hibernate.jpa.HibernatePersistenceConfiguration
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ShopRepositoryTest {

    private lateinit var factory: EntityManagerFactory

    @BeforeAll
    fun startHibernate() {
        factory = HibernatePersistenceConfiguration("catalog")
            .managedClasses(
                Product::class.java, PrintedProduct::class.java, DigitalProduct::class.java,
                Translation::class.java, Stock::class.java, Outer.NestedNote::class.java, Shop::class.java,
            )
            .jdbcUrl("jdbc:h2:mem:catalog;DB_CLOSE_DELAY=-1")
            .property("hibernate.hbm2ddl.auto", "create-drop")
            .createEntityManagerFactory()
        withShop { shop ->
            shop.add(
                listOf(
                    printed("B-1", 120, Availability.IN_STOCK),
                    printed("B-2", 480, Availability.IN_STOCK),
                    printed("B-3", 300, Availability.BACKORDER),
                )
            )
            shop.saveAll(listOf(DigitalProduct().apply { code = "D-1"; name = "ebook"; sizeInBytes = 1024 }))
            shop.restock("north", "B-1", 7)
        }
    }

    @AfterAll
    fun stopHibernate() {
        factory.close()
    }

    private fun printed(code: String, pages: Int, availability: Availability) = PrintedProduct().apply {
        this.code = code
        this.name = "book $code"
        this.pageCount = pages
        this.availability = availability
    }

    private fun withShop(work: (Shop) -> Unit) {
        factory.unwrap(SessionFactory::class.java).inStatelessTransaction { session -> work(_Shop(session)) }
    }

    @Test
    fun staticMetamodelCoversInheritanceAndEmbeddables() {
        assertNotNull(Product_.code)
        assertNotNull(Product_.dimensions)
        assertNotNull(Product_.translations)
        assertNotNull(PrintedProduct_.pageCount)
        assertNotNull(DigitalProduct_.sizeInBytes)
        assertNotNull(Dimensions_.width)
        assertNotNull(Stock_.warehouse)
        assertNotNull(Outer_.NestedNote_.body)
    }

    @Test
    fun findByNaturalIdLikeParameter() {
        withShop { shop ->
            assertEquals(480, shop.printed("B-2")?.pageCount)
            assertNull(shop.printed("missing"))
        }
    }

    @Test
    fun findWithDynamicOrder() {
        withShop { shop ->
            val codes = shop.byAvailability(Availability.IN_STOCK, Order.by(Sort.desc("code"))).map { it.code }
            assertEquals(listOf("B-2", "B-1"), codes)
        }
    }

    @Test
    fun findPage() {
        withShop { shop ->
            val page = shop.page(Availability.IN_STOCK, PageRequest.ofSize(1))
            assertEquals(listOf("B-1"), page.content().map { it.code })
            assertEquals(true, page.hasNext())
        }
    }

    @Test
    fun queriesAndDefaultMethod() {
        withShop { shop ->
            assertEquals(7, shop.quantity("north", "B-1"))
            assertEquals(listOf("B-3", "B-2"), shop.withPageCount(250, 500).map { it.code }.sortedDescending())
        }
    }
}
