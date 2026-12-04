package org.hibernate.processor.ksp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BasicEntityTest {

	@TempDir
	Path workingDirectory;

	@Test
	void generatesMetamodelForKotlinEntity() {
		final var result = new KspCompilation( workingDirectory )
				.source( "demo/Book.kt", """
						package demo

						import jakarta.persistence.*

						enum class Genre { FICTION, SCIENCE }

						@Entity
						@Table(name = "books")
						class Book(
							@Id val isbn: String,
							@Column(length = 100) var title: String,
							var pages: Int,
							var price: Double?,
							@Enumerated(EnumType.STRING) var genre: Genre? = null,
							@ManyToOne var author: Author? = null,
						) {
							@OneToMany(mappedBy = "book") var chapters: MutableList<Chapter> = mutableListOf()
							@ElementCollection var tags: MutableSet<String> = mutableSetOf()
							@get:Transient val summary: String get() = title
							@Transient var cached: String? = null
							var available: Boolean = true
						}

						@Entity
						class Chapter(@Id @GeneratedValue var id: Long = 0, @ManyToOne var book: Book? = null, var heading: String = "")

						@Entity
						class Author(@Id @GeneratedValue var id: Long = 0, var name: String = "")
						""" )
				.run( new HibernateSymbolProcessorProvider() );

		assertEquals( List.of(), result.errors() );
		final var book = result.generatedJava( "demo.Book_" );
		assertTrue( book.contains( "public static volatile TextAttribute<Book> isbn;" ), book );
		assertTrue( book.contains( "public static volatile NumericAttribute<Book, Integer> pages;" ), book );
		assertTrue( book.contains( "public static volatile NumericAttribute<Book, Double> price;" ), book );
		assertTrue( book.contains( "public static volatile ComparableAttribute<Book, Genre> genre;" ), book );
		assertTrue( book.contains( "public static volatile SingularAttribute<Book, Author> author;" ), book );
		assertTrue( book.contains( "public static volatile ListAttribute<Book, Chapter> chapters;" ), book );
		assertTrue( book.contains( "public static volatile SetAttribute<Book, String> tags;" ), book );
		assertTrue( book.contains( "public static volatile BooleanAttribute<Book> available;" ), book );
		assertFalse( book.contains( "summary" ), "getter-only @get:Transient property must be skipped" );
		assertFalse( book.contains( "cached" ), "@Transient field must be skipped" );
	}
}
