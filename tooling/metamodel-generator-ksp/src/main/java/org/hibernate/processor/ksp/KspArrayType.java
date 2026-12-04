package org.hibernate.processor.ksp;

import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVisitor;

final class KspArrayType extends AbstractKspType implements ArrayType {

	private final TypeMirror componentType;

	KspArrayType(TypeMirror componentType) {
		this.componentType = componentType;
	}

	@Override
	public TypeMirror getComponentType() {
		return componentType;
	}

	@Override
	public TypeKind getKind() {
		return TypeKind.ARRAY;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitArray( this, parameter );
	}

	@Override
	public String toString() {
		return componentType + "[]";
	}
}
