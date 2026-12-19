package org.hibernate.orm.test.type.temporal.preservation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import jakarta.annotation.Nonnull;
import org.hibernate.cache.cfg.spi.DomainDataRegionBuildingContext;
import org.hibernate.cache.cfg.spi.DomainDataRegionConfig;
import org.hibernate.cache.internal.DefaultCacheKeysFactory;
import org.hibernate.cache.spi.DomainDataRegion;
import org.hibernate.cache.spi.support.AbstractReadWriteAccess;
import org.hibernate.cache.spi.support.DomainDataRegionImpl;
import org.hibernate.cache.spi.support.DomainDataStorageAccess;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.testing.cache.CachingRegionFactory;
import org.hibernate.testing.cache.MapStorageAccessImpl;

/// Test-local domain storage: real READ_WRITE envelopes cross serialization,
/// while cache keys and Hibernate's access strategy retain their normal semantics.
///
/// @author Steve Ebersole
public class TemporalPreservationCacheRegionFactory extends CachingRegionFactory {
	enum Mode { MAP, SERIALIZED }

	final Mode mode;
	final Map<String, SerializedStorage> stores = new ConcurrentHashMap<>();

	TemporalPreservationCacheRegionFactory(Mode mode) {
		this.mode = mode;
	}

	@Override
	@Nonnull
	public DomainDataRegion buildDomainDataRegion(
			@Nonnull DomainDataRegionConfig config,
			@Nonnull DomainDataRegionBuildingContext context
	) {
		DomainDataStorageAccess storage;
		if ( mode == Mode.SERIALIZED ) {
			var serialized = new SerializedStorage();
			stores.put( config.getRegionName(), serialized );
			storage = serialized;
		}
		else {
			storage = new MapStorageAccessImpl();
		}
		return new DomainDataRegionImpl( config, this, storage, DefaultCacheKeysFactory.INSTANCE, context );
	}

	void measure() {
		stores.values().forEach( SerializedStorage::measure );
	}

	static final class SerializedStorage implements DomainDataStorageAccess {
		private final Map<Object, byte[]> data = new ConcurrentHashMap<>();
		final List<Event> events = new ArrayList<>();
		final List<Object> decodedReadable = new ArrayList<>();

		void measure() {
			events.clear();
			decodedReadable.clear();
		}

		@Override
		public synchronized Object getFromCache(@Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
			return read( key, "get" );
		}

		private Object read(Object key, String operation) {
			var bytes = data.get( key );
			if ( bytes == null ) {
				events.add( new Event( key, operation, false ) );
				return null;
			}
			try ( var input = new ObjectInputStream( new ByteArrayInputStream( bytes ) ) ) {
				var value = input.readObject();
				boolean readable = value instanceof AbstractReadWriteAccess.Item;
				events.add( new Event( key, operation, readable ) );
				if ( readable && decodedReadable.size() < 64 ) {
					decodedReadable.add( value );
				}
				return value;
			}
			catch (IOException failure) {
				throw new UncheckedIOException( failure );
			}
			catch (ClassNotFoundException failure) {
				throw new IllegalStateException( "Cannot decode test cache entry", failure );
			}
		}

		@Override
		public synchronized void putIntoCache(@Nonnull Object key, @Nonnull Object value, @Nonnull SharedSessionContractImplementor session) {
			try ( var bytes = new ByteArrayOutputStream(); var output = new ObjectOutputStream( bytes ) ) {
				output.writeObject( value );
				output.flush();
				data.put( key, bytes.toByteArray() );
				events.add( new Event( key, "put", value instanceof AbstractReadWriteAccess.Item ) );
			}
			catch (IOException failure) {
				throw new UncheckedIOException( failure );
			}
		}

		@Override
		public synchronized void putFromLoad(@Nonnull Object key, @Nonnull Object value, @Nonnull SharedSessionContractImplementor session) {
			putIntoCache( key, value, session );
		}

		@Override
		public boolean contains(@Nonnull Object key) {
			return data.containsKey( key );
		}

		@Override
		public synchronized boolean contains(@Nonnull Object key, @Nonnull Predicate<Object> condition) {
			var value = read( key, "contains" );
			return value != null && condition.test( value );
		}

		@Override
		public synchronized void evictData(@Nonnull Object key) {
			data.remove( key );
			events.add( new Event( key, "evict", false ) );
		}

		@Override
		public synchronized void evictData() {
			data.clear();
			events.add( new Event( "all", "evict", false ) );
		}

		@Override
		public synchronized void release() {
			data.clear();
			measure();
		}
	}

	record Event(Object key, String operation, boolean readable) {
	}
}
