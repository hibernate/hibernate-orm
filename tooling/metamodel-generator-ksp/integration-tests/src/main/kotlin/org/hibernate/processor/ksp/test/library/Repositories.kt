package org.hibernate.processor.ksp.test.library

import jakarta.data.repository.CrudRepository
import jakarta.data.repository.Find
import jakarta.data.repository.Query
import jakarta.data.repository.Repository
import org.hibernate.annotations.processing.HQL

@Repository
interface Library : CrudRepository<Book, Isbn> {

    @Find
    fun byGenre(genre: Genre): List<Book>

    @Query("where title like :pattern order by title")
    fun search(pattern: String): List<Book>

    @Query("select count(*) from Author")
    fun countAuthors(): Long
}

interface Queries {

    @HQL("from Book where pages > :minimumPages order by pages")
    fun longerThan(minimumPages: Int): List<Book>
}
