package org.hibernate.test.hikaricp.util;

import org.hibernate.HibernateException;
import org.hibernate.hikaricp.internal.HikariCPConnectionProvider;

import java.util.Map;

import jakarta.annotation.Nonnull;

import static org.hibernate.testing.jdbc.GradleParallelTestingResolver.resolveFromSettings;

/**
 * @author Loïc Lefèvre
 */
public class GradleParallelTestingHikariCPConnectionProvider extends HikariCPConnectionProvider {
	@Override
	public void configure(@Nonnull Map<String, Object> properties) throws HibernateException {
		resolveFromSettings( properties );
		super.configure( properties );
	}
}
