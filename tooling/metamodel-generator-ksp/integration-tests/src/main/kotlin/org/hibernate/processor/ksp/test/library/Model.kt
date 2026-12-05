package org.hibernate.processor.ksp.test.library

import jakarta.persistence.Access
import jakarta.persistence.AccessType
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.Id
import jakarta.persistence.Lob
import jakarta.persistence.ManyToMany
import jakarta.persistence.ManyToOne
import jakarta.persistence.MappedSuperclass
import jakarta.persistence.NamedQuery
import jakarta.persistence.OneToMany
import jakarta.persistence.Transient
import jakarta.persistence.Version
import java.io.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

enum class Genre { FICTION, SCIENCE, HISTORY }

@MappedSuperclass
abstract class BaseEntity<ID : Serializable> {
    @Id
    @GeneratedValue
    var id: ID? = null

    @Version
    var version: Int = 0

    var createdAt: Instant = Instant.now()
}

@Embeddable
class Address(
    var street: String = "",
    var city: String = "",
    var zip: String? = null,
)

@Embeddable
data class Isbn(
    var prefix: String = "",
    var number: String = "",
) : Serializable

@Entity
@NamedQuery(name = "Book.byTitle", query = "select b from Book b where b.title = :title")
class Book(
    @EmbeddedId var isbn: Isbn = Isbn(),
    var title: String = "",
    var pages: Int = 0,
    var price: BigDecimal? = null,
    @Enumerated(EnumType.STRING) var genre: Genre = Genre.FICTION,
    @ManyToOne(fetch = FetchType.LAZY) var publisher: Publisher? = null,
) {
    @ManyToMany
    var authors: MutableSet<Author> = mutableSetOf()

    @ElementCollection
    var keywords: MutableList<String> = mutableListOf()

    @ElementCollection
    var ratings: MutableMap<String, Int> = mutableMapOf()

    @Lob
    var cover: ByteArray? = null

    var published: LocalDate? = null

    @Transient
    var cachedSummary: String? = null

    val summary: String
        get() = "$title ($pages pages)"
}

@Entity
class Author : BaseEntity<Long>() {
    lateinit var name: String

    @Embedded
    var address: Address? = null

    @ManyToMany(mappedBy = "authors")
    var books: MutableSet<Book> = mutableSetOf()

    @JvmField
    final var nickname: String? = null

    companion object {
        const val MAX_NAME_LENGTH = 100
    }
}

@Entity
@Access(AccessType.PROPERTY)
class Publisher {
    @get:Id
    @get:GeneratedValue
    var id: Long = 0

    var name: String = ""

    @get:OneToMany(mappedBy = "publisher")
    var books: MutableList<Book> = mutableListOf()
}

@Entity
data class Review(
    @Id @GeneratedValue val id: Long? = null,
    val stars: Short = 5,
    val text: String? = null,
    @ManyToOne val book: Book? = null,
)
