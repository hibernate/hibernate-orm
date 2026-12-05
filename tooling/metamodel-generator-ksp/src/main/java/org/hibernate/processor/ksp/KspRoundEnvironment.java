package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSFile;

import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import java.lang.annotation.Annotation;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.hibernate.processor.ksp.KotlinInterop.toList;

/**
 * A processing round: its root elements are the classes declared in the files KSP
 * presents as new in this round.
 */
final class KspRoundEnvironment implements RoundEnvironment {

	private final Set<TypeElement> rootElements;
	private final boolean processingOver;

	private KspRoundEnvironment(Set<TypeElement> rootElements, boolean processingOver) {
		this.rootElements = rootElements;
		this.processingOver = processingOver;
	}

	static KspRoundEnvironment round(KspModel model, List<KSFile> newFiles) {
		final var roots = new LinkedHashSet<TypeElement>();
		for ( var file : newFiles ) {
			for ( var declaration : toList( file.getDeclarations() ) ) {
				if ( declaration instanceof KSClassDeclaration classDeclaration ) {
					roots.add( model.typeElement( classDeclaration ) );
				}
			}
		}
		return new KspRoundEnvironment( Set.copyOf( roots ), false );
	}

	static KspRoundEnvironment last() {
		return new KspRoundEnvironment( Set.of(), true );
	}

	@Override
	public boolean processingOver() {
		return processingOver;
	}

	@Override
	public boolean errorRaised() {
		return false;
	}

	@Override
	public Set<? extends Element> getRootElements() {
		return rootElements;
	}

	@Override
	public Set<? extends Element> getElementsAnnotatedWith(TypeElement annotation) {
		final var annotationName = annotation.getQualifiedName().toString();
		final var annotated = new LinkedHashSet<Element>();
		for ( var root : rootElements ) {
			final boolean hasAnnotation = root.getAnnotationMirrors().stream()
					.anyMatch( mirror -> mirror.getAnnotationType().toString().equals( annotationName ) );
			if ( hasAnnotation ) {
				annotated.add( root );
			}
		}
		return annotated;
	}

	@Override
	public Set<? extends Element> getElementsAnnotatedWith(Class<? extends Annotation> annotation) {
		final var annotationName = annotation.getCanonicalName();
		final var annotated = new LinkedHashSet<Element>();
		for ( var root : rootElements ) {
			final boolean hasAnnotation = root.getAnnotationMirrors().stream()
					.anyMatch( mirror -> mirror.getAnnotationType().toString().equals( annotationName ) );
			if ( hasAnnotation ) {
				annotated.add( root );
			}
		}
		return annotated;
	}
}
