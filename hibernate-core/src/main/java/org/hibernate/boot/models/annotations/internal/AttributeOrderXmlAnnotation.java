package org.hibernate.boot.models.annotations.internal;

import java.lang.annotation.Annotation;
import java.util.Map;

import org.hibernate.boot.internal.XmlAttributeOrder;
import org.hibernate.models.spi.ModelsContext;

/// Neutral XML attribute positions retained by the source model and its archive.
///
/// @author Steve Ebersole
public class AttributeOrderXmlAnnotation implements XmlAttributeOrder {
	private String[] value = new String[0];

	public AttributeOrderXmlAnnotation(ModelsContext context) {
	}

	public AttributeOrderXmlAnnotation(XmlAttributeOrder annotation, ModelsContext context) {
		value( annotation.value() );
	}

	public AttributeOrderXmlAnnotation(Map<String, Object> attributes, ModelsContext context) {
		value( (String[]) attributes.get( "value" ) );
	}

	@Override
	public Class<? extends Annotation> annotationType() {
		return XmlAttributeOrder.class;
	}

	@Override
	public String[] value() {
		return value.clone();
	}

	public void value(String[] value) {
		this.value = value.clone();
	}
}
