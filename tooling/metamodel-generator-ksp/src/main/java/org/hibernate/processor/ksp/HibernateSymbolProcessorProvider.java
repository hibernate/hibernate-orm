package org.hibernate.processor.ksp;

import com.google.devtools.ksp.processing.SymbolProcessor;
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment;
import com.google.devtools.ksp.processing.SymbolProcessorProvider;

/**
 * Entry point for KSP, registered via {@code META-INF/services}. Adding this artifact to the
 * {@code ksp} configuration of a Kotlin project generates the Jakarta Persistence and
 * Jakarta Data static metamodels, just like {@code hibernate-processor} does with kapt.
 */
public final class HibernateSymbolProcessorProvider implements SymbolProcessorProvider {

	@Override
	public SymbolProcessor create(SymbolProcessorEnvironment environment) {
		return new HibernateSymbolProcessor( environment );
	}
}
