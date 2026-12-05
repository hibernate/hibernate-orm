package org.hibernate.processor.ksp.test.catalog

import jakarta.data.Order
import jakarta.data.page.Page
import jakarta.data.page.PageRequest
import jakarta.data.repository.By
import jakarta.data.repository.Delete
import jakarta.data.repository.Find
import jakarta.data.repository.Insert
import jakarta.data.repository.OrderBy
import jakarta.data.repository.Query
import jakarta.data.repository.Repository
import jakarta.data.repository.Save
import jakarta.data.repository.Update
import org.hibernate.StatelessSession

@Repository
interface Shop {

    val session: StatelessSession

    @Insert
    fun add(products: List<PrintedProduct>)

    @Insert
    fun add(stock: Stock)

    @Update
    fun update(product: PrintedProduct)

    @Save
    fun save(product: DigitalProduct): DigitalProduct

    @Save
    fun saveAll(products: List<DigitalProduct>)

    @Delete
    fun remove(stock: Stock)

    @Find
    fun printed(@By("code") code: String): PrintedProduct?

    @Find
    fun byAvailability(availability: Availability, order: Order<PrintedProduct>): List<PrintedProduct>

    @Find
    @OrderBy("code")
    fun page(availability: Availability, pageRequest: PageRequest): Page<PrintedProduct>

    @Query("select quantity from Stock where warehouse = :warehouse and productCode = :productCode")
    fun quantity(warehouse: String, productCode: String): Int?

    @Query("from PrintedProduct where pageCount between :minimum and :maximum")
    fun withPageCount(minimum: Int, maximum: Int): List<PrintedProduct>

    fun restock(warehouse: String, productCode: String, quantity: Int) {
        val stock = Stock().also {
            it.warehouse = warehouse
            it.productCode = productCode
            it.quantity = quantity
        }
        add(stock)
    }
}
