package org.hibernate.processor.ksp;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVisitor;
import java.util.List;

import static java.util.stream.Collectors.joining;

class KspDeclaredType extends AbstractKspType implements DeclaredType {

	private final TypeElement element;
	private final List<TypeMirror> typeArguments;

	KspDeclaredType(TypeElement element, List<? extends TypeMirror> typeArguments) {
		this.element = element;
		this.typeArguments = List.copyOf( typeArguments );
	}

	boolean isRaw() {
		return typeArguments.isEmpty() && !element.getTypeParameters().isEmpty();
	}

	String qualifiedName() {
		return element.getQualifiedName().toString();
	}

	@Override
	public Element asElement() {
		return element;
	}

	@Override
	public TypeMirror getEnclosingType() {
		return KspNoType.NONE;
	}

	@Override
	public List<? extends TypeMirror> getTypeArguments() {
		return typeArguments;
	}

	@Override
	public TypeKind getKind() {
		return TypeKind.DECLARED;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitDeclared( this, parameter );
	}

	@Override
	public String toString() {
		final var qualifiedName = qualifiedName();
		return typeArguments.isEmpty()
				? qualifiedName
				: qualifiedName + typeArguments.stream().map( TypeMirror::toString ).collect( joining( ",", "<", ">" ) );
	}
}
