package org.hibernate.processor.ksp;

import com.google.devtools.ksp.processing.KSPLogger;
import com.google.devtools.ksp.symbol.KSNode;

import javax.annotation.processing.Messager;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

final class KspMessager implements Messager {

	private final KSPLogger logger;

	KspMessager(KSPLogger logger) {
		this.logger = logger;
	}

	@Override
	public void printMessage(Diagnostic.Kind kind, CharSequence message) {
		report( kind, message.toString(), null );
	}

	@Override
	public void printMessage(Diagnostic.Kind kind, CharSequence message, Element element) {
		report( kind, message.toString(), nodeOf( element ) );
	}

	@Override
	public void printMessage(Diagnostic.Kind kind, CharSequence message, Element element, AnnotationMirror annotation) {
		report( kind, message.toString(), nodeOf( element ) );
	}

	@Override
	public void printMessage(Diagnostic.Kind kind, CharSequence message, Element element, AnnotationMirror annotation, AnnotationValue value) {
		report( kind, message.toString(), nodeOf( element ) );
	}

	private static KSNode nodeOf(Element element) {
		return element instanceof AbstractKspElement kspElement ? kspElement.node() : null;
	}

	private void report(Diagnostic.Kind kind, String message, KSNode node) {
		switch ( kind ) {
			case ERROR -> logger.error( message, node );
			case WARNING, MANDATORY_WARNING -> logger.warn( message, node );
			case NOTE -> logger.info( message, node );
			default -> logger.logging( message, node );
		}
	}
}
