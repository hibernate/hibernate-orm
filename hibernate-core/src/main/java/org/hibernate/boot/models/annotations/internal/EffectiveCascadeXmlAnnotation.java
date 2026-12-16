package org.hibernate.boot.models.annotations.internal;

import java.lang.annotation.Annotation;
import java.util.Map;

import org.hibernate.boot.internal.XmlEffectiveCascade;
import org.hibernate.models.spi.ModelsContext;

/// Prepared XML cascade provenance retained with the source annotation facts.
///
/// @author Steve Ebersole
public class EffectiveCascadeXmlAnnotation implements XmlEffectiveCascade {
	public EffectiveCascadeXmlAnnotation(ModelsContext context) {
	}

	public EffectiveCascadeXmlAnnotation(XmlEffectiveCascade annotation, ModelsContext context) {
	}

	public EffectiveCascadeXmlAnnotation(Map<String, Object> attributes, ModelsContext context) {
	}

	@Override
	public Class<? extends Annotation> annotationType() {
		return XmlEffectiveCascade.class;
	}
}
