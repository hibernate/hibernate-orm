package org.hibernate.boot.mapping.internal.sources;

import org.hibernate.usertype.CompositeUserType;
import org.hibernate.usertype.internal.ZonedDateTimeZoneIdCompositeUserType;
import org.hibernate.boot.models.annotations.internal.ColumnJpaAnnotation;

import org.hibernate.boot.mapping.internal.categorize.DuplicateAttributeValidator;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.hibernate.MappingException;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.CompositeType;
import org.hibernate.mapping.MappingHelper;
import org.hibernate.annotations.ColumnTransformers;
import org.hibernate.annotations.TargetEmbeddable;
import org.hibernate.annotations.TimeZoneColumn;
import org.hibernate.boot.model.source.spi.AttributePath;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.categorize.StandardPersistentAttributeMemberResolver;
import org.hibernate.boot.mapping.internal.model.AggregateMappingIntent;
import org.hibernate.boot.models.JpaAnnotations;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.TypeDetails;
import org.hibernate.models.spi.TypeVariableScope;
import org.hibernate.usertype.internal.AbstractTimeZoneStorageCompositeUserType;
import org.hibernate.usertype.internal.OffsetTimeCompositeUserType;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Transient;

import static org.hibernate.boot.model.internal.TimeZoneStorageHelper.useColumnForTimeZoneStorage;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;

/// Source-model facts for an [org.hibernate.mapping.Component].
///
/// Components are path-sensitive: column overrides, association overrides, and converter
/// overrides are declared on the owning member but apply to nested members by path.  This
/// source object keeps the root member, component type, role, and path-aware override
/// collector together so [org.hibernate.boot.mapping.internal.binders.ComponentBinder] does
///  not need separate resolver lambdas for every kind of source.
///
/// This is another local prototype of information that may belong directly on
/// `org.hibernate.mapping.Component` upstream.  A component mapping is not just "a Java
/// class with properties".  It has a source role that changes how annotations are read
/// and how paths are interpreted.  An embedded attribute, an embedded identifier, a
/// nested component, and an embeddable collection element can all use the same Java
/// embeddable class while requiring different source context.
///
/// The most important source fact here is the path base.  Overrides such as
/// `@AttributeOverride(name = "location.city", ...)`,
/// `@AssociationOverride(name = "country", ...)`, and
/// `@Convert(attributeName = "location.city", ...)` are declared on the component's
/// owning member, not on the nested member where the mapping is ultimately created.
/// Without a component source, binders end up passing several parallel resolver lambdas
/// for column overrides, converter overrides, and association overrides.  Those lambdas
/// are really just different views of the same source object.
///
/// The [#sourceMember()] and [#componentType()] answer different questions:
///
/// - [#sourceMember()] is where path-based annotations and intent were declared
/// - [#componentType()] is the embeddable class whose members are being bound
///
/// They are usually related, but not interchangeable.  An embedded identifier source may
/// not have a source member in this prototype, while a collection element source uses the
/// plural collection member as its source even though the component type is the
/// collection element type.
///
/// In an upstream mapping-model version, a component mapping might directly retain:
///
/// - the source [MemberDetails], when one exists
/// - the component [ClassDetails]
/// - the component role/kind
/// - a path-aware override/conversion model
/// - enough path state to answer override lookups without binder-specific lambdas
///
/// That would make nested embeddables and collection-element embeddables much easier to
/// bind uniformly.
///
/// @author Steve Ebersole
/// @since 9.0
public record ComponentSource(
		/// The role this component plays relative to its source.
		Kind kind,

		/// The member that declared this component mapping, if there is one.
		///
		/// For embedded attributes and embeddable collection elements, this is the member on
		/// which path-based overrides are declared.  For an embedded identifier built from
		/// already categorized identifier metadata, this prototype may only have the
		/// component type.
		MemberDetails sourceMember,

		/// The component class exposed by the boot mapping value.
		ClassDetails componentType,

		/// The class whose members are walked while binding this component.
		ClassDetails memberSourceType,

		/// Type-variable resolution scope for members of [#memberSourceType()].
		///
		/// This is the scope in which generic member types should be interpreted for this
		/// particular component use.  It may differ from the raw component class when an
		/// embeddable or mapped-superclass member is inherited through a parameterized
		/// type, for example when `Embeddable<T>#value` is consumed as `String`.  Member
		/// discovery and nested component binding use this scope so association targets,
		/// implicit embedded members, and nested embeddable types are resolved from the
		/// applied component usage rather than from erased reflection types.
		TypeVariableScope typeVariableScope,

		/// Path-keyed mapping adjustments scoped to [#sourceMember()].
		///
		/// This is `null` for source shapes that do not currently expose path-based
		/// adjustment annotations through a member.
		PathAdjustmentCollector pathAdjustments,

		/// The default access type inherited from the owning managed type.
		AccessType defaultAccessType,

		/// Dot-separated attribute path prefix for this component source.
		String pathPrefix,

		/// Dot-separated owner-relative path prefix for implicit naming.
		String namingPathPrefix) {

	/// Source-level component role.
	public enum Kind {
		/// A normal embedded/component-valued attribute.
		EMBEDDED_ATTRIBUTE,

		/// A component identifier value.
		EMBEDDED_IDENTIFIER,

		/// An embeddable value used as an element-collection element.
		COLLECTION_ELEMENT,

		/// An embeddable value used as a map key.
		MAP_KEY
	}

	public AggregateMappingIntent aggregateMappingIntent() {
		return AggregateMappingIntent.from( this );
	}

	public boolean isNested() {
		return !pathPrefix.isEmpty();
	}

	/// Creates a source for a normal embedded attribute.
	///
	/// The owning member supplies both the component type and the path-based override
	/// annotations.
	public static ComponentSource embeddedAttribute(MemberDetails member, BindingContext bindingContext) {
		final ClassDetails componentType = resolveEmbeddableType( member, bindingContext, false );
		final ClassDetails memberSourceType = resolveMemberSourceType( componentType, bindingContext );
		return new ComponentSource(
				Kind.EMBEDDED_ATTRIBUTE,
				member,
				componentType,
				memberSourceType,
				embeddedAttributeTypeVariableScope( member ),
				new PathAdjustmentCollector( member, bindingContext ),
				fallbackAccessType( member ),
				"",
				member.resolveAttributeName() + "."
		);
	}

	/// Creates a source for a normal embedded attribute, including owner-type
	/// path adjustments such as `@AttributeOverride(name = "home.city", ...)`.
	public static ComponentSource embeddedAttribute(
			MemberDetails member,
			ClassDetails ownerType,
			ClassDetails hierarchyRootType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		return embeddedAttribute(
				member,
				embeddedAttributeTypeVariableScope( member, ownerType ),
				ownerType,
				hierarchyRootType,
				defaultAccessType,
				bindingContext
		);
	}

	public static ComponentSource embeddedAttribute(
			MemberDetails member,
			TypeDetails embeddedType,
			ClassDetails ownerType,
			ClassDetails hierarchyRootType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		final TargetEmbeddable targetEmbeddable = resolveTargetEmbeddable( member, false );
		final ClassDetails componentType = targetEmbeddable == null
				? embeddedType.determineRawClass()
				: bindingContext.getClassDetailsRegistry()
						.resolveClassDetails( targetEmbeddable.value().getName() );
		final TypeDetails typeVariableScope = targetEmbeddable == null
				? embeddedType
				: TypeDetails.classType( componentType );
		final ClassDetails memberSourceType = resolveMemberSourceType( componentType, bindingContext );
		return new ComponentSource(
				Kind.EMBEDDED_ATTRIBUTE,
				member,
				componentType,
				memberSourceType,
				typeVariableScope,
				new PathAdjustmentCollector( member, ownerType, hierarchyRootType, bindingContext ),
				collectionAccessType( member, defaultAccessType ),
				"",
				member.resolveAttributeName() + "."
		);
	}

	/// Creates a component source for a plural basic aggregate attribute.
	///
	/// The source member remains the plural attribute so column and path-based
	/// adjustments are read from the attribute, while the component type is the
	/// aggregate element embeddable.
	public static ComponentSource pluralAggregateAttribute(
			MemberDetails member,
			ClassDetails ownerType,
			ClassDetails hierarchyRootType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		final TypeDetails elementType = member.getElementType();
		return new ComponentSource(
				Kind.EMBEDDED_ATTRIBUTE,
				member,
				elementType.determineRawClass(),
				elementType.determineRawClass(),
				elementType,
				new PathAdjustmentCollector( member, ownerType, hierarchyRootType, bindingContext ),
				defaultAccessType,
				"",
				member.resolveAttributeName() + "."
		);
	}

	/// Creates a component source for a composite-user-type-backed basic value.
	///
	/// The boot component keeps the domain member's Java type, while binding
	/// walks the synthetic embeddable exposed by the composite user type.
	public static ComponentSource syntheticEmbeddedAttribute(
			MemberDetails member,
			ClassDetails memberSourceType,
			ClassDetails ownerType,
			ClassDetails hierarchyRootType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		return new ComponentSource(
				Kind.EMBEDDED_ATTRIBUTE,
				member,
				member.getType().determineRawClass(),
				memberSourceType,
				memberSourceType,
				new PathAdjustmentCollector( member, ownerType, hierarchyRootType, bindingContext ),
				defaultAccessType,
				"",
				member.resolveAttributeName() + "."
		);
	}

	/// Creates a source for an embedded identifier component.
	///
	/// This currently only carries the component type.  If upstream stores source-model
	/// facts directly on mapping objects, identifier component sources should likely retain
	/// the identifier member or key-mapping metadata as well.
	public static ComponentSource embeddedIdentifier(ClassDetails componentType, AccessType defaultAccessType) {
		return new ComponentSource( Kind.EMBEDDED_IDENTIFIER, null, componentType, componentType, componentType, null,
				defaultAccessType, "", "" );
	}

	public static ComponentSource embeddedIdentifier(
			MemberDetails member,
			ClassDetails componentType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		return embeddedIdentifier( member, componentType, member.getType(), defaultAccessType, bindingContext );
	}

	public static ComponentSource embeddedIdentifier(
			MemberDetails member,
			ClassDetails componentType,
			TypeVariableScope typeVariableScope,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		return new ComponentSource(
				Kind.EMBEDDED_IDENTIFIER,
				member,
				componentType,
				componentType,
				typeVariableScope,
				new PathAdjustmentCollector( member, bindingContext ),
				defaultAccessType,
				"",
				member.resolveAttributeName() + "."
		);
	}

	/// Creates a source for an embeddable collection element.
	///
	/// The source member is the plural collection member, while the component type is the
	/// collection element type.
	public static ComponentSource collectionElement(
			MemberDetails member,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		return collectionElement( member, defaultAccessType, member.resolveAttributeName(), bindingContext );
	}

	public static ComponentSource collectionElement(
			MemberDetails member,
			AccessType defaultAccessType,
			String namingPathPrefix,
			BindingContext bindingContext) {
		return collectionElement(
				member,
				elementCollectionElementType( member, bindingContext ),
				defaultAccessType,
				namingPathPrefix,
				bindingContext
		);
	}

	public static ComponentSource collectionElement(
			MemberDetails member,
			TypeDetails elementType,
			AccessType defaultAccessType,
			String namingPathPrefix,
			BindingContext bindingContext) {
		final ClassDetails componentType = elementType.determineRawClass();
		final ClassDetails memberSourceType = resolveMemberSourceType( componentType, bindingContext );
		return new ComponentSource(
				Kind.COLLECTION_ELEMENT,
				member,
				componentType,
				memberSourceType,
				elementType,
				new PathAdjustmentCollector( member, bindingContext ),
				collectionAccessType( member, defaultAccessType ),
				"",
				namingPathPrefix + "."
		);
	}

	/// Creates a component source for a composite-user-type-backed collection element.
	///
	/// The boot component keeps the collection element's domain Java type, while binding
	/// walks the synthetic embeddable exposed by the composite user type.
	public static ComponentSource syntheticCollectionElement(
			MemberDetails member,
			ClassDetails memberSourceType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		final TypeDetails elementType = elementCollectionElementType( member, bindingContext );
		return new ComponentSource(
				Kind.COLLECTION_ELEMENT,
				member,
				elementType.determineRawClass(),
				memberSourceType,
				memberSourceType,
				new PathAdjustmentCollector( member, bindingContext ),
				collectionAccessType( member, defaultAccessType ),
				"",
				member.resolveAttributeName() + "."
		);
	}

	private static TypeDetails elementCollectionElementType(MemberDetails member, BindingContext bindingContext) {
		final ElementCollection elementCollection = member.getDirectAnnotationUsage( ElementCollection.class );
		if ( elementCollection != null && elementCollection.targetClass() != void.class ) {
			return TypeDetails.classType(
					bindingContext.getClassDetailsRegistry()
							.resolveClassDetails( elementCollection.targetClass().getName() )
			);
		}
		return member.getElementType();
	}

	/// Creates a source for an embeddable map key.
	public static ComponentSource mapKey(
			MemberDetails member,
			ClassDetails componentType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		return mapKey( member, TypeDetails.classType( componentType ), defaultAccessType, bindingContext );
	}

	public static ComponentSource mapKey(
			MemberDetails member,
			TypeDetails mapKeyType,
			AccessType defaultAccessType,
			BindingContext bindingContext) {
		final ClassDetails componentType = mapKeyType.determineRawClass();
		return new ComponentSource(
				Kind.MAP_KEY,
				member,
				componentType,
				componentType,
				mapKeyType,
				new PathAdjustmentCollector( member, bindingContext ),
				collectionAccessType( member, defaultAccessType ),
				"",
				member.resolveAttributeName() + ".key."
		);
	}

	public List<ComponentMember> members() {
		final Map<String, ComponentMember> members = new LinkedHashMap<>();
		collectMembers( memberSourceType, members );
		if ( members.isEmpty() && kind == Kind.EMBEDDED_IDENTIFIER ) {
			collectPlainIdentifierClassMembers( memberSourceType, members );
		}
		return new ArrayList<>( members.values() );
	}

	public List<ComponentMember> subclassMembers(BindingContext bindingContext) {
		final List<ComponentMember> members = new ArrayList<>();
		final Map<String, MemberDetails> declared = new HashMap<>();
		for ( ComponentMember member : members() ) {
			declared.put( member.attributeName(), member.member() );
		}
		bindingContext.getCategorizedDomainModel().forEachEmbeddable( (name, embeddableType) -> {
			final ClassDetails embeddableClass = embeddableType.getClassDetails();
			if ( isSubtypeOf( embeddableClass, memberSourceType ) ) {
				collectLocalMembers( embeddableClass, embeddableClass, members, declared );
			}
		} );
		return members;
	}

	public ComponentSource nested(ComponentMember member, BindingContext bindingContext) {
		final ClassDetails nestedComponentType = resolveEmbeddableType( member, bindingContext );
		return new ComponentSource(
				kind,
				member.member(),
				nestedComponentType,
				nestedComponentType,
				member.member().resolveRelativeType( typeVariableScope ),
				new PathAdjustmentCollector( pathAdjustments, member.member(), bindingContext ),
				defaultAccessType,
				member.path() + ".",
				member.fullPath() + "."
		);
	}

	public ComponentSource nested(
			MemberDetails member,
			TypeDetails memberType,
			String path,
			String fullPath,
			BindingContext bindingContext) {
		return nested( member, memberType, path, fullPath, bindingContext, null );
	}

	public ComponentSource nested(
			MemberDetails member,
			TypeDetails memberType,
			String path,
			String fullPath,
			BindingContext bindingContext,
			Class<? extends CompositeUserType<?>> syntheticType
	) {
		final ClassDetails nestedComponentType;
		if ( syntheticType == null ) {
			nestedComponentType = resolveEmbeddableType( member, memberType, bindingContext );
		}
		else {
			final var userType = MappingHelper.createCompositeUserType(
					syntheticType,
					bindingContext.getManagedBeanRegistry(),
					bindingContext.getBuildingPlan().isAllowExtensionsInCdi()
			);
			nestedComponentType = bindingContext.getClassDetailsRegistry().resolveClassDetails( userType.embeddable().getName() );
		}
		return new ComponentSource(
				kind,
				member,
				syntheticType != null || member.hasDirectAnnotationUsage( CompositeType.class )
						? memberType.determineRawClass() : nestedComponentType,
				nestedComponentType,
				AggregateMappingIntent.isAggregateArray( member, memberType )
						? member.getElementType() : member.resolveRelativeType( typeVariableScope ),
				new PathAdjustmentCollector( pathAdjustments, member, bindingContext ),
				defaultAccessType,
				path + ".",
				fullPath + "."
		);
	}

	private static ClassDetails resolveEmbeddableType(ComponentMember member, BindingContext bindingContext) {
		return resolveEmbeddableType( member.member(), member.type(), bindingContext );
	}

	private static ClassDetails resolveEmbeddableType(
			MemberDetails member,
			TypeDetails memberType,
			BindingContext bindingContext) {
		final CompositeType compositeType = member.getDirectAnnotationUsage( CompositeType.class );
		if ( compositeType != null ) {
			final var userType = MappingHelper.createCompositeUserType( compositeType.value(),
					bindingContext.getManagedBeanRegistry(), bindingContext.getBuildingPlan().isAllowExtensionsInCdi() );
			return bindingContext.getClassDetailsRegistry().resolveClassDetails( userType.embeddable().getName() );
		}
		final TargetEmbeddable targetEmbeddable = resolveTargetEmbeddable( member, false );
		if ( targetEmbeddable != null ) {
			return bindingContext.getClassDetailsRegistry()
					.resolveClassDetails( targetEmbeddable.value().getName() );
		}
		return AggregateMappingIntent.isAggregateArray( member, memberType )
				? member.getElementType().determineRawClass() : memberType.determineRawClass();
	}

	public record ComponentMember(
			MemberDetails member,
			TypeDetails type,
			AttributePath relativePath,
			String path,
			AttributePath namingPath,
			String fullPath,
			ClassDetails declaringType,
			AccessType accessType) {
		public String attributeName() {
			return member.resolveAttributeName();
		}
	}

	private void collectMembers(ClassDetails componentClass, Map<String, ComponentMember> members) {
		final ClassDetails superClass = componentClass.getSuperClass();
		if ( isPersistentComponentSuperType( superClass ) ) {
			collectMembers( superClass, members );
		}

		final List<MemberDetails> localMembers = resolveLocalMembers( componentClass );
		for ( MemberDetails localMember : localMembers ) {
			addMember( localMember, typeVariableScope, componentClass, members );
		}
	}

	private void collectLocalMembers(
			ClassDetails componentClass,
			TypeVariableScope localTypeVariableScope,
			List<ComponentMember> members,
			Map<String, MemberDetails> declared) {
		for ( MemberDetails localMember : resolveLocalMembers( componentClass ) ) {
			final String attributeName = localMember.resolveAttributeName();
			// every subtype is stored in the one embedded value, so an
			// attribute name may be declared just once across all of them
			final MemberDetails existing = declared.putIfAbsent( attributeName, localMember );
			if ( existing != null ) {
				if ( !DuplicateAttributeValidator.overrides( localMember, existing ) ) {
					throw DuplicateAttributeValidator.duplicate(
							"Embeddable '" + memberSourceType.getName() + "'",
							attributeName,
							existing,
							localMember
					);
				}
				// the same attribute, whose mapping is inherited
				DuplicateAttributeValidator.checkOverridingAccessor( localMember, existing );
				continue;
			}
			final String path = pathPrefix + attributeName;
			final String fullPath = namingPathPrefix + attributeName;
			members.add( new ComponentMember(
					localMember,
					localMember.resolveRelativeType( localTypeVariableScope ),
					AttributePath.parse( path ),
						path,
						AttributePath.parse( fullPath ),
						fullPath,
						componentClass,
						determineAccessType( componentClass )
				) );
		}
	}

	private List<MemberDetails> resolveLocalMembers(ClassDetails componentClass) {
		return StandardPersistentAttributeMemberResolver.INSTANCE.resolveAttributesMembers(
				componentClass,
				determineAccessType( componentClass ),
				(memberDetails) -> {
				},
				null
		);
	}

	private static boolean isSubtypeOf(ClassDetails subtype, ClassDetails supertype) {
		for ( ClassDetails candidate = subtype.getSuperClass(); candidate != null; candidate = candidate.getSuperClass() ) {
			if ( candidate.getName().equals( supertype.getName() ) ) {
				return true;
			}
		}
		return false;
	}

	private void addMember(
			MemberDetails localMember,
			TypeVariableScope localTypeVariableScope,
			ClassDetails declaringType,
			Map<String, ComponentMember> members) {
		final String attributeName = localMember.resolveAttributeName();
		final ComponentMember inherited = members.get( attributeName );
		if ( inherited != null ) {
			if ( !DuplicateAttributeValidator.overrides( localMember, inherited.member() ) ) {
				throw DuplicateAttributeValidator.duplicate(
						"Embeddable '" + memberSourceType.getName() + "'",
						attributeName,
						inherited.member(),
						localMember
				);
			}
			// the same attribute, whose mapping is inherited
			DuplicateAttributeValidator.checkOverridingAccessor( localMember, inherited.member() );
			return;
		}
		final TypeDetails memberType = localMember.resolveRelativeType( localTypeVariableScope );
		final String path = pathPrefix + attributeName;
		final String fullPath = namingPathPrefix + attributeName;
		members.put( attributeName, new ComponentMember(
				localMember,
				memberType,
				AttributePath.parse( path ),
					path,
					AttributePath.parse( fullPath ),
					fullPath,
					declaringType,
					determineAccessType( declaringType )
			) );
	}

	private void collectPlainIdentifierClassMembers(ClassDetails componentClass, Map<String, ComponentMember> members) {
		for ( MemberDetails field : componentClass.getFields() ) {
			final String attributeName = field.resolveAttributeName();
			if ( attributeName == null || !field.isPersistable() || field.hasDirectAnnotationUsage(
					Transient.class ) ) {
				continue;
			}
			final TypeDetails fieldType = field.resolveRelativeType( typeVariableScope );
			final String path = pathPrefix + attributeName;
			final String fullPath = namingPathPrefix + attributeName;
			members.put( attributeName, new ComponentMember(
					field,
					fieldType,
					AttributePath.parse( path ),
						path,
						AttributePath.parse( fullPath ),
						fullPath,
						componentClass,
						determineAccessType( componentClass )
				) );
		}
	}

	private AccessType determineAccessType(ClassDetails componentClass) {
		final Access access = componentClass.getDirectAnnotationUsage( Access.class );
		return access == null ? defaultAccessType : access.value();
	}

	/// An embeddable inherits persistent state only from its managed supertypes:
	/// state of a superclass which is neither a mapped superclass nor an
	/// embeddable is not persistent. A class which is not itself an embeddable,
	/// such as an id class, is not a managed type, and its whole class hierarchy
	/// contributes.
	private boolean isPersistentComponentSuperType(ClassDetails superClass) {
		if ( superClass == null
				|| superClass == ClassDetails.OBJECT_CLASS_DETAILS
				|| superClass.getName().equals( Record.class.getName() ) ) {
			return false;
		}
		return !memberSourceType.hasDirectAnnotationUsage( Embeddable.class )
			|| superClass.hasDirectAnnotationUsage( MappedSuperclass.class )
			|| superClass.hasDirectAnnotationUsage( Embeddable.class );
	}

	private static AccessType fallbackAccessType(MemberDetails member) {
		final Access access = member.getDeclaringType().getDirectAnnotationUsage( Access.class );
		return access == null ? AccessType.FIELD : access.value();
	}

	private static AccessType collectionAccessType(MemberDetails member, AccessType defaultAccessType) {
		final Access access = member.getDeclaringType().getDirectAnnotationUsage( Access.class );
		return access == null ? defaultAccessType : access.value();
	}


	public static ClassDetails resolveEmbeddableType(
			MemberDetails member,
			BindingContext bindingContext,
			boolean collectionElement) {
		final TargetEmbeddable targetEmbeddable = resolveTargetEmbeddable( member, collectionElement );
		if ( targetEmbeddable != null ) {
			return bindingContext.getClassDetailsRegistry()
					.resolveClassDetails( targetEmbeddable.value().getName() );
		}

		return collectionElement
				? member.getElementType().determineRawClass()
				: embeddedAttributeTypeVariableScope( member ).determineRawClass();
	}

	private static ClassDetails resolveEmbeddableType(
			MemberDetails member,
			ClassDetails ownerType,
			BindingContext bindingContext) {
		final TargetEmbeddable targetEmbeddable = resolveTargetEmbeddable( member, false );
		if ( targetEmbeddable != null ) {
			return bindingContext.getClassDetailsRegistry()
					.resolveClassDetails( targetEmbeddable.value().getName() );
		}

		return embeddedAttributeTypeVariableScope( member, ownerType ).determineRawClass();
	}

	private static TypeDetails embeddedAttributeTypeVariableScope(MemberDetails member) {
		return AggregateMappingIntent.isAggregateArray( member, member.getType() ) ? member.getElementType() : member.getType();
	}

	private static TypeDetails embeddedAttributeTypeVariableScope(MemberDetails member, TypeVariableScope ownerType) {
		return embeddedAttributeTypeVariableScope( member ).determineRelativeType( ownerType );
	}

	private static ClassDetails resolveMemberSourceType(ClassDetails componentType, BindingContext bindingContext) {
		if ( !componentType.isInterface() ) {
			return componentType;
		}

		final Class<?> componentJavaType = componentType.toJavaClass();
		final ClassDetails[] match = new ClassDetails[1];
		final boolean[] multipleMatches = new boolean[1];
		bindingContext.getClassDetailsRegistry().forEachClassDetails( candidate -> {
			if ( candidate != componentType
					&& candidate.isRealClass()
					&& componentJavaType.isAssignableFrom( candidate.toJavaClass() ) ) {
				if ( match[0] == null ) {
					match[0] = candidate;
				}
				else {
					multipleMatches[0] = true;
				}
			}
		} );
		return !multipleMatches[0] && match[0] != null ? match[0] : componentType;
	}

	private static TargetEmbeddable resolveTargetEmbeddable(MemberDetails member, boolean collectionElement) {
		final TargetEmbeddable memberAnnotation = member.getDirectAnnotationUsage( TargetEmbeddable.class );
		if ( memberAnnotation != null ) {
			final boolean allowed = member.hasDirectAnnotationUsage( Embedded.class )
									|| member.hasDirectAnnotationUsage( ElementCollection.class );
			if ( !allowed ) {
				throw new MappingException( String.format(
						Locale.ROOT,
						"@TargetEmbeddable can only be specified on properties marked with @Embedded or @ElementCollection [%s#%s]",
						member.getDeclaringType().getName(),
						member.getName()
				) );
			}
			return memberAnnotation;
		}

		if ( collectionElement ) {
			return null;
		}

		final ClassDetails memberType = member.getType().determineRawClass();
		return memberType.isJdkClass() ? null : memberType.getDirectAnnotationUsage( TargetEmbeddable.class );
	}

	/// Resolves the column source for a component member path.
	///
	/// Path-based `@AttributeOverride` wins over the member's direct `@Column`.  Keeping
	/// this behavior on the source object makes it clear that override resolution is a
	/// source-model concern, not a physical-column concern.
	public ColumnSource columnSource(String path, MemberDetails member, MetadataBuildingContext buildingContext) {
		final var override = locateAttributeOverride( path );
		if ( override != null ) {
			return ColumnSource.from( override.column() );
		}
		final var timeZoneStorageColumn = timeZoneStorageColumnSource( path, buildingContext );
		if ( timeZoneStorageColumn != null ) {
			return timeZoneStorageColumn;
		}

		final Column column = member.getDirectAnnotationUsage( Column.class );
		return ColumnSource.from( column );
	}

	private ColumnSource timeZoneStorageColumnSource(String path, MetadataBuildingContext buildingContext) {
		if ( sourceMember == null || !useColumnForTimeZoneStorage( sourceMember, buildingContext ) ) {
			return null;
		}
		final var localPath = path.startsWith( pathPrefix ) ? path.substring( pathPrefix.length() ) : path;
		return switch ( localPath ) {
			case AbstractTimeZoneStorageCompositeUserType.INSTANT_NAME,
					OffsetTimeCompositeUserType.LOCAL_TIME_NAME ->
					ColumnSource.from( createTemporalColumn( sourceMember, buildingContext ) );
			case AbstractTimeZoneStorageCompositeUserType.ZONE_OFFSET_NAME,
					ZonedDateTimeZoneIdCompositeUserType.ZONE_ID_NAME ->
					ColumnSource.from( createTimeZoneColumn(
							sourceMember,
							createTemporalColumn( sourceMember, buildingContext ),
							buildingContext
					) );
			default -> null;
		};
	}

	/// Whether a companion annotation or override is present, even with an empty name.
	public boolean timeZoneColumnDeclared() {
		return sourceMember.hasDirectAnnotationUsage( TimeZoneColumn.class )
				|| locateAttributeOverride( AbstractTimeZoneStorageCompositeUserType.ZONE_OFFSET_NAME ) != null
				|| locateAttributeOverride( ZonedDateTimeZoneIdCompositeUserType.ZONE_ID_NAME ) != null;
	}

	/// Owner-relative path of the temporal attribute, excluding synthetic members.
	public String timeZoneStorageBasePath() {
		if ( isNotEmpty( namingPathPrefix ) ) {
			return namingPathPrefix.endsWith( "." )
					? namingPathPrefix.substring( 0, namingPathPrefix.length() - 1 )
					: namingPathPrefix;
		}
		return sourceMember.resolveAttributeName();
	}

	private static Column createTimeZoneColumn(
			MemberDetails member,
			Column column,
			MetadataBuildingContext buildingContext) {
		final var timeZoneColumn = member.getDirectAnnotationUsage( TimeZoneColumn.class );
		final var created = JpaAnnotations.COLUMN.createUsage( buildingContext.getModelsContext()
		);
		// A missing name stays missing until the role-specific naming decision.
		created.name( timeZoneColumn == null ? "" : timeZoneColumn.name() );
		created.nullable( column.nullable() );
		if ( timeZoneColumn == null ) {
			created.table( column.table() );
			created.insertable( column.insertable() );
			created.updatable( column.updatable() );
			created.columnDefinition( column.columnDefinition() );
			created.options( column.options() );
			created.comment( column.comment() );
		}
		else {
			created.table( timeZoneColumn.table() );
			created.insertable( timeZoneColumn.insertable() );
			created.updatable( timeZoneColumn.updatable() );
			created.columnDefinition( timeZoneColumn.columnDefinition() );
			created.options( timeZoneColumn.options() );
			created.comment( timeZoneColumn.comment() );
		}
		return created;
	}

	private static Column createTemporalColumn(
			MemberDetails member,
			MetadataBuildingContext buildingContext) {
		final var column = member.getDirectAnnotationUsage( Column.class );
		if ( column != null ) {
			return new ColumnJpaAnnotation( column, buildingContext.getModelsContext() );
		}

		final var created = JpaAnnotations.COLUMN.createUsage( buildingContext.getModelsContext()
		);
		created.secondPrecision( -1 );
		return created;
	}

	public ColumnTransformer columnTransformer(String path, MemberDetails member, BindingContext bindingContext) {
		final var modelsContext = bindingContext.getModelsContext();
		final ColumnTransformer directTransformer = member.getAnnotationUsage( ColumnTransformer.class, modelsContext );
		if ( directTransformer != null ) {
			return directTransformer;
		}
		final var override = locateAttributeOverride( path );
		if ( override == null || sourceMember == null ) {
			return null;
		}
		final String columnName = override.column() == null ? null : override.column().name();
		final ColumnTransformer sourceTransformer = sourceMember.getAnnotationUsage( ColumnTransformer.class, modelsContext );
		if ( sourceTransformer != null && columnTransformerMatches( sourceTransformer, columnName ) ) {
			return sourceTransformer;
		}
		final ColumnTransformers sourceTransformers = sourceMember.getAnnotationUsage( ColumnTransformers.class, modelsContext );
		if ( sourceTransformers != null ) {
			for ( ColumnTransformer transformer : sourceTransformers.value() ) {
				if ( columnTransformerMatches( transformer, columnName ) ) {
					return transformer;
				}
			}
		}
		for ( ColumnTransformer transformer : sourceMember.getRepeatedAnnotationUsages(
				ColumnTransformer.class,
				modelsContext
		) ) {
			if ( columnTransformerMatches( transformer, columnName ) ) {
				return transformer;
			}
		}
		return null;
	}

	private boolean columnTransformerMatches(ColumnTransformer transformer, String columnName) {
		return StringHelper.isEmpty( transformer.forColumn() )
				? StringHelper.isEmpty( columnName )
				: transformer.forColumn().equals( columnName );
	}

	/// Resolve the column declaration for this aggregate value, including an
	/// enclosing override of the component attribute itself.
	public ColumnSource aggregateColumnSource() {
		final String path = isNested()
				? pathPrefix.substring( 0, pathPrefix.length() - 1 )
				: "";
		final var override = locateAttributeOverride( path );
		if ( override != null ) {
			return ColumnSource.from( override.column() );
		}
		return kind == Kind.MAP_KEY && !isNested()
				? ColumnSource.from( sourceMember.getDirectAnnotationUsage( jakarta.persistence.MapKeyColumn.class ) )
				: ColumnSource.from( sourceMember.getDirectAnnotationUsage( Column.class ) );
	}

	public ColumnSource discriminatorColumnSource() {
		final var override = locateAttributeOverride( "{discriminator}" );
		return override == null ? null : ColumnSource.from( override.column() );
	}

	/// Resolves the converter source for a component member path.
	///
	/// Path-based `@Convert(attributeName = ...)` wins over a direct converter declared on
	/// the nested member.  Direct converters with non-empty `attributeName` are ignored
	/// here because they are not direct conversions for the nested basic member.
	public Convert conversion(String path, MemberDetails member) {
		final Convert override = locateConversion( path );
		if ( override != null ) {
			return override;
		}

		final Convert directConversion = member.getDirectAnnotationUsage( Convert.class );
		return directConversion != null && StringHelper.isEmpty( directConversion.attributeName() )
				? directConversion
				: null;
	}

	/// Resolves an association override for a component member path.
	public AssociationOverride associationOverride(String path) {
		return locateAssociationOverride( path );
	}

	private jakarta.persistence.AttributeOverride locateAttributeOverride(String path) {
		if ( pathAdjustments == null ) {
			return null;
		}
		for ( String candidate : adjustmentPathCandidates( path ) ) {
			final var override = pathAdjustments.locateAttributeOverride( candidate );
			if ( override != null ) {
				return override;
			}
		}
		return null;
	}

	private AssociationOverride locateAssociationOverride(String path) {
		if ( pathAdjustments == null ) {
			return null;
		}
		for ( String candidate : adjustmentPathCandidates( path ) ) {
			final var override = pathAdjustments.locateAssociationOverride( candidate );
			if ( override != null ) {
				return override;
			}
		}
		return null;
	}

	private Convert locateConversion(String path) {
		if ( pathAdjustments == null ) {
			return null;
		}
		for ( String candidate : adjustmentPathCandidates( path ) ) {
			final var conversion = pathAdjustments.locateConversion( candidate );
			if ( conversion != null ) {
				return conversion;
			}
		}
		return null;
	}

	private List<String> adjustmentPathCandidates(String path) {
		final java.util.ArrayList<String> candidates = new java.util.ArrayList<>();
		candidates.add( path );
		if ( !pathPrefix.isEmpty() && path.startsWith( pathPrefix ) ) {
			candidates.add( path.substring( pathPrefix.length() ) );
		}
		switch ( kind ) {
			case MAP_KEY -> candidates.add( "key." + path );
			case COLLECTION_ELEMENT -> {
				candidates.add( "element." + path );
				candidates.add( "value." + path );
			}
			default -> {
			}
		}
		return candidates;
	}
}
