package org.hibernate.benchmark.proxy;

import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.BatchSize;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.proxy.HibernateProxy;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

/// Calls methods of initialized lazy `@ManyToOne` proxies: once on proxies which are
/// already loaded, and once including the query which loads the books and their authors.
///
/// Run with `-Pjmh.include=ProxyMethodCallBenchmark`; add `-prof gc` through JMH arguments
/// to see the allocation per operation.
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 1)
@Fork(3)
@Threads(1)
@State(Scope.Benchmark)
public class ProxyMethodCallBenchmark {
	private static final int AUTHORS = 100;
	private static final int BOOKS = 1_000;

	private SessionFactory factory;
	private Session session;
	private List<Book> loadedBooks;

	@Setup(Level.Trial)
	public void setup() {
		final var registry = new StandardServiceRegistryBuilder()
				.applySetting( "hibernate.connection.driver_class", "org.h2.Driver" )
				.applySetting( "hibernate.connection.url", "jdbc:h2:mem:proxy_method_call_benchmark" )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" )
				.applySetting( "hibernate.show_sql", false )
				.build();
		try {
			factory = new MetadataSources( registry )
					.addAnnotatedClasses( Author.class, Book.class )
					.buildMetadata()
					.buildSessionFactory();
		}
		catch (RuntimeException | Error failure) {
			StandardServiceRegistryBuilder.destroy( registry );
			throw failure;
		}
		factory.inTransaction( ProxyMethodCallBenchmark::persistBooks );
		session = factory.openSession();
		loadedBooks = loadBooksWithInitializedAuthors( session );
		verifyAuthorsAreInitializedProxies( loadedBooks );
	}

	@TearDown(Level.Trial)
	public void tearDown() {
		session.close();
		factory.close();
	}

	@Benchmark
	public long callInitializedProxies() {
		return sumOverAuthors( loadedBooks );
	}

	@Benchmark
	public long queryAndCallProxies() {
		try (var benchmarkSession = factory.openSession()) {
			return sumOverAuthors( loadBooksWithInitializedAuthors( benchmarkSession ) );
		}
	}

	private static void persistBooks(Session session) {
		for ( int authorId = 1; authorId <= AUTHORS; authorId++ ) {
			session.persist( new Author( authorId, "author-" + authorId, 1900 + authorId ) );
		}
		for ( int bookId = 1; bookId <= BOOKS; bookId++ ) {
			final var author = session.getReference( Author.class, 1 + bookId % AUTHORS );
			session.persist( new Book( bookId, "book-" + bookId, author ) );
		}
	}

	private static List<Book> loadBooksWithInitializedAuthors(Session session) {
		final List<Book> books = session.createSelectionQuery( "from Book order by id", Book.class ).getResultList();
		Hibernate.initialize( books.get( 0 ).getAuthor() );
		return books;
	}

	private static void verifyAuthorsAreInitializedProxies(List<Book> books) {
		for ( var book : books ) {
			final Author author = book.getAuthor();
			if ( !( author instanceof HibernateProxy ) || !Hibernate.isInitialized( author ) ) {
				throw new IllegalStateException( "Expected an initialized proxy, got " + author.getClass() );
			}
		}
	}

	private static long sumOverAuthors(List<Book> books) {
		long checksum = 0;
		for ( int index = 0; index < books.size(); index++ ) {
			final Author author = books.get( index ).getAuthor();
			checksum += author.getName().length() + author.getBirthYear() + author.ageIn( 2026 );
		}
		return checksum;
	}

	@Entity(name = "Author")
	@BatchSize(size = AUTHORS)
	public static class Author {
		@Id
		private Integer id;
		private String name;
		private int birthYear;

		protected Author() {
		}

		public Author(Integer id, String name, int birthYear) {
			this.id = id;
			this.name = name;
			this.birthYear = birthYear;
		}

		public String getName() {
			return name;
		}

		public int getBirthYear() {
			return birthYear;
		}

		public int ageIn(int year) {
			return year - birthYear;
		}
	}

	@Entity(name = "Book")
	public static class Book {
		@Id
		private Integer id;
		private String title;
		@ManyToOne(fetch = FetchType.LAZY)
		private Author author;

		protected Book() {
		}

		public Book(Integer id, String title, Author author) {
			this.id = id;
			this.title = title;
			this.author = author;
		}

		public Author getAuthor() {
			return author;
		}
	}
}
