package org.hibernate.boot.models.annotations.internal;

import java.lang.annotation.Annotation;
import java.util.Map;

import org.hibernate.boot.internal.Abstract;
import org.hibernate.models.spi.ModelsContext;

/**
 * @author Steve Ebersole
 */
@SuppressWarnings({ "ClassExplicitlyAnnotation", "unused" })
public class AbstractXmlAnnotation implements Abstract {
	public AbstractXmlAnnotation(ModelsContext modelContext) {
	}

	public AbstractXmlAnnotation(Abstract annotation, ModelsContext modelContext) {
	}

	public AbstractXmlAnnotation(Map<String, Object> attributeValues, ModelsContext modelContext) {
	}

	@Override
	public Class<? extends Annotation> annotationType() {
		return Abstract.class;
	}
}
