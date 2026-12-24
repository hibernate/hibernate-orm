package org.hibernate.temporal.audit;

import org.hibernate.Hibernate;
import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.HQLSelect;
import org.hibernate.annotations.SQLSelect;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditLogFindLoaderTest.Book.class,
		AuditLogFindLoaderTest.Article.class,
		AuditLogFindLoaderTest.Category.class
})
@ServiceRegistry(settings = @Setting(
		name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditLogFindLoaderTest$ChangesetIds"
))
class AuditLogFindLoaderTest {
	public static class ChangesetIds implements ChangesetIdentifierSupplier<Integer> {
		private int changeset;

		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++changeset;
		}
	}

	@BeforeClassTemplate
	void createHistory(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Book( 1, "First edition" ) );
			session.persist( new Book( 2, "Out of print" ) );
			final var draft = new Article();
			draft.id = 1;
			session.persist( draft );
			final var parent = new Category( 1, null );
			session.persist( parent );
			session.persist( new Category( 2, parent ) );
			session.persist( new Category( 3, null ) );
		} );
		scope.inTransaction( session -> {
			session.find( Book.class, 1 ).title = "Second edition";
			session.remove( session.find( Book.class, 2 ) );
			session.persist( new Book( 3, "New book" ) );
			session.remove( session.find( Category.class, 3 ) );
		} );
	}

	@AfterClassTemplate
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testSqlSelect(SessionFactoryScope scope) {
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( "First edition", log.find( Book.class, 1, 1 ).title );
			assertEquals( "Out of print", log.find( Book.class, 2, 1 ).title );
			assertNull( log.find( Book.class, 3, 1 ) );
			assertEquals( "Second edition", log.find( Book.class, 1, 2 ).title );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testHqlSelect(SessionFactoryScope scope) {
		scope.inSession( session -> assertNull( session.find( Article.class, 1 ) ) );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var draft = log.find( Article.class, 1, 1 );
			assertNotNull( draft );
			assertFalse( draft.published );
			assertSame( draft, log.find( Article.class, 1, 1, true ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testBatchFetchAfterDeletion(SessionFactoryScope scope) {
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertNotNull( log.find( Category.class, 3, 2, true ) );
			// Leave the parent in the batch fetch queue for the next category lookup.
			final var child = log.find( Category.class, 2, 2 );
			assertFalse( Hibernate.isInitialized( child.parent ) );
			assertNull( log.find( Category.class, 3, 2 ) );
		}
	}

	@Audited
	@Entity(name = "Book")
	@Table(name = "books")
	@SQLSelect(sql = "select id, title from books where id = ?")
	static class Book {
		@Id
		int id;
		String title;

		Book() {
		}

		Book(int id, String title) {
			this.id = id;
			this.title = title;
		}
	}

	@Audited
	@Entity(name = "Article")
	@HQLSelect(query = "from Article where id = ?1 and published = true")
	static class Article {
		@Id
		int id;
		boolean published;
	}

	@Audited
	@Entity(name = "Category")
	@BatchSize(size = 5)
	static class Category {
		@Id
		int id;
		@ManyToOne(fetch = LAZY)
		Category parent;

		Category() {
		}

		Category(int id, Category parent) {
			this.id = id;
			this.parent = parent;
		}
	}
}
