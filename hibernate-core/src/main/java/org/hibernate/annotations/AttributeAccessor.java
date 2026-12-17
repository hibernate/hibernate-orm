package org.hibernate.annotations;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import org.hibernate.binder.internal.AttributeAccessorBinder;
import org.hibernate.property.access.spi.PropertyAccessStrategy;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Specifies an attribute {@linkplain PropertyAccessStrategy access strategy} to use.
 * <p>
 * May be applied to a field or getter method and affects only that attribute.
 * <p>
 * Use this annotation to specify a custom {@link PropertyAccessStrategy} via
 * {@link #strategy()}. For standard field or property access, use the JPA
 * {@link jakarta.persistence.Access} annotation with the appropriate
 * {@link jakarta.persistence.AccessType}.
 *
 * @see PropertyAccessStrategy
 * @see org.hibernate.property.access.spi.PropertyAccessStrategyResolver
 *
 * @author Steve Ebersole
 * @author Emmanuel Bernard
 */
@Target({METHOD, FIELD})
@Retention(RUNTIME)
@AttributeBinderType(binder = AttributeAccessorBinder.class)
public @interface AttributeAccessor {
	/**
	 * A class implementing {@link PropertyAccessStrategy}.
	 */
	Class<? extends PropertyAccessStrategy> strategy() default PropertyAccessStrategy.class;
}
