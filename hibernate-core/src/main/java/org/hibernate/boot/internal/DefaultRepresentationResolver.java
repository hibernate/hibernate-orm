package org.hibernate.boot.internal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver;

/**
 * Used in processing {@code mapping.xml} to carry the {@code <managed-type-representation-resolver/>}
 * declared at the root of the document to each managed type of the document. It is only a fallback:
 * {@link org.hibernate.annotations.ManagedTypeRepresentationResolver} on the type, its package or its
 * module takes precedence.
 *
 * @see org.hibernate.boot.model.internal.RepresentationResolverBinder
 *
 * @since 8.1
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface DefaultRepresentationResolver {
	/**
	 * The resolver declared at the root of the mapping document.
	 */
	Class<? extends ManagedTypeRepresentationResolver> value();
}
