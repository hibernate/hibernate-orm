package org.hibernate.orm.test.annotations.entity;

import java.math.BigDecimal;
import java.util.Currency;

import jakarta.annotation.Nonnull;

import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.metamodel.spi.ValueAccess;

/**
 * @author Steve Ebersole
 */
public class MonetaryAmountInstantiator implements EmbeddableInstantiator {
	@Override
	public Object instantiate(@Nonnull ValueAccess valueAccess) {
		final BigDecimal amount = valueAccess.getValue(0, BigDecimal.class);
		final Currency currency = valueAccess.getValue(1, Currency.class);

		if ( amount == null && currency == null ) {
			return null;
		}

		return new MonetaryAmount( amount, currency );
	}

	@Override
	public boolean isInstance(Object object) {
		return object instanceof MonetaryAmount;
	}

	@Override
	public boolean isSameClass(@Nonnull Object object) {
		return MonetaryAmount.class.equals( object.getClass() );
	}
}
