package org.hibernate.processor.ksp;

import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeVisitor;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

final class KspPrimitiveType extends AbstractKspType implements PrimitiveType {

	private static final Map<TypeKind, KspPrimitiveType> INSTANCES = new EnumMap<>( TypeKind.class );

	static {
		for ( var kind : TypeKind.values() ) {
			if ( kind.isPrimitive() ) {
				INSTANCES.put( kind, new KspPrimitiveType( kind ) );
			}
		}
	}

	private final TypeKind kind;

	private KspPrimitiveType(TypeKind kind) {
		this.kind = kind;
	}

	static KspPrimitiveType of(TypeKind kind) {
		final var primitiveType = INSTANCES.get( kind );
		if ( primitiveType == null ) {
			throw new IllegalArgumentException( "Not a primitive type kind: " + kind );
		}
		return primitiveType;
	}

	@Override
	public TypeKind getKind() {
		return kind;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitPrimitive( this, parameter );
	}

	@Override
	public String toString() {
		return kind.name().toLowerCase( Locale.ROOT );
	}
}
