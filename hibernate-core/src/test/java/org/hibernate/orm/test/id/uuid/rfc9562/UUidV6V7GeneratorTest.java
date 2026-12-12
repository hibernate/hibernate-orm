package org.hibernate.orm.test.id.uuid.rfc9562;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.id.uuid.UuidValueGenerator;
import org.hibernate.id.uuid.UuidVersion6Strategy;
import org.hibernate.id.uuid.UuidVersion7Strategy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

public class UUidV6V7GeneratorTest {

	private static final UUID NIL_UUID = new UUID( 0L, 0L );
	private static final int ITERATIONS = 1_000_000;

	@Test
	void testMonotonicityUuid6() {
		testMonotonicity( UuidVersion6Strategy.INSTANCE );
	}

	@Test
	void testMonotonicityUuid7() {
		testMonotonicity( UuidVersion7Strategy.INSTANCE );
	}

	@Test
	void testBatchMonotonicityUuid6() {
		testBatchMonotonicity( UuidVersion6Strategy.INSTANCE, 6 );
	}

	@Test
	void testBatchMonotonicityUuid7() {
		testBatchMonotonicity( UuidVersion7Strategy.INSTANCE, 7 );
	}

	private static void testBatchMonotonicity(UuidValueGenerator generator, int version) {
		assertThat( generator.supportsBatchGeneration() ).isTrue();
		final SharedSessionContractImplementor session = mock( SharedSessionContractImplementor.class );
		// batches interleaved with single generation must still be strictly increasing
		final var uuids = new ArrayList<UUID>();
		uuids.add( NIL_UUID );
		for ( int n = 0; n < 2_000; n++ ) {
			uuids.addAll( Arrays.asList( generator.generateUuids( 1 + n % 50, session ) ) );
			uuids.add( generator.generateUuid( session ) );
		}
		// more than the 14 bit clock sequence of version 6 within one clock reading
		uuids.addAll( Arrays.asList( generator.generateUuids( 20_000, session ) ) );
		assertThat( uuids ).doesNotHaveDuplicates();
		for ( int n = 0; n < uuids.size() - 1; n++ ) {
			assertThat( uuids.get( n + 1 ) ).isGreaterThan( uuids.get( n ) );
			assertThat( uuids.get( n + 1 ).toString() ).isGreaterThan( uuids.get( n ).toString() );
			if ( n > 0 ) {
				assertThat( uuids.get( n ).version() ).isEqualTo( version );
				assertThat( uuids.get( n ).variant() ).isEqualTo( 2 );
			}
		}
	}

	private static void testMonotonicity(UuidValueGenerator generator) {
		final SharedSessionContractImplementor session = mock( SharedSessionContractImplementor.class );
		final UUID[] uuids = new UUID[ITERATIONS + 1];
		uuids[0] = NIL_UUID;
		for ( int n = 1; n <= ITERATIONS; ++n ) {
			uuids[n] = generator.generateUuid( session );
		}

		for ( var n = 0; n < ITERATIONS; ++n ) {
			assertThat( uuids[n + 1].toString() ).isGreaterThan( uuids[n].toString() );
			assertThat( uuids[n + 1] ).isGreaterThan( uuids[n] );
		}
	}
}
