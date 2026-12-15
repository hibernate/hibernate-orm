package org.hibernate.boot.mapping.internal.categorize;

import jakarta.persistence.Transient;
import org.hibernate.AnnotationException;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.MethodDetails;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;

import static org.hibernate.internal.util.StringHelper.qualifier;
import static org.hibernate.models.spi.MemberDetails.Visibility.PACKAGE;
import static org.hibernate.models.spi.MemberDetails.Visibility.PRIVATE;

/// Enforces that a managed type neither declares nor inherits two persistent
/// attributes with the same name.
///
/// Two persistent members with the same attribute name are one attribute only
/// when both are property accessors and the accessor of the subtype overrides
/// the accessor of the supertype. Every other combination is two attributes,
/// which is rejected.
///
/// An accessor overriding an already persistent property inherits the mapping
/// of that property, and so may not carry mapping annotations of its own.
///
/// @since 9.0
/// @author Steve Ebersole
public final class DuplicateAttributeValidator {
	private static final String JPA_PACKAGE = "jakarta.persistence";
	private static final String HIBERNATE_PACKAGE = "org.hibernate.annotations";

	private DuplicateAttributeValidator() {
	}

	/// Validates the attributes declared by an entity or mapped superclass
	/// against those of its supertypes.
	///
	/// @param type The type being categorized. Its supertypes are complete.
	/// @param declaredAttributes The attributes resolved from the class itself.
	///
	/// @return The declared attributes, less any which merely override a
	/// 		persistent property of a supertype.
	static List<AttributeMetadataImplementor> validate(
			AbstractIdentifiableTypeMetadata type,
			List<AttributeMetadataImplementor> declaredAttributes) {
		if ( type.getSuperType() == null ) {
			return declaredAttributes;
		}

		final List<AttributeMetadataImplementor> result = new ArrayList<>( declaredAttributes.size() );
		for ( var attribute : declaredAttributes ) {
			final var inherited = findInherited( type, attribute.getName() );
			if ( inherited == null ) {
				result.add( attribute );
			}
			else if ( overrides( attribute.getMember(), inherited.getMember() ) ) {
				// the same attribute - its mapping comes from the supertype
				checkOverridingAccessor( attribute.getMember(), inherited.getMember() );
			}
			else {
				throw duplicate( describe( type ), attribute.getName(), inherited.getMember(), attribute.getMember() );
			}
		}

		checkTransientOverrides( type );

		return result;
	}

	/// Does `subMember` override `superMember` in the sense of the Java language?
	/// Only methods can be overridden: a field hides, but never overrides, a
	/// field of a superclass.
	public static boolean overrides(MemberDetails subMember, MemberDetails superMember) {
		if ( subMember.isField() || superMember.isField()
				|| subMember.isStatic() || superMember.isStatic()
				|| !subMember.getName().equals( superMember.getName() ) ) {
			return false;
		}
		var ancestor = subMember.getDeclaringType().getSuperClass();
		while ( ancestor != null && !ancestor.getName().equals( superMember.getDeclaringType().getName() ) ) {
			ancestor = ancestor.getSuperClass();
		}
		if ( ancestor == null ) {
			return false;
		}
		final var superVisibility = superMember.getVisibility();
		if ( superVisibility == PRIVATE ) {
			return false;
		}
		else if ( superVisibility == PACKAGE ) {
			return qualifier( subMember.getDeclaringType().getName() )
					.equals( qualifier( superMember.getDeclaringType().getName() ) );
		}
		else {
			return true;
		}
	}

	/// Rejects mapping annotations on an accessor which overrides an already
	/// persistent property.
	public static void checkOverridingAccessor(MemberDetails overriding, MemberDetails overridden) {
		checkMappingAnnotations( overriding, overriding, overridden );
		final var setter = findSetter( overriding );
		if ( setter != null ) {
			checkMappingAnnotations( setter, overriding, overridden );
		}
	}

	public static AnnotationException duplicate(
			String typeDescription,
			String attributeName,
			MemberDetails first,
			MemberDetails second) {
		return new AnnotationException(
				typeDescription + " has more than one persistent attribute named '" + attributeName
						+ "': " + describe( first ) + " and " + describe( second )
						+ " (a managed type may not declare or inherit two persistent attributes with the same name)"
		);
	}

	public static String describe(MemberDetails member) {
		return ( member.isField() ? "field '" : "property accessor '" )
				+ member.getDeclaringType().getName() + "." + member.getName() + "'";
	}

	private static String describe(AbstractIdentifiableTypeMetadata type) {
		return ( CategorizationHelper.isEntity( type.getClassDetails() ) ? "Entity '" : "Mapped superclass '" )
				+ type.getClassDetails().getName() + "'";
	}

	private static AttributeMetadataImplementor findInherited(AbstractIdentifiableTypeMetadata type, String name) {
		for ( var superType = type.getSuperType(); superType != null; superType = superType.getSuperType() ) {
			final var attribute = superType.findAttribute( name );
			if ( attribute != null ) {
				return attribute;
			}
		}
		return null;
	}

	/// An accessor marked `@Transient` cannot erase a persistent property it overrides.
	private static void checkTransientOverrides(AbstractIdentifiableTypeMetadata type) {
		for ( var method : type.getClassDetails().getMethods() ) {
			if ( method.hasDirectAnnotationUsage( Transient.class ) && !method.isStatic() ) {
				final String attributeName = method.resolveAttributeName();
				if ( attributeName != null ) {
					final var inherited = findInherited( type, attributeName );
					if ( inherited != null && overrides( method, inherited.getMember() ) ) {
						throw overridingAccessorAnnotated( method, inherited.getMember(), Transient.class );
					}
				}
			}
		}
	}

	private static void checkMappingAnnotations(
			MemberDetails annotated,
			MemberDetails overriding,
			MemberDetails overridden) {
		for ( var annotation : annotated.getDirectAnnotationUsages() ) {
			if ( isMappingAnnotation( annotation.annotationType() ) ) {
				throw overridingAccessorAnnotated( annotated, overridden, annotation.annotationType() );
			}
		}
	}

	private static AnnotationException overridingAccessorAnnotated(
			MemberDetails annotated,
			MemberDetails overridden,
			Class<? extends Annotation> annotationType) {
		return new AnnotationException(
				"Property accessor '" + annotated.getDeclaringType().getName() + "." + annotated.getName()
						+ "' overrides persistent property '"
						+ overridden.getDeclaringType().getName() + "." + overridden.getName()
						+ "' and may not be annotated '@" + annotationType.getSimpleName()
						+ "' (the mapping of an overridden property is inherited)"
		);
	}

	private static boolean isMappingAnnotation(Class<? extends Annotation> annotationType) {
		if ( isInMappingPackage( annotationType ) ) {
			return true;
		}
		for ( var metaAnnotation : annotationType.getAnnotations() ) {
			if ( isInMappingPackage( metaAnnotation.annotationType() ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean isInMappingPackage(Class<? extends Annotation> annotationType) {
		final String packageName = annotationType.getPackageName();
		return JPA_PACKAGE.equals( packageName ) || HIBERNATE_PACKAGE.equals( packageName );
	}

	private static MethodDetails findSetter(MemberDetails getter) {
		final String attributeName = getter.resolveAttributeName();
		final ClassDetails declarer = getter.getDeclaringType();
		if ( attributeName != null && declarer != null ) {
			final String setterName = "set" + Character.toUpperCase( attributeName.charAt( 0 ) )
					+ attributeName.substring( 1 );
			for ( var method : declarer.getMethods() ) {
				if ( !method.isStatic()
						&& method.getName().equals( setterName )
						&& method.getArgumentTypes().size() == 1 ) {
					return method;
				}
			}
		}
		return null;
	}
}
