package org.hibernate.boot.internal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.hibernate.Internal;

/// Marks an association whose prepared cascade already includes its XML defaults.
///
/// @author Steve Ebersole
@Internal
@Target({ ElementType.FIELD, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface XmlEffectiveCascade {
}
