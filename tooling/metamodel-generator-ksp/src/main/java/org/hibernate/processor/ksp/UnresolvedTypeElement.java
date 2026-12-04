package org.hibernate.processor.ksp;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.TypeMirror;
import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Set;

/**
 * Stands in for the class of an {@link KspErrorType}, like javac's error class symbols do.
 */
final class UnresolvedTypeElement implements TypeElement {

	private final String name;

	UnresolvedTypeElement(String name) {
		this.name = name;
	}

	@Override
	public TypeMirror asType() {
		return new KspErrorType( name );
	}

	@Override
	public ElementKind getKind() {
		return ElementKind.CLASS;
	}

	@Override
	public Set<Modifier> getModifiers() {
		return Set.of();
	}

	@Override
	public Name getSimpleName() {
		final int lastDot = name.lastIndexOf( '.' );
		return new KspName( lastDot < 0 ? name : name.substring( lastDot + 1 ) );
	}

	@Override
	public Name getQualifiedName() {
		return new KspName( name );
	}

	@Override
	public NestingKind getNestingKind() {
		return NestingKind.TOP_LEVEL;
	}

	@Override
	public TypeMirror getSuperclass() {
		return KspNoType.NONE;
	}

	@Override
	public List<? extends TypeMirror> getInterfaces() {
		return List.of();
	}

	@Override
	public List<? extends TypeParameterElement> getTypeParameters() {
		return List.of();
	}

	@Override
	public Element getEnclosingElement() {
		return null;
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		return List.of();
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return List.of();
	}

	@Override
	public <A extends Annotation> A getAnnotation(Class<A> annotationType) {
		return null;
	}

	@Override
	public <A extends Annotation> A[] getAnnotationsByType(Class<A> annotationType) {
		return NoAnnotations.emptyArrayOf( annotationType );
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitType( this, parameter );
	}

	@Override
	public String toString() {
		return name;
	}
}
