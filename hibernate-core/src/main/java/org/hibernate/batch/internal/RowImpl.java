package org.hibernate.batch.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.Batch;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindings;

/// Standard [Batch.Row], a view of the parameter bindings of one row which
/// is usable only while the row is being bound.
///
/// @author Steve Ebersole
final class RowImpl implements Batch.Row {
	private final QueryParameterBindings bindings;
	private boolean active = true;

	RowImpl(QueryParameterBindings bindings) {
		this.bindings = bindings;
	}

	/// Called when the function binding the row returns.
	void release() {
		active = false;
	}

	@Override
	@Nonnull
	public Batch.Row setParameter(@Nonnull String name, @Nullable Object value) {
		checkActive();
		bind( bindings.getBinding( name ), value );
		return this;
	}

	@Override
	@Nonnull
	public Batch.Row setParameter(int position, @Nullable Object value) {
		checkActive();
		bind( bindings.getBinding( position ), value );
		return this;
	}

	private static void bind(QueryParameterBinding<?> binding, Object value) {
		binding.setBindValue( value, false );
		if ( binding.isMultiValued() ) {
			throw new IllegalArgumentException(
					"Parameter of a Batch may not be bound to multiple values" );
		}
	}

	private void checkActive() {
		if ( !active ) {
			throw new IllegalStateException(
					"Batch.Row may not be used after the function passed to Batch.add() returns" );
		}
	}
}
