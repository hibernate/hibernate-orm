package org.hibernate.orm.test.type.temporal.preservation;

import java.io.NotSerializableException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/// Storage boundary controls independent of Hibernate mapping and JDBC transport.
///
/// @author Steve Ebersole
@BaseUnitTest
class TemporalPreservationSerializedStorageTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void copiedGraphsPredicateEvictionAndRelease() {
		var session = mock( SharedSessionContractImplementor.class );
		var first = new TemporalPreservationCacheRegionFactory.SerializedStorage();
		var second = new TemporalPreservationCacheRegionFactory.SerializedStorage();
		var input = new ArrayList<>( List.of( "original" ) );
		first.putIntoCache( "key", input, session );
		input.add( "source change" );
		var loaded = (List<?>) first.getFromCache( "key", session );
		assertThat( loaded ).isEqualTo( List.of( "original" ) );
		loaded.clear();
		assertThat( (List<?>) first.getFromCache( "key", session ) ).isEqualTo( List.of( "original" ) );
		assertThat( first.contains( "key", value -> value instanceof List<?> list && list.size() == 1 ) ).isTrue();
		assertThat( first.contains( "key", value -> false ) ).isFalse();
		assertThat( second.contains( "key" ) ).isFalse();
		second.putIntoCache( "key", input, session );
		first.removeFromCache( "key", session );
		assertThat( first.contains( "key" ) ).isFalse();
		assertThat( second.contains( "key" ) ).isTrue();
		first.putFromLoad( "key", input, session );
		first.clearCache( session );
		assertThat( first.getFromCache( "key", session ) ).isNull();
		first.putIntoCache( "key", input, session );
		first.release();
		assertThat( first.contains( "key" ) ).isFalse();
		second.evictData();
		assertThat( second.contains( "key" ) ).isFalse();
		second.release();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void failedPublicationKeepsPreviousValueWithoutRawFallback() {
		var session = mock( SharedSessionContractImplementor.class );
		var storage = new TemporalPreservationCacheRegionFactory.SerializedStorage();
		storage.putIntoCache( "key", "good", session );
		storage.measure();
		assertThatThrownBy( () -> storage.putIntoCache( "key", new Object(), session ) )
				.isInstanceOf( UncheckedIOException.class ).hasCauseInstanceOf( NotSerializableException.class );
		assertThat( storage.events ).isEmpty();
		assertThat( storage.getFromCache( "key", session ) ).isEqualTo( "good" );
		storage.release();
	}
}
