package org.hibernate.orm.test.cache;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Version;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.NaturalId;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.generator.EventType;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.annotations.CacheConcurrencyStrategy.READ_WRITE;
import static org.hibernate.annotations.CacheConcurrencyStrategy.TRANSACTIONAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		NonUpdatableCacheTest.Person.class,
		NonUpdatableCacheTest.Document.class,
		NonUpdatableCacheTest.Product.class,
		NonUpdatableCacheTest.Employee.class,
		NonUpdatableCacheTest.Booking.class,
		NonUpdatableCacheTest.Invoice.class
})
@SessionFactory
@ServiceRegistry(settings = @Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
class NonUpdatableCacheTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var person = new Person();
			person.id = 1;
			person.ssn = "1234";
			person.name = "Alice";
			session.persist( person );
			var document = new Document();
			document.id = 1;
			document.title = "Original";
			document.author = person;
			document.createdBy = "Alice";
			session.persist( document );
			var product = new Product();
			product.id = 1;
			product.details = new Details();
			product.details.code = "A";
			product.details.description = "Original";
			session.persist( product );
			var employee = new Employee();
			employee.id = 1;
			employee.badge = "E1";
			employee.name = "Alice";
			session.persist( employee );
			var booking = new Booking();
			booking.id = 1;
			booking.reference = "B1";
			booking.room = "101";
			session.persist( booking );
			var invoice = new Invoice();
			invoice.id = 1;
			invoice.customer = "Alice";
			session.persist( invoice );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-2781")
	void updateManagedEntity(SessionFactoryScope scope) {
		var cache = scope.getSessionFactory().getCache();
		assertTrue( cache.containsEntity( Person.class, 1 ) );
		scope.inTransaction( session -> {
			var person = session.find( Person.class, 1 );
			person.ssn = "4321";
			person.name = "Bob";
		} );
		scope.inTransaction( session -> {
			var person = session.find( Person.class, 1 );
			assertEquals( "Bob", person.name );
			assertEquals( "1234", person.ssn );
		} );
		assertTrue( cache.containsEntity( Person.class, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15056")
	void mergeWithMissingValues(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var document = new Document();
			document.id = 1;
			document.title = "Revised";
			session.merge( document );
		} );
		scope.inTransaction( session -> {
			var document = session.find( Document.class, 1 );
			assertEquals( "Revised", document.title );
			assertNotNull( document.author );
			assertEquals( 1, document.author.id );
			assertEquals( "Alice", document.createdBy );
		} );
		assertTrue( scope.getSessionFactory().getCache().containsEntity( Document.class, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-2781")
	void updatePartOfEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var details = session.find( Product.class, 1 ).details;
			details.code = "B";
			details.description = "Revised";
		} );
		scope.inTransaction( session -> {
			var product = session.find( Product.class, 1 );
			assertEquals( "Revised", product.details.description );
			assertEquals( "A", product.details.code );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-2781")
	void forceVersionIncrementAfterUpdate(SessionFactoryScope scope) {
		scope.inSession( session -> {
			session.beginTransaction();
			var product = session.find( Product.class, 1 );
			product.details.code = "B";
			product.details.description = "Revised";
			session.getTransaction().commit();

			// The same persistence context still holds the code we did not write.
			session.beginTransaction();
			session.lock( product, LockModeType.OPTIMISTIC_FORCE_INCREMENT );
			session.getTransaction().commit();
		} );
		scope.inTransaction( session -> {
			var product = session.find( Product.class, 1 );
			assertEquals( 2, product.version );
			assertEquals( "A", product.details.code );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-2781")
	void updateEntityWithImmutableNaturalId(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Employee.class, 1 ).name = "Bob" );
		// The flush rejects a change to the natural id, so the update can be cached.
		assertTrue( scope.getSessionFactory().getCache().containsEntity( Employee.class, 1 ) );
		scope.inTransaction( session -> {
			var employee = session.find( Employee.class, 1 );
			assertEquals( "Bob", employee.name );
			assertEquals( "E1", employee.badge );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-2781")
	void updatePartOfNaturalId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// The flush does not verify a natural id with a mutable attribute.
			var booking = session.find( Booking.class, 1 );
			booking.reference = "B2";
			booking.room = "102";
		} );
		scope.inTransaction( session -> {
			var booking = session.find( Booking.class, 1 );
			assertEquals( "102", booking.room );
			assertEquals( "B1", booking.reference );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-2781")
	void updateEntityWithGeneratedValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var invoice = session.find( Invoice.class, 1 );
			invoice.customer = "Bob";
			invoice.approvals = 5;
		} );
		// The update reads the generated value back, so the update can be cached.
		assertTrue( scope.getSessionFactory().getCache().containsEntity( Invoice.class, 1 ) );
		scope.inTransaction( session -> {
			var invoice = session.find( Invoice.class, 1 );
			assertEquals( "Bob", invoice.customer );
			assertEquals( 0, invoice.approvals );
		} );
	}

	@Entity(name = "Person")
	@Cache(usage = TRANSACTIONAL)
	static class Person {
		@Id Integer id;
		@Column(updatable = false) String ssn;
		String name;
	}

	@Entity(name = "Document")
	@Cache(usage = READ_WRITE)
	static class Document {
		@Id Integer id;
		String title;
		@ManyToOne @JoinColumn(updatable = false) Person author;
		@Column(updatable = false) String createdBy;
	}

	@Entity(name = "Product")
	@Cache(usage = TRANSACTIONAL)
	static class Product {
		@Id Integer id;
		@Version int version;
		@Embedded Details details;
	}

	@Embeddable
	static class Details {
		@Column(updatable = false) String code;
		String description;
	}

	@Entity(name = "Employee")
	@Cache(usage = TRANSACTIONAL)
	static class Employee {
		@Id Integer id;
		@NaturalId String badge;
		String name;
	}

	@Entity(name = "Booking")
	@Cache(usage = TRANSACTIONAL)
	static class Booking {
		@Id Integer id;
		@NaturalId String reference;
		@NaturalId(mutable = true) String room;
	}

	@Entity(name = "Invoice")
	@Cache(usage = TRANSACTIONAL)
	static class Invoice {
		@Id Integer id;
		String customer;
		@Generated(event = {EventType.INSERT, EventType.UPDATE})
		@ColumnDefault("0")
		@Column(insertable = false, updatable = false)
		Integer approvals;
	}
}
