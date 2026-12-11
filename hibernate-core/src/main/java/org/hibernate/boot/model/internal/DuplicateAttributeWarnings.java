package org.hibernate.boot.model.internal;

import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;

import java.util.Map;

import static org.hibernate.boot.model.internal.InheritanceState.getSuperclassInheritanceState;
import static org.hibernate.internal.log.DeprecationLogger.DEPRECATION_LOGGER;
import static org.hibernate.internal.util.StringHelper.qualifier;
import static org.hibernate.models.spi.MemberDetails.Visibility.PACKAGE;
import static org.hibernate.models.spi.MemberDetails.Visibility.PRIVATE;

/// Warns about mappings where two classes of one inheritance hierarchy each
/// declare a persistent attribute with the same name.
///
/// Such mappings are tolerated here - all but one of the declarations is silently
/// ignored - but Jakarta Persistence 4.0 disallows them and Hibernate 9.0 rejects
/// them.
///
/// A property accessor which overrides the accessor of a persistent property
/// declared by a supertype is the same attribute, not a duplicate, and is never
/// reported.
///
/// @author Steve Ebersole
final class DuplicateAttributeWarnings {
	private DuplicateAttributeWarnings() {
	}

	/// Called when `ignored` is skipped while collecting the members of a managed
	/// type because `retained`, which has the same attribute name, was collected
	/// earlier.
	static void duplicateCollected(MemberDetails retained, MemberDetails ignored) {
		if ( isDuplicate( retained, ignored ) ) {
			DEPRECATION_LOGGER.duplicatePersistentAttribute(
					retained.resolveAttributeName(),
					render( retained ),
					render( ignored )
			);
		}
	}

	/// Called when `ignored`, a member of an entity subclass, is skipped because
	/// an entity superclass already defines a property with the same name.
	static void duplicateOfSuperEntityAttribute(
			MemberDetails ignored,
			Map<ClassDetails, InheritanceState> inheritanceStatePerClass) {
		if ( inheritanceStatePerClass != null ) {
			final String attributeName = ignored.resolveAttributeName();
			var state = getSuperclassInheritanceState( ignored.getDeclaringType(), inheritanceStatePerClass );
			while ( state != null ) {
				if ( !state.isEmbeddableSuperclass() ) {
					for ( var element : state.getElementsToProcess().getElements() ) {
						if ( element.getPropertyName().equals( attributeName ) ) {
							duplicateCollected( element.getAttributeMember(), ignored );
							return;
						}
					}
				}
				state = getSuperclassInheritanceState( state.getClassDetails(), inheritanceStatePerClass );
			}
		}
	}

	private static boolean isDuplicate(MemberDetails first, MemberDetails second) {
		final var firstDeclarer = first.getDeclaringType();
		final var secondDeclarer = second.getDeclaringType();
		if ( firstDeclarer == null || secondDeclarer == null
				|| firstDeclarer.getName().equals( secondDeclarer.getName() ) ) {
			// not something which arises from inheritance
			return false;
		}
		else if ( isSubclass( firstDeclarer, secondDeclarer ) ) {
			return !overrides( first, second );
		}
		else if ( isSubclass( secondDeclarer, firstDeclarer ) ) {
			return !overrides( second, first );
		}
		else {
			// declared by unrelated classes, for example
			// by two subclasses of an embeddable class
			return true;
		}
	}

	/// Does `subMember` override `superMember` in the sense of the Java language?
	/// Only methods can be overridden. A field hides, but never overrides, a
	/// field of a superclass.
	private static boolean overrides(MemberDetails subMember, MemberDetails superMember) {
		if ( subMember.isField() || superMember.isField()
				|| subMember.isStatic() || superMember.isStatic()
				|| !subMember.getName().equals( superMember.getName() ) ) {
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

	private static boolean isSubclass(ClassDetails candidate, ClassDetails superclass) {
		final String superclassName = superclass.getName();
		var current = candidate.getSuperClass();
		while ( current != null ) {
			if ( current.getName().equals( superclassName ) ) {
				return true;
			}
			current = current.getSuperClass();
		}
		return false;
	}

	private static String render(MemberDetails member) {
		return ( member.isField() ? "field '" : "property accessor '" )
				+ member.getDeclaringType().getName() + "." + member.getName() + "'";
	}
}
