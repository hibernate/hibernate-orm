package org.hibernate.orm.test.accessor.support;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.BitSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.hibernate.accessor.AccessorFactory;
import org.hibernate.accessor.Instantiator;
import org.hibernate.accessor.MultiValueReader;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.accessor.ValueReader;
import org.hibernate.accessor.ValueWriter;
import org.hibernate.property.access.internal.HibernateOrmAccessorFactory;
import org.hibernate.property.access.spi.PropertyAccessorService;

/// Kept outside the enhanced model's package so its lookup belongs to the ORM class loader's module.
public class CountingAccessorService implements PropertyAccessorService {
	private final Map<Class<?>, Integer> generatedWriters = new ConcurrentHashMap<>();
	private final Map<Class<?>, Integer> instantiations = new ConcurrentHashMap<>();
	private final HibernateOrmAccessorFactory delegate = new HibernateOrmAccessorFactory( MethodHandles.lookup(), Map.of() );
	private final AccessorFactory factory = new AccessorFactory() {
		@Override
		public <T> Instantiator<T> instantiator(Constructor<T> constructor) {
			final var instantiator = delegate.instantiator( constructor );
			return args -> {
				instantiations.merge( constructor.getDeclaringClass(), 1, Integer::sum );
				return instantiator.create( args );
			};
		}

		@Override
		public ValueReader<?> valueReader(Field field) {
			return delegate.valueReader( field );
		}

		@Override
		public ValueReader<?> valueReader(Method method) {
			return delegate.valueReader( method );
		}

		@Override
		public ValueWriter valueWriter(Field field) {
			return delegate.valueWriter( field );
		}

		@Override
		public ValueWriter valueWriter(Method method) {
			return delegate.valueWriter( method );
		}

		@Override
		public MultiValueReader multiValueReader(Class<?> declaringClass, Member... members) {
			return delegate.multiValueReader( declaringClass, members );
		}

		@Override
		public MultiValueWriter multiValueWriter(Class<?> declaringClass, Member... members) {
			return delegate.multiValueWriter( declaringClass, members );
		}
	};

	@Override
	public MultiValueWriter createCollectionSkippingWriter(
			Class<?> declaringClass,
			BitSet skippedProperties,
			Member... members
	) {
		generatedWriters.merge( declaringClass, 1, Integer::sum );
		return delegate.multiValueWriter( declaringClass, skippedProperties, members );
	}

	@Override
	public AccessorFactory hibernateAccessorFactory() {
		return factory;
	}

	public int getInstantiations(Class<?> type) {
		return instantiations.getOrDefault( type, 0 );
	}

	public Map<Class<?>, Integer> getGeneratedWriters() {
		return generatedWriters;
	}
}
