package org.hibernate.boot.internal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.hibernate.Internal;

/// Attribute positions explicitly supplied by an XML embeddable declaration.
///
/// @author Steve Ebersole
@Internal
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface XmlAttributeOrder {
	String[] value();
}
