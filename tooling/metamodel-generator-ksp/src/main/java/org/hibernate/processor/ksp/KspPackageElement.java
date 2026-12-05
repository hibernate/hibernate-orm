package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSNode;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.PackageElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.hibernate.processor.ksp.KotlinInterop.memoize;
import static org.hibernate.processor.ksp.KotlinInterop.toList;

final class KspPackageElement extends AbstractKspElement implements PackageElement {

	private final String qualifiedName;
	private final Supplier<List<Element>> enclosedElements;
	private final Supplier<List<AnnotationMirror>> annotations;

	KspPackageElement(KspModel model, String qualifiedName) {
		super( model );
		this.qualifiedName = qualifiedName;
		this.enclosedElements = memoize( () -> toList( model.resolver().getDeclarationsFromPackage( qualifiedName ) ).stream()
				.filter( KSClassDeclaration.class::isInstance )
				.map( declaration -> (Element) model.typeElement( (KSClassDeclaration) declaration ) )
				.toList() );
		this.annotations = memoize( () -> model.annotationMirrors(
				toList( model.resolver().getPackageAnnotations( qualifiedName ) ) ) );
	}

	@Override
	KSNode node() {
		return null;
	}

	@Override
	public TypeMirror asType() {
		return KspNoType.PACKAGE;
	}

	@Override
	public ElementKind getKind() {
		return ElementKind.PACKAGE;
	}

	@Override
	public Set<Modifier> getModifiers() {
		return Set.of();
	}

	@Override
	public Name getQualifiedName() {
		return new KspName( qualifiedName );
	}

	@Override
	public Name getSimpleName() {
		final int lastDot = qualifiedName.lastIndexOf( '.' );
		return new KspName( lastDot < 0 ? qualifiedName : qualifiedName.substring( lastDot + 1 ) );
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		return enclosedElements.get();
	}

	@Override
	public boolean isUnnamed() {
		return qualifiedName.isEmpty();
	}

	@Override
	public Element getEnclosingElement() {
		return null;
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return annotations.get();
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitPackage( this, parameter );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspPackageElement otherPackage
			&& qualifiedName.equals( otherPackage.qualifiedName );
	}

	@Override
	public int hashCode() {
		return qualifiedName.hashCode();
	}

	@Override
	public String toString() {
		return qualifiedName;
	}
}
