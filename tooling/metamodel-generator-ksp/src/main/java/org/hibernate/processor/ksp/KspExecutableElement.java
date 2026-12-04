package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.KSNode;
import com.google.devtools.ksp.symbol.KSTypeParameter;
import jakarta.annotation.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static java.util.stream.Collectors.joining;
import static org.hibernate.processor.ksp.KotlinInterop.memoize;

/**
 * A method or constructor as it appears in the class file: a Kotlin function, a property
 * accessor, a member of an annotation type, or a constructor.
 */
final class KspExecutableElement extends AbstractKspElement implements ExecutableElement {

	record ParameterSpec(String name, Supplier<TypeMirror> type, Supplier<List<AnnotationMirror>> annotations, @Nullable KSNode node) {
	}

	record Spec(
			ElementKind kind,
			String name,
			Set<Modifier> modifiers,
			Supplier<TypeMirror> returnType,
			Supplier<List<ParameterSpec>> parameters,
			List<KSTypeParameter> typeParameters,
			Supplier<List<AnnotationMirror>> annotations,
			boolean isDefault,
			boolean isVarArgs,
			@Nullable KSNode node) {
	}

	private final TypeElement owner;
	private final Spec spec;
	private final Supplier<TypeMirror> returnType;
	private final Supplier<List<VariableElement>> parameters;
	private final Supplier<List<TypeParameterElement>> typeParameters;
	private final Supplier<List<AnnotationMirror>> annotations;

	KspExecutableElement(KspModel model, TypeElement owner, Spec spec) {
		super( model );
		this.owner = owner;
		this.spec = spec;
		this.returnType = memoize( spec.returnType() );
		this.annotations = memoize( spec.annotations() );
		this.typeParameters = memoize( () -> spec.typeParameters().stream()
				.map( parameter -> (TypeParameterElement) new KspTypeParameterElement( model, this, parameter ) )
				.toList() );
		this.parameters = memoize( () -> spec.parameters().get().stream()
				.map( parameter -> (VariableElement) new KspVariableElement(
						model,
						ElementKind.PARAMETER,
						this,
						parameter.name(),
						parameter.type(),
						Set.of(),
						parameter.annotations(),
						parameter.node()
				) )
				.toList() );
	}

	@Override
	@Nullable KSNode node() {
		return spec.node();
	}

	@Nullable TypeParameterElement typeParameterNamed(String name) {
		for ( var typeParameter : typeParameters.get() ) {
			if ( typeParameter.getSimpleName().contentEquals( name ) ) {
				return typeParameter;
			}
		}
		return null;
	}

	@Override
	public TypeMirror asType() {
		return new KspExecutableType(
				typeParameters.get().stream().map( parameter -> (TypeVariable) parameter.asType() ).toList(),
				getReturnType(),
				parameters.get().stream().map( Element::asType ).toList()
		);
	}

	@Override
	public List<? extends TypeParameterElement> getTypeParameters() {
		return typeParameters.get();
	}

	@Override
	public TypeMirror getReturnType() {
		return returnType.get();
	}

	@Override
	public List<? extends VariableElement> getParameters() {
		return parameters.get();
	}

	@Override
	public TypeMirror getReceiverType() {
		return KspNoType.NONE;
	}

	@Override
	public boolean isVarArgs() {
		return spec.isVarArgs();
	}

	@Override
	public boolean isDefault() {
		return spec.isDefault();
	}

	@Override
	public List<? extends TypeMirror> getThrownTypes() {
		return List.of();
	}

	@Override
	public @Nullable AnnotationValue getDefaultValue() {
		return null;
	}

	@Override
	public ElementKind getKind() {
		return spec.kind();
	}

	@Override
	public Set<Modifier> getModifiers() {
		return spec.modifiers();
	}

	@Override
	public Name getSimpleName() {
		return new KspName( spec.name() );
	}

	@Override
	public Element getEnclosingElement() {
		return owner;
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		return List.of();
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return annotations.get();
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitExecutable( this, parameter );
	}

	private String parameterTypeList() {
		return parameters.get().stream()
				.map( parameter -> parameter.asType().toString() )
				.collect( joining( ",", "(", ")" ) );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspExecutableElement otherExecutable
			&& spec.kind() == otherExecutable.spec.kind()
			&& spec.name().equals( otherExecutable.spec.name() )
			&& owner.equals( otherExecutable.owner )
			&& parameterTypeList().equals( otherExecutable.parameterTypeList() );
	}

	@Override
	public int hashCode() {
		return spec.name().hashCode() * 31 + owner.hashCode();
	}

	@Override
	public String toString() {
		final var name = spec.kind() == ElementKind.CONSTRUCTOR ? owner.getSimpleName().toString() : spec.name();
		return name + parameterTypeList();
	}
}
