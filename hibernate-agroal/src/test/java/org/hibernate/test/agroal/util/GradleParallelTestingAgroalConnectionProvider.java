package org.hibernate.test.agroal.util;

import org.hibernate.HibernateException;
import org.hibernate.agroal.internal.AgroalConnectionProvider;

import java.util.Map;

import jakarta.annotation.Nonnull;

import static org.hibernate.testing.jdbc.GradleParallelTestingResolver.resolveFromSettings;

/**
 * @author Loïc Lefèvre
 */
public class GradleParallelTestingAgroalConnectionProvider extends AgroalConnectionProvider {
	@Override
	public void configure(@Nonnull Map<String, Object> properties) throws HibernateException {
		resolveFromSettings( properties );
		super.configure( properties );
	}
}
