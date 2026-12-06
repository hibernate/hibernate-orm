package org.hibernate.benchmark.loading;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Cacheable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Transient;

import org.hibernate.CacheMode;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.cache.CachingRegionFactory;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

/// Measures loading entities with a sparse collection property among scalar properties.
/// Each invocation loads 16 entities in a fresh session; scores are per entity.
/// JDBC loads bypass the cache, while cached loads verify zero SQL during trial setup.
/// Use the JMH GC profiler for allocation and ProcessCpuProfiler for JVM CPU time.
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 8, time = 1)
@Fork(3)
public class CollectionSetterBenchmark {
	private static final int ENTITY_COUNT = 16;

	@Param({ "FIELD", "EAGER_PROPERTY", "LAZY_PROPERTY" })
	public String access;

	private SessionFactory factory;
	private Class<? extends Attributes> entityClass;
	private String query;

	@Setup
	public void setUp() {
		entityClass = switch ( access ) {
			case "FIELD" -> FieldOwner.class;
			case "EAGER_PROPERTY" -> EagerOwner.class;
			case "LAZY_PROPERTY" -> LazyOwner.class;
			default -> throw new IllegalArgumentException( access );
		};
		query = "from " + entityClass.getSimpleName() + " o"
				+ ( access.equals( "LAZY_PROPERTY" ) ? "" : " left join fetch o.elements" );
		var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.URL, "jdbc:h2:mem:collection_setter;DB_CLOSE_DELAY=-1" )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" )
				.applySetting( AvailableSettings.SHOW_SQL, false )
				.applySetting( AvailableSettings.USE_SECOND_LEVEL_CACHE, true )
				.applySetting( AvailableSettings.CACHE_REGION_FACTORY, CachingRegionFactory.class )
				.build();
		try {
			factory = new MetadataSources( registry ).addAnnotatedClass( entityClass )
					.buildMetadata().buildSessionFactory();
			factory.inTransaction( session -> {
				for ( int id = 1; id <= ENTITY_COUNT; id++ ) {
					var owner = newOwner();
					owner.setId( id );
					owner.getElements().addAll( List.of( "a", "b", "c" ) );
					session.persist( owner );
				}
			} );
			factory.getCache().evictAllRegions();
			cachedLoad();
			var statistics = factory.getStatistics();
			statistics.setStatisticsEnabled( true );
			statistics.clear();
			cachedLoad();
			if ( statistics.getPrepareStatementCount() != 0
					|| statistics.getSecondLevelCacheHitCount() < ENTITY_COUNT ) {
				throw new IllegalStateException( "Cached benchmark must load from the second-level cache without SQL" );
			}
			statistics.setStatisticsEnabled( false );
			try ( var session = factory.openSession() ) {
				var owner = session.find( entityClass, 1 );
				if ( Hibernate.isInitialized( owner.getElements() ) == access.equals( "LAZY_PROPERTY" ) ) {
					throw new IllegalStateException( "Unexpected collection initialization" );
				}
			}
		}
		catch ( RuntimeException | Error failure ) {
			StandardServiceRegistryBuilder.destroy( registry );
			throw failure;
		}
	}

	private Attributes newOwner() {
		return switch ( access ) {
			case "FIELD" -> new FieldOwner();
			case "EAGER_PROPERTY" -> new EagerOwner();
			case "LAZY_PROPERTY" -> new LazyOwner();
			default -> throw new IllegalArgumentException( access );
		};
	}

	@TearDown
	public void tearDown() {
		if ( factory != null ) {
			factory.close();
		}
	}

	@Benchmark
	@OperationsPerInvocation(ENTITY_COUNT)
	public List<? extends Attributes> jdbcLoad() {
		try ( var session = factory.openSession() ) {
			session.setCacheMode( CacheMode.IGNORE );
			return session.createSelectionQuery( query, entityClass ).getResultList();
		}
	}

	@Benchmark
	@OperationsPerInvocation(ENTITY_COUNT)
	public long cachedLoad() {
		try ( var session = factory.openSession() ) {
			long sum = 0;
			for ( int id = 1; id <= ENTITY_COUNT; id++ ) {
				sum += session.find( entityClass, id ).getId();
			}
			return sum;
		}
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public abstract static class Attributes {
		private int id;
		private String attribute00 = "value";
		private String attribute01 = "value";
		private String attribute02 = "value";
		private String attribute03 = "value";
		private String attribute04 = "value";
		private String attribute05 = "value";
		private String attribute06 = "value";
		private String attribute07 = "value";
		private String attribute08 = "value";
		private String attribute09 = "value";
		private String attribute10 = "value";
		private String attribute11 = "value";

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		public String getAttribute00() {
			return attribute00;
		}

		public void setAttribute00(String value) {
			attribute00 = value;
		}

		public String getAttribute01() {
			return attribute01;
		}

		public void setAttribute01(String value) {
			attribute01 = value;
		}

		public String getAttribute02() {
			return attribute02;
		}

		public void setAttribute02(String value) {
			attribute02 = value;
		}

		public String getAttribute03() {
			return attribute03;
		}

		public void setAttribute03(String value) {
			attribute03 = value;
		}

		public String getAttribute04() {
			return attribute04;
		}

		public void setAttribute04(String value) {
			attribute04 = value;
		}

		public String getAttribute05() {
			return attribute05;
		}

		public void setAttribute05(String value) {
			attribute05 = value;
		}

		public String getAttribute06() {
			return attribute06;
		}

		public void setAttribute06(String value) {
			attribute06 = value;
		}

		public String getAttribute07() {
			return attribute07;
		}

		public void setAttribute07(String value) {
			attribute07 = value;
		}

		public String getAttribute08() {
			return attribute08;
		}

		public void setAttribute08(String value) {
			attribute08 = value;
		}

		public String getAttribute09() {
			return attribute09;
		}

		public void setAttribute09(String value) {
			attribute09 = value;
		}

		public String getAttribute10() {
			return attribute10;
		}

		public void setAttribute10(String value) {
			attribute10 = value;
		}

		public String getAttribute11() {
			return attribute11;
		}

		public void setAttribute11(String value) {
			attribute11 = value;
		}

		@Transient
		public abstract List<String> getElements();
	}

	@Entity(name = "FieldOwner")
	@Access(AccessType.FIELD)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
	public static class FieldOwner extends Attributes {
		@Access(AccessType.FIELD)
		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
		private List<String> elements = new ArrayList<>();

		@Override
		public List<String> getElements() {
			return elements;
		}
	}

	@Entity(name = "EagerOwner")
	@Access(AccessType.PROPERTY)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
	public static class EagerOwner extends Attributes {
		private List<String> elements = new ArrayList<>();

		@Override
		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
		}
	}

	@Entity(name = "LazyOwner")
	@Access(AccessType.PROPERTY)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
	public static class LazyOwner extends Attributes {
		private List<String> elements = new ArrayList<>();

		@Override
		@ElementCollection(fetch = FetchType.LAZY)
		@OrderColumn
		@Cache(usage = CacheConcurrencyStrategy.READ_ONLY)
		public List<String> getElements() {
			return elements;
		}

		public void setElements(List<String> elements) {
			this.elements = elements;
		}
	}
}
