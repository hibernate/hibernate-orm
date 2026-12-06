package org.hibernate.property.access.spi;

import java.lang.reflect.Member;
import java.util.BitSet;

import jakarta.annotation.Nullable;

import org.hibernate.accessor.AccessorFactory;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.service.Service;

/**
 * Service providing access to {@link AccessorFactory}.
 *
 * <p>The default implementation wraps the ByteBuddy factory in an ORM-specific
 * delegating factory ({@code OrmHibernateAccessorFactory}) that provides optimized
 * individual accessors and ORM-aware multi-value accessors with enhancement logic.
 *
 * <p>Quarkus and similar frameworks replace this service entirely with one backed
 * by build-time-generated accessors. Each ecosystem project (ORM, Validator, Search)
 * may need different multi-value behavior — the factory returned by this service
 * is specific to the current project's needs.
 */
public interface PropertyAccessorService extends Service {

	AccessorFactory hibernateAccessorFactory();

	/**
	 * Create a bulk writer which omits the selected collection properties while
	 * retaining their positions in the input values array. Return {@code null}
	 * when this service does not support selective bulk assignment.
	 */
	default @Nullable MultiValueWriter createCollectionSkippingWriter(
			Class<?> declaringClass,
			BitSet skippedProperties,
			Member... members
	) {
		return null;
	}
}
