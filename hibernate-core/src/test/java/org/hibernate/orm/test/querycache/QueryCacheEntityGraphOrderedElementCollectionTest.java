package org.hibernate.orm.test.querycache;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.Cache;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionImplementor;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Cacheable;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.OrderColumn;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.annotations.CacheConcurrencyStrategy.READ_WRITE;
import static org.hibernate.jpa.HibernateHints.HINT_CACHEABLE;
import static org.hibernate.jpa.SpecHints.HINT_SPEC_FETCH_GRAPH;

@DomainModel(
		annotatedClasses = {
				QueryCacheEntityGraphOrderedElementCollectionTest.MyEntity.class,
				QueryCacheEntityGraphOrderedElementCollectionTest.MyChildEntity.class
		}
)
@ServiceRegistry(
		settings = {
				@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
				@Setting(name = AvailableSettings.USE_QUERY_CACHE, value = "true"),
				@Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "50"),
				@Setting(name = AvailableSettings.ORDER_INSERTS, value = "true"),
				@Setting(name = AvailableSettings.ORDER_UPDATES, value = "true")
		}
)
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-19067")
public class QueryCacheEntityGraphOrderedElementCollectionTest {

	private Long id;

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var child = new MyChildEntity( "A", "one", "two", "three" );
			session.persist( child );
			session.persist( new MyChildEntity( "B", "four", "five" ) );
			session.persist( new MyChildEntity( "C" ) );
			var entity = new MyEntity( child );
			session.persist( entity );
			id = entity.id;
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	public void testColdCache(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictAllRegions();
		myMethod( scope );
		myMethod( scope );
		myMethod( scope );
	}

	@Test
	public void testWarmCache(SessionFactoryScope scope) {
		myMethod( scope );
		myMethod( scope );
		myMethod( scope );
	}

	@Test
	public void testQueryCacheHitInSessionWithoutOwner(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictAllRegions();
		myMethod( scope );
		scope.getSessionFactory().getCache().evictEntityData();
		scope.getSessionFactory().getCache().evictCollectionData();
		scope.inTransaction( QueryCacheEntityGraphOrderedElementCollectionTest::findAll );
	}

	private void myMethod(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// MyEntityRepository.findById with @EntityGraph(attributePaths = "myProperty.myCollection")
			var graph = session.createEntityGraph( MyEntity.class );
			graph.addSubgraph( "myProperty" ).addAttributeNodes( "myCollection" );
			var myEntity = session.find( MyEntity.class, id, Map.of( HINT_SPEC_FETCH_GRAPH, graph ) );
			assertThat( myEntity ).isNotNull();

			findAll( session );

			// MyEntityRepository.save
			session.merge( myEntity );
		} );
	}

	// MyChildEntityRepository.findAll with @EntityGraph("MyChildEntityGraph") and the cacheable hint
	private static void findAll(SessionImplementor session) {
		var all = session.createQuery( "select e from MyChildEntity e", MyChildEntity.class )
				.setHint( HINT_SPEC_FETCH_GRAPH, session.getEntityGraph( "MyChildEntityGraph" ) )
				.setHint( HINT_CACHEABLE, true )
				.getResultList();
		assertThat( all ).hasSize( 3 );
		for ( var child : all ) {
			switch ( child.getCode() ) {
				case "A" -> assertThat( child.getMyCollection() )
						.extracting( e -> e.myProperty )
						.containsExactly( "one", "two", "three" );
				case "B" -> assertThat( child.getMyCollection() )
						.extracting( e -> e.myProperty )
						.containsExactly( "four", "five" );
				default -> assertThat( child.getMyCollection() ).isEmpty();
			}
		}
	}

	@Entity(name = "MyEntity")
	@Cacheable
	@Cache(usage = READ_WRITE)
	public static class MyEntity {
		@Id
		@GeneratedValue
		private Long id;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(nullable = false)
		private MyChildEntity myProperty;

		public MyEntity() {
		}

		public MyEntity(MyChildEntity myProperty) {
			this.myProperty = myProperty;
		}
	}

	@Entity(name = "MyChildEntity")
	@Cacheable
	@Cache(usage = READ_WRITE)
	@NamedEntityGraph(name = "MyChildEntityGraph", includeAllAttributes = true)
	public static class MyChildEntity {
		@Id
		private String code;

		@ElementCollection
		@CollectionTable(joinColumns = @JoinColumn(name = "code"))
		@OrderColumn
		@Cache(usage = READ_WRITE)
		private List<MyCollectionEntity> myCollection = new ArrayList<>();

		public MyChildEntity() {
		}

		public MyChildEntity(String code, String... values) {
			this.code = code;
			for ( var value : values ) {
				myCollection.add( new MyCollectionEntity( value ) );
			}
		}

		public String getCode() {
			return code;
		}

		public List<MyCollectionEntity> getMyCollection() {
			return myCollection;
		}
	}

	@Embeddable
	public static class MyCollectionEntity {
		@Column(nullable = false)
		private String myProperty;

		public MyCollectionEntity() {
		}

		public MyCollectionEntity(String myProperty) {
			this.myProperty = myProperty;
		}
	}
}
