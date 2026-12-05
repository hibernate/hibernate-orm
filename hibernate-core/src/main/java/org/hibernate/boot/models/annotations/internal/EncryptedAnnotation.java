package org.hibernate.boot.models.annotations.internal;

import java.lang.annotation.Annotation;
import java.util.Map;

import org.hibernate.annotations.Encrypted;
import org.hibernate.models.spi.ModelsContext;

@SuppressWarnings({ "ClassExplicitlyAnnotation", "unused" })
@jakarta.annotation.Generated("org.hibernate.orm.build.annotations.ClassGeneratorProcessor")
public class EncryptedAnnotation implements Encrypted {
	private String indexColumn;

	/**
	 * Used in creating dynamic annotation instances (e.g. from XML)
	 */
	public EncryptedAnnotation(ModelsContext modelContext) {
		this.indexColumn = "";
	}

	/**
	 * Used in creating annotation instances from JDK variant
	 */
	public EncryptedAnnotation(Encrypted annotation, ModelsContext modelContext) {
		this.indexColumn = annotation.indexColumn();
	}

	/**
	 * Used in creating annotation instances from Jandex variant
	 */
	public EncryptedAnnotation(Map<String, Object> attributeValues, ModelsContext modelContext) {
		this.indexColumn = (String) attributeValues.get( "indexColumn" );
	}

	@Override
	public Class<? extends Annotation> annotationType() {
		return Encrypted.class;
	}

	@Override
	public String indexColumn() {
		return indexColumn;
	}

	public void indexColumn(String value) {
		this.indexColumn = value;
	}

}
