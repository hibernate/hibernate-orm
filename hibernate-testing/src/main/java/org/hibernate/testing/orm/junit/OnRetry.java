package org.hibernate.testing.orm.junit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Restores shared data after truncation for [SharedDataHandling#RECREATE].
/// Mark a single method, possibly inherited. It may also be the class's
/// `@BeforeAll` method or a dedicated recovery method. JUnit resolves its
/// parameters, including [SessionFactoryScope]. If the method itself failed
/// during setup, the retry invokes it just once after truncation.
///
/// @since 8.0
///
/// @author Steve Ebersole
@Retention( RetentionPolicy.RUNTIME )
@Target( ElementType.METHOD )
public @interface OnRetry {
}
