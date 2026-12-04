package org.hibernate.processor.ksp;

import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.TypeVisitor;
import java.util.List;

import static java.util.stream.Collectors.joining;

final class KspExecutableType extends AbstractKspType implements ExecutableType {

	private final List<TypeVariable> typeVariables;
	private final TypeMirror returnType;
	private final List<TypeMirror> parameterTypes;

	KspExecutableType(List<? extends TypeVariable> typeVariables, TypeMirror returnType, List<? extends TypeMirror> parameterTypes) {
		this.typeVariables = List.copyOf( typeVariables );
		this.returnType = returnType;
		this.parameterTypes = List.copyOf( parameterTypes );
	}

	@Override
	public List<? extends TypeVariable> getTypeVariables() {
		return typeVariables;
	}

	@Override
	public TypeMirror getReturnType() {
		return returnType;
	}

	@Override
	public List<? extends TypeMirror> getParameterTypes() {
		return parameterTypes;
	}

	@Override
	public TypeMirror getReceiverType() {
		return KspNoType.NONE;
	}

	@Override
	public List<? extends TypeMirror> getThrownTypes() {
		return List.of();
	}

	@Override
	public TypeKind getKind() {
		return TypeKind.EXECUTABLE;
	}

	@Override
	public <R, P> R accept(TypeVisitor<R, P> visitor, P parameter) {
		return visitor.visitExecutable( this, parameter );
	}

	@Override
	public String toString() {
		return parameterTypes.stream().map( TypeMirror::toString ).collect( joining( ",", "(", ")" ) ) + returnType;
	}
}
