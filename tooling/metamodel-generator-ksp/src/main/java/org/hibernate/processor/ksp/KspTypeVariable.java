package org.hibernate.processor.ksp;

import javax.lang.model.element.Element;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.TypeVisitor;

final class KspTypeVariable extends AbstractKspType implements TypeVariable {

	private final KspTypeParameterElement element;

	KspTypeVariable(KspTypeParameterElement element) {
		this.element = element;
	}

	@Override
	public Element asElement() {
		return element;
	}

	@Override
	public TypeMirror getUpperBound() {
		return element.upperBound();
	}

	@Override
	public TypeMirror getLowerBound() {
		return KspNullType.INSTANCE;
	}

	@Override
	public TypeKind getKind() {
		return TypeKind.TYPEVAR;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitTypeVariable( this, parameter );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspTypeVariable otherVariable
			&& element.equals( otherVariable.element );
	}

	@Override
	public int hashCode() {
		return element.hashCode();
	}

	@Override
	public String toString() {
		return element.getSimpleName().toString();
	}
}
