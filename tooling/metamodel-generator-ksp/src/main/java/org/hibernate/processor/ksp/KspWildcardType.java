package org.hibernate.processor.ksp;

import jakarta.annotation.Nullable;

import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVisitor;
import javax.lang.model.type.WildcardType;

final class KspWildcardType extends AbstractKspType implements WildcardType {

	private final @Nullable TypeMirror extendsBound;
	private final @Nullable TypeMirror superBound;

	KspWildcardType(@Nullable TypeMirror extendsBound, @Nullable TypeMirror superBound) {
		this.extendsBound = extendsBound;
		this.superBound = superBound;
	}

	@Override
	public @Nullable TypeMirror getExtendsBound() {
		return extendsBound;
	}

	@Override
	public @Nullable TypeMirror getSuperBound() {
		return superBound;
	}

	@Override
	public TypeKind getKind() {
		return TypeKind.WILDCARD;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitWildcard( this, parameter );
	}

	@Override
	public String toString() {
		if ( extendsBound != null ) {
			return "? extends " + extendsBound;
		}
		else if ( superBound != null ) {
			return "? super " + superBound;
		}
		else {
			return "?";
		}
	}
}
