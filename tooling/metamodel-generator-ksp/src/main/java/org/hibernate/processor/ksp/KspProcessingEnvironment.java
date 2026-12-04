package org.hibernate.processor.ksp;

import com.google.devtools.ksp.processing.SymbolProcessorEnvironment;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.Locale;
import java.util.Map;

/**
 * Presents a KSP {@link SymbolProcessorEnvironment} as a JSR 269 {@link ProcessingEnvironment}.
 * Processor options are passed through unchanged, so {@code ksp { arg("...", "...") }}
 * accepts the same options as {@code -A...} does with javac.
 */
final class KspProcessingEnvironment implements ProcessingEnvironment {

	private final Map<String, String> options;
	private final KspMessager messager;
	private final KspFiler filer;
	private final KspElements elements;
	private final KspTypes types;

	KspProcessingEnvironment(SymbolProcessorEnvironment environment, KspModel model) {
		this.options = Map.copyOf( environment.getOptions() );
		this.messager = new KspMessager( environment.getLogger() );
		this.filer = new KspFiler( environment.getCodeGenerator() );
		this.types = new KspTypes( model );
		this.elements = new KspElements( model, types );
	}

	void roundsFinished() {
		elements.roundsFinished();
	}

	@Override
	public Map<String, String> getOptions() {
		return options;
	}

	@Override
	public Messager getMessager() {
		return messager;
	}

	@Override
	public Filer getFiler() {
		return filer;
	}

	@Override
	public Elements getElementUtils() {
		return elements;
	}

	@Override
	public Types getTypeUtils() {
		return types;
	}

	@Override
	public SourceVersion getSourceVersion() {
		return SourceVersion.latestSupported();
	}

	@Override
	public Locale getLocale() {
		return Locale.getDefault();
	}
}
