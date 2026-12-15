package org.hibernate.orm.test.mapping.embeddable.strategy.instantiator.intf;

import jakarta.annotation.Nonnull;

import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.metamodel.spi.ValueAccess;

/**
 * @author Steve Ebersole
 */
public class NameInstantiator implements EmbeddableInstantiator {
	@Override
	public Object instantiate(@Nonnull ValueAccess valueAccess) {
		// alphabetical
		final String first = valueAccess.getValue( 0, String.class );
		final String last = valueAccess.getValue( 1, String.class );
		return new NameImpl( first, last );
	}

	@Override
	public boolean isInstance(Object object) {
		return object instanceof NameImpl;
	}

	@Override
	public boolean isSameClass(@Nonnull Object object) {
		return object.getClass().equals( NameImpl.class );
	}
}
