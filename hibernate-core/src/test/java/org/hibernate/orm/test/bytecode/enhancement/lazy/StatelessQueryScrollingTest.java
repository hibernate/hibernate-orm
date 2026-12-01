package org.hibernate.orm.test.bytecode.enhancement.lazy;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.StatelessSession;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Steve Ebersole
 */
@DomainModel(
		annotatedClasses = {
				StatelessQueryScrollingTest.Task.class,
				StatelessQueryScrollingTest.User.class,
				StatelessQueryScrollingTest.Resource.class,
				StatelessQueryScrollingTest.Product.class,
				StatelessQueryScrollingTest.Producer.class,
				StatelessQueryScrollingTest.Vendor.class
		}
)
@SessionFactory
@BytecodeEnhanced
public class StatelessQueryScrollingTest {

	@Test
	public void testDynamicFetchScMapsIdProxyBidirectionalTestroll(SessionFactoryScope scope) {
		ScrollableResults<Task> scrollableResults = null;
		final StatelessSession statelessSession = scope.getSessionFactory().openStatelessSession();
		try {
			var query = statelessSession.createQuery( "from Task t join fetch t.resource join fetch t.user", Task.class );
			scrollableResults = query.scroll( ScrollMode.FORWARD_ONLY );
			while ( scrollableResults.next() ) {
				Task taskRef = scrollableResults.get();
				assertTrue( Hibernate.isInitialized( taskRef ) );
				assertTrue( Hibernate.isInitialized( taskRef.getUser() ) );
				assertTrue( Hibernate.isInitialized( taskRef.getResource() ) );
				assertFalse( Hibernate.isInitialized( taskRef.getResource().getOwner() ) );
			}
		}
		finally {
			if ( scrollableResults != null ) {
				scrollableResults.close();
			}
			statelessSession.close();
		}
	}

	@Test
	public void testDynamicFetchCollectionScroll(SessionFactoryScope scope) {
		ScrollableResults<Producer> scrollableResults = null;
		StatelessSession statelessSession = scope.getSessionFactory().openStatelessSession();
		statelessSession.beginTransaction();

		try {
			var query = statelessSession.createQuery( "select p from Producer p join fetch p.products order by p.id", Producer.class );
			scrollableResults = query.scroll( ScrollMode.FORWARD_ONLY );
			while ( scrollableResults.next() ) {
				Producer producer = scrollableResults.get();
				assertTrue( Hibernate.isInitialized( producer ) );
				assertTrue( Hibernate.isPropertyInitialized( producer, "products" ) );
				assertTrue( Hibernate.isInitialized( producer.getProducts() ) );

				for ( Product product : producer.getProducts() ) {
					assertTrue( Hibernate.isInitialized( product ) );
					assertFalse( Hibernate.isInitialized( product.getVendor() ) );
				}
			}
		}
		finally {
			if ( scrollableResults != null ) {
				scrollableResults.close();
			}
			statelessSession.getTransaction().commit();
			statelessSession.close();
		}
	}


	@Test
	@JiraKey("HHH-13405")
	public void testCompleteCollectionContentsDuringScroll(SessionFactoryScope scope) {
		final List<Producer> producers = new ArrayList<>();
		scope.inStatelessTransaction( session -> {
			try ( var results = session.createQuery(
					"select p from Producer p join fetch p.products order by p.id",
					Producer.class
			).scroll( ScrollMode.FORWARD_ONLY ) ) {
				assertTrue( results.next() );
				final Producer first = results.get();
				assertEquals( 1, first.getId() );
				assertTrue( Hibernate.isInitialized( first.getProducts() ) );
				assertEquals( 2, first.getProducts().size() );
				assertEquals( Set.of( 1, 2 ), first.getProducts().stream().map( Product::getId ).collect( toSet() ) );
				first.getProducts().forEach( product -> assertSame( first, product.getProducer() ) );
				producers.add( first );

				assertTrue( results.next() );
				final Producer second = results.get();
				assertEquals( 2, second.getId() );
				assertTrue( Hibernate.isInitialized( second.getProducts() ) );
				assertEquals( 1, second.getProducts().size() );
				assertEquals( Set.of( 3 ), second.getProducts().stream().map( Product::getId ).collect( toSet() ) );
				second.getProducts().forEach( product -> assertSame( second, product.getProducer() ) );
				producers.add( second );
				assertFalse( results.next() );
			}
		} );
		assertEquals( Set.of( 1, 2 ), producers.get( 0 ).getProducts().stream().map( Product::getId ).collect( toSet() ) );
		assertEquals( Set.of( 3 ), producers.get( 1 ).getProducts().stream().map( Product::getId ).collect( toSet() ) );
	}

	@BeforeEach
	public void createTestData(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					Date now = new Date();
					User me = new User( "me" );
					User you = new User( "you" );
					Resource yourClock = new Resource( "clock", you );
					Task task = new Task( me, "clean", yourClock, now ); // :)

					session.persist( me );
					session.persist( you );
					session.persist( yourClock );
					session.persist( task );

					User u3 = new User( "U3" );
					User u4 = new User( "U4" );
					Resource it = new Resource( "it", u4 );
					Task task2 = new Task( u3, "beat", it, now ); // :))

					session.persist( u3 );
					session.persist( u4 );
					session.persist( it );
					session.persist( task2 );
				}
		);

		scope.inTransaction(
				session -> {
					Producer p1 = new Producer( 1, "Acme" );
					Producer p2 = new Producer( 2, "ABC" );

					session.persist( p1 );
					session.persist( p2 );

					Vendor v1 = new Vendor( 1, "v1" );
					Vendor v2 = new Vendor( 2, "v2" );

					session.persist( v1 );
					session.persist( v2 );

					final Product product1 = new Product( 1, "123", v1, p1 );
					final Product product2 = new Product( 2, "456", v1, p1 );
					final Product product3 = new Product( 3, "789", v1, p2 );

					session.persist( product1 );
					session.persist( product2 );
					session.persist( product3 );
				}
		);
	}

	@AfterEach
	public void deleteTestData(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Collection fetch scrolling

	@Entity(name = "Producer")
	public static class Producer {
		@Id
		private Integer id;

		private String name;

		@OneToMany(mappedBy = "producer", fetch = FetchType.LAZY)
		private Set<Product> products = new HashSet<>();

		public Producer() {
		}

		public Producer(Integer id, String name) {
			this.id = id;
			this.name = name;
		}

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public Set<Product> getProducts() {
			return products;
		}

		public void setProducts(Set<Product> products) {
			this.products = products;
		}
	}

	@Entity(name = "Product")
	public static class Product {
		@Id
		private Integer id;
		private String sku;

		@ManyToOne(fetch = FetchType.LAZY)
		private Vendor vendor;

		@ManyToOne(fetch = FetchType.LAZY)
		private Producer producer;

		public Product() {
		}

		public Product(Integer id, String sku, Vendor vendor, Producer producer) {
			this.id = id;
			this.sku = sku;
			this.vendor = vendor;
			this.producer = producer;
		}

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getSku() {
			return sku;
		}

		public void setSku(String sku) {
			this.sku = sku;
		}

		public Vendor getVendor() {
			return vendor;
		}

		public void setVendor(Vendor vendor) {
			this.vendor = vendor;
		}

		public Producer getProducer() {
			return producer;
		}

		public void setProducer(Producer producer) {
			this.producer = producer;
		}
	}

	@Entity(name = "Vendor")
	public static class Vendor {
		@Id
		private Integer id;
		private String name;

		@OneToMany(mappedBy = "vendor", fetch = FetchType.LAZY)
		private Set<Product> products = new HashSet<>();

		public Vendor() {
		}

		public Vendor(Integer id, String name) {
			this.id = id;
			this.name = name;
		}

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public Set<Product> getProducts() {
			return products;
		}

		public void setProducts(Set<Product> products) {
			this.products = products;
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Entity fetch scrolling

	@Entity(name = "Resource")
	@Table(name = "resources")
	public static class Resource {
		@Id
		@GeneratedValue(generator = "increment")
		private Long id;
		private String name;
		@ManyToOne(fetch = FetchType.LAZY)
		private User owner;

		public Resource() {
		}

		public Resource(String name, User owner) {
			this.name = name;
			this.owner = owner;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public User getOwner() {
			return owner;
		}

		public void setOwner(User owner) {
			this.owner = owner;
		}
	}

	@Entity(name = "User")
	@Table(name = "users")
	public static class User {
		@Id
		@GeneratedValue(generator = "increment")
		private Long id;
		private String name;

		public User() {
		}

		public User(String name) {
			this.name = name;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Task")
	public static class Task {
		@Id
		@GeneratedValue(generator = "increment")
		private Long id;
		private String description;
		@ManyToOne(fetch = FetchType.LAZY)
		private User user;
		@ManyToOne(fetch = FetchType.LAZY)
		private Resource resource;
		private Date dueDate;
		private Date startDate;
		private Date completionDate;

		public Task() {
		}

		public Task(User user, String description, Resource resource, Date dueDate) {
			this( user, description, resource, dueDate, null, null );
		}

		public Task(
				User user,
				String description,
				Resource resource,
				Date dueDate,
				Date startDate,
				Date completionDate) {
			this.user = user;
			this.resource = resource;
			this.description = description;
			this.dueDate = dueDate;
			this.startDate = startDate;
			this.completionDate = completionDate;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public User getUser() {
			return user;
		}

		public void setUser(User user) {
			this.user = user;
		}

		public Resource getResource() {
			return resource;
		}

		public void setResource(Resource resource) {
			this.resource = resource;
		}

		public String getDescription() {
			return description;
		}

		public void setDescription(String description) {
			this.description = description;
		}

		public Date getDueDate() {
			return dueDate;
		}

		public void setDueDate(Date dueDate) {
			this.dueDate = dueDate;
		}

		public Date getStartDate() {
			return startDate;
		}

		public void setStartDate(Date startDate) {
			this.startDate = startDate;
		}

		public Date getCompletionDate() {
			return completionDate;
		}

		public void setCompletionDate(Date completionDate) {
			this.completionDate = completionDate;
		}
	}

}
