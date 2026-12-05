package org.hibernate.processor.ksp;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.DeclaredType;
import java.util.Map;
import java.util.function.Supplier;

import static java.util.stream.Collectors.joining;
import static org.hibernate.processor.ksp.KotlinInterop.memoize;

/**
 * An annotation usage. Like javac, {@link #getElementValues()} only contains the
 * members given explicitly; KSP's synthetic default arguments are kept separately.
 */
final class KspAnnotationMirror implements AnnotationMirror {

	record Values(Map<ExecutableElement, AnnotationValue> explicit, Map<ExecutableElement, AnnotationValue> withDefaults) {

		static final Values NONE = new Values( Map.of(), Map.of() );
	}

	private final DeclaredType annotationType;
	private final Supplier<Values> values;

	KspAnnotationMirror(DeclaredType annotationType, Supplier<Values> values) {
		this.annotationType = annotationType;
		this.values = memoize( values );
	}

	@Override
	public DeclaredType getAnnotationType() {
		return annotationType;
	}

	@Override
	public Map<? extends ExecutableElement, ? extends AnnotationValue> getElementValues() {
		return values.get().explicit();
	}

	Map<? extends ExecutableElement, ? extends AnnotationValue> getElementValuesWithDefaults() {
		return values.get().withDefaults();
	}

	@Override
	public String toString() {
		final var explicitValues = getElementValues();
		if ( explicitValues.isEmpty() ) {
			return "@" + annotationType;
		}
		return "@" + annotationType + explicitValues.entrySet().stream()
				.map( entry -> entry.getKey().getSimpleName() + "=" + entry.getValue() )
				.collect( joining( ", ", "(", ")" ) );
	}
}
