package org.hibernate.testing.orm.junit;

import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Grouping annotation for [RetryOnFailure].
///
/// @since 8.0
///
/// @author Steve Ebersole
@Inherited
@Retention( RetentionPolicy.RUNTIME )
@Target({ElementType.TYPE, ElementType.METHOD})
@ExtendWith( RetryOnFailureExtension.class )
public @interface RetryOnFailureGroup {
	/// The grouped retry rules, tried in declaration order.
	RetryOnFailure[] value();
}
