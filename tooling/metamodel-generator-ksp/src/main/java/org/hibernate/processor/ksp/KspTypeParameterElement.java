package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.KSNode;
import com.google.devtools.ksp.symbol.KSTypeReference;
import com.google.devtools.ksp.symbol.Origin;
import com.google.devtools.ksp.symbol.KSTypeParameter;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.hibernate.processor.ksp.KotlinInterop.memoize;
import static org.hibernate.processor.ksp.KotlinInterop.toList;

final class KspTypeParameterElement extends AbstractKspElement implements TypeParameterElement {

	private final Element genericElement;
	private final KSTypeParameter parameter;
	private final String name;
	private final Supplier<List<TypeMirror>> bounds;

	KspTypeParameterElement(KspModel model, Element genericElement, KSTypeParameter parameter) {
		super( model );
		this.genericElement = genericElement;
		this.parameter = parameter;
		this.name = parameter.getName().asString();
		this.bounds = memoize( () -> {
			final var declaredBounds = toList( parameter.getBounds() ).stream()
					.map( bound -> model.javaType( boundAsInClassFile( model, parameter, bound ), null, true ) )
					.toList();
			return declaredBounds.isEmpty() ? List.of( model.objectType() ) : declaredBounds;
		} );
	}

	/**
	 * Kotlin writes bounds with the wildcards it generates for parameters, so
	 * {@code T : Comparable<T>} becomes {@code T extends Comparable<? super T>}.
	 * Bounds of Java type parameters are already in their class file form.
	 */
	private static com.google.devtools.ksp.symbol.KSType boundAsInClassFile(KspModel model, KSTypeParameter parameter, KSTypeReference bound) {
		final boolean declaredInKotlin = parameter.getOrigin() == Origin.KOTLIN;
		return declaredInKotlin
				? model.resolver().getJavaWildcard( bound ).resolve()
				: bound.resolve();
	}

	TypeMirror upperBound() {
		return bounds.get().get( 0 );
	}

	@Override
	KSNode node() {
		return parameter;
	}

	@Override
	public TypeMirror asType() {
		return new KspTypeVariable( this );
	}

	@Override
	public Element getGenericElement() {
		return genericElement;
	}

	@Override
	public List<? extends TypeMirror> getBounds() {
		return bounds.get();
	}

	@Override
	public ElementKind getKind() {
		return ElementKind.TYPE_PARAMETER;
	}

	@Override
	public Set<Modifier> getModifiers() {
		return Set.of();
	}

	@Override
	public Name getSimpleName() {
		return new KspName( name );
	}

	@Override
	public Element getEnclosingElement() {
		return genericElement;
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		return List.of();
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return List.of();
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitTypeParameter( this, parameter );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspTypeParameterElement otherParameter
			&& name.equals( otherParameter.name )
			&& genericElement.toString().equals( otherParameter.genericElement.toString() );
	}

	@Override
	public int hashCode() {
		return name.hashCode();
	}

	@Override
	public String toString() {
		return name;
	}
}
