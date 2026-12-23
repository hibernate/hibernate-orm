package org.hibernate.mapping;

import org.hibernate.property.access.spi.PropertyAccessorService;

import org.hibernate.boot.mapping.spi.DeclarationRole;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementHelper;
import org.hibernate.cascade.spi.CascadeStyle;
import org.hibernate.cascade.spi.CascadeStyles;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.property.access.spi.Getter;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessStrategy;
import org.hibernate.property.access.spi.PropertyAccessStrategyResolver;
import org.hibernate.property.access.spi.Setter;
import org.hibernate.type.AnyType;
import org.hibernate.type.CollectionType;
import org.hibernate.type.ComponentType;
import org.hibernate.type.MappingContext;
import org.hibernate.type.Type;
import org.hibernate.type.WrapperArrayHandling;

import java.io.Serializable;
import java.util.EnumSet;
import java.util.Map;
import java.util.StringTokenizer;

import jakarta.persistence.CascadeType;

import static org.hibernate.boot.model.internal.BinderHelper.renderCascadeTypeList;
import static org.hibernate.cfg.MappingSettings.WRAPPER_ARRAY_HANDLING;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.property.access.spi.BuiltInPropertyAccessStrategies.BASIC;
import static org.hibernate.property.access.spi.BuiltInPropertyAccessStrategies.MAP;

/**
 * A mapping model object representing a property or field of an {@linkplain PersistentClass entity}
 * or {@linkplain Component embeddable class}.
 *
 * @author Gavin King
 */
public class Property implements Serializable, MetaAttributable, AppliedMappingPart {
	private MappingRole mappingRole;
	private DeclarationRole declarationRole;
	private String name;
	private Value value;
	private String cascade;
	private boolean mutable = true;
	private boolean updatable = true;
	private boolean insertable = true;
	private boolean selectable = true;
	private boolean optimisticLocked = true;
	private boolean temporalExcluded;
	private boolean auditedExcluded;
	private GeneratorDescriptor generatorCreator;
	private String propertyAccessorName;
	private transient PropertyAccessStrategy propertyAccessStrategy;
	private boolean lazy;
	private String lazyGroup;
	private boolean optional;
	private java.util.Map<String,MetaAttribute> metaAttributes;
	private PersistentClass persistentClass;
	private boolean naturalIdentifier;
	private boolean isGeneric;
	private boolean isGenericSpecialization;
	private boolean lob;
	private String returnedClassName;
	private MemberDetails memberDetails;

	public boolean isBackRef() {
		return false;
	}

	/**
	 * Does this property represent a synthetic property?  A synthetic property is one we create during
	 * metamodel binding to represent a collection of columns but which does not represent a property
	 * physically available on the entity.
	 *
	 * @return True if synthetic; false otherwise.
	 */
	public boolean isSynthetic() {
		return false;
	}

	public Type getType() throws MappingException {
		return value.getType();
	}

	public int getColumnSpan() {
		return value.getColumnSpan();
	}

	boolean hasColumns() {
		return value.hasColumns();
	}

	/**
	 * Delegates to {@link Value#getSelectables()}.
	 */
	public java.util.List<Selectable> getSelectables() {
		return value.getSelectables();
	}

	/**
	 * Delegates to {@link Value#getColumns()}.
	 *
	 * @throws org.hibernate.AssertionFailure if the mapping involves formulas
	 */
	public java.util.List<Column> getColumns() {
		return value.getColumns();
	}

	public String getName() {
		return name;
	}

	public boolean isComposite() {
		return value instanceof Component;
	}

	public Value getValue() {
		return value;
	}

	public MemberDetails getMemberDetails() {
		if ( memberDetails != null ) {
			return memberDetails;
		}
		return value instanceof SimpleValue simpleValue
				? simpleValue.getMemberDetails()
				: null;
	}

	public void setMemberDetails(MemberDetails memberDetails) {
		this.memberDetails = memberDetails;
	}

	public void resetInsertable(boolean insertable) {
		setInsertable( insertable );
		if ( !insertable ) {
			value.setNonInsertable();
		}
	}

	public void resetUpdateable(boolean updateable) {
		setUpdatable( updateable );
		if ( !updateable ) {
			value.setNonUpdatable();
		}
	}

	public void resetOptional(boolean optional) {
		setOptional( optional );
		for ( var selectable: getValue().getSelectables() ) {
			if ( selectable instanceof Column column ) {
				column.setNullable( optional );
			}
		}
	}

	public OnDeleteAction getOnDeleteAction() {
		return value instanceof ToOne toOne ? toOne.getOnDeleteAction() : null;
	}

	public CascadeStyle getCascadeStyle() throws MappingException {
		final Type type = value.getType();
		if ( type instanceof AnyType ) {
			return getCascadeStyle( cascade );
		}
		else if ( type instanceof ComponentType componentType ) {
			return getCompositeCascadeStyle( componentType, cascade );
		}
		else if ( type instanceof CollectionType ) {
			final var collection = (Collection) value;
			return getCollectionCascadeStyle( collection.getElement().getType(), cascade );
		}
		else {
			return getCascadeStyle( cascade );
		}
	}
//
//	private static CascadeStyle getCompositeCascadeStyle(CompositeType compositeType, String cascade) {
//		if ( compositeType instanceof AnyType ) {
//			return getCascadeStyle( cascade );
//		}
//		else {
//			return getCompositeCascadeStyle( (ComponentType) compositeType, cascade );
//		}
//	}

	private static CascadeStyle getCompositeCascadeStyle(ComponentType compositeType, String cascade) {
		final int length = compositeType.getSubtypes().length;
		for ( int i=0; i<length; i++ ) {
			if ( compositeType.getCascadeStyle(i) != CascadeStyles.NONE ) {
				return CascadeStyles.ALL;
			}
		}
		return getCascadeStyle( cascade );
	}

	private static CascadeStyle getCollectionCascadeStyle(Type elementType, String cascade) {
		if ( elementType instanceof AnyType ) {
			return getCascadeStyle( cascade );
		}
		else if ( elementType instanceof ComponentType componentType ) {
			return getCompositeCascadeStyle( componentType, cascade );
		}
		else {
			return getCascadeStyle( cascade );
		}
	}

	private static CascadeStyle getCascadeStyle(String cascade) {
		if ( cascade==null || cascade.equals("none") || isBlank(cascade) ) {
			return CascadeStyles.NONE;
		}
		else {
			final var tokens = new StringTokenizer(cascade, ", ");
			final int length = tokens.countTokens();
			if ( length == 1) {
				return CascadeStyles.getCascadeStyle( tokens.nextToken() );
			}
			else {
				final CascadeStyle[] styles = new CascadeStyle[length];
				int i = 0;
				while ( tokens.hasMoreTokens() ) {
					styles[i++] = CascadeStyles.getCascadeStyle( tokens.nextToken() );
				}
				return new CascadeStyles.MultipleCascadeStyle( styles );
			}
		}
	}

	public String getCascade() {
		return cascade;
	}

	public void setCascade(String cascade) {
		this.cascade = cascade;
	}

	public void setCascade(EnumSet<CascadeType> cascadeTypes) {
		cascade = cascadeTypes == null ? null : renderCascadeTypeList( cascadeTypes );
	}

	public void setCascade(EnumSet<CascadeType> cascadeTypes, boolean orphanRemoval) {
		cascade = cascadeTypes == null ? null : renderCascadeTypeList( cascadeTypes, orphanRemoval );
	}

	public void setName(String name) {
		this.name = name==null ? null : name.intern();
	}

	public void setValue(Value value) {
		this.value = value;
		if ( value instanceof AppliedMappingPart mappingPart
				&& mappingPart.getMappingRole() == null
				&& mappingRole != null ) {
			mappingPart.setMappingRole( mappingRole );
		}
	}

	@Override
	public MappingRole getMappingRole() {
		return mappingRole;
	}

	@Override
	public void setMappingRole(MappingRole mappingRole) {
		this.mappingRole = mappingRole;
		if ( value instanceof AppliedMappingPart mappingPart && mappingPart.getMappingRole() == null ) {
			mappingPart.setMappingRole( mappingRole );
		}
	}

	public DeclarationRole getDeclarationRole() {
		return declarationRole;
	}

	public void setDeclarationRole(DeclarationRole declarationRole) {
		this.declarationRole = declarationRole;
	}

	public boolean isUpdatable() {
		return updatable && value.hasAnyUpdatableColumns();
	}

	public boolean isInsertable() {
		// if the property mapping consists of all formulas,
		// make it non-insertable
		return insertable && value.hasAnyInsertableColumns();
	}

	@Internal
	public GeneratorDescriptor getValueGeneratorCreator() {
		return generatorCreator;
	}

	@Internal
	public void setValueGeneratorCreator(GeneratorDescriptor generator) {
		this.generatorCreator = generator;
	}

	public void setUpdatable(boolean updatable) {
		this.updatable = updatable;
	}

	public void setInsertable(boolean insertable) {
		this.insertable = insertable;
	}

	public String getPropertyAccessorName() {
		return propertyAccessorName;
	}

	public void setPropertyAccessorName(String string) {
		propertyAccessorName = string;
	}

	public PropertyAccessStrategy getPropertyAccessStrategy() {
		return propertyAccessStrategy;
	}

	public void setPropertyAccessStrategy(PropertyAccessStrategy propertyAccessStrategy) {
		this.propertyAccessStrategy = propertyAccessStrategy;
	}

	public boolean isBasicPropertyAccessor() {
		return propertyAccessorName == null
			|| BASIC.getExternalName().equals( propertyAccessorName );
	}

	public Map<String, MetaAttribute> getMetaAttributes() {
		return metaAttributes;
	}

	public MetaAttribute getMetaAttribute(String attributeName) {
		return metaAttributes==null ? null : metaAttributes.get(attributeName);
	}

	public void setMetaAttributes(Map<String, MetaAttribute> metas) {
		this.metaAttributes = metas;
	}

	public boolean isValid(MappingContext mappingContext) throws MappingException {
		final Value value = getValue();
		if ( value instanceof BasicValue basicValue && isDisallowedWrapperArray( basicValue, mappingContext ) ) {
			throw new MappingException(
					"""
					The property %s.%s uses a wrapper type Byte[]/Character[] which indicates an issue in your domain model. \
					These types have been treated like byte[]/char[] until Hibernate 6.2 which meant that null elements were \
					not allowed, but on JDBC were processed like VARBINARY or VARCHAR. If you don't use nulls in your arrays, \
					change the type of the property to byte[]/char[]. To allow explicit uses of the types Byte[]/Character[], \
					allowing null elements, but with a different serialization format than before Hibernate 6.2, configure \
					the setting '%s' to the value '%s'. To revert to the legacy treatment of these types, configure the value to '%s'. \
					For more information on this matter, consult the migration guide of Hibernate 6.2 and the Javadoc of the \
					field 'org.hibernate.cfg.AvailableSettings.WRAPPER_ARRAY_HANDLING'.\
					"""
							.formatted( persistentClass.getEntityName(), name, WRAPPER_ARRAY_HANDLING,
									WrapperArrayHandling.ALLOW, WrapperArrayHandling.LEGACY )
			);
		}
		return value.isValid( mappingContext );
	}

	private boolean isDisallowedWrapperArray(BasicValue basicValue, MappingContext mappingContext) {
		return mappingContext instanceof MetadataImplementor metadata
			&& metadata.getMappingResolutionOptions().getWrapperArrayHandling() == WrapperArrayHandling.DISALLOW
			&& !basicValue.isLob()
			&& !basicValue.hasExplicitJavaType()
			&& isWrapperByteOrCharacterArray( basicValue );
	}

	private boolean isWrapperByteOrCharacterArray(BasicValue basicValue) {
		final var javaTypeClass = basicValue.requireResolution().getDomainJavaType().getJavaTypeClass();
		return javaTypeClass == Byte[].class || javaTypeClass == Character[].class;
	}

	public String toString() {
		return getClass().getSimpleName() + '(' + name + ')';
	}

	public void setLazy(boolean lazy) {
		this.lazy=lazy;
	}

	/**
	 * Is this property lazy in the "bytecode" sense?
	 * <p>
	 * Lazy here means whether we initialize this field of the entity
	 * instance in its "base fetch group". It affects whether we list
	 * this property's columns in the SQL select for the owning entity
	 * when we load its "base fetch group". The actual value that is set
	 * varies based on the nature (basic, or whatever) of the property.
	 *
	 * @apiNote This method reports whether the property is considered
	 * part of the base fetch group based solely on the information in
	 * the mapping but {@link EnhancementHelper#includeInBaseFetchGroup}
	 * is also accounts for other details.
	 */
	public boolean isLazy() {
		// For a many-to-one, this is always false. Whether the
		// association is EAGER, PROXY or NO-PROXY we always want
		// to select the foreign key
		return !(value instanceof ToOne) && lazy;
	}

	public String getLazyGroup() {
		return lazyGroup;
	}

	public void setLazyGroup(String lazyGroup) {
		this.lazyGroup = lazyGroup;
	}

	public boolean isOptimisticLocked() {
		return optimisticLocked;
	}

	public void setOptimisticLocked(boolean optimisticLocked) {
		this.optimisticLocked = optimisticLocked;
	}

	public boolean isOptional() {
		return optional;
	}

	public void setOptional(boolean optional) {
		this.optional = optional;
	}

	public PersistentClass getPersistentClass() {
		return persistentClass;
	}

	public void setPersistentClass(PersistentClass persistentClass) {
		this.persistentClass = persistentClass;
	}

	public boolean isSelectable() {
		return selectable;
	}

	public void setSelectable(boolean selectable) {
		this.selectable = selectable;
	}

	private PropertyAccess buildPropertyAccess(Class<?> clazz, PropertyAccessStrategyResolver propertyAccessStrategyResolver, PropertyAccessorService propertyAccessorService) {
		return getPropertyAccessStrategy( clazz, propertyAccessStrategyResolver ).buildPropertyAccess( propertyAccessorService, clazz, name, true );
	}

	// todo : remove
	@Internal
	public Getter getGetter(
			Class<?> clazz,
			PropertyAccessStrategyResolver propertyAccessStrategyResolver,
			PropertyAccessorService propertyAccessorService) throws MappingException {
		return buildPropertyAccess( clazz, propertyAccessStrategyResolver, propertyAccessorService ).getGetter();
	}

	// todo : remove
	@Internal
	public Setter getSetter(
			Class<?> clazz,
			PropertyAccessStrategyResolver propertyAccessStrategyResolver,
			PropertyAccessorService propertyAccessorService) throws MappingException {
		return buildPropertyAccess( clazz, propertyAccessStrategyResolver, propertyAccessorService ).getSetter();
	}

	// todo : remove
	@Internal
	public PropertyAccessStrategy getPropertyAccessStrategy(
			Class<?> clazz,
			PropertyAccessStrategyResolver propertyAccessStrategyResolver) throws MappingException {
		final var propertyAccessStrategy = getPropertyAccessStrategy();
		if ( propertyAccessStrategy != null ) {
			return propertyAccessStrategy;
		}
		else {
			return propertyAccessStrategyResolver.resolvePropertyAccessStrategy(
					clazz,
					propertyAccessorName( clazz ),
					isMapEntity( clazz )
							? RepresentationMode.MAP
							: RepresentationMode.POJO
			);
		}
	}

	private String propertyAccessorName(Class<?> clazz) {
		final String accessorName = getPropertyAccessorName();
		if ( accessorName == null ) {
			return isMapEntity( clazz )
					? MAP.getExternalName()
					: BASIC.getExternalName();
		}
		else {
			return accessorName;
		}
	}

	private static boolean isMapEntity(Class<?> clazz) {
		return clazz == null || Map.class.equals( clazz );
	}

	public boolean isNaturalIdentifier() {
		return naturalIdentifier;
	}

	public void setNaturalIdentifier(boolean naturalIdentifier) {
		this.naturalIdentifier = naturalIdentifier;
	}

	/**
	 * Whether this property represents the generic declaration-side view of an
	 * attribute.
	 * <p>
	 * A generic property is the compatibility {@code Property} used for the
	 * declaring mapped type when the source member type still contains unresolved
	 * type variables.  For example, for {@code @MappedSuperclass class Base<T>}
	 * declaring {@code T value}, the declaration-side property for {@code value}
	 * is generic.
	 * <p>
	 * This is different from {@link #isGenericSpecialization()}, which marks a
	 * copied property representing a concrete use of such a declaration.
	 */
	public boolean isGeneric() {
		return isGeneric;
	}

	public void setGeneric(boolean generic) {
		this.isGeneric = generic;
	}

	/**
	 * Whether this property represents a concrete specialization of a generic
	 * declaration-side property.
	 * <p>
	 * A generic-specialization property is usually a copied compatibility
	 * {@code Property} attached to a concrete entity hierarchy after type-variable
	 * substitution has been applied.  For example, if
	 * {@code Customer extends Base<String>}, the copied property for
	 * {@code Customer#value} is the specialization of the generic declaration
	 * {@code Base<T>#value}.
	 * <p>
	 * This flag is a bridge for legacy {@code org.hibernate.mapping} consumers.
	 * Newer boot binding metadata should prefer applied attribute usage metadata
	 * when available.
	 *
	 * @see #isGeneric()
	 */
	public boolean isGenericSpecialization() {
		return isGenericSpecialization;
	}

	public void setGenericSpecialization(boolean genericSpecialization) {
		isGenericSpecialization = genericSpecialization;
	}

	public boolean isTemporalExcluded() {
		return temporalExcluded;
	}

	public void setTemporalExcluded(boolean temporalExcluded) {
		this.temporalExcluded = temporalExcluded;
	}

	public boolean isAuditedExcluded() {
		return auditedExcluded;
	}

	public void setAuditedExcluded(boolean auditedExcluded) {
		this.auditedExcluded = auditedExcluded;
	}

	public boolean isLob() {
		return lob;
	}

	public void setLob(boolean lob) {
		this.lob = lob;
	}

	public String getReturnedClassName() {
		return returnedClassName;
	}

	public void setReturnedClassName(String returnedClassName) {
		this.returnedClassName = returnedClassName;
	}

	public Property copy() {
		final var property =
				this instanceof SyntheticProperty
						? new SyntheticProperty()
						: new Property();
		copyTo( property );
		return property;
	}

	/// Creates an independent declaration-side projection using the supplied
	/// declarative value.
	///
	/// A declaration describes where an attribute originates, before it is
	/// applied to a concrete entity, component, or collection role.  The copy
	/// therefore retains [#getDeclarationRole()] but has no
	/// [#getMappingRole()].  The supplied value must likewise be roleless; using
	/// an already-applied value would make a declaration appear to own state
	/// belonging to one particular application.
	///
	/// For example, a generic mapped-superclass property is represented roughly
	/// as follows:
	///
	/// ```java
	/// // appliedProperty is entity:Customer#attribute:value
	/// Value declaredValue = appliedProperty.getValue().copy();
	/// Property declaration =
	///         appliedProperty.copyForDeclaration( declaredValue );
	///
	/// assert declaration.getDeclarationRole()
	///         .equals( appliedProperty.getDeclarationRole() );
	/// assert declaration.getMappingRole() == null;
	/// assert ((AppliedMappingPart) declaredValue).getMappingRole() == null;
	/// ```
	///
	/// This operation is used to build generic mapped-superclass and embeddable
	/// declaration templates, including declaration-side identifier and
	/// component properties.  A `null` value is allowed for transitional
	/// declaration templates whose value has not yet been materialized.
	///
	/// A roleless declarative value may be shared by multiple declaration-side
	/// compatibility projections when they intentionally describe the same
	/// declaration.  To expose an already-applied value through a legacy
	/// declaration view, use [#copyForDeclarationView()] instead.
	///
	/// @param value an independently-created, roleless declarative value, or
	/// `null` for a declaration template without a materialized value
	/// @return a roleless property retaining this property's declaration identity
	/// @throws IllegalArgumentException if `value` already has a mapping role
	public Property copyForDeclaration(Value value) {
		if ( value != null ) {
			requireUnapplied( value, "Declaration property value" );
		}
		final Property property = copy();
		property.setValue( value );
		return property;
	}

	/// Creates a declaration-side **view** of this property's already-applied
	/// value.
	///
	/// Unlike [#copyForDeclaration(Value)], this method deliberately shares
	/// [#getValue()] with the source.  The returned `Property` retains the
	/// declaration role and omits its own mapping role, but its value still
	/// carries the source application's role:
	///
	/// ```java
	/// Property view = appliedProperty.copyForDeclarationView();
	///
	/// assert view.getMappingRole() == null;
	/// assert view.getValue() == appliedProperty.getValue();
	/// assert ((AppliedMappingPart) view.getValue()).getMappingRole()
	///         .equals( appliedProperty.getMappingRole() );
	/// ```
	///
	/// This apparently mixed identity is intentional and narrowly scoped.  It
	/// supports legacy declaration containers which need to expose a resolved
	/// applied value, currently the mapped-superclass view of an identifier
	/// mapper.  It must not be treated as independent declarative mapping state
	/// or assigned a different application role.
	///
	/// @return a roleless declaration-side property sharing this property's
	/// applied value
	public Property copyForDeclarationView() {
		return copy();
	}

	/// Creates another compatibility projection of the **same** concrete
	/// attribute application.
	///
	/// Both the value and the mapping role are shared.  Consequently, deferred
	/// changes to the value—such as late to-one target resolution—are visible
	/// through both properties:
	///
	/// ```java
	/// Property alias = source.copyForSameApplication();
	///
	/// assert alias != source;
	/// assert alias.getValue() == source.getValue();
	/// assert alias.getMappingRole().equals( source.getMappingRole() );
	/// ```
	///
	/// Use this for a legacy alias or projection of one mapping occurrence, not
	/// for another physical or semantic occurrence.  Current examples are the
	/// child properties of a synthetic property-ref component and the
	/// concrete-generic property view used while building the runtime/JPA
	/// metamodel.  Sharing is essential for the synthetic-association case
	/// because its source `ToOne` may be resolved after the alias is created.
	///
	/// Use [#copyForApplication(MappingRole, Value)] when the destination is a
	/// genuinely distinct occurrence.
	///
	/// @return a property alias sharing this property's value and mapping role
	public Property copyForSameApplication() {
		final Property property = copy();
		property.mappingRole = mappingRole;
		return property;
	}

	/// Creates a property for a **new** concrete application using the supplied
	/// independently-materialized value.
	///
	/// This is used when one declaration is realized at another place in the
	/// mapping graph.  The destination role and value are installed together so
	/// assigning the new role can never mutate the source property's value:
	///
	/// ```java
	/// Value appliedValue = declaration.getValue().copy();
	/// MappingRole role =
	///         MappingRole.entity( Customer.class.getName() )
	///                 .appendAttribute( "value" );
	///
	/// Property customerValue =
	///         declaration.copyForApplication( role, appliedValue );
	///
	/// assert customerValue.getDeclarationRole()
	///         .equals( declaration.getDeclarationRole() );
	/// assert customerValue.getMappingRole().equals( role );
	/// assert customerValue.getValue() == appliedValue;
	/// ```
	///
	/// Current uses include specializing a generic mapped-superclass attribute
	/// for a concrete entity and recursively copying component-valued collection
	/// indexes for `@MapKey(name)` or an inverse map.  Those mappings have
	/// independent type resolution, selectables, mutability, and lifecycle, so
	/// [#copyForSameApplication()] would be incorrect.
	///
	/// `value` may be roleless, in which case assigning the property role also
	/// applies it to the value, or it may already carry exactly `mappingRole`.
	/// A value belonging to any other application is rejected.
	///
	/// @param mappingRole stable identity of the new concrete occurrence
	/// @param value the independently-materialized value for that occurrence
	/// @return a property retaining the source declaration identity and owning
	/// the supplied application role and value
	/// @throws NullPointerException if `mappingRole` or `value` is `null`
	/// @throws IllegalArgumentException if `value` belongs to another mapping
	/// application
	public Property copyForApplication(MappingRole mappingRole, Value value) {
		java.util.Objects.requireNonNull( mappingRole, "Mapping role" );
		requireCompatibleApplication( value, mappingRole, "New application value" );
		final Property property = copy();
		property.setValue( value );
		property.setMappingRole( mappingRole );
		return property;
	}

	private static void requireCompatibleApplication(
			Value value,
			MappingRole mappingRole,
			String description) {
		java.util.Objects.requireNonNull( value, description );
		if ( value instanceof AppliedMappingPart mappingPart
				&& mappingPart.getMappingRole() != null
				&& !mappingRole.equals( mappingPart.getMappingRole() ) ) {
			throw new IllegalArgumentException(
					description + " has a different mapping role: " + mappingPart.getMappingRole()
			);
		}
	}

	private static void requireUnapplied(Value value, String description) {
		java.util.Objects.requireNonNull( value, description );
		if ( value instanceof AppliedMappingPart mappingPart && mappingPart.getMappingRole() != null ) {
			throw new IllegalArgumentException(
					description + " already has a mapping role: " + mappingPart.getMappingRole()
			);
		}
	}

	public SyntheticProperty syntheticCopy() {
		final var property = new SyntheticProperty();
		copyTo( property );
		return property;
	}

	private void copyTo(Property property) {
		property.setName( getName() );
		property.setValue( getValue() );
		property.setCascade( getCascade() );
		property.setMutable( isMutable() );
		property.setUpdatable( isUpdatable() );
		property.setInsertable( isInsertable() );
		property.setSelectable( isSelectable() );
		property.setOptimisticLocked( isOptimisticLocked() );
		property.setTemporalExcluded( isTemporalExcluded() );
		property.setAuditedExcluded( isAuditedExcluded() );
		property.setValueGeneratorCreator( getValueGeneratorCreator() );
		property.setPropertyAccessorName( getPropertyAccessorName() );
		property.setPropertyAccessStrategy( getPropertyAccessStrategy() );
		property.setLazy( isLazy() );
		property.setLazyGroup( getLazyGroup() );
		property.setOptional( isOptional() );
		property.setMetaAttributes( getMetaAttributes() );
		property.setPersistentClass( getPersistentClass() );
		property.setNaturalIdentifier( isNaturalIdentifier() );
		property.setGeneric( isGeneric() );
		property.setGenericSpecialization( isGenericSpecialization() );
		property.setLob( isLob() );
		property.setReturnedClassName( getReturnedClassName() );
		property.setMemberDetails( getMemberDetails() );
		property.setDeclarationRole( getDeclarationRole() );
	}

	public void setMutable(boolean mutable) {
		this.mutable = mutable;
	}

	public boolean isMutable() {
		return mutable;
	}

}
