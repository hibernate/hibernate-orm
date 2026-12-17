package org.hibernate.sql.results.graph.instantiation.internal;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.hibernate.internal.util.beans.BeanInfo;
import org.hibernate.internal.util.beans.BeanInfoHelper;
import org.hibernate.query.sqm.sql.internal.InstantiationException;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;

import static org.hibernate.sql.results.graph.instantiation.internal.InstantiationHelper.findField;
import static org.hibernate.sql.results.graph.instantiation.internal.InstantiationHelper.propertyMatches;

/**
 * @author Steve Ebersole
 */
public class DynamicInstantiationAssemblerInjectionImpl<T> implements DomainResultAssembler<T> {
	private final JavaType<T> target;
	private final List<BeanInjection> beanInjections;

	public DynamicInstantiationAssemblerInjectionImpl(
			JavaType<T> target,
			List<ArgumentReader<?>> argumentReaders) {
		this.target = target;
		final var targetJavaType = target.getJavaTypeClass();
		final List<BeanInjection> beanInjections = new ArrayList<>( argumentReaders.size() );
		BeanInfoHelper.visitBeanInfo(
				targetJavaType,
				beanInfo -> {
					for ( ArgumentReader<?> argumentReader : argumentReaders ) {
						beanInjections.add( injection( beanInfo, argumentReader, targetJavaType ) );
					}
				}
		);

		if ( argumentReaders.size() != beanInjections.size() ) {
			throw new IllegalStateException( "The number of readers did not match the number of injections" );
		}
		this.beanInjections = beanInjections;
	}

	private static BeanInjection injection(BeanInfo beanInfo, ArgumentReader<?> argument, Class<?> targetJavaType) {
		final var argType = argument.getAssembledJavaType().getJavaTypeClass();
		final String alias = argument.getAlias();

		// see if we can find a property with the given name...
		for ( var propertyDescriptor : beanInfo.getPropertyDescriptors() ) {
			if ( propertyMatches( alias, argType, propertyDescriptor ) ) {
				final var setter = propertyDescriptor.getWriteMethod();
				setter.setAccessible(true);
				return new BeanInjection( new BeanInjectorSetter<>( setter ), argument );
			}
		}

		// see if we can find a Field with the given name...
		final var field = findField( targetJavaType, alias, argType );
		if ( field != null ) {
			return new BeanInjection( new BeanInjectorField<>( field ), argument );
		}
		else {
			throw new InstantiationException(
					"Cannot set field '" + alias + "' to instantiate '" + targetJavaType.getName() + "'"
			);
		}
	}

	@Override
	public JavaType<T> getAssembledJavaType() {
		return target;
	}

	@Override
	@SuppressWarnings("unchecked")
	public T assemble(RowProcessingState rowProcessingState) {
		final T result;
		try {
			final var constructor = target.getJavaTypeClass().getDeclaredConstructor();
			constructor.setAccessible( true );
			result = constructor.newInstance();
		}
		catch ( NoSuchMethodException | IllegalAccessException | InvocationTargetException | InstantiationException
				| java.lang.InstantiationException e ) {
			throw new InstantiationException( "Error instantiating class '"
					+ target.getTypeName() + "' using default constructor: " + e.getMessage(), e );
		}
		for ( var beanInjection : beanInjections ) {
			final Object assembled = beanInjection.getValueAssembler().assemble( rowProcessingState );
			beanInjection.getBeanInjector().inject( result, assembled );
		}
		return result;
	}

	@Override
	public void resolveState(RowProcessingState rowProcessingState) {
		for ( var beanInjection : beanInjections ) {
			beanInjection.getValueAssembler().resolveState( rowProcessingState );
		}
	}

	@Override
	public <X> void forEachResultAssembler(BiConsumer<Initializer<?>, X> consumer, X arg) {
		for ( var beanInjection : beanInjections ) {
			beanInjection.getValueAssembler().forEachResultAssembler( consumer, arg );
		}
	}

	@Override
	public void forEachSelectedValueAssembler(Consumer<DomainResultAssembler<?>> consumer) {
		// the instantiation is a new object for each row
		for ( var beanInjection : beanInjections ) {
			beanInjection.getValueAssembler().forEachSelectedValueAssembler( consumer );
		}
	}
}
