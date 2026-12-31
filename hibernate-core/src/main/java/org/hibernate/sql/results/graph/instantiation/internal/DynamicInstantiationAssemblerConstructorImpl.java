package org.hibernate.sql.results.graph.instantiation.internal;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.hibernate.accessor.Instantiator;
import org.hibernate.query.sqm.sql.internal.InstantiationException;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * @author Steve Ebersole
 */
public class DynamicInstantiationAssemblerConstructorImpl<R> implements DomainResultAssembler<R> {
	private final Instantiator<R> instantiator;
	private final JavaType<R> resultType;
	private final List<ArgumentReader<?>> argumentReaders;

	public DynamicInstantiationAssemblerConstructorImpl(
			Instantiator<R> instantiator,
			JavaType<R> resultType,
			List<ArgumentReader<?>> argumentReaders) {
		this.instantiator = instantiator;
		this.resultType = resultType;
		this.argumentReaders = argumentReaders;
	}

	@Override
	public JavaType<R> getAssembledJavaType() {
		return resultType;
	}

	@Override
	public R assemble(RowProcessingState rowProcessingState) {
		final int numberOfArgs = argumentReaders.size();
		final var args = new Object[ numberOfArgs ];
		for ( int i = 0; i < numberOfArgs; i++ ) {
			args[i] = argumentReaders.get( i ).assemble( rowProcessingState );
		}

		try {
			return instantiator.create( args );
		}
		catch (Throwable e) {
			throw new InstantiationException( "Error instantiating class '"
					+ resultType.getJavaTypeClass().getName() + "'", e );
		}
	}

	@Override
	public void resolveState(RowProcessingState rowProcessingState) {
		for ( var argumentReader : argumentReaders ) {
			argumentReader.resolveState( rowProcessingState );
		}
	}

	@Override
	public <X> void forEachResultAssembler(BiConsumer<Initializer<?>, X> consumer, X arg) {
		for ( var argumentReader : argumentReaders ) {
			argumentReader.forEachResultAssembler( consumer, arg );
		}
	}

	@Override
	public void forEachSelectedValueAssembler(Consumer<DomainResultAssembler<?>> consumer) {
		// the instantiation is a new object for each row
		for ( var argumentReader : argumentReaders ) {
			argumentReader.forEachSelectedValueAssembler( consumer );
		}
	}
}
