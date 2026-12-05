package org.hibernate.processor.ksp;

import com.google.devtools.ksp.processing.Resolver;
import com.google.devtools.ksp.symbol.AnnotationUseSiteTarget;
import com.google.devtools.ksp.symbol.ClassKind;
import com.google.devtools.ksp.symbol.KSAnnotated;
import com.google.devtools.ksp.symbol.KSAnnotation;
import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSDeclaration;
import com.google.devtools.ksp.symbol.KSFunctionDeclaration;
import com.google.devtools.ksp.symbol.KSPropertyDeclaration;
import com.google.devtools.ksp.symbol.KSType;
import com.google.devtools.ksp.symbol.KSTypeAlias;
import com.google.devtools.ksp.symbol.KSTypeArgument;
import com.google.devtools.ksp.symbol.KSTypeParameter;
import com.google.devtools.ksp.symbol.KSTypeReference;
import com.google.devtools.ksp.symbol.KSValueParameter;
import com.google.devtools.ksp.symbol.Origin;
import com.google.devtools.ksp.symbol.Variance;
import jakarta.annotation.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hibernate.processor.ksp.KotlinInterop.annotationsOf;
import static org.hibernate.processor.ksp.KotlinInterop.qualifiedNameOf;
import static org.hibernate.processor.ksp.KotlinInterop.toList;

/**
 * Translates KSP symbols into the {@code javax.lang.model} view {@code javac} would have of
 * the class files the Kotlin compiler produces, and caches the resulting elements per round.
 */
final class KspModel {

	private static final String JAVA_LANG_OBJECT = "java.lang.Object";
	private static final String KOTLIN_ARRAY = "kotlin.Array";
	private static final String KOTLIN_UNIT = "kotlin.Unit";
	private static final String JETBRAINS_NOT_NULL = "org.jetbrains.annotations.NotNull";
	private static final String JETBRAINS_NULLABLE = "org.jetbrains.annotations.Nullable";
	private static final String JAVA_TARGET = "java.lang.annotation.Target";
	private static final String KOTLIN_TARGET = "kotlin.annotation.Target";
	private static final String FIELD_TARGET = "FIELD";
	private static final String PROPERTY_TARGET = "PROPERTY";

	private static final Map<String, TypeKind> KOTLIN_PRIMITIVES = Map.of(
			"kotlin.Boolean", TypeKind.BOOLEAN,
			"kotlin.Byte", TypeKind.BYTE,
			"kotlin.Char", TypeKind.CHAR,
			"kotlin.Short", TypeKind.SHORT,
			"kotlin.Int", TypeKind.INT,
			"kotlin.Long", TypeKind.LONG,
			"kotlin.Float", TypeKind.FLOAT,
			"kotlin.Double", TypeKind.DOUBLE
	);

	private static final Map<String, TypeKind> KOTLIN_PRIMITIVE_ARRAYS = Map.of(
			"kotlin.BooleanArray", TypeKind.BOOLEAN,
			"kotlin.ByteArray", TypeKind.BYTE,
			"kotlin.CharArray", TypeKind.CHAR,
			"kotlin.ShortArray", TypeKind.SHORT,
			"kotlin.IntArray", TypeKind.INT,
			"kotlin.LongArray", TypeKind.LONG,
			"kotlin.FloatArray", TypeKind.FLOAT,
			"kotlin.DoubleArray", TypeKind.DOUBLE
	);

	/**
	 * Kotlin built-ins the resolver does not map, or maps to something javac would not show.
	 */
	private static final Map<String, String> EXTRA_KOTLIN_TO_JAVA_NAMES = Map.ofEntries(
			Map.entry( "kotlin.Nothing", "java.lang.Void" ),
			Map.entry( "kotlin.Any", JAVA_LANG_OBJECT ),
			Map.entry( "kotlin.Boolean", "java.lang.Boolean" ),
			Map.entry( "kotlin.Byte", "java.lang.Byte" ),
			Map.entry( "kotlin.Char", "java.lang.Character" ),
			Map.entry( "kotlin.Short", "java.lang.Short" ),
			Map.entry( "kotlin.Int", "java.lang.Integer" ),
			Map.entry( "kotlin.Long", "java.lang.Long" ),
			Map.entry( "kotlin.Float", "java.lang.Float" ),
			Map.entry( "kotlin.Double", "java.lang.Double" ),
			Map.entry( "kotlin.String", "java.lang.String" )
	);

	private static final Map<TypeKind, String> BOXES = Map.of(
			TypeKind.BOOLEAN, "java.lang.Boolean",
			TypeKind.BYTE, "java.lang.Byte",
			TypeKind.CHAR, "java.lang.Character",
			TypeKind.SHORT, "java.lang.Short",
			TypeKind.INT, "java.lang.Integer",
			TypeKind.LONG, "java.lang.Long",
			TypeKind.FLOAT, "java.lang.Float",
			TypeKind.DOUBLE, "java.lang.Double"
	);

	/**
	 * Processor option listing the annotations configured for the Kotlin {@code allopen}
	 * compiler plugin. KSP does not run compiler plugins, so without this option a class
	 * opened by the plugin looks final, and Kotlin's rules for generating wildcards in
	 * parameter types of the class file can then not be reproduced.
	 */
	static final String ALL_OPEN_ANNOTATIONS_OPTION = "allOpenAnnotations";

	private final Set<String> allOpenAnnotations;
	private @Nullable Resolver resolver;
	private final Map<String, KspTypeElement> typeElements = new HashMap<>();
	private final Map<String, KspPackageElement> packageElements = new HashMap<>();
	private final Map<KSFunctionDeclaration, KspExecutableElement> executablesByFunction = new IdentityHashMap<>();

	KspModel(Set<String> allOpenAnnotations) {
		this.allOpenAnnotations = Set.copyOf( allOpenAnnotations );
	}

	static KspModel fromOptions(Map<String, String> options) {
		final var configured = options.getOrDefault( ALL_OPEN_ANNOTATIONS_OPTION, "" );
		final var annotations = new HashSet<String>();
		for ( var name : configured.split( "," ) ) {
			if ( !name.isBlank() ) {
				annotations.add( name.trim() );
			}
		}
		return new KspModel( annotations );
	}

	void beginRound(Resolver roundResolver) {
		resolver = roundResolver;
		typeElements.clear();
		packageElements.clear();
		executablesByFunction.clear();
	}

	Resolver resolver() {
		if ( resolver == null ) {
			throw new IllegalStateException( "No KSP round in progress" );
		}
		return resolver;
	}

	@Nullable TypeElement cachedTypeElement(String qualifiedName) {
		return typeElements.get( qualifiedName );
	}


	@Nullable KspTypeElement typeElement(String javaQualifiedName) {
		final var cached = typeElements.get( javaQualifiedName );
		if ( cached != null ) {
			return cached;
		}
		final var declaration = resolver().getClassDeclarationByName( resolver().getKSNameFromString( javaQualifiedName ) );
		return declaration == null ? null : cache( new KspTypeElement( this, declaration, javaQualifiedName ) );
	}

	KspTypeElement typeElement(KSClassDeclaration declaration) {
		final var javaName = javaQualifiedName( declaration );
		final var cached = typeElements.get( javaName );
		if ( cached != null ) {
			return cached;
		}
		final boolean mappedToJava = !javaName.equals( qualifiedNameOf( declaration ) );
		final var javaDeclaration = mappedToJava
				? resolver().getClassDeclarationByName( resolver().getKSNameFromString( javaName ) )
				: declaration;
		return cache( new KspTypeElement( this, javaDeclaration == null ? declaration : javaDeclaration, javaName ) );
	}

	private KspTypeElement cache(KspTypeElement typeElement) {
		typeElements.put( typeElement.getQualifiedName().toString(), typeElement );
		return typeElement;
	}

	private String javaQualifiedName(KSClassDeclaration declaration) {
		final var kotlinName = qualifiedNameOf( declaration );
		final var extra = EXTRA_KOTLIN_TO_JAVA_NAMES.get( kotlinName );
		if ( extra != null ) {
			return extra;
		}
		if ( kotlinName.startsWith( "kotlin." ) ) {
			final var javaName = resolver().mapKotlinNameToJava( resolver().getKSNameFromString( kotlinName ) );
			if ( javaName != null ) {
				return javaName.asString();
			}
		}
		return kotlinName;
	}

	@Nullable KspPackageElement packageElementIfExists(String qualifiedName) {
		final boolean exists = !toList( resolver().getDeclarationsFromPackage( qualifiedName ) ).isEmpty();
		return exists ? packageElement( qualifiedName ) : null;
	}

	KspPackageElement packageElement(String qualifiedName) {
		return packageElements.computeIfAbsent( qualifiedName, name -> new KspPackageElement( this, name ) );
	}

	VariableElement enumConstant(TypeElement enumType, KSClassDeclaration entry) {
		return new KspVariableElement(
				this,
				ElementKind.ENUM_CONSTANT,
				enumType,
				entry.getSimpleName().asString(),
				enumType::asType,
				EnumSet.of( Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL ),
				() -> annotationMirrors( entry ),
				entry
		);
	}

	private VariableElement enumConstantReference(KSClassDeclaration entry) {
		final var enumType = typeElement( (KSClassDeclaration) entry.getParentDeclaration() );
		final var name = entry.getSimpleName().asString();
		for ( var member : enumType.getEnclosedElements() ) {
			if ( member.getKind() == ElementKind.ENUM_CONSTANT && member.getSimpleName().contentEquals( name ) ) {
				return (VariableElement) member;
			}
		}
		return enumConstant( enumType, entry );
	}

	void register(KSFunctionDeclaration function, KspExecutableElement executable) {
		executablesByFunction.put( function, executable );
	}

	@Nullable String jvmSignature(KSDeclaration declaration) {
		try {
			final var signature = resolver().mapToJvmSignature( declaration );
			return signature == null || signature.isEmpty() ? null : signature;
		}
		catch (RuntimeException unsupported) {
			return null;
		}
	}

	Set<Modifier> javaModifiers(KSDeclaration declaration) {
		final var modifiers = EnumSet.noneOf( Modifier.class );
		for ( var modifier : resolver().effectiveJavaModifiers( declaration ) ) {
			switch ( modifier ) {
				case PUBLIC, INTERNAL -> modifiers.add( Modifier.PUBLIC );
				case PROTECTED -> modifiers.add( Modifier.PROTECTED );
				case PRIVATE -> modifiers.add( Modifier.PRIVATE );
				case ABSTRACT -> modifiers.add( Modifier.ABSTRACT );
				case FINAL -> modifiers.add( Modifier.FINAL );
				case JAVA_STATIC -> modifiers.add( Modifier.STATIC );
				case JAVA_DEFAULT -> modifiers.add( Modifier.DEFAULT );
				case JAVA_TRANSIENT -> modifiers.add( Modifier.TRANSIENT );
				case JAVA_VOLATILE -> modifiers.add( Modifier.VOLATILE );
				case JAVA_SYNCHRONIZED -> modifiers.add( Modifier.SYNCHRONIZED );
				case JAVA_NATIVE -> modifiers.add( Modifier.NATIVE );
				case JAVA_STRICT -> modifiers.add( Modifier.STRICTFP );
				default -> {
				}
			}
		}
		return modifiers;
	}


	/**
	 * Whether the {@code allopen} compiler plugin makes this class open, as configured
	 * via {@value #ALL_OPEN_ANNOTATIONS_OPTION}. Like the plugin, this honours annotations
	 * used directly and annotations meta-annotated with a configured one.
	 */
	boolean isOpenedByCompilerPlugin(KSClassDeclaration declaration) {
		if ( allOpenAnnotations.isEmpty()
			|| declaration.getOrigin() != Origin.KOTLIN
			|| declaration.getClassKind() != ClassKind.CLASS ) {
			return false;
		}
		for ( var annotation : annotationsOf( declaration ) ) {
			if ( allOpenAnnotations.contains( annotationClassName( annotation ) ) ) {
				return true;
			}
			final var annotationClass = annotation.getAnnotationType().resolve().getDeclaration();
			for ( var meta : annotationsOf( annotationClass ) ) {
				if ( allOpenAnnotations.contains( annotationClassName( meta ) ) ) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The type of a parameter of a Kotlin function, with the wildcards the Kotlin compiler
	 * writes into the class file: {@code List<Book>} becomes {@code List<? extends Book>}
	 * unless {@code Book} is final.
	 */
	TypeMirror parameterType(KSTypeReference reference, @Nullable String descriptor) {
		final var javaType = javaType( resolver().getJavaWildcard( reference ).resolve(), descriptor, false );
		return withAllOpenWildcards( reference.resolve(), javaType );
	}

	private TypeMirror withAllOpenWildcards(KSType kotlinType, TypeMirror javaType) {
		if ( !( javaType instanceof KspDeclaredType declared )
			|| declared instanceof KspErrorType
			|| !( kotlinType.getDeclaration() instanceof KSClassDeclaration kotlinClass ) ) {
			return javaType;
		}
		final var javaArguments = declared.getTypeArguments();
		final var kotlinArguments = kotlinType.getArguments();
		final var typeParameters = kotlinClass.getTypeParameters();
		if ( javaArguments.isEmpty()
			|| javaArguments.size() != kotlinArguments.size()
			|| typeParameters.size() != kotlinArguments.size() ) {
			return javaType;
		}
		final var adjusted = new ArrayList<TypeMirror>();
		for ( int index = 0; index < javaArguments.size(); index++ ) {
			adjusted.add( withAllOpenWildcard(
					javaArguments.get( index ),
					kotlinArguments.get( index ),
					typeParameters.get( index ).getVariance() == Variance.COVARIANT
			) );
		}
		return declaredType( (TypeElement) declared.asElement(), adjusted );
	}

	private TypeMirror withAllOpenWildcard(TypeMirror javaArgument, KSTypeArgument kotlinArgument, boolean covariantParameter) {
		if ( kotlinArgument.getType() == null ) {
			return javaArgument;
		}
		final var kotlinArgumentType = kotlinArgument.getType().resolve();
		if ( javaArgument instanceof KspWildcardType wildcard ) {
			return wildcard.getExtendsBound() == null
					? wildcard
					: new KspWildcardType( withAllOpenWildcards( kotlinArgumentType, wildcard.getExtendsBound() ), null );
		}
		final var adjusted = withAllOpenWildcards( kotlinArgumentType, javaArgument );
		final boolean openedByPlugin = kotlinArgumentType.getDeclaration() instanceof KSClassDeclaration argumentClass
				&& isOpenedByCompilerPlugin( argumentClass );
		final boolean needsWildcard = covariantParameter
				&& kotlinArgument.getVariance() == Variance.INVARIANT
				&& openedByPlugin;
		return needsWildcard ? new KspWildcardType( adjusted, null ) : adjusted;
	}

	DeclaredType declaredType(TypeElement element, List<? extends TypeMirror> typeArguments) {
		return new KspDeclaredType( element, typeArguments );
	}

	TypeMirror objectType() {
		final var object = typeElement( JAVA_LANG_OBJECT );
		return object == null ? new KspErrorType( JAVA_LANG_OBJECT ) : declaredType( object, List.of() );
	}

	@Nullable TypeElement boxedTypeElement(TypeKind primitive) {
		final var boxName = BOXES.get( primitive );
		return boxName == null ? null : typeElement( boxName );
	}

	@Nullable TypeKind unboxedKind(String qualifiedName) {
		for ( var box : BOXES.entrySet() ) {
			if ( box.getValue().equals( qualifiedName ) ) {
				return box.getKey();
			}
		}
		return null;
	}

	/**
	 * Maps a Kotlin type to the Java type javac would see.
	 *
	 * @param descriptor the JVM descriptor of this exact position, when known: it decides
	 * between primitive and boxed types, and turns vararg element types into arrays
	 * @param typeArgument whether the type is a type argument, where Kotlin never uses primitives
	 */
	TypeMirror javaType(KSType type, @Nullable String descriptor, boolean typeArgument) {
		if ( type.isError() ) {
			return new KspErrorType( type.getDeclaration().getSimpleName().asString() );
		}
		if ( descriptor != null ) {
			final var primitiveKind = JvmDescriptors.primitiveKind( descriptor );
			if ( primitiveKind != null ) {
				return primitiveKind == TypeKind.VOID ? KspNoType.VOID : KspPrimitiveType.of( primitiveKind );
			}
			if ( JvmDescriptors.isArray( descriptor ) && !isKotlinArray( type ) ) {
				return new KspArrayType( javaType( type, JvmDescriptors.componentOf( descriptor ), false ) );
			}
		}
		final var declaration = type.getDeclaration();
		if ( declaration instanceof KSTypeAlias ) {
			return javaType( expandTypeAlias( type ), descriptor, typeArgument );
		}
		if ( declaration instanceof KSTypeParameter typeParameter ) {
			return typeVariable( typeParameter );
		}
		final var classDeclaration = (KSClassDeclaration) declaration;
		final var kotlinName = qualifiedNameOf( classDeclaration );
		final var primitiveKind = KOTLIN_PRIMITIVES.get( kotlinName );
		if ( primitiveKind != null && descriptor == null && !typeArgument && !type.isMarkedNullable() ) {
			return KspPrimitiveType.of( primitiveKind );
		}
		if ( KOTLIN_UNIT.equals( kotlinName ) && descriptor == null && !typeArgument ) {
			return KspNoType.VOID;
		}
		final var primitiveArrayKind = KOTLIN_PRIMITIVE_ARRAYS.get( kotlinName );
		if ( primitiveArrayKind != null ) {
			return new KspArrayType( KspPrimitiveType.of( primitiveArrayKind ) );
		}
		if ( KOTLIN_ARRAY.equals( kotlinName ) ) {
			return new KspArrayType( arrayComponent( type, descriptor ) );
		}
		final var element = typeElement( classDeclaration );
		if ( resolver().isJavaRawType( type ) ) {
			return declaredType( element, List.of() );
		}
		final var typeArguments = type.getArguments().stream().map( this::typeArgument ).toList();
		final boolean argumentsMatchParameters = typeArguments.size() == element.getTypeParameters().size();
		return declaredType( element, argumentsMatchParameters ? typeArguments : List.of() );
	}

	/**
	 * Replaces a type alias such as {@code kotlin.collections.ArrayList<Book>} by the type it
	 * stands for, here {@code java.util.ArrayList<Book>}, substituting the alias' type arguments.
	 */
	private KSType expandTypeAlias(KSType aliasType) {
		final var alias = (KSTypeAlias) aliasType.getDeclaration();
		final var substitution = new HashMap<String, KSTypeArgument>();
		final var aliasParameters = alias.getTypeParameters();
		final var aliasArguments = aliasType.getArguments();
		for ( int index = 0; index < Math.min( aliasParameters.size(), aliasArguments.size() ); index++ ) {
			substitution.put( aliasParameters.get( index ).getName().asString(), aliasArguments.get( index ) );
		}
		final var expanded = substituteTypeParameters( alias.getType().resolve(), substitution );
		return aliasType.isMarkedNullable() ? expanded.makeNullable() : expanded;
	}

	private KSType substituteTypeParameters(KSType type, Map<String, KSTypeArgument> substitution) {
		if ( substitution.isEmpty() || type.getArguments().isEmpty() ) {
			return type;
		}
		final var arguments = new ArrayList<KSTypeArgument>();
		for ( var argument : type.getArguments() ) {
			arguments.add( substituteTypeParameters( argument, substitution ) );
		}
		return type.replace( arguments );
	}

	private KSTypeArgument substituteTypeParameters(KSTypeArgument argument, Map<String, KSTypeArgument> substitution) {
		if ( argument.getType() == null ) {
			return argument;
		}
		final var argumentType = argument.getType().resolve();
		if ( argumentType.getDeclaration() instanceof KSTypeParameter parameter ) {
			final var replacement = substitution.get( parameter.getName().asString() );
			if ( replacement != null ) {
				return argument.getVariance() == Variance.INVARIANT || replacement.getType() == null
						? replacement
						: resolver().getTypeArgument( replacement.getType(), argument.getVariance() );
			}
			return argument;
		}
		final var substituted = substituteTypeParameters( argumentType, substitution );
		return resolver().getTypeArgument( resolver().createKSTypeReferenceFromKSType( substituted ), argument.getVariance() );
	}

	private static boolean isKotlinArray(KSType type) {
		final var name = qualifiedNameOf( type.getDeclaration() );
		return KOTLIN_ARRAY.equals( name ) || KOTLIN_PRIMITIVE_ARRAYS.containsKey( name );
	}

	private TypeMirror arrayComponent(KSType arrayType, @Nullable String descriptor) {
		final var componentArgument = arrayType.getArguments().isEmpty() ? null : arrayType.getArguments().get( 0 );
		if ( componentArgument == null || componentArgument.getType() == null ) {
			return objectType();
		}
		final var componentDescriptor = descriptor != null && JvmDescriptors.isArray( descriptor )
				? JvmDescriptors.componentOf( descriptor )
				: null;
		return javaType( componentArgument.getType().resolve(), componentDescriptor, componentDescriptor == null );
	}

	private TypeMirror typeArgument(KSTypeArgument argument) {
		final var reference = argument.getType();
		return switch ( argument.getVariance() ) {
			case STAR -> new KspWildcardType( null, null );
			case COVARIANT -> {
				final var bound = javaType( reference.resolve(), null, true );
				yield isJavaLangObject( bound ) ? new KspWildcardType( null, null ) : new KspWildcardType( bound, null );
			}
			case CONTRAVARIANT -> new KspWildcardType( null, javaType( reference.resolve(), null, true ) );
			default -> javaType( reference.resolve(), null, true );
		};
	}

	private static boolean isJavaLangObject(TypeMirror type) {
		return type instanceof KspDeclaredType declaredType && JAVA_LANG_OBJECT.equals( declaredType.qualifiedName() );
	}

	private TypeMirror typeVariable(KSTypeParameter typeParameter) {
		final var name = typeParameter.getName().asString();
		final var parent = typeParameter.getParentDeclaration();
		if ( parent instanceof KSClassDeclaration owner ) {
			for ( var candidate : typeElement( owner ).getTypeParameters() ) {
				if ( candidate.getSimpleName().contentEquals( name ) ) {
					return candidate.asType();
				}
			}
		}
		else if ( parent instanceof KSFunctionDeclaration function ) {
			final var executable = executablesByFunction.get( function );
			final var candidate = executable == null ? null : executable.typeParameterNamed( name );
			if ( candidate != null ) {
				return candidate.asType();
			}
		}
		final Element genericElement = parent instanceof KSClassDeclaration owner ? typeElement( owner ) : new UnresolvedTypeElement( name );
		return new KspTypeParameterElement( this, genericElement, typeParameter ).asType();
	}


	List<AnnotationMirror> annotationMirrors(KSAnnotated annotated) {
		return annotationMirrors( annotationsOf( annotated ) );
	}

	List<AnnotationMirror> annotationMirrors(List<KSAnnotation> annotations) {
		return annotations.stream().map( this::annotationMirror ).toList();
	}

	boolean hasAnnotation(KSAnnotated annotated, String qualifiedName) {
		for ( var annotation : annotationsOf( annotated ) ) {
			if ( qualifiedName.equals( annotationClassName( annotation ) ) ) {
				return true;
			}
		}
		return false;
	}

	private static String annotationClassName(KSAnnotation annotation) {
		return qualifiedNameOf( annotation.getAnnotationType().resolve().getDeclaration() );
	}

	AnnotationMirror annotationMirror(KSAnnotation annotation) {
		final var annotationType = (DeclaredType) javaType( annotation.getAnnotationType().resolve(), null, true );
		return new KspAnnotationMirror( annotationType, () -> annotationValues( annotation, annotationType ) );
	}

	private KspAnnotationMirror.Values annotationValues(KSAnnotation annotation, DeclaredType annotationType) {
		final var explicit = new LinkedHashMap<ExecutableElement, AnnotationValue>();
		final var withDefaults = new LinkedHashMap<ExecutableElement, AnnotationValue>();
		for ( var argument : annotation.getArguments() ) {
			final var member = annotationMember( annotationType, argument.getName() == null ? "value" : argument.getName().asString() );
			final var value = annotationValue( argument.getValue() );
			withDefaults.put( member, value );
			if ( argument.getOrigin() != Origin.SYNTHETIC ) {
				explicit.put( member, value );
			}
		}
		return new KspAnnotationMirror.Values( Collections.unmodifiableMap( explicit ), Collections.unmodifiableMap( withDefaults ) );
	}

	private ExecutableElement annotationMember(DeclaredType annotationType, String name) {
		final var annotationElement = (TypeElement) annotationType.asElement();
		for ( var member : annotationElement.getEnclosedElements() ) {
			if ( member instanceof ExecutableElement method && method.getSimpleName().contentEquals( name ) ) {
				return method;
			}
		}
		return new KspExecutableElement( this, annotationElement, new KspExecutableElement.Spec(
				ElementKind.METHOD, name, EnumSet.of( Modifier.PUBLIC, Modifier.ABSTRACT ),
				() -> KspNoType.NONE, List::of, List.of(), List::of, false, false, null
		) );
	}

	private AnnotationValue annotationValue(@Nullable Object value) {
		if ( value instanceof KSType type ) {
			return new KspAnnotationValue( classLiteralOrEnumConstant( type ) );
		}
		else if ( value instanceof KSClassDeclaration declaration && declaration.getClassKind() == ClassKind.ENUM_ENTRY ) {
			return new KspAnnotationValue( enumConstantReference( declaration ) );
		}
		else if ( value instanceof KSAnnotation nested ) {
			return new KspAnnotationValue( annotationMirror( nested ) );
		}
		else if ( value instanceof List<?> list ) {
			final var elements = new ArrayList<AnnotationValue>();
			for ( var item : list ) {
				elements.add( annotationValue( item ) );
			}
			return new KspAnnotationValue( List.copyOf( elements ) );
		}
		else {
			return new KspAnnotationValue( value == null ? "" : value );
		}
	}

	private Object classLiteralOrEnumConstant(KSType type) {
		if ( type.getDeclaration() instanceof KSClassDeclaration declaration
			&& declaration.getClassKind() == ClassKind.ENUM_ENTRY ) {
			return enumConstantReference( declaration );
		}
		return javaType( type, null, false );
	}

	/**
	 * Kotlin's rule for annotations without use-site target on a property: a Java annotation
	 * lands on the backing field when it may be applied to fields. Annotations that may be
	 * applied to Kotlin properties go there instead, which is invisible to Java.
	 */
	List<AnnotationMirror> fieldAnnotations(KSPropertyDeclaration property) {
		final var selected = new ArrayList<KSAnnotation>();
		for ( var annotation : annotationsOf( property ) ) {
			final var target = annotation.getUseSiteTarget();
			final boolean implicitlyOnField = ( target == null || target == AnnotationUseSiteTarget.ALL )
					&& isApplicableTo( annotation, FIELD_TARGET )
					&& !isApplicableTo( annotation, PROPERTY_TARGET );
			if ( target == AnnotationUseSiteTarget.FIELD || implicitlyOnField ) {
				selected.add( annotation );
			}
		}
		final var backingField = property.getBackingField();
		if ( backingField != null ) {
			addAbsent( selected, annotationsOf( backingField ) );
		}
		return annotationMirrors( selected );
	}

	List<AnnotationMirror> getterAnnotations(KSPropertyDeclaration property) {
		final var selected = new ArrayList<KSAnnotation>( withUseSiteTarget( property, AnnotationUseSiteTarget.GET ) );
		if ( property.getGetter() != null ) {
			addAbsent( selected, annotationsOf( property.getGetter() ) );
		}
		return annotationMirrors( selected );
	}

	List<AnnotationMirror> setterAnnotations(KSPropertyDeclaration property) {
		final var selected = new ArrayList<KSAnnotation>( withUseSiteTarget( property, AnnotationUseSiteTarget.SET ) );
		if ( property.getSetter() != null ) {
			addAbsent( selected, annotationsOf( property.getSetter() ) );
		}
		return annotationMirrors( selected );
	}

	List<AnnotationMirror> setterParameterAnnotations(KSPropertyDeclaration property) {
		final var selected = new ArrayList<KSAnnotation>( withUseSiteTarget( property, AnnotationUseSiteTarget.SETPARAM ) );
		if ( property.getSetter() != null ) {
			addAbsent( selected, annotationsOf( property.getSetter().getParameter() ) );
		}
		return annotationMirrors( selected );
	}

	List<AnnotationMirror> parameterAnnotations(KSValueParameter parameter) {
		final var selected = new ArrayList<KSAnnotation>();
		for ( var annotation : annotationsOf( parameter ) ) {
			final var target = annotation.getUseSiteTarget();
			if ( target == null || target == AnnotationUseSiteTarget.PARAM || target == AnnotationUseSiteTarget.ALL ) {
				selected.add( annotation );
			}
		}
		return annotationMirrors( selected );
	}

	private static List<KSAnnotation> withUseSiteTarget(KSPropertyDeclaration property, AnnotationUseSiteTarget target) {
		return annotationsOf( property ).stream()
				.filter( annotation -> annotation.getUseSiteTarget() == target )
				.toList();
	}

	private static void addAbsent(List<KSAnnotation> selected, List<KSAnnotation> candidates) {
		for ( var candidate : candidates ) {
			if ( selected.stream().noneMatch( present -> present == candidate ) ) {
				selected.add( candidate );
			}
		}
	}

	private boolean isApplicableTo(KSAnnotation annotation, String target) {
		final var declaration = annotation.getAnnotationType().resolve().getDeclaration();
		for ( var meta : annotationsOf( declaration ) ) {
			final var metaName = annotationClassName( meta );
			if ( JAVA_TARGET.equals( metaName ) || KOTLIN_TARGET.equals( metaName ) ) {
				return targetNames( meta ).contains( target );
			}
		}
		final boolean javaAnnotation = declaration.getOrigin() == Origin.JAVA || declaration.getOrigin() == Origin.JAVA_LIB;
		return javaAnnotation ? !PROPERTY_TARGET.equals( target ) : true;
	}

	private static List<String> targetNames(KSAnnotation targetAnnotation) {
		final var names = new ArrayList<String>();
		for ( var argument : targetAnnotation.getArguments() ) {
			collectTargetNames( argument.getValue(), names );
		}
		return names;
	}

	private static void collectTargetNames(@Nullable Object value, List<String> names) {
		if ( value instanceof List<?> list ) {
			list.forEach( item -> collectTargetNames( item, names ) );
		}
		else if ( value instanceof KSClassDeclaration entry ) {
			names.add( entry.getSimpleName().asString() );
		}
		else if ( value instanceof KSType type ) {
			names.add( type.getDeclaration().getSimpleName().asString() );
		}
		else if ( value != null ) {
			final var text = value.toString();
			names.add( text.substring( text.lastIndexOf( '.' ) + 1 ) );
		}
	}

	/**
	 * The {@code org.jetbrains.annotations} nullness annotation the Kotlin compiler adds to
	 * reference types in the class file, so that kapt and KSP present the same view.
	 */
	@Nullable AnnotationMirror nullabilityAnnotation(KSType kotlinType, TypeMirror javaType) {
		if ( javaType.getKind().isPrimitive() || javaType.getKind() == TypeKind.VOID ) {
			return null;
		}
		final var annotationName = kotlinType.isMarkedNullable() ? JETBRAINS_NULLABLE : JETBRAINS_NOT_NULL;
		final var annotationElement = typeElement( annotationName );
		return annotationElement == null
				? null
				: new KspAnnotationMirror( declaredType( annotationElement, List.of() ), () -> KspAnnotationMirror.Values.NONE );
	}
}
