package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.ClassKind;
import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSDeclaration;
import com.google.devtools.ksp.symbol.KSFunctionDeclaration;
import com.google.devtools.ksp.symbol.KSPropertyDeclaration;
import com.google.devtools.ksp.symbol.KSValueParameter;
import com.google.devtools.ksp.symbol.Origin;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.hibernate.processor.ksp.KotlinInterop.memoize;
import static org.hibernate.processor.ksp.KotlinInterop.toList;

/**
 * Lists the members of a class the way {@code javac} would see them in the class file,
 * which is also what {@code kapt} stubs show: a Kotlin property becomes a backing field
 * plus getter and setter, each carrying the annotations Kotlin assigns to that target.
 */
final class MemberCollector {

	private static final String JVM_FIELD = "kotlin.jvm.JvmField";
	private static final String JVM_TRANSIENT = "kotlin.jvm.Transient";
	private static final String JVM_VOLATILE = "kotlin.jvm.Volatile";
	private static final String CONSTRUCTOR_NAME = "<init>";

	private final KspModel model;
	private final KspTypeElement owner;
	private final KSClassDeclaration declaration;
	private final List<Element> members = new ArrayList<>();

	MemberCollector(KspModel model, KspTypeElement owner) {
		this.model = model;
		this.owner = owner;
		this.declaration = owner.declaration();
	}

	List<Element> collect() {
		for ( KSDeclaration member : toList( declaration.getDeclarations() ) ) {
			if ( member instanceof KSPropertyDeclaration property ) {
				addProperty( property );
			}
			else if ( member instanceof KSFunctionDeclaration function ) {
				addFunction( function );
			}
			else if ( member instanceof KSClassDeclaration nested ) {
				addNestedClass( nested );
			}
		}
		return List.copyOf( members );
	}

	private boolean declaredInJava() {
		final var origin = declaration.getOrigin();
		return origin == Origin.JAVA || origin == Origin.JAVA_LIB;
	}

	private boolean isAnnotationType() {
		return declaration.getClassKind() == ClassKind.ANNOTATION_CLASS;
	}

	private void addProperty(KSPropertyDeclaration property) {
		if ( property.getExtensionReceiver() != null ) {
			return;
		}
		if ( isAnnotationType() ) {
			addAnnotationMember( property );
		}
		else if ( declaredInJava() ) {
			addJavaField( property );
		}
		else {
			addKotlinProperty( property );
		}
	}

	private void addAnnotationMember(KSPropertyDeclaration property) {
		members.add( new KspExecutableElement( model, owner, new KspExecutableElement.Spec(
				ElementKind.METHOD,
				property.getSimpleName().asString(),
				EnumSet.of( Modifier.PUBLIC, Modifier.ABSTRACT ),
				() -> model.javaType( property.getType().resolve(), model.jvmSignature( property ), false ),
				List::of,
				List.of(),
				List::of,
				false,
				false,
				property
		) ) );
	}

	private void addJavaField(KSPropertyDeclaration field) {
		members.add( new KspVariableElement(
				model,
				ElementKind.FIELD,
				owner,
				field.getSimpleName().asString(),
				() -> model.javaType( field.getType().resolve(), model.jvmSignature( field ), false ),
				model.javaModifiers( field ),
				() -> model.annotationMirrors( field ),
				field
		) );
	}

	private void addKotlinProperty(KSPropertyDeclaration property) {
		final var accessorModifiers = memberModifiers( property );
		final boolean jvmField = model.hasAnnotation( property, JVM_FIELD );
		final boolean constant = property.getModifiers().contains( com.google.devtools.ksp.symbol.Modifier.CONST );
		final boolean lateInit = property.getModifiers().contains( com.google.devtools.ksp.symbol.Modifier.LATEINIT );
		final boolean exposesField = jvmField || constant || lateInit;
		final Supplier<String> descriptor = memoize( () -> model.jvmSignature( property ) );
		final Supplier<TypeMirror> propertyType = memoize( () -> model.javaType( property.getType().resolve(), descriptor.get(), false ) );
		final Supplier<TypeMirror> assignableType = memoize( () -> assignableType( property, descriptor.get(), propertyType ) );

		if ( property.getHasBackingField() && !property.isDelegated() ) {
			members.add( new KspVariableElement(
					model,
					ElementKind.FIELD,
					owner,
					property.getSimpleName().asString(),
					property.isMutable() ? assignableType : propertyType,
					fieldModifiers( property, accessorModifiers, exposesField ),
					() -> withNullability( model.fieldAnnotations( property ), property, propertyType.get() ),
					property
			) );
		}
		final boolean privateWithDefaultAccessors = accessorModifiers.contains( Modifier.PRIVATE );
		if ( jvmField || constant || privateWithDefaultAccessors ) {
			return;
		}
		addGetter( property, accessorModifiers, propertyType );
		addSetter( property, accessorModifiers, assignableType );
	}

	/**
	 * The type of the setter parameter, which for a {@code var} is also the type of its
	 * backing field: unlike getters and {@code val} fields, these carry the wildcards Kotlin
	 * generates for parameters, so {@code List<Item>} may become {@code List<? extends Item>}.
	 */
	private TypeMirror assignableType(KSPropertyDeclaration property, String descriptor, Supplier<TypeMirror> propertyType) {
		final var setter = property.getSetter();
		return setter == null
				? propertyType.get()
				: model.parameterType( setter.getParameter().getType(), descriptor );
	}

	/**
	 * Modifiers of a Kotlin member, taking into account that the {@code allopen} compiler
	 * plugin makes members open unless they are declared final explicitly.
	 */
	private Set<Modifier> memberModifiers(KSDeclaration member) {
		final var modifiers = model.javaModifiers( member );
		final boolean explicitlyFinal = member.getModifiers().contains( com.google.devtools.ksp.symbol.Modifier.FINAL );
		if ( model.isOpenedByCompilerPlugin( declaration ) && !explicitlyFinal && !modifiers.contains( Modifier.PRIVATE ) ) {
			modifiers.remove( Modifier.FINAL );
		}
		return modifiers;
	}

	private Set<Modifier> fieldModifiers(KSPropertyDeclaration property, Set<Modifier> accessorModifiers, boolean exposesField) {
		final var modifiers = EnumSet.noneOf( Modifier.class );
		if ( exposesField ) {
			modifiers.addAll( visibilityOf( accessorModifiers ) );
		}
		else {
			modifiers.add( Modifier.PRIVATE );
		}
		if ( !property.isMutable() ) {
			modifiers.add( Modifier.FINAL );
		}
		if ( declaration.getClassKind() == ClassKind.OBJECT || accessorModifiers.contains( Modifier.STATIC ) ) {
			modifiers.add( Modifier.STATIC );
		}
		if ( model.hasAnnotation( property, JVM_TRANSIENT ) ) {
			modifiers.add( Modifier.TRANSIENT );
		}
		if ( model.hasAnnotation( property, JVM_VOLATILE ) ) {
			modifiers.add( Modifier.VOLATILE );
		}
		return modifiers;
	}

	private static Set<Modifier> visibilityOf(Set<Modifier> modifiers) {
		final var visibility = EnumSet.noneOf( Modifier.class );
		for ( var modifier : List.of( Modifier.PUBLIC, Modifier.PROTECTED, Modifier.PRIVATE ) ) {
			if ( modifiers.contains( modifier ) ) {
				visibility.add( modifier );
			}
		}
		return visibility;
	}

	private void addGetter(KSPropertyDeclaration property, Set<Modifier> accessorModifiers, Supplier<TypeMirror> propertyType) {
		final var getter = property.getGetter();
		if ( getter == null ) {
			return;
		}
		members.add( new KspExecutableElement( model, owner, new KspExecutableElement.Spec(
				ElementKind.METHOD,
				model.resolver().getJvmName( getter ),
				accessorModifiers,
				propertyType,
				List::of,
				List.of(),
				() -> withNullability( model.getterAnnotations( property ), property, propertyType.get() ),
				false,
				false,
				getter
		) ) );
	}

	private void addSetter(KSPropertyDeclaration property, Set<Modifier> accessorModifiers, Supplier<TypeMirror> parameterType) {
		final var setter = property.getSetter();
		if ( setter == null || !property.isMutable() || setter.getModifiers().contains( com.google.devtools.ksp.symbol.Modifier.PRIVATE ) ) {
			return;
		}
		final var parameter = new KspExecutableElement.ParameterSpec(
				setter.getParameter().getName() == null ? "value" : setter.getParameter().getName().asString(),
				parameterType,
				() -> withNullability( model.setterParameterAnnotations( property ), property, parameterType.get() ),
				setter.getParameter()
		);
		members.add( new KspExecutableElement( model, owner, new KspExecutableElement.Spec(
				ElementKind.METHOD,
				model.resolver().getJvmName( setter ),
				accessorModifiers,
				() -> KspNoType.VOID,
				() -> List.of( parameter ),
				List.of(),
				() -> model.setterAnnotations( property ),
				false,
				false,
				setter
		) ) );
	}

	private void addFunction(KSFunctionDeclaration function) {
		if ( function.getExtensionReceiver() != null
			|| function.getModifiers().contains( com.google.devtools.ksp.symbol.Modifier.SUSPEND ) ) {
			return;
		}
		final boolean constructor = CONSTRUCTOR_NAME.equals( function.getSimpleName().asString() );
		final boolean kotlin = !declaredInJava();
		final Supplier<JvmDescriptors.MethodDescriptor> descriptor =
				memoize( () -> JvmDescriptors.parseMethod( model.jvmSignature( function ) ) );
		final Supplier<TypeMirror> returnType = memoize( () -> constructor || function.getReturnType() == null
				? KspNoType.VOID
				: model.javaType( function.getReturnType().resolve(), descriptor.get().returnType(), false ) );
		final var modifiers = declaredInJava() ? model.javaModifiers( function ) : memberModifiers( function );
		final boolean isDefault = kotlin
				&& owner.isKotlinInterface()
				&& !function.isAbstract()
				&& !modifiers.contains( Modifier.STATIC );
		if ( isDefault ) {
			modifiers.add( Modifier.DEFAULT );
			modifiers.remove( Modifier.ABSTRACT );
		}
		final var parameters = function.getParameters();
		final var executable = new KspExecutableElement( model, owner, new KspExecutableElement.Spec(
				constructor ? ElementKind.CONSTRUCTOR : ElementKind.METHOD,
				constructor ? CONSTRUCTOR_NAME : model.resolver().getJvmName( function ),
				modifiers,
				returnType,
				() -> parameterSpecs( parameters, descriptor.get(), kotlin ),
				function.getTypeParameters(),
				() -> kotlin
						? withNullability( model.annotationMirrors( function ), function.getReturnType() == null ? null : function.getReturnType().resolve(), returnType.get() )
						: model.annotationMirrors( function ),
				isDefault,
				!parameters.isEmpty() && parameters.get( parameters.size() - 1 ).isVararg(),
				function
		) );
		model.register( function, executable );
		members.add( executable );
	}

	private List<KspExecutableElement.ParameterSpec> parameterSpecs(
			List<KSValueParameter> parameters,
			JvmDescriptors.MethodDescriptor descriptor,
			boolean kotlin) {
		final var specs = new ArrayList<KspExecutableElement.ParameterSpec>();
		final var usableDescriptor = descriptor.parameterCount() == parameters.size()
				? descriptor
				: JvmDescriptors.MethodDescriptor.UNKNOWN;
		for ( int index = 0; index < parameters.size(); index++ ) {
			final var parameter = parameters.get( index );
			final var parameterDescriptor = usableDescriptor.parameterType( index );
			final Supplier<TypeMirror> type = memoize( () -> parameter.isVararg()
					? varargType( parameter, parameterDescriptor, kotlin )
					: parameterType( parameter, parameterDescriptor, kotlin ) );
			specs.add( new KspExecutableElement.ParameterSpec(
					parameter.getName() == null ? "arg" + index : parameter.getName().asString(),
					type,
					() -> kotlin
							? withNullability( model.parameterAnnotations( parameter ), parameter.getType().resolve(), type.get() )
							: model.annotationMirrors( parameter ),
					parameter
			) );
		}
		return specs;
	}

	private TypeMirror parameterType(KSValueParameter parameter, String descriptor, boolean kotlin) {
		return kotlin
				? model.parameterType( parameter.getType(), descriptor )
				: model.javaType( parameter.getType().resolve(), descriptor, false );
	}

	/**
	 * KSP models a {@code vararg} parameter by its element type, and its
	 * {@code mapToJvmSignature()} omits the array, so the array is added here.
	 */
	private TypeMirror varargType(KSValueParameter parameter, String descriptor, boolean kotlin) {
		final var elementDescriptor = descriptor != null && JvmDescriptors.isArray( descriptor )
				? JvmDescriptors.componentOf( descriptor )
				: descriptor;
		return new KspArrayType( parameterType( parameter, elementDescriptor, kotlin ) );
	}

	private void addNestedClass(KSClassDeclaration nested) {
		if ( nested.getClassKind() == ClassKind.ENUM_ENTRY ) {
			members.add( model.enumConstant( owner, nested ) );
			return;
		}
		final var nestedType = model.typeElement( nested );
		members.add( nestedType );
		if ( nested.isCompanionObject() ) {
			members.add( new KspVariableElement(
					model,
					ElementKind.FIELD,
					owner,
					nested.getSimpleName().asString(),
					nestedType::asType,
					EnumSet.of( Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL ),
					List::of,
					nested
			) );
		}
	}

	private List<AnnotationMirror> withNullability(List<AnnotationMirror> annotations, KSPropertyDeclaration property, TypeMirror javaType) {
		return withNullability( annotations, property.getType().resolve(), javaType );
	}

	private List<AnnotationMirror> withNullability(List<AnnotationMirror> annotations, com.google.devtools.ksp.symbol.KSType kotlinType, TypeMirror javaType) {
		final var nullability = kotlinType == null ? null : model.nullabilityAnnotation( kotlinType, javaType );
		if ( nullability == null ) {
			return annotations;
		}
		final var result = new ArrayList<AnnotationMirror>( annotations );
		result.add( nullability );
		return List.copyOf( result );
	}
}
