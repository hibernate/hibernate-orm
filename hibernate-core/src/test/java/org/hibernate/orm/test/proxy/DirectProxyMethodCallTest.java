package org.hibernate.orm.test.proxy;

import java.io.IOException;
import java.util.Locale;
import java.util.Objects;

import org.hibernate.Hibernate;
import org.hibernate.LazyInitializationException;
import org.hibernate.Session;
import org.hibernate.proxy.HibernateProxy;

import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Methods of an initialized class-based proxy call the entity directly, without reflection,
 * and keep the behavior of the interceptor.
 */
@Jira("https://hibernate.atlassian.net/browse/HHH-21402")
@DomainModel(annotatedClasses = {
		DirectProxyMethodCallTest.Book.class,
		DirectProxyMethodCallTest.Novel.class,
		DirectProxyMethodCallTest.Edition.class
})
@SessionFactory(useCollectingStatementInspector = true)
public class DirectProxyMethodCallTest {

	private static final long BOOK_ID = 1L;
	private static final long NOVEL_ID = 2L;
	private static final long EDITION_ID = 3L;
	private static final String EDITION_ISBN = "978-0-441-17271-9";
	private static final StackWalker STACK_WALKER = StackWalker.getInstance( RETAIN_CLASS_REFERENCE );

	private static Class<?> lastCaller;

	@BeforeAll
	static void createBooks(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Book( BOOK_ID, "Dune", 412 ) );
			session.persist( new Novel( NOVEL_ID, "Solaris", 204 ) );
			session.persist( new Edition( EDITION_ID, EDITION_ISBN ) );
		} );
	}

	@AfterAll
	static void dropBooks(SessionFactoryScope scope) {
		scope.dropData();
	}

	@BeforeEach
	void forgetCaller(SessionFactoryScope scope) {
		lastCaller = null;
		scope.getCollectingStatementInspector().clear();
	}

	@Test
	void initializedProxyCallsEntityDirectly(SessionFactoryScope scope) {
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inSession( session -> {
			final Book book = session.getReference( Book.class, BOOK_ID );

			assertThat( book.getTitle() ).isEqualTo( "Dune" );
			assertThat( lastCaller ).isNotSameAs( book.getClass() );
			assertThat( book.getTitle() ).isEqualTo( "Dune" );
			assertThat( lastCaller ).isSameAs( book.getClass() );
			inspector.assertExecutedCount( 1 );
		} );
	}

	@Test
	void identifierGetterDoesNotInitialize(SessionFactoryScope scope) {
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inSession( session -> {
			final Book book = session.getReference( Book.class, BOOK_ID );

			assertThat( book.getId() ).isEqualTo( BOOK_ID );
			assertThat( Hibernate.isInitialized( book ) ).isFalse();
			inspector.assertExecutedCount( 0 );
		} );
	}

	@Test
	void argumentsAndResultsKeepTheirTypes(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			assertThat( book.pagesTimes( 2, 3_000_000_000L ) ).isEqualTo( 412 * 2 * 3_000_000_000L );
			assertThat( lastCaller ).isSameAs( book.getClass() );
			assertThat( book.chapters( 3 ) ).containsExactly( "Dune 1", "Dune 2", "Dune 3" );
			assertThat( lastCaller ).isSameAs( book.getClass() );
		} );
	}

	@Test
	void methodReturningEntityReturnsProxy(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			assertThat( book.withTitle( "Dune Messiah" ) ).isSameAs( book );
			assertThat( lastCaller ).isSameAs( book.getClass() );
			assertThat( book.getTitle() ).isEqualTo( "Dune Messiah" );
		} );
	}

	@Test
	void exceptionsPropagateUnchanged(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			assertThatThrownBy( () -> book.failWith( "torn page" ) )
					.isExactlyInstanceOf( IOException.class )
					.hasMessage( "torn page" );
			assertThat( lastCaller ).isSameAs( book.getClass() );
		} );
	}

	@Test
	void inheritedPublicAndDefaultMethodsAreCalledDirectly(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			assertThat( book.catalogNumber() ).isEqualTo( "B-1" );
			assertThat( lastCaller ).isSameAs( book.getClass() );
			assertThat( book.citation() ).isEqualTo( "\"Dune\"" );
			assertThat( lastCaller ).isSameAs( book.getClass() );
		} );
	}

	@Test
	void nonPublicMethodsKeepInterceptorDispatch(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			assertThat( book.shelfLabel() ).isEqualTo( "DUNE" );
			assertThat( lastCaller ).isNotSameAs( book.getClass() );
			assertThat( book.shelfMark() ).isEqualTo( "S-1" );
			assertThat( lastCaller ).isNotSameAs( book.getClass() );
		} );
	}

	@Test
	void methodsSpecializedFromGenericSuperclassKeepInterceptorDispatch(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			book.setLabel( "Science fiction" );
			assertThat( lastCaller ).isNotSameAs( book.getClass() );
			assertThat( book.getLabel() ).isEqualTo( "Science fiction" );
			assertThat( lastCaller ).isNotSameAs( book.getClass() );
		} );
	}

	@Test
	void overriddenEqualsAndHashCodeRunOnEntity(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Edition edition = session.getReference( Edition.class, EDITION_ID );
			Hibernate.initialize( edition );

			assertThat( edition.equals( new Edition( 4L, EDITION_ISBN ) ) ).isTrue();
			assertThat( lastCaller ).isNotSameAs( edition.getClass() );
			assertThat( edition.hashCode() ).isEqualTo( EDITION_ISBN.hashCode() );
			assertThat( edition.describe() ).isEqualTo( "ISBN " + EDITION_ISBN );
			assertThat( lastCaller ).isSameAs( edition.getClass() );
		} );
	}

	@Test
	void overriddenMethodDispatchesToLoadedSubclass(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book novel = initializedReference( session, NOVEL_ID );

			assertThat( novel ).isNotInstanceOf( Novel.class );
			assertThat( novel.genre() ).isEqualTo( "novel" );
			assertThat( lastCaller ).isSameAs( novel.getClass() );
		} );
	}

	@Test
	void identifierSetterStillUpdatesLazyInitializer(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			book.setId( 99L );

			assertThat( lastCaller ).isNotSameAs( book.getClass() );
			assertThat( ( (HibernateProxy) book ).getHibernateLazyInitializer().getInternalIdentifier() )
					.isEqualTo( 99L );
			session.clear();
		} );
	}

	@Test
	void equalsAndHashCodeStayWithLazyInitializer(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Book book = initializedReference( session, BOOK_ID );

			assertThat( book.hashCode() ).isEqualTo( System.identityHashCode( book ) );
			assertThat( book.equals( book ) ).isTrue();
		} );
	}

	@Test
	void uninitializedDetachedProxyStillFails(SessionFactoryScope scope) {
		final Book book = scope.fromSession( session -> session.getReference( Book.class, BOOK_ID ) );

		assertThatThrownBy( book::getTitle ).isInstanceOf( LazyInitializationException.class );
	}

	private static Book initializedReference(Session session, long id) {
		final Book book = session.getReference( Book.class, id );
		Hibernate.initialize( book );
		return book;
	}

	private static void recordCaller() {
		lastCaller = STACK_WALKER.walk( frames -> frames.skip( 2 ).findFirst() )
				.orElseThrow()
				.getDeclaringClass();
	}

	public interface Citable {
		String getTitle();

		default String citation() {
			final String title = getTitle();
			recordCaller();
			return '"' + title + '"';
		}
	}

	@MappedSuperclass
	public abstract static class CatalogItem<L> {
		@Id
		private Long id;
		@Transient
		private L label;

		protected CatalogItem() {
		}

		protected CatalogItem(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			recordCaller();
			this.id = id;
		}

		public L getLabel() {
			recordCaller();
			return label;
		}

		public void setLabel(L label) {
			recordCaller();
			this.label = label;
		}

		public String catalogNumber() {
			recordCaller();
			return "B-" + id;
		}

		String shelfMark() {
			recordCaller();
			return "S-" + id;
		}
	}

	@Entity(name = "Book")
	public static class Book extends CatalogItem<String> implements Citable {
		private String title;
		private int pages;

		protected Book() {
		}

		public Book(Long id, String title, int pages) {
			super( id );
			this.title = title;
			this.pages = pages;
		}

		@Override
		public String getTitle() {
			recordCaller();
			return title;
		}

		public Book withTitle(String title) {
			recordCaller();
			this.title = title;
			return this;
		}

		public long pagesTimes(int copies, long factor) {
			recordCaller();
			return pages * copies * factor;
		}

		public String[] chapters(int count) {
			recordCaller();
			final String[] chapters = new String[count];
			for ( int chapter = 1; chapter <= count; chapter++ ) {
				chapters[chapter - 1] = title + " " + chapter;
			}
			return chapters;
		}

		public void failWith(String message) throws IOException {
			recordCaller();
			throw new IOException( message );
		}

		protected String shelfLabel() {
			recordCaller();
			return title.toUpperCase( Locale.ROOT );
		}

		public String genre() {
			recordCaller();
			return "book";
		}
	}

	@Entity(name = "Novel")
	public static class Novel extends Book {
		protected Novel() {
		}

		public Novel(Long id, String title, int pages) {
			super( id, title, pages );
		}

		@Override
		public String genre() {
			recordCaller();
			return "novel";
		}
	}

	@Entity(name = "Edition")
	public static class Edition {
		@Id
		private Long id;
		private String isbn;

		protected Edition() {
		}

		public Edition(Long id, String isbn) {
			this.id = id;
			this.isbn = isbn;
		}

		public String describe() {
			recordCaller();
			return "ISBN " + isbn;
		}

		@Override
		public boolean equals(Object other) {
			recordCaller();
			return other instanceof Edition edition && Objects.equals( isbn, edition.getIsbn() );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( isbn );
		}

		public String getIsbn() {
			return isbn;
		}
	}
}
