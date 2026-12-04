package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.KSNode;
import jakarta.annotation.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.hibernate.processor.ksp.KotlinInterop.memoize;

/**
 * A field, enum constant, or parameter. For Kotlin, fields are the backing fields of
 * properties, carrying the annotations the Kotlin compiler places on the field.
 */
final class KspVariableElement extends AbstractKspElement implements VariableElement {

	private final ElementKind kind;
	private final Element enclosingElement;
	private final String name;
	private final Supplier<TypeMirror> type;
	private final Set<Modifier> modifiers;
	private final Supplier<List<AnnotationMirror>> annotations;
	private final @Nullable KSNode node;

	KspVariableElement(
			KspModel model,
			ElementKind kind,
			Element enclosingElement,
			String name,
			Supplier<TypeMirror> type,
			Set<Modifier> modifiers,
			Supplier<List<AnnotationMirror>> annotations,
			@Nullable KSNode node) {
		super( model );
		this.kind = kind;
		this.enclosingElement = enclosingElement;
		this.name = name;
		this.type = memoize( type );
		this.modifiers = Set.copyOf( modifiers );
		this.annotations = memoize( annotations );
		this.node = node;
	}

	@Override
	@Nullable KSNode node() {
		return node;
	}

	@Override
	public TypeMirror asType() {
		return type.get();
	}

	@Override
	public ElementKind getKind() {
		return kind;
	}

	@Override
	public Set<Modifier> getModifiers() {
		return modifiers;
	}

	@Override
	public Name getSimpleName() {
		return new KspName( name );
	}

	@Override
	public Element getEnclosingElement() {
		return enclosingElement;
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		return List.of();
	}

	@Override
	public @Nullable Object getConstantValue() {
		return null;
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return annotations.get();
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitVariable( this, parameter );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspVariableElement otherVariable
			&& kind == otherVariable.kind
			&& name.equals( otherVariable.name )
			&& enclosingElement.equals( otherVariable.enclosingElement );
	}

	@Override
	public int hashCode() {
		return name.hashCode() * 31 + kind.hashCode();
	}

	@Override
	public String toString() {
		return name;
	}
}
