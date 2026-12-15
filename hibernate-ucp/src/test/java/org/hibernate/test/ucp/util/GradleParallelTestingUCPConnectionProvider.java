package org.hibernate.test.ucp.util;

import org.hibernate.HibernateException;
import org.hibernate.ucp.internal.UCPConnectionProvider;

import java.util.Map;

import jakarta.annotation.Nonnull;

import static org.hibernate.testing.jdbc.GradleParallelTestingResolver.resolveFromSettings;

/**
 * @author Loïc Lefèvre
 */
public class GradleParallelTestingUCPConnectionProvider extends UCPConnectionProvider {
	@Override
	public void configure(@Nonnull Map<String, Object> properties) throws HibernateException {
		resolveFromSettings( properties );
		super.configure( properties );
	}
}
