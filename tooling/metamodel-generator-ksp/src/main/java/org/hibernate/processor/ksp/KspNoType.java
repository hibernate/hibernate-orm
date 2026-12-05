package org.hibernate.processor.ksp;

import javax.lang.model.type.NoType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeVisitor;
import java.util.Locale;

final class KspNoType extends AbstractKspType implements NoType {

	static final KspNoType NONE = new KspNoType( TypeKind.NONE );
	static final KspNoType VOID = new KspNoType( TypeKind.VOID );
	static final KspNoType PACKAGE = new KspNoType( TypeKind.PACKAGE );
	static final KspNoType MODULE = new KspNoType( TypeKind.MODULE );

	private final TypeKind kind;

	private KspNoType(TypeKind kind) {
		this.kind = kind;
	}

	static KspNoType of(TypeKind kind) {
		return switch ( kind ) {
			case NONE -> NONE;
			case VOID -> VOID;
			case PACKAGE -> PACKAGE;
			case MODULE -> MODULE;
			default -> throw new IllegalArgumentException( "Not a NoType kind: " + kind );
		};
	}

	@Override
	public TypeKind getKind() {
		return kind;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitNoType( this, parameter );
	}

	@Override
	public String toString() {
		return kind.name().toLowerCase( Locale.ROOT );
	}
}
