package org.hibernate.processor.ksp.test.library

import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.hibernate.jpa.HibernatePersistenceConfiguration
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.math.BigDecimal

/**
 * Runs against the generated metamodel, whichever tool generated it: the static metamodel
 * must be populated by Hibernate at startup, and the generated repositories must work.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GeneratedMetamodelTest {

    private lateinit var factory: EntityManagerFactory

    @BeforeAll
    fun startHibernate() {
        factory = HibernatePersistenceConfiguration("library")
            .managedClasses(Book::class.java, Author::class.java, Publisher::class.java, Review::class.java, Library::class.java)
            .jdbcUrl("jdbc:h2:mem:library;DB_CLOSE_DELAY=-1")
            .property("hibernate.hbm2ddl.auto", "create-drop")
            .createEntityManagerFactory()
        factory.unwrap(SessionFactory::class.java).inTransaction { session ->
            val publisher = Publisher().apply { name = "Kotlin Press" }
            session.persist(publisher)
            val author = Author().apply { name = "Ada" }
            session.persist(author)
            listOf(
                Book(Isbn("978", "1"), "Kotlin in Depth", 700, BigDecimal("49.90"), Genre.SCIENCE, publisher),
                Book(Isbn("978", "2"), "Kotlin Basics", 250, BigDecimal("19.90"), Genre.SCIENCE, publisher),
                Book(Isbn("978", "3"), "A Novel", 320, null, Genre.FICTION, publisher),
            ).forEach { book ->
                book.authors += author
                book.keywords += "kotlin"
                book.ratings["ada"] = 5
                session.persist(book)
            }
        }
    }

    @AfterAll
    fun stopHibernate() {
        factory.close()
    }

    @Test
    fun staticMetamodelIsPopulated() {
        assertNotNull(Book_.title)
        assertNotNull(Book_.isbn)
        assertNotNull(Book_.ratings)
        assertNotNull(Author_.name)
        assertNotNull(Author_.address)
        assertNotNull(BaseEntity_.version)
        assertNotNull(Address_.city)
        assertNotNull(Isbn_.number)
        assertNotNull(Publisher_.books)
        assertNotNull(Review_.stars)
    }

    @Test
    fun criteriaQueryUsesMetamodel() {
        val titles = factory.callInTransaction { entityManager ->
            val builder = entityManager.criteriaBuilder
            val query = builder.createQuery(String::class.java)
            val book = query.from(Book::class.java)
            query.select(book.get(Book_.title))
                .where(builder.greaterThan(book.get(Book_.pages), 300))
                .orderBy(builder.asc(book.get(Book_.title)))
            entityManager.createQuery(query).resultList
        }
        assertEquals(listOf("A Novel", "Kotlin in Depth"), titles)
    }

    @Test
    fun namedQueryReferenceIsGenerated() {
        val books = factory.callInTransaction { entityManager ->
            entityManager.createQuery(Book_._Book_byTitle_).setParameter("title", "Kotlin Basics").resultList
        }
        assertEquals(listOf(250), books.map { it.pages })
    }

    @Test
    fun jakartaDataRepositoryIsGenerated() {
        factory.unwrap(SessionFactory::class.java).inStatelessSession { session ->
            val library: Library = _Library(session)
            assertEquals(listOf("A Novel"), library.byGenre(Genre.FICTION).map { it.title })
            assertEquals(listOf("Kotlin Basics", "Kotlin in Depth"), library.search("Kotlin%").map { it.title })
            assertEquals(1L, library.countAuthors())
        }
    }

    @Test
    fun hqlQueryMethodIsGenerated() {
        val titles = factory.callInTransaction { entityManager ->
            Queries_.longerThan(entityManager, 300).map { it.title }
        }
        assertEquals(listOf("A Novel", "Kotlin in Depth"), titles)
    }
}
