package org.hibernate.internal.log;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/// Test stand-in for the annotation of the same name in `hibernate-core`,
/// which the build plugins match by name and cannot depend on.
///
/// @author Steve Ebersole
@Target(TYPE)
@Retention(RUNTIME)
public @interface SubSystemLogging {
	String BASE = "org.hibernate.orm";

	String PROJECT_CODE = "ORM";

	String name();

	String description();

	String usage() default "";

	String[] related() default {};
}
