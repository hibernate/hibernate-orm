package org.hibernate.mapping;

import java.util.Objects;
import java.util.function.Consumer;

import org.hibernate.Internal;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.generator.Generator;
import org.hibernate.id.Configurable;
import org.hibernate.resource.beans.spi.ManagedBean;

/// A live, construction-scoped generator and its stable managed reference.
///
/// Boot preparation may leave the final SQL initialization pending until the
/// factory supplies its effective SQL context. Configuration and exportable
/// registration have already completed in that case. Factory consumers call
/// [#initialize] before installing the generator. Direct complete-preparation
/// callers continue receiving products with no pending callback.
///
/// This product and its pending action are never serialized. The declarative
/// [GeneratorDescriptor] remains the reusable archive recipe. Managed-bean
/// ownership and destruction remain with the existing bean registry.
///
/// @author Steve Ebersole
/// @since 9.0
@Internal
public final class PreparedGenerator<G extends Generator> {
	private final ManagedBean<G> managedBean;
	private Consumer<SqlStringGenerationContext> initializer;
	private boolean initializing;
	private Throwable initializationFailure;

	/// Retain an already completely prepared generator.
	public PreparedGenerator(ManagedBean<G> managedBean) {
		this( managedBean, null );
	}

	/// Retain a configured generator with an explicitly pending final action.
	public PreparedGenerator(
			ManagedBean<G> managedBean,
			Consumer<SqlStringGenerationContext> initializer
	) {
		this.managedBean = Objects.requireNonNull( managedBean );
		this.initializer = initializer;
	}

	public ManagedBean<G> managedBean() {
		return managedBean;
	}

	/// Return the retained instance without invoking lifecycle callbacks.
	/// A boot-prepared instance may still have pending SQL initialization.
	public G getGenerator() {
		return managedBean.getBeanInstance();
	}

	/// Complete final SQL initialization at most once, using the factory context.
	/// Failed or reentrant initialization cannot repeat a partially run callback.
	public synchronized G initialize(SqlStringGenerationContext context) {
		Objects.requireNonNull( context );
		if ( initializationFailure instanceof RuntimeException failure ) {
			throw failure;
		}
		if ( initializationFailure instanceof Error failure ) {
			throw failure;
		}
		if ( initializing ) {
			throw new IllegalStateException( "Reentrant generator SQL initialization" );
		}
		if ( initializer != null ) {
			initializing = true;
			try {
				initializer.accept( context );
				initializer = null;
			}
			catch (RuntimeException | Error failure) {
				initializationFailure = failure;
				throw failure;
			}
			finally {
				initializing = false;
			}
		}
		return getGenerator();
	}

	/// Retain the final Configurable SQL callback for factory handoff.
	public static <G extends Generator> PreparedGenerator<G> forBoot(ManagedBean<G> managedBean) {
		final var generator = managedBean.getBeanInstance();
		return generator instanceof Configurable configurable
				? new PreparedGenerator<>( managedBean, configurable::initialize )
				: new PreparedGenerator<>( managedBean );
	}

	/// Wrap an already prepared unmanaged instance without invoking callbacks.
	public static <G extends Generator> PreparedGenerator<G> fromGenerator(G generator) {
		return new PreparedGenerator<>( new DirectManagedBean<>( generator ) );
	}

	/// Retain a final action for a composite whose children own their callbacks.
	public static <G extends Generator> PreparedGenerator<G> fromGenerator(
			G generator,
			Consumer<SqlStringGenerationContext> initializer
	) {
		return new PreparedGenerator<>( new DirectManagedBean<>( generator ), initializer );
	}

	private record DirectManagedBean<G extends Generator>(G generator) implements ManagedBean<G> {
		@Override
		@SuppressWarnings("unchecked")
		public Class<G> getBeanClass() {
			return (Class<G>) generator.getClass();
		}

		@Override
		public G getBeanInstance() {
			return generator;
		}
	}
}
