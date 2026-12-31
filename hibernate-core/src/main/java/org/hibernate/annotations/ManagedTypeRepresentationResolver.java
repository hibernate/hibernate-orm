package org.hibernate.annotations;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import org.hibernate.Incubating;

import static java.lang.annotation.ElementType.MODULE;
import static java.lang.annotation.ElementType.PACKAGE;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Specifies the {@link org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver} which determines
 * how instances of the entities and embeddables in its scope are created and accessed. Intended for
 * integrators whose managed types are not plain Java classes.
 * <p>
 * May be applied to a class, a package or a module. The closest declaration wins: one on the entity or
 * embeddable class, then one on its package, then one on its module. For an entity or embeddable mapped
 * in {@code hbm.xml} without a class, the {@code package} of the {@code <hibernate-mapping>} element is
 * its package. The resolver may delegate to the standard resolver for types it does not handle.
 * <p>
 * The XML equivalent is {@code <managed-type-representation-resolver/>}, on an entity or an embeddable,
 * where it replaces the annotation on the class, or at the root of a mapping document, where it is the
 * fallback for every managed type in the document that has no closer declaration.
 *
 * @since 8.1
 */
@Incubating(since = "8.1")
@Target({TYPE, PACKAGE, MODULE})
@Retention(RUNTIME)
public @interface ManagedTypeRepresentationResolver {
	/**
	 * The resolver to use for the managed types in scope.
	 */
	Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> value();
}
