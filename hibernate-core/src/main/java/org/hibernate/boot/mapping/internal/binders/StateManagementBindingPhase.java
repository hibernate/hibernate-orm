package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.mapping.JoinedSubclass;

import java.lang.annotation.Annotation;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Changelog;
import org.hibernate.annotations.Temporal;
import org.hibernate.boot.model.internal.AuditHelper;
import org.hibernate.boot.model.internal.BinderHelper;
import org.hibernate.boot.model.internal.TemporalHelper;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.materialize.PrimaryTableKeyMappingMaterializer;
import org.hibernate.boot.mapping.internal.sources.CollectionSource;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.UnionSubclass;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.persister.state.internal.AuditStateManagement;
import org.hibernate.temporal.TemporalTableStrategy;

import jakarta.annotation.Nullable;
import jakarta.persistence.MappedSuperclass;

import static org.hibernate.internal.util.StringHelper.isBlank;

/// Compatibility phase for state-management mappings in the new boot pipeline.
///
/// This intentionally projects source-model state-management annotations into
/// the current `org.hibernate.mapping` contracts that runtime already consumes.
/// General binders register the source/model pairs they produce, and this phase
/// applies the helper-driven side effects after core tables, keys, collection
/// indexes, association targets, and foreign keys have been bound.  Later slices
/// can replace these helper-driven side effects with explicit resolved descriptors
/// without spreading the transition through general binders.
///
/// @since 9.0
/// @author Steve Ebersole
public class StateManagementBindingPhase {
	public interface RootEntity {
		void bindRootEntity();
	}

	public interface PropertyExclusions {
		void bindPropertyExclusions();
	}

	public interface CollectionMapping {
		void bindCollection();
	}

	public interface OneToManyAuditCollection {
		void bindOneToManyAuditCollection();
	}

	public interface Finalizer {
		void finalizeStateManagement();
	}

	static void registerRootEntity(ClassDetails classDetails, RootClass rootClass, BindingState bindingState) {
		bindingState.addStateManagementRootBinding( new RootEntityBinding( classDetails, rootClass, bindingState ) );
	}

	static void registerProperty(MemberDetails memberDetails, Property property, BindingState bindingState) {
		bindingState.addStateManagementPropertyBinding(
				new PropertyExclusionsBinding( memberDetails, property, bindingState )
		);
	}

	static void registerCollection(CollectionSource source, Collection collection, BindingState bindingState) {
		bindingState.addStateManagementCollectionBinding( new CollectionMappingBinding( source, collection, bindingState ) );
	}

	static void registerOneToManyCollection(
			CollectionSource source,
			Collection collection,
			String referencedEntityName,
			BindingState bindingState) {
		bindingState.addStateManagementOneToManyCollectionBinding(
				new OneToManyAuditCollectionBinding( source, collection, referencedEntityName, bindingState )
		);
	}

	static void process(BindingState bindingState) {
		processRootEntities( bindingState );
		processPropertiesAndCollections( bindingState );
	}

	static void processRootEntities(BindingState bindingState) {
		bindingState.runStateManagementRootBindings();
	}

	static void processPropertiesAndCollections(BindingState bindingState) {
		// Registered last, so that the overrides are applied after every `@Audited.Excluded`
		// and before the collections, whose auditing depends on the outcome
		bindingState.addStateManagementPropertyBinding( () -> applyAuditOverrides( bindingState ) );
		bindingState.runStateManagementPropertyAndCollectionBindings();
		bindingState.runStateManagementFinalizers();
	}

	private record RootEntityBinding(
			ClassDetails classDetails,
			RootClass rootClass,
			BindingState bindingState) implements RootEntity {
		@Override
		public void bindRootEntity() {
			StateManagementBindingPhase.bindRootEntity( classDetails, rootClass, bindingState );
		}
	}

	private record PropertyExclusionsBinding(
			MemberDetails memberDetails,
			Property property,
			BindingState bindingState) implements PropertyExclusions {
		@Override
		public void bindPropertyExclusions() {
			StateManagementBindingPhase.bindPropertyExclusions( memberDetails, property, bindingState );
		}
	}

	private record CollectionMappingBinding(
			CollectionSource source,
			Collection collection,
			BindingState bindingState) implements CollectionMapping {
		@Override
		public void bindCollection() {
			StateManagementBindingPhase.bindCollection( source, collection, bindingState );
		}
	}

	private record OneToManyAuditCollectionBinding(
			CollectionSource source,
			Collection collection,
			String referencedEntityName,
			BindingState bindingState) implements OneToManyAuditCollection {
		@Override
		public void bindOneToManyAuditCollection() {
			StateManagementBindingPhase.bindOneToManyAuditCollection(
					source,
					collection,
					referencedEntityName,
					bindingState
			);
		}
	}

	private static void bindRootEntity(ClassDetails classDetails, RootClass rootClass, BindingState bindingState) {
		final var customStateManagement = rootClass.getStateManagementType();
		bindTemporal( classDetails, rootClass, bindingState );
		bindAudited( classDetails, rootClass, bindingState );
		if ( customStateManagement != null ) {
			rootClass.setStateManagementType( customStateManagement );
		}
	}

	private static void bindPropertyExclusions(MemberDetails memberDetails, Property property, BindingState bindingState) {
		bindTemporalExcluded( memberDetails, property, bindingState );
		bindAuditedExcluded( memberDetails, property );
	}

	private static void bindCollection(CollectionSource source, Collection collection, BindingState bindingState) {
		bindTemporalCollection( source, collection, bindingState );
		bindAuditedCollection( source, collection, bindingState );
	}

	private static void bindOneToManyAuditCollection(
			CollectionSource source,
			Collection collection,
			String referencedEntityName,
			BindingState bindingState) {
		if ( collection.isInverse() || !(collection.getCollectionColumnContainer() instanceof org.hibernate.mapping.Table) ) {
			return;
		}

		final MemberDetails member = source.member();
		final var context = bindingState.getMetadataBuildingContext();
		final var auditOverride = auditOverride( collection, member, context );
		if ( isAudited( collection, member, auditOverride, context ) ) {
			AuditHelper.bindCollectionAuditTable(
					collection,
					referencedEntityName,
					auditOverride == null ? null : auditOverride.collectionTable(),
					extract( Audited.CollectionTable.class, member, context ),
					context,
					bindingState
			);
		}
	}

	private static void bindTemporal(ClassDetails classDetails, RootClass rootClass, BindingState bindingState) {
		final Temporal temporal = TemporalAnnotationHelper.resolve( classDetails, bindingState.getMetadataBuildingContext() );
		if ( temporal != null ) {
			TemporalHelper.bindTemporalColumns(
					temporal,
					rootClass,
					rootClass.getRootTable(),
					classDetails.getDirectAnnotationUsage( Temporal.HistoryTable.class ),
					classDetails.getDirectAnnotationUsage( Temporal.HistoryPartitioning.class ),
					bindingState.getMetadataBuildingContext(),
					bindingState
			);
			new PrimaryTableKeyMappingMaterializer( bindingState.getMetadataBuildingContext() )
					.finalizeRootPrimaryKey( rootClass );
			final var strategy = bindingState.getMetadataBuildingContext().getTemporalTableStrategy();
			if ( strategy == TemporalTableStrategy.HISTORY_TABLE
						&& rootClass.getSubclasses().stream().anyMatch( UnionSubclass.class::isInstance )
					|| strategy != TemporalTableStrategy.NATIVE
							&& rootClass.getSubclasses().stream().anyMatch( JoinedSubclass.class::isInstance ) ) {
				bindingState.addStateManagementFinalizer( () -> TemporalHelper.bindSubclassTemporalTables(
						rootClass,
						bindingState.getMetadataBuildingContext()
				) );
			}
		}
	}

	private static void bindAudited(ClassDetails classDetails, RootClass rootClass, BindingState bindingState) {
		final var context = bindingState.getMetadataBuildingContext();
		final Audited audited = extract( Audited.class, classDetails, context );
		if ( audited != null ) {
			AuditHelper.bindAuditTable(
					extract( Audited.Table.class, classDetails, context ),
					rootClass,
					classDetails,
					context,
					bindingState
			);
		}
		else {
			final Changelog changelog = extract( Changelog.class, classDetails, context );
			if ( changelog != null ) {
				AuditHelper.bindChangelog( changelog, rootClass, classDetails, context, bindingState );
			}
		}
	}

	private static void applyAuditOverrides(BindingState bindingState) {
		final var context = bindingState.getMetadataBuildingContext();
		for ( var entityBinding : bindingState.getEntityBindings() ) {
			AuditHelper.applyAuditOverrides( entityBinding, context );
		}
	}

	private static void bindTemporalExcluded(MemberDetails memberDetails, Property property, BindingState bindingState) {
		if ( memberDetails.hasDirectAnnotationUsage( Temporal.Excluded.class ) ) {
			property.setTemporalExcluded( true );
			property.setOptimisticLocked( false );
			addTemporalExcludedColumnOptions( property, bindingState );
		}
	}

	private static void addTemporalExcludedColumnOptions(Property property, BindingState bindingState) {
		if ( bindingState.getMetadataBuildingContext().getTemporalTableStrategy() == TemporalTableStrategy.NATIVE ) {
			final String exclusion = bindingState.getDatabase()
					.getDialect()
					.getTemporalTableSupport()
					.getTemporalExclusionColumnOption();
			for ( var selectable : property.getSelectables() ) {
				if ( selectable instanceof Column column ) {
					final String existing = column.getOptions();
					column.setOptions( isBlank( existing ) ? exclusion : existing + " " + exclusion );
				}
			}
		}
	}

	private static void bindAuditedExcluded(MemberDetails memberDetails, Property property) {
		if ( memberDetails.hasDirectAnnotationUsage( Audited.Excluded.class ) ) {
			property.setAuditedExcluded( true );
			property.setOptimisticLocked( false );
		}
	}

	private static void bindTemporalCollection(
			CollectionSource source,
			Collection collection,
			BindingState bindingState) {
		if ( collection.isInverse() || collection.isOneToMany()
				|| !(collection.getCollectionColumnContainer() instanceof org.hibernate.mapping.Table) ) {
			return;
		}

		final MemberDetails member = source.member();
		final var context = bindingState.getMetadataBuildingContext();
		final Temporal temporal = extract( Temporal.class, member, context );
		if ( temporal != null && !member.hasDirectAnnotationUsage( Temporal.Excluded.class ) ) {
			TemporalHelper.bindTemporalColumns(
					temporal,
					collection,
					collection.getCollectionTable(),
					member.getDirectAnnotationUsage( Temporal.HistoryTable.class ),
					member.getDirectAnnotationUsage( Temporal.HistoryPartitioning.class ),
					context,
					bindingState
			);
			applySingleTableTemporalCollectionKey( collection, bindingState );
		}
	}

	private static void applySingleTableTemporalCollectionKey(Collection collection, BindingState bindingState) {
		if ( collection.isPrimaryKeyDisabled() ) {
			// Table keys are bound before collection temporal state. Discard only
			// synthesized membership keys when temporal partitioning suppresses them.
			collection.getCollectionTable().setPrimaryKey( null );
			bindingState.getRelationalModelCorrespondences().uniqueKeyCandidates().removeIf(
					key -> key.table() == collection.getCollectionTable()
							&& !key.explicit() && collection.getRole().equals( key.sourceRole() )
			);
			return;
		}
		if ( !collection.isAuxiliaryColumnInPrimaryKey() ) {
			return;
		}

		final var startingColumn = collection.getAuxiliaryColumn( collection.getAuxiliaryColumnInPrimaryKey() );
		if ( startingColumn == null ) {
			return;
		}

		final var primaryKey = collection.getCollectionTable().getPrimaryKey();
		if ( primaryKey != null ) {
			if ( !primaryKey.containsColumn( startingColumn ) ) {
				primaryKey.addColumn( startingColumn );
			}
		}
		else {
			// TODO HHH-20919: Apply period-start only to Hibernate's synthesized set-membership UK,
			// not to every UK on the collection table, including user-declared constraints.
			bindingState.getRelationalModelCorrespondences().addUniqueKeyColumn( collection.getCollectionTable(), startingColumn );
			for ( var uniqueKey : collection.getCollectionTable().getUniqueKeys().values() ) {
				if ( !uniqueKey.containsColumn( startingColumn ) ) {
					uniqueKey.addColumn( startingColumn );
				}
			}
		}
	}

	private static void bindAuditedCollection(
			CollectionSource source,
			Collection collection,
			BindingState bindingState) {
		if ( !(collection.getCollectionColumnContainer() instanceof org.hibernate.mapping.Table) ) {
			return;
		}

		final MemberDetails member = source.member();
		final var context = bindingState.getMetadataBuildingContext();
		if ( collection.isInverse() ) {
			// The foreign key is on the child entity's table, and auditing is handled by the
			// owning side, except for the index of a mappedBy one-to-many, which the collection
			// itself writes to the child table
			if ( collection.isOneToMany()
					&& collection instanceof IndexedCollection indexed
					&& isAudited( collection, member, auditOverride( collection, member, context ), context ) ) {
				collection.getCollectionTable().addAuditedInverseCollection( indexed );
			}
			return;
		}
		if ( source.nature() == CollectionSource.Nature.ONE_TO_MANY
				&& source.joinTable() == null
				&& !source.oneToManyJoinColumnsOrFormulas().isEmpty() ) {
			return;
		}

		final var auditOverride = auditOverride( collection, member, context );
		if ( isAudited( collection, member, auditOverride, context ) ) {
			AuditHelper.bindCollectionAuditTable(
					collection,
					null,
					auditOverride == null ? null : auditOverride.collectionTable(),
					member.getDirectAnnotationUsage( Audited.CollectionTable.class ),
					context,
					bindingState
			);
		}
	}

	/// The path of the collection attribute relative to its owner entity. A path with
	/// more than one segment names a collection declared by an embeddable.
	private static String attributePath(Collection collection, MemberDetails member) {
		final String rolePrefix = collection.getOwner().getEntityName() + ".";
		final String role = collection.getRole();
		return role != null && role.startsWith( rolePrefix )
				? role.substring( rolePrefix.length() )
				: member.resolveAttributeName();
	}

	private static @Nullable Audited.Override auditOverride(
			Collection collection,
			MemberDetails member,
			MetadataBuildingContext context) {
		final String path = attributePath( collection, member );
		// Overrides name top-level attributes, never the members of an embeddable
		return path.indexOf( '.' ) >= 0
				? null
				: AuditHelper.findAuditOverride( path, collection.getOwner(), context );
	}

	/// Whether the collection is audited. On an audited hierarchy, overrides were already
	/// applied to the owner's properties; on an unaudited one, the given override decides.
	private static boolean isAudited(
			Collection collection,
			MemberDetails member,
			@Nullable Audited.Override auditOverride,
			MetadataBuildingContext context) {
		final var owner = collection.getOwner();
		if ( owner.getRootClass().getStateManagementType() != AuditStateManagement.class ) {
			// An override of a collection of an unaudited hierarchy takes precedence over its @Audited
			if ( auditOverride != null ) {
				return !auditOverride.excluded();
			}
			else if ( extract( Audited.class, member, context ) == null ) {
				return false;
			}
		}
		final String path = attributePath( collection, member );
		final int lastSeparator = path.lastIndexOf( '.' );
		if ( lastSeparator >= 0 ) {
			return !member.hasDirectAnnotationUsage( Audited.Excluded.class )
					&& isComponentAudited( owner.getPropertyClosure(), path.substring( 0, lastSeparator ) );
		}
		return !owner.getProperty( path ).isAuditedExcluded();
	}

	/// Whether no embedded attribute along the given path of components is excluded from auditing.
	private static boolean isComponentAudited(Iterable<Property> properties, String componentPath) {
		final int separator = componentPath.indexOf( '.' );
		final String name = separator < 0 ? componentPath : componentPath.substring( 0, separator );
		for ( var property : properties ) {
			if ( property.getName().equals( name ) ) {
				return property.getValue() instanceof Component component
						&& !property.isAuditedExcluded()
						&& ( separator < 0
								|| isComponentAudited( component.getProperties(), componentPath.substring( separator + 1 ) ) );
			}
		}
		return false;
	}

	public static <A extends Annotation> A extract(
			Class<A> annotationClass,
			ClassDetails classDetails,
			MetadataBuildingContext context) {
		final var modelsContext = context.getModelsContext();
		final var fromClass = classDetails.getAnnotationUsage( annotationClass, modelsContext );
		if ( fromClass != null ) {
			return fromClass;
		}

		ClassDetails classToCheck = classDetails.getSuperClass();
		while ( classToCheck != null ) {
			final var fromSuper = classToCheck.getAnnotationUsage( annotationClass, modelsContext );
			if ( fromSuper != null && classToCheck.hasAnnotationUsage( MappedSuperclass.class, modelsContext ) ) {
				return fromSuper;
			}
			classToCheck = classToCheck.getSuperClass();
		}

		return BinderHelper.extractFromPackage( annotationClass, classDetails, context );
	}

	private static <A extends Annotation> A extract(
			Class<A> annotationClass,
			MemberDetails memberDetails,
			MetadataBuildingContext context) {
		final var fromMember = memberDetails.getDirectAnnotationUsage( annotationClass );
		if ( fromMember != null ) {
			return fromMember;
		}

		final var modelsContext = context.getModelsContext();
		final var declaringType = memberDetails.getDeclaringType();
		final var fromClass = declaringType.getAnnotationUsage( annotationClass, modelsContext );
		return fromClass == null
				? BinderHelper.extractFromPackage( annotationClass, declaringType, context )
				: fromClass;
	}
}
