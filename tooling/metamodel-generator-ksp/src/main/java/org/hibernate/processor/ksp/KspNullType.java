package org.hibernate.processor.ksp;

import javax.lang.model.type.NullType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeVisitor;

final class KspNullType extends AbstractKspType implements NullType {

	static final KspNullType INSTANCE = new KspNullType();

	private KspNullType() {
	}

	@Override
	public TypeKind getKind() {
		return TypeKind.NULL;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitNull( this, parameter );
	}

	@Override
	public String toString() {
		return "<nulltype>";
	}
}
