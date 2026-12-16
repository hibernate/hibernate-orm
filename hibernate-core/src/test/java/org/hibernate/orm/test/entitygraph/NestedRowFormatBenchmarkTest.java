package org.hibernate.orm.test.entitygraph;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;
import org.hibernate.FetchMethod;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.PostgreSQLDialect;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Compares the JSON and binary record formats of NESTED fetching, and subselect fetching,
 * on PostgreSQL. Run with:
 * <pre>
 * ./gradlew :hibernate-core:test -Pdb=postgresql --tests '*NestedRowFormatBenchmarkTest' \
 *     -Dhibernate.nested.benchmark=true \
 *     -Dhibernate.connection.binaryTransferEnable=2249 -Dhibernate.connection.prepareThreshold=-1
 * </pre>
 */
class NestedRowFormatBenchmarkTest {

	private static final int WARMUP = 30;
	private static final int MEASURED = 60;

	@Test
	void compareFormats() {
		assumeTrue( Boolean.getBoolean( "hibernate.nested.benchmark" ) );
		// the test configuration traces every bound and extracted value
		Configurator.setAllLevels( "org.hibernate", Level.WARN );
		try ( var json = sessionFactory( false, "create-drop" ) ) {
			assumeTrue( json.getJdbcServices().getDialect() instanceof PostgreSQLDialect );
			try ( var binary = sessionFactory( true, "none" ) ) {
				report( "1000 owners x 10 items", json, binary, 1000, 10 );
				report( "200 owners x 100 items", json, binary, 200, 100 );
				report( "20 owners x 1000 items", json, binary, 20, 1000 );
				report( "2000 owners x 1 item", json, binary, 2000, 1 );
			}
		}
	}

	private static org.hibernate.engine.spi.SessionFactoryImplementor sessionFactory(boolean binary, String ddl) {
		return (org.hibernate.engine.spi.SessionFactoryImplementor) new Configuration()
				.addAnnotatedClass( Owner.class )
				.addAnnotatedClass( Item.class )
				.setProperty( AvailableSettings.HBM2DDL_AUTO, ddl )
				.setProperty( AvailableSettings.SHOW_SQL, "false" )
				.setProperty( DialectSpecificSettings.POSTGRESQL_NESTED_BINARY_ARRAYS, Boolean.toString( binary ) )
				.buildSessionFactory();
	}

	private static void populate(SessionFactory factory, int owners, int itemsPerOwner) {
		factory.inTransaction( s -> {
			s.createNativeMutationQuery( "delete from bench_item" ).executeUpdate();
			s.createNativeMutationQuery( "delete from bench_owner" ).executeUpdate();
			s.createNativeMutationQuery(
					"insert into bench_owner (id, name) select g, 'owner ' || g from generate_series(1, :n) g" )
					.setParameter( "n", owners )
					.executeUpdate();
			s.createNativeMutationQuery(
					"""
					insert into bench_item (id, owner_id, code, description, amount, quantity, created_at, active)
					select g, (g - 1) / :per + 1, 'CODE-' || g, 'Item number ' || g || ' with a "quoted" description',
						(g % 100000) / 100.0, g % 50, timestamp '2024-01-01 10:00:00' + g * interval '1 minute', g % 2 = 0
					from generate_series(1, :total) g
					""" )
					.setParameter( "per", itemsPerOwner )
					.setParameter( "total", owners * itemsPerOwner )
					.executeUpdate();
			// the correlated subquery of NESTED, unlike the subselect, needs an index on the foreign key
			s.createNativeMutationQuery( "create index if not exists bench_item_owner on bench_item (owner_id)" )
					.executeUpdate();
			s.createNativeMutationQuery( "analyze bench_owner" ).executeUpdate();
			s.createNativeMutationQuery( "analyze bench_item" ).executeUpdate();
		} );
	}

	/**
	 * Loads every owner with its items, and returns a checksum of what was loaded.
	 */
	private static long load(SessionFactory factory, FetchMethod method, long[] nanos, int index) {
		return factory.fromTransaction( s -> {
			final var graph = s.createEntityGraph( Owner.class );
			graph.addAttributeNode( "items" ).addOption( method );
			final long start = System.nanoTime();
			final var owners = s.createSelectionQuery( "from BenchOwner o order by o.id", graph ).getResultList();
			long checksum = 0;
			for ( var owner : owners ) {
				for ( var item : owner.items ) {
					checksum = checksum * 31 + item.id + item.quantity + item.amount.unscaledValue().longValue()
							+ item.code.length() + item.description.length() + item.createdAt.getMinute()
							+ ( item.active ? 1 : 0 );
				}
			}
			if ( nanos != null ) {
				nanos[index] = System.nanoTime() - start;
			}
			return checksum;
		} );
	}

	private static void report(String name, SessionFactory json, SessionFactory binary, int owners, int perOwner) {
		populate( json, owners, perOwner );
		final long expected = load( json, FetchMethod.NESTED, null, 0 );
		assertThat( load( binary, FetchMethod.NESTED, null, 0 ) ).isEqualTo( expected );
		assertThat( load( json, FetchMethod.BY_SUBQUERY, null, 0 ) ).isEqualTo( expected );
		for ( int i = 0; i < WARMUP; i++ ) {
			load( json, FetchMethod.NESTED, null, 0 );
			load( binary, FetchMethod.NESTED, null, 0 );
			load( json, FetchMethod.BY_SUBQUERY, null, 0 );
		}
		final long[] jsonNanos = new long[MEASURED];
		final long[] binaryNanos = new long[MEASURED];
		final long[] subselectNanos = new long[MEASURED];
		for ( int i = 0; i < MEASURED; i++ ) {
			load( json, FetchMethod.NESTED, jsonNanos, i );
			load( binary, FetchMethod.NESTED, binaryNanos, i );
			load( json, FetchMethod.BY_SUBQUERY, subselectNanos, i );
		}
		final long[] sizes = payloadSizes( json );
		System.err.println( String.format(
				Locale.ROOT,
				"BENCH %-24s | json %8.2f ms (p90 %8.2f) | binary %8.2f ms (p90 %8.2f)"
						+ " | subselect %8.2f ms (p90 %8.2f) | payload json %,d B binary %,d B",
				name,
				median( jsonNanos ) / 1e6, percentile( jsonNanos, 0.9 ) / 1e6,
				median( binaryNanos ) / 1e6, percentile( binaryNanos, 0.9 ) / 1e6,
				median( subselectNanos ) / 1e6, percentile( subselectNanos, 0.9 ) / 1e6,
				sizes[0], sizes[1]
		) );
	}

	/**
	 * The total size of the aggregated values, as JSON text, and as binary records of column arrays.
	 */
	private static long[] payloadSizes(SessionFactory factory) {
		return factory.fromTransaction( s -> {
			final Object[] sizes = (Object[]) s.createNativeQuery(
					"""
					select
						sum(octet_length((select json_agg(json_build_array(i.id, i.active, i.amount, i.code,
							i.created_at, i.description, i.quantity) order by i.id)
							from bench_item i where i.owner_id = o.id)::text)),
						sum(octet_length(record_send((select row(array_agg(i.id order by i.id),
							array_agg(i.active order by i.id), array_agg(i.amount order by i.id),
							array_agg(i.code order by i.id), array_agg(i.created_at order by i.id),
							array_agg(i.description order by i.id), array_agg(i.quantity order by i.id))
							from bench_item i where i.owner_id = o.id))))
					from bench_owner o
					""", Object[].class ).getSingleResult();
			return new long[] { ( (Number) sizes[0] ).longValue(), ( (Number) sizes[1] ).longValue() };
		} );
	}

	private static double median(long[] nanos) {
		return percentile( nanos, 0.5 );
	}

	private static double percentile(long[] nanos, double fraction) {
		final long[] sorted = nanos.clone();
		Arrays.sort( sorted );
		return sorted[(int) Math.min( sorted.length - 1, Math.round( fraction * ( sorted.length - 1 ) ) )];
	}

	@Entity(name = "BenchOwner")
	@Table(name = "bench_owner")
	static class Owner {
		@Id
		Long id;
		String name;
		@OneToMany(mappedBy = "owner")
		@OrderBy("id")
		List<Item> items = new ArrayList<>();
	}

	@Entity(name = "BenchItem")
	@Table(name = "bench_item")
	static class Item {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		@jakarta.persistence.JoinColumn(name = "owner_id")
		Owner owner;
		String code;
		String description;
		@Column(precision = 12, scale = 2)
		BigDecimal amount;
		Integer quantity;
		@Column(name = "created_at")
		LocalDateTime createdAt;
		boolean active;
	}
}
