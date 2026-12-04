package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.ClassKind;
import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSNode;
import com.google.devtools.ksp.symbol.KSTypeReference;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.hibernate.processor.ksp.KotlinInterop.memoize;
import static org.hibernate.processor.ksp.KotlinInterop.toList;

/**
 * A class, interface, enum, or annotation type, seen the way {@code javac} sees the
 * class file the Kotlin compiler will produce for it.
 */
final class KspTypeElement extends AbstractKspElement implements TypeElement {

	private static final String JAVA_LANG_OBJECT = "java.lang.Object";

	private final KSClassDeclaration declaration;
	private final String qualifiedName;
	private final Supplier<List<TypeParameterElement>> typeParameters;
	private final Supplier<List<Element>> enclosedElements;
	private final Supplier<SuperTypes> superTypes;
	private final Supplier<List<AnnotationMirror>> annotations;

	private record SuperTypes(TypeMirror superclass, List<TypeMirror> interfaces) {
	}

	KspTypeElement(KspModel model, KSClassDeclaration declaration, String qualifiedName) {
		super( model );
		this.declaration = declaration;
		this.qualifiedName = qualifiedName;
		this.typeParameters = memoize( () -> declaration.getTypeParameters().stream()
				.map( parameter -> (TypeParameterElement) new KspTypeParameterElement( model, this, parameter ) )
				.toList() );
		this.enclosedElements = memoize( () -> new MemberCollector( model, this ).collect() );
		this.superTypes = memoize( this::resolveSuperTypes );
		this.annotations = memoize( () -> model.annotationMirrors( declaration ) );
	}

	KSClassDeclaration declaration() {
		return declaration;
	}

	boolean isKotlinInterface() {
		return declaration.getClassKind() == ClassKind.INTERFACE;
	}

	@Override
	KSNode node() {
		return declaration;
	}

	@Override
	public TypeMirror asType() {
		return model.declaredType( this, typeParameters.get().stream().map( Element::asType ).toList() );
	}

	@Override
	public ElementKind getKind() {
		return switch ( declaration.getClassKind() ) {
			case INTERFACE -> ElementKind.INTERFACE;
			case ENUM_CLASS -> ElementKind.ENUM;
			case ANNOTATION_CLASS -> ElementKind.ANNOTATION_TYPE;
			default -> ElementKind.CLASS;
		};
	}

	@Override
	public Set<Modifier> getModifiers() {
		final var modifiers = EnumSet.noneOf( Modifier.class );
		modifiers.addAll( model.javaModifiers( declaration ) );
		if ( isNestedStaticClass() ) {
			modifiers.add( Modifier.STATIC );
		}
		if ( model.isOpenedByCompilerPlugin( declaration ) ) {
			modifiers.remove( Modifier.FINAL );
		}
		if ( getKind().isInterface() ) {
			modifiers.add( Modifier.ABSTRACT );
			modifiers.remove( Modifier.FINAL );
		}
		return modifiers;
	}

	private boolean isNestedStaticClass() {
		final boolean nested = declaration.getParentDeclaration() instanceof KSClassDeclaration;
		final boolean inner = declaration.getModifiers().contains( com.google.devtools.ksp.symbol.Modifier.INNER );
		return nested && !inner;
	}

	@Override
	public Name getSimpleName() {
		final int lastDot = qualifiedName.lastIndexOf( '.' );
		return new KspName( lastDot < 0 ? qualifiedName : qualifiedName.substring( lastDot + 1 ) );
	}

	@Override
	public Name getQualifiedName() {
		return new KspName( qualifiedName );
	}

	@Override
	public NestingKind getNestingKind() {
		return declaration.getParentDeclaration() instanceof KSClassDeclaration
				? NestingKind.MEMBER
				: NestingKind.TOP_LEVEL;
	}

	@Override
	public Element getEnclosingElement() {
		if ( declaration.getParentDeclaration() instanceof KSClassDeclaration parent ) {
			return model.typeElement( parent );
		}
		return model.packageElement( declaration.getPackageName().asString() );
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		return enclosedElements.get();
	}

	@Override
	public TypeMirror getSuperclass() {
		return superTypes.get().superclass();
	}

	@Override
	public List<? extends TypeMirror> getInterfaces() {
		return superTypes.get().interfaces();
	}

	private SuperTypes resolveSuperTypes() {
		TypeMirror superclass = null;
		final var interfaces = new ArrayList<TypeMirror>();
		for ( KSTypeReference reference : toList( declaration.getSuperTypes() ) ) {
			final var superType = reference.resolve();
			final var javaType = model.javaType( superType, null, true );
			final boolean isInterface = superType.getDeclaration() instanceof KSClassDeclaration superDeclaration
					&& superDeclaration.getClassKind() == ClassKind.INTERFACE;
			if ( isInterface ) {
				interfaces.add( javaType );
			}
			else if ( !isJavaLangObject( javaType ) || getKind() == ElementKind.CLASS ) {
				superclass = javaType;
			}
		}
		return new SuperTypes( superclassOrDefault( superclass ), List.copyOf( interfaces ) );
	}

	private TypeMirror superclassOrDefault(TypeMirror superclass) {
		if ( getKind().isInterface() || JAVA_LANG_OBJECT.equals( qualifiedName ) ) {
			return KspNoType.NONE;
		}
		return superclass == null ? model.objectType() : superclass;
	}

	private static boolean isJavaLangObject(TypeMirror type) {
		return type instanceof KspDeclaredType declaredType
			&& JAVA_LANG_OBJECT.equals( declaredType.qualifiedName() );
	}

	@Override
	public List<? extends TypeParameterElement> getTypeParameters() {
		return typeParameters.get();
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return annotations.get();
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitType( this, parameter );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspTypeElement otherType
			&& qualifiedName.equals( otherType.qualifiedName );
	}

	@Override
	public int hashCode() {
		return qualifiedName.hashCode();
	}

	@Override
	public String toString() {
		return qualifiedName;
	}
}
