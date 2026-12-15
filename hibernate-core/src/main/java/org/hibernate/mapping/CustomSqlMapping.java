package org.hibernate.mapping;

import java.io.Serial;
import java.io.Serializable;
import java.util.function.Supplier;

import org.hibernate.jdbc.Expectation;

import static org.hibernate.internal.util.ReflectHelper.getDefaultSupplier;

/**
 * Custom SQL mutation details.
 *
 * @author Steve Ebersole
 */
public record CustomSqlMapping(
		String sql,
		boolean callable,
		Supplier<? extends Expectation> expectation) implements Serializable {

	public static CustomSqlMapping customSqlMapping(
			String sql,
			boolean callable,
			Class<? extends Expectation> expectationClass,
			boolean defaultToNone) {
		return new CustomSqlMapping(
				sql.trim(),
				callable,
				expectationSupplier( expectationClass, defaultToNone )
		);
	}

	private static Supplier<? extends Expectation> expectationSupplier(
			Class<? extends Expectation> expectationClass,
			boolean defaultToNone) {
		if ( expectationClass == Expectation.class ) {
			return defaultToNone ? new ExpectationSupplier( Expectation.None.class ) : null;
		}
		return new ExpectationSupplier( expectationClass );
	}

	private static final class ExpectationSupplier implements Supplier<Expectation>, Serializable {
		@Serial
		private static final long serialVersionUID = 1L;

		private final Class<? extends Expectation> expectationClass;
		private transient Supplier<? extends Expectation> delegate;

		private ExpectationSupplier(Class<? extends Expectation> expectationClass) {
			this.expectationClass = expectationClass;
			delegate = getDefaultSupplier( expectationClass );
		}

		@Override
		public Expectation get() {
			if ( delegate == null ) {
				delegate = getDefaultSupplier( expectationClass );
			}
			return delegate.get();
		}
	}
}
