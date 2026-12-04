package org.hibernate.processor.ksp;

import org.hibernate.internal.build.AllowReflection;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;

/**
 * Elements of this adapter never expose annotations as reflective proxies (Hibernate Processor
 * reads annotation mirrors only), so the reflective lookups are always empty.
 */
final class NoAnnotations {

	private NoAnnotations() {
	}

	@AllowReflection
	@SuppressWarnings("unchecked")
	static <A extends Annotation> A[] emptyArrayOf(Class<A> annotationType) {
		return (A[]) Array.newInstance( annotationType, 0 );
	}
}
