package org.hibernate.processor.ksp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kotlin writes {@code List<? extends Book>} into the class file for a parameter of type
 * {@code List<Book>} unless {@code Book} is final. A generated repository implementation
 * must repeat that exact signature to override the method.
 */
class WildcardTest {

	private static final String SOURCES = """
			package demo

			import jakarta.data.repository.Insert
			import jakarta.data.repository.Repository
			import jakarta.persistence.*
			import org.hibernate.StatelessSession

			@Entity
			class Book(@Id var isbn: String = "")

			@Entity
			open class OpenBook(@Id open var isbn: String = "")

			@Repository
			interface Shelf {
				val session: StatelessSession

				@Insert
				fun addBooks(books: List<Book>)

				@Insert
				fun addOpenBooks(books: List<OpenBook>)
			}
			""";

	@TempDir
	Path workingDirectory;

	@Test
	void wildcardOnlyForClassesThatAreNotFinal() {
		final var result = new KspCompilation( workingDirectory )
				.source( "demo/Shelf.kt", SOURCES )
				.run( new HibernateSymbolProcessorProvider() );

		assertEquals( List.of(), result.errors() );
		final var shelf = result.generatedJava( "demo._Shelf" );
		assertTrue( shelf.contains( "addBooks(@Nonnull List<Book> books)" ), shelf );
		assertTrue( shelf.contains( "addOpenBooks(@Nonnull List<? extends OpenBook> books)" ), shelf );
	}

	@Test
	void classesOpenedByTheAllOpenPluginGetWildcardsWhenConfigured() {
		final var result = new KspCompilation( workingDirectory )
				.source( "demo/Shelf.kt", SOURCES )
				.option( "allOpenAnnotations", "jakarta.persistence.Entity" )
				.run( new HibernateSymbolProcessorProvider() );

		assertEquals( List.of(), result.errors() );
		final var shelf = result.generatedJava( "demo._Shelf" );
		assertTrue( shelf.contains( "addBooks(@Nonnull List<? extends Book> books)" ), shelf );
	}
}
