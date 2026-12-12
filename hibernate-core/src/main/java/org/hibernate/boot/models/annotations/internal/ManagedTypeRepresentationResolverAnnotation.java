package org.hibernate.boot.models.annotations.internal;

import java.lang.annotation.Annotation;
import java.util.Map;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.models.spi.ModelsContext;

@SuppressWarnings({ "ClassExplicitlyAnnotation", "unused" })
@jakarta.annotation.Generated("org.hibernate.orm.build.annotations.ClassGeneratorProcessor")
public class ManagedTypeRepresentationResolverAnnotation implements ManagedTypeRepresentationResolver {
	private java.lang.Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> value;

	/**
	 * Used in creating dynamic annotation instances (e.g. from XML)
	 */
	public ManagedTypeRepresentationResolverAnnotation(ModelsContext modelContext) {
	}

	/**
	 * Used in creating annotation instances from JDK variant
	 */
	public ManagedTypeRepresentationResolverAnnotation(
			ManagedTypeRepresentationResolver annotation,
			ModelsContext modelContext) {
		this.value = annotation.value();
	}

	/**
	 * Used in creating annotation instances from Jandex variant
	 */
	public ManagedTypeRepresentationResolverAnnotation(
			Map<String, Object> attributeValues,
			ModelsContext modelContext) {
		this.value = (Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver>) attributeValues.get( "value" );
	}

	@Override
	public Class<? extends Annotation> annotationType() {
		return ManagedTypeRepresentationResolver.class;
	}

	@Override
	public java.lang.Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> value() {
		return value;
	}

	public void value(java.lang.Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> value) {
		this.value = value;
	}


}
