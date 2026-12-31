package org.hibernate.boot.models.annotations.internal;

import java.lang.annotation.Annotation;
import java.util.Map;

import org.hibernate.boot.internal.DefaultRepresentationResolver;
import org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver;
import org.hibernate.models.spi.ModelsContext;

@SuppressWarnings({ "ClassExplicitlyAnnotation", "unused" })
public class DefaultRepresentationResolverXmlAnnotation implements DefaultRepresentationResolver {
	private Class<? extends ManagedTypeRepresentationResolver> value;

	/**
	 * Used in creating dynamic annotation instances (e.g. from XML)
	 */
	public DefaultRepresentationResolverXmlAnnotation(ModelsContext modelContext) {
	}

	/**
	 * Used in creating annotation instances from JDK variant
	 */
	public DefaultRepresentationResolverXmlAnnotation(
			DefaultRepresentationResolver annotation,
			ModelsContext modelContext) {
		this.value = annotation.value();
	}

	/**
	 * Used in creating annotation instances from Jandex variant
	 */
	@SuppressWarnings("unchecked")
	public DefaultRepresentationResolverXmlAnnotation(
			Map<String, Object> attributeValues,
			ModelsContext modelContext) {
		this.value = (Class<? extends ManagedTypeRepresentationResolver>) attributeValues.get( "value" );
	}

	@Override
	public Class<? extends Annotation> annotationType() {
		return DefaultRepresentationResolver.class;
	}

	@Override
	public Class<? extends ManagedTypeRepresentationResolver> value() {
		return value;
	}

	public void value(Class<? extends ManagedTypeRepresentationResolver> value) {
		this.value = value;
	}
}
