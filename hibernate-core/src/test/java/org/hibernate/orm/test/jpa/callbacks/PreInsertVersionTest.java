package org.hibernate.orm.test.jpa.callbacks;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreInsert;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Jira("https://hibernate.atlassian.net/browse/HHH-21567")
@DomainModel(annotatedClasses = PreInsertVersionTest.Book.class)
@SessionFactory
public class PreInsertVersionTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testModifiedBeforeFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var book = new Book( 1, "draft" );
			session.persist( book );
			book.title = "final";
			session.flush();
			assertTrue( book.inserted );
			assertEquals( 1, book.version );
		} );
		scope.inTransaction( session -> {
			final var book = session.find( Book.class, 1 );
			assertEquals( "final", book.title );
			assertEquals( 1, book.updates );
			assertEquals( 1, book.version );
			book.title = "revised";
		} );
		scope.inTransaction( session -> {
			final var book = session.find( Book.class, 1 );
			assertEquals( "revised", book.title );
			assertEquals( 2, book.updates );
			assertEquals( 2, book.version );
		} );
	}

	@Test
	void testNotModifiedBeforeFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Book( 2, "final" ) ) );
		scope.inTransaction( session -> {
			final var book = session.find( Book.class, 2 );
			assertEquals( 0, book.updates );
			assertEquals( 0, book.version );
		} );
	}

	@Entity(name = "Book")
	static class Book {
		@Id
		int id;
		@Version
		int version;
		String title;
		@Transient
		boolean inserted;
		int updates;

		Book() {
		}

		Book(int id, String title) {
			this.id = id;
			this.title = title;
		}

		@PreInsert
		void preInsert() {
			inserted = true;
		}

		@PreUpdate
		void preUpdate() {
			updates++;
		}
	}
}
