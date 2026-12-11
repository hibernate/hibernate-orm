package org.hibernate.boot.mapping.internal.categorize;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Embeddable;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Access;
import jakarta.persistence.AccessType;

import org.hibernate.AnnotationException;
import org.hibernate.boot.mapping.spi.EmbeddableTypeMetadata;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.TypeVariableScope;

/// Standard [EmbeddableTypeMetadataImpl] implementation.
///
/// @since 9.0
/// @author Steve Ebersole
public final class EmbeddableTypeMetadataImpl implements EmbeddableTypeMetadata {
	private final ClassDetails classDetails;
	private final AccessType explicitAccessType;

	public EmbeddableTypeMetadataImpl(ClassDetails classDetails) {
		this.classDetails = classDetails;
		final Access access = classDetails.getDirectAnnotationUsage( Access.class );
		this.explicitAccessType = access == null ? null : access.value();
	}

	@Override
	public ClassDetails getClassDetails() {
		return classDetails;
	}

	@Override
	public AccessType getExplicitAccessType() {
		return explicitAccessType;
	}

	public EmbeddableUsageMetadataImpl resolveUsage(
			MemberDetails sourceMember,
			TypeVariableScope typeVariableScope,
			AccessType inheritedAccessType,
			CategorizationContext context) {
		return resolveUsage(
				sourceMember,
				typeVariableScope,
				inheritedAccessType,
				context,
				new LinkedHashSet<>()
		);
	}

	EmbeddableUsageMetadataImpl resolveUsage(
			MemberDetails sourceMember,
			TypeVariableScope typeVariableScope,
			AccessType inheritedAccessType,
			CategorizationContext context,
			Set<String> resolutionPath) {
		final String typeName = classDetails.getName();
		if ( !resolutionPath.add( typeName ) ) {
			throw new AnnotationException(
					"Recursive embeddable mapping detected involving '" + typeName
							+ "' in path " + resolutionPath
							+ " and inheritance hierarchy " + inheritancePath()
							+ " at '" + sourceMember.getDeclaringType().getName()
							+ "#" + sourceMember.resolveAttributeName() + "'"
			);
		}

		try {
			final AccessType accessType =
					explicitAccessType == null ? inheritedAccessType : explicitAccessType;
			final Map<String, PersistentMember> members = new LinkedHashMap<>();
			collectPersistentMembers( classDetails, classDetails, accessType, context, members );
			final List<AttributeMetadataImplementor> attributes = new ArrayList<>( members.size() );
			for ( PersistentMember persistentMember : members.values() ) {
				final MemberDetails member = persistentMember.member();
				attributes.add(
						AttributeMetadataResolver.resolve(
								member,
								member.resolveRelativeType( typeVariableScope ),
								persistentMember.accessType(),
								context,
								resolutionPath
						)
				);
			}
			return new EmbeddableUsageMetadataImpl(
					this,
					sourceMember,
					typeVariableScope,
					accessType,
					attributes
			);
		}
		finally {
			resolutionPath.remove( typeName );
		}
	}

	private String inheritancePath() {
		final List<String> path = new ArrayList<>();
		for ( ClassDetails type = classDetails;
				type != null && type != ClassDetails.OBJECT_CLASS_DETAILS;
				type = type.getSuperClass() ) {
			path.add( type.getName() );
		}
		return path.toString();
	}

	private static void collectPersistentMembers(
			ClassDetails embeddableType,
			ClassDetails currentType,
			AccessType inheritedAccessType,
			CategorizationContext context,
			Map<String, PersistentMember> members) {
		final ClassDetails superClass = currentType.getSuperClass();
		if ( isManagedSuperType( superClass ) ) {
			collectPersistentMembers( embeddableType, superClass, inheritedAccessType, context, members );
		}

		final Access access = currentType.getDirectAnnotationUsage( Access.class );
		final AccessType accessType = access == null ? inheritedAccessType : access.value();
		for ( MemberDetails member : context.getPersistentAttributeMemberResolver()
				.resolveAttributesMembers( currentType, accessType, ignored -> {
				}, context ) ) {
			final String attributeName = member.resolveAttributeName();
			final PersistentMember inherited = members.get( attributeName );
			if ( inherited == null ) {
				members.put( attributeName, new PersistentMember( member, accessType ) );
			}
			else if ( DuplicateAttributeValidator.overrides( member, inherited.member() ) ) {
				// the same attribute, whose mapping is inherited
				DuplicateAttributeValidator.checkOverridingAccessor( member, inherited.member() );
			}
			else {
				throw DuplicateAttributeValidator.duplicate(
						"Embeddable '" + embeddableType.getName() + "'",
						attributeName,
						inherited.member(),
						member
				);
			}
		}
	}

	/// An embeddable inherits persistent state only from its managed supertypes.
	/// The walk stops at the first superclass which is neither a mapped
	/// superclass nor an embeddable: state of such a class is not persistent.
	static boolean isManagedSuperType(ClassDetails superClass) {
		return superClass != null
			&& superClass != ClassDetails.OBJECT_CLASS_DETAILS
			&& ( superClass.hasDirectAnnotationUsage( MappedSuperclass.class )
					|| superClass.hasDirectAnnotationUsage( Embeddable.class ) );
	}

	private record PersistentMember(MemberDetails member, AccessType accessType) {
	}
}
