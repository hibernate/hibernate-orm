package org.hibernate.temporal.bitemporal;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;

import org.hibernate.AnnotationException;

/// The names of the fields of a [bitemporal][Bitemporal] entity class which
/// are annotated [Bitemporal.Effective], [Bitemporal.Superseded], and
/// [Bitemporal.Version].
///
/// @param effective the field holding the start of the business period
/// @param superseded the field holding the end of the business period
/// @param version the field holding the business version
record BusinessFields(String effective, String superseded, String version) {

	static BusinessFields of(Class<?> entityClass) {
		return new BusinessFields(
				annotatedField( entityClass, Bitemporal.Effective.class ),
				annotatedField( entityClass, Bitemporal.Superseded.class ),
				annotatedField( entityClass, Bitemporal.Version.class )
		);
	}

	private static String annotatedField(Class<?> entityClass, Class<? extends Annotation> annotationType) {
		Field annotated = null;
		for ( var type = entityClass; type != null && type != Object.class; type = type.getSuperclass() ) {
			for ( var field : type.getDeclaredFields() ) {
				if ( field.isAnnotationPresent( annotationType ) ) {
					if ( annotated != null ) {
						throw new AnnotationException( "Bitemporal entity '" + entityClass.getName()
								+ "' has more than one field annotated '@Bitemporal."
								+ annotationType.getSimpleName() + "'" );
					}
					annotated = field;
				}
			}
		}
		if ( annotated == null ) {
			throw new AnnotationException( "Bitemporal entity '" + entityClass.getName()
					+ "' has no field annotated '@Bitemporal." + annotationType.getSimpleName() + "'" );
		}
		return annotated.getName();
	}
}
