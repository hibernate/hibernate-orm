package org.hibernate.processor.ksp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticsTest {

	private static final String BOOK = """
			package demo

			import jakarta.persistence.*

			@Entity
			class Book(@Id var isbn: String = "", var title: String = "", var pages: Int = 0)
			""";

	@TempDir
	Path workingDirectory;

	@Test
	void warnsAboutInvalidHqlInNamedQueryAtTheEntityLikeJavac() {
		final var result = new KspCompilation( workingDirectory )
				.source( "demo/Book.kt", BOOK )
				.source( "demo/Queries.kt", """
						package demo

						import jakarta.persistence.*

						@Entity
						@NamedQuery(name = "broken", query = "from Book where titel = :title")
						class Shelf(@Id var id: Long = 0)
						""" )
				.run( new HibernateSymbolProcessorProvider() );

		assertTrue( result.warnings().stream().anyMatch( warning -> warning.contains( "Could not interpret path expression 'titel'" ) && warning.contains( "Queries.kt" ) ),
				() -> "expected a warning about 'titel' located in Queries.kt, got " + result.messages() );
	}

	@Test
	void reportsQueryMethodParameterMismatchAtTheMethod() {
		final var result = new KspCompilation( workingDirectory )
				.source( "demo/Book.kt", BOOK )
				.source( "demo/Queries.kt", """
						package demo

						import org.hibernate.annotations.processing.HQL

						interface Queries {
							@HQL("from Book where pages > :minimum")
							fun longerThan(maximum: Int): List<Book>
						}
						""" )
				.run( new HibernateSymbolProcessorProvider() );

		assertTrue( result.errors().stream().anyMatch( error -> error.contains( "minimum" ) && error.contains( "Queries.kt" ) ),
				() -> "expected an error about parameter 'minimum' located in Queries.kt, got " + result.messages() );
	}

	@Test
	void acceptsValidQueries() {
		final var result = new KspCompilation( workingDirectory )
				.source( "demo/Book.kt", BOOK )
				.source( "demo/Queries.kt", """
						package demo

						import org.hibernate.annotations.processing.HQL

						interface Queries {
							@HQL("from Book where pages > :minimum")
							fun longerThan(minimum: Int): List<Book>
						}
						""" )
				.run( new HibernateSymbolProcessorProvider() );

		assertTrue( result.errors().isEmpty(), () -> "unexpected errors " + result.errors() );
		assertTrue( result.generatedJava( "demo.Queries_" ).contains( "longerThan(@Nonnull EntityManager entityManager, int minimum)" ),
				() -> result.generatedJava( "demo.Queries_" ) );
	}
}
