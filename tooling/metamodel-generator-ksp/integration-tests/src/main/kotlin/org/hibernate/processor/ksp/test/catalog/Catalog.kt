package org.hibernate.processor.ksp.test.catalog

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Converter
import jakarta.persistence.DiscriminatorValue
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embeddable
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Inheritance
import jakarta.persistence.InheritanceType
import jakarta.persistence.ManyToOne
import jakarta.persistence.MapKey
import jakarta.persistence.NamedEntityGraph
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderColumn
import org.hibernate.annotations.Formula
import org.hibernate.annotations.NaturalId
import java.io.Serializable
import java.time.Instant
import java.util.UUID

enum class Availability { IN_STOCK, BACKORDER, DISCONTINUED }

@Converter(autoApply = false)
class UppercaseConverter : AttributeConverter<String, String> {
    override fun convertToDatabaseColumn(attribute: String?): String? = attribute?.uppercase()
    override fun convertToEntityAttribute(dbData: String?): String? = dbData
}

@Embeddable
data class Dimensions(
    var width: Double = 0.0,
    var height: Double = 0.0,
    var depth: Double? = null,
)

@Entity
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@NamedEntityGraph(name = "Product.withVariants")
abstract class Product {
    @Id
    var id: UUID = UUID.randomUUID()

    @NaturalId
    var code: String = ""

    @Convert(converter = UppercaseConverter::class)
    var name: String = ""

    @Enumerated(EnumType.ORDINAL)
    var availability: Availability = Availability.IN_STOCK

    var priceInCents: Long? = null

    var featured: Boolean? = null

    var tags: Array<String> = emptyArray()

    var scores: IntArray = intArrayOf()

    @ElementCollection
    @OrderColumn
    var dimensions: MutableList<Dimensions> = mutableListOf()

    @OneToMany(mappedBy = "product")
    @MapKey(name = "locale")
    var translations: MutableMap<String, Translation> = mutableMapOf()

    @Formula("length(name)")
    var nameLength: Int = 0

    var lastModified: Instant? = null
}

@Entity
@DiscriminatorValue("BOOK")
class PrintedProduct : Product() {
    var pageCount: Int = 0
}

@Entity
@DiscriminatorValue("DIGITAL")
class DigitalProduct : Product() {
    @Column(name = "download_bytes")
    var sizeInBytes: Long = 0
}

@Entity
class Translation {
    @Id
    @GeneratedValue
    var id: Long? = null

    var locale: String = "en"

    var text: String = ""

    @ManyToOne
    var product: Product? = null
}

data class StockKey(var warehouse: String = "", var productCode: String = "") : Serializable

@Entity
@IdClass(StockKey::class)
class Stock {
    @Id
    var warehouse: String = ""

    @Id
    var productCode: String = ""

    var quantity: Int = 0
}

class Outer {
    @Entity
    class NestedNote {
        @Id
        @GeneratedValue
        var id: Long = 0

        var body: String? = null
    }
}
