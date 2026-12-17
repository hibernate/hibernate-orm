package org.hibernate.orm.integrationtest.java.module.test.annotation;

import jakarta.annotation.Nonnull;

import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.metamodel.spi.ValueAccess;

public class StubEmbeddableInstantiator implements EmbeddableInstantiator {
	@Override
	public Object instantiate(@Nonnull ValueAccess valueAccess) {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean isInstance(Object object) {
		return object instanceof StubEmbeddable;
	}

	@Override
	public boolean isSameClass(@Nonnull Object object) {
		return StubEmbeddable.class.equals( object.getClass() );
	}
}
