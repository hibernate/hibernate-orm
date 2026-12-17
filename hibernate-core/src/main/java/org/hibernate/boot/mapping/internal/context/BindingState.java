package org.hibernate.boot.mapping.internal.context;

import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionDetails;
import org.hibernate.mapping.BasicValue;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.relational.naming.spi.LogicalName;

import org.hibernate.boot.model.IdentifierGeneratorRegistration;
import org.hibernate.boot.model.NamedEntityGraphDefinition;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.boot.model.convert.spi.RegisteredConversion;
import org.hibernate.boot.model.relational.AuxiliaryDatabaseObject;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.boot.mapping.internal.relational.SecondaryTable;
import org.hibernate.boot.mapping.internal.relational.RelationalModelCorrespondences;
import org.hibernate.boot.mapping.internal.relational.TableOwner;
import org.hibernate.boot.mapping.internal.relational.TableReference;
import org.hibernate.boot.mapping.internal.model.BootBindingModel;
import org.hibernate.boot.mapping.internal.model.EntityIdentifierBinding;
import org.hibernate.boot.mapping.internal.binders.AggregateComponentBinding;
import org.hibernate.boot.mapping.internal.binders.EntityMappingFinalization;
import org.hibernate.boot.mapping.internal.binders.AssociationTargetBinding;
import org.hibernate.boot.mapping.internal.binders.AssociationIdentifierBinding;
import org.hibernate.boot.mapping.internal.binders.AssociationTableBinding;
import org.hibernate.boot.mapping.internal.binders.AttributeBindingPhase;
import org.hibernate.boot.mapping.internal.binders.CollectionTableBinding;
import org.hibernate.boot.mapping.internal.binders.ComponentBindingPhase;
import org.hibernate.boot.mapping.internal.binders.DerivedIdentifierBinding;
import org.hibernate.boot.mapping.internal.binders.ForeignKeyBinding;
import org.hibernate.boot.mapping.internal.binders.IdentifierBinding;
import org.hibernate.boot.mapping.internal.binders.IdentifiableTypeBinder;
import org.hibernate.boot.mapping.internal.binders.InversePluralAssociationBinding;
import org.hibernate.boot.mapping.internal.binders.InverseToOneAssociationBinding;
import org.hibernate.boot.mapping.internal.binders.ManagedTypeBinder;
import org.hibernate.boot.mapping.internal.binders.PropertyMapKeyBinding;
import org.hibernate.boot.mapping.internal.binders.StateManagementBindingPhase;
import org.hibernate.boot.mapping.internal.binders.TableForeignKeyBinding;
import org.hibernate.boot.mapping.internal.view.CollationContributionView;
import org.hibernate.boot.mapping.internal.view.EntityIdentifierBindingView;
import org.hibernate.boot.mapping.internal.view.NaturalIdContributionView;
import org.hibernate.boot.mapping.internal.view.TenantIdBindingView;
import org.hibernate.boot.mapping.internal.view.VersionBindingView;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.FilterDefRegistration;
import org.hibernate.boot.mapping.internal.categorize.GlobalRegistrations;
import org.hibernate.boot.mapping.internal.categorize.AbstractManagedTypeMetadata;
import org.hibernate.boot.spi.InFlightMetadataCollector.CollectionTypeRegistrationDescriptor;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.internal.util.KeyedConsumer;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.DenormalizedTable;
import org.hibernate.mapping.FetchProfile;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.KeyValue;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.boot.query.NamedResultSetMappingDescriptor;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.usertype.CompositeUserType;
import org.hibernate.usertype.UserCollectionType;
import org.hibernate.usertype.UserType;

import jakarta.persistence.AttributeConverter;

/// Mutable working state shared by binders while producing Hibernate's boot-time
/// mapping model.
///
/// This is intentionally distinct from [MetadataCollector].  `BindingState` owns
/// phase-local state needed while binding is in progress, while `MetadataCollector`
/// owns completed metadata contributions.
///
/// @since 9.0
/// @author Steve Ebersole
public interface BindingState {
	void addEntityMappingFinalizer(EntityMappingFinalization.Registration registration);

	void runEntityMappingFinalizers();

	void addBasicValueResolutionDetails(BasicValueResolutionDetails details);

	BasicValueResolutionDetails getBasicValueResolutionDetails(BasicValue value);

	boolean markEncryptionBound(Property property);

	/// Rename a registered physical column while preserving its logical aliases.
	default void renameColumn(org.hibernate.mapping.ColumnContainer owner, org.hibernate.mapping.Column column,
			org.hibernate.relational.naming.spi.PhysicalName replacement) {
		final var graph = new org.hibernate.mapping.ColumnNameLifecycle();
		getDatabase().getNamespaces().forEach( namespace -> namespace.getTables().forEach( graph::addContainer ) );
		getEntityBindings().forEach( graph::addEntity );
		graph.addContainer( owner );
		graph.validateRename( column, replacement );
		owner.renameColumn( column, replacement );
		getRelationalModelCorrespondences().columnNames().rebuildPhysicalIndex();
	}

	/// Finish association columns whose naming dependencies require later member/identifier phases.
	void addDeferredJoinColumnBinding(Runnable binding);

	void bindDeferredJoinColumns();

	boolean isDerivedIdentifierBound(org.hibernate.boot.mapping.internal.binders.DerivedIdentifierBinding binding);

	void markDerivedIdentifierBound(org.hibernate.boot.mapping.internal.binders.DerivedIdentifierBinding binding);

	/// Metadata building context for the current boot run.
	MetadataBuildingContext getMetadataBuildingContext();

	boolean isJvmEncryption();

	/// Class loading used while resolving reflected attribute types.
	@Nonnull
	default ClassLoaderService getClassLoaderService() {
		return getMetadataBuildingContext().getClassLoaderService();
	}

	/// Stable resolution state for the current boot run.
	@Nonnull MappingResolutionState getMappingResolutionState();

	/// Persistence-unit scoped registrations produced during categorization.
	@Nonnull GlobalRegistrations getGlobalRegistrations();

	/// Database model being populated during binding.
	@Nonnull Database getDatabase();

	/// Relational correspondences produced by the new binding pipeline.
	@Nonnull RelationalModelCorrespondences getRelationalModelCorrespondences();

	/// Create or resolve a table mapping in the metadata product.
	@Nonnull Table getOrCreateTable(
			String schema,
			String catalog,
			String name,
			String subselect,
			boolean isAbstract,
			boolean isExplicit,
			String viewQuery);

	default Table getOrCreateTable(String schema, String catalog, String name, String subselect,
			boolean isAbstract, boolean isExplicit) {
		return getOrCreateTable( schema, catalog, name, subselect, isAbstract, isExplicit, null );
	}

	/// Create a denormalized table mapping in the metadata product.
	@Nonnull DenormalizedTable createDenormalizedTable(
			String schema,
			String catalog,
			String name,
			boolean isAbstract,
			PhysicalTable includedTable);

	/// JDBC services used for dialect and identifier handling.
	@Nonnull JdbcServices getJdbcServices();

	/// Type configuration used while binding values and metadata registrations.
	@Nonnull TypeConfiguration getTypeConfiguration();

	/// Horizontal binding model populated from categorized source facts.
	@Nonnull BootBindingModel getBootBindingModel();

	/// Register an entity binding with the metadata collector.
	void addEntityBinding(PersistentClass entityBinding);

	/// Resolve an entity binding already registered with the metadata collector.
	@Nullable PersistentClass getEntityBinding(String entityName);

	/// Visit entity bindings already registered with the metadata collector.
	@Nonnull Iterable<PersistentClass> getEntityBindings();

	/// Register a mapped-superclass binding for eventual publication to the metadata collector.
	void addMappedSuperclass(ClassDetails mappedSuperclassClass, MappedSuperclass mappedSuperclass);

	/// Register a collection binding for eventual publication to the metadata collector.
	void addCollectionBinding(Collection collection);

	/// Register an entity-name import for eventual publication to the metadata collector.
	void addImport(String importName, String entityName);

	/// Resolve an entity-name import already registered with the metadata collector.
	@Nullable String getImport(String importName);

	/// Register a unique property reference with the metadata collector.
	void addUniquePropertyReference(String referencedEntityName, String referencedPropertyName);

	/// Register a property reference with the metadata collector.
	void addPropertyReference(String referencedEntityName, String referencedPropertyName);

	/// Register an identifier generator for eventual publication to the metadata collector.
	void addIdentifierGeneratorRegistration(IdentifierGeneratorRegistration identifierGeneratorDefinition);

	/// Register a named entity graph for eventual publication to the metadata collector.
	void addNamedEntityGraph(NamedEntityGraphDefinition namedEntityGraphDefinition);

	/// Register a named SQL result set mapping for eventual publication to the metadata collector.
	void addResultSetMapping(NamedResultSetMappingDescriptor resultSetMappingDescriptor);

	/// Register a default named SQL result set mapping for eventual publication to the metadata collector.
	void addDefaultResultSetMapping(NamedResultSetMappingDescriptor resultSetMappingDescriptor);

	/// Register a fetch profile for eventual publication to the metadata collector.
	void addFetchProfile(FetchProfile fetchProfile);

	/// Resolve a fetch profile already published to, or pending for, the metadata collector.
	@Nullable FetchProfile getFetchProfile(String name);

	/// Register an auxiliary database object for eventual publication to the metadata collector.
	void addAuxiliaryDatabaseObject(AuxiliaryDatabaseObject auxiliaryDatabaseObject);

	/// Register an auto-apply converter for eventual publication to the metadata collector.
	void addAttributeConverter(Class<? extends AttributeConverter<?, ?>> converterClass);

	/// Register an auto-apply converter for eventual publication to the metadata collector.
	void addAttributeConverter(ConverterDescriptor<?, ?> converterDescriptor);

	/// Register an explicit converter for eventual publication to the metadata collector.
	void addRegisteredConversion(RegisteredConversion registeredConversion);

	/// Register a Java type descriptor for eventual publication to the metadata collector.
	void addJavaTypeRegistration(Class<?> domainType, JavaType<?> descriptor);

	/// Register a JDBC type descriptor for eventual publication to the metadata collector.
	void addJdbcTypeRegistration(int code, JdbcType descriptor);

	/// Register a custom user type for eventual publication to the metadata collector.
	void registerUserType(Class<?> domainClass, Class<? extends UserType<?>> userTypeClass);

	/// Resolve a registered custom user type.
	Class<? extends UserType<?>> findRegisteredUserType(Class<?> domainClass);

	/// Register a custom composite user type for eventual publication to the metadata collector.
	void registerCompositeUserType(Class<?> embeddableClass, Class<? extends CompositeUserType<?>> userTypeClass);

	/// Resolve a registered custom composite user type.
	Class<? extends CompositeUserType<?>> findRegisteredCompositeUserType(Class<?> embeddableClass);

	/// Register a collection type for eventual publication to the metadata collector.
	void addCollectionTypeRegistration(
			CollectionClassification classification,
			Class<? extends UserCollectionType> userTypeClass,
			java.util.Map<String,String> parameters);

	/// Resolve a registered collection type.
	CollectionTypeRegistrationDescriptor findCollectionTypeRegistration(CollectionClassification classification);

	/// Register an embeddable instantiator for eventual publication to the metadata collector.
	void registerEmbeddableInstantiator(
			Class<?> embeddableClass,
			Class<? extends EmbeddableInstantiator> instantiatorClass);

	/// Resolve a registered embeddable instantiator.
	Class<? extends EmbeddableInstantiator> findRegisteredEmbeddableInstantiator(Class<?> embeddableClass);

	/// Resolve a filter definition already published to, or pending for, the metadata collector.
	FilterDefinition getFilterDefinition(String name);

	/// Register a filter definition for eventual publication to the metadata collector.
	void addFilterDefinition(FilterDefinition filterDefinition);

	/// Apply a categorized global filter definition to the mapping model.
	void apply(FilterDefRegistration registration);

	/// Number of table references currently known to the binding state.
	int getTableCount();

	/// Visit each known table reference keyed by its binding-state name.
	void forEachTable(KeyedConsumer<LogicalName,TableReference> consumer);

	/// Resolve a table reference by binding-state name.
	<T extends TableReference> T getTableByName(LogicalName name);

	/// Resolve the table reference owned by the given model object.
	<T extends TableReference> T getTableByOwner(TableOwner owner);

	/// Resolve the table reference represented by the given mapping table object.
	<T extends TableReference> T getTableByBinding(org.hibernate.mapping.Table table);

	/// Register a table reference for the given owner.
	void addTable(TableOwner owner, TableReference table);

	/// Register a table reference by its materialized mapping table.
	void addTableBinding(TableReference table);

	/// Register a secondary table reference.
	void addSecondaryTable(SecondaryTable table);

	/// Resolve secondary-table state by its Hibernate table binding.
	SecondaryTable getSecondaryTable(org.hibernate.mapping.Table table);

	/// Register a Join that represents an association table.
	void addAssociationTableBinding(AssociationTableBinding associationTableBinding);

	/// Resolve association-table state for a Join, if the Join represents one.
	AssociationTableBinding getAssociationTableBinding(Join join);

	/// Register a collection table whose key is bound after member binding.
	void addCollectionTableBinding(CollectionTableBinding collectionTableBinding);

	/// Visit registered collection table bindings.
	void forEachCollectionTableBinding(java.util.function.Consumer<CollectionTableBinding> consumer);

	/// Register a property-derived map key to resolve after all members are bound.
	void addPropertyMapKeyBinding(PropertyMapKeyBinding propertyMapKeyBinding);

	/// Visit property-derived map keys waiting for collection-index binding.
	void forEachPropertyMapKeyBinding(java.util.function.Consumer<PropertyMapKeyBinding> consumer);

	/// Register an association-valued identifier attribute to resolve after identifiers.
	void addAssociationIdentifierBinding(AssociationIdentifierBinding associationEntityIdentifierBinding);

	/// Visit association-valued identifier attributes waiting for late binding.
	void forEachAssociationIdentifierBinding(java.util.function.Consumer<AssociationIdentifierBinding> consumer);

	/// Register a non-primary-key association target to resolve after members are bound.
	void addAssociationTargetBinding(AssociationTargetBinding associationTargetBinding);

	/// Visit non-primary-key association targets waiting for late binding.
	void forEachAssociationTargetBinding(java.util.function.Consumer<AssociationTargetBinding> consumer);

	/// Register a derived identifier association to resolve after member binding.
	void addDerivedIdentifierBinding(DerivedIdentifierBinding derivedEntityIdentifierBinding);

	/// Visit derived identifier associations waiting for late binding.
	void forEachDerivedIdentifierBinding(java.util.function.Consumer<DerivedIdentifierBinding> consumer);

	/// Register an inverse plural association to resolve after owning collection keys exist.
	void addInversePluralAssociationBinding(InversePluralAssociationBinding inversePluralAssociationBinding);

	/// Visit inverse plural association bindings waiting for owning-side resolution.
	void forEachInversePluralAssociationBinding(java.util.function.Consumer<InversePluralAssociationBinding> consumer);

	/// Register an inverse to-one association to resolve after all members exist.
	void addInverseToOneAssociationBinding(InverseToOneAssociationBinding inverseToOneAssociationBinding);

	/// Visit inverse to-one association bindings waiting for owning-side resolution.
	void forEachInverseToOneAssociationBinding(java.util.function.Consumer<InverseToOneAssociationBinding> consumer);

	/// Register a foreign-key constraint to create after table keys are bound.
	void addForeignKeyBinding(ForeignKeyBinding foreignKeyBinding);

	/// Contribute an inverse cascade's creation requirement to its owning FK.
	void requireForeignKeyConstraint(ToOne value);

	/// Visit foreign-key constraints waiting for late binding.
	void forEachForeignKeyBinding(java.util.function.Consumer<ForeignKeyBinding> consumer);

	/// Register a table-key foreign-key constraint to create after table keys are bound.
	void addTableForeignKeyBinding(TableForeignKeyBinding tableForeignKeyBinding);

	/// Visit table-key foreign-key constraints waiting for late binding.
	void forEachTableForeignKeyBinding(java.util.function.Consumer<TableForeignKeyBinding> consumer);

	/// Queue custom component mapping work for the component custom-mapping phase.
	void addComponentCustomMapping(ComponentBindingPhase.CustomMapping binding);

	/// Run and clear queued custom component mapping work.
	void runComponentCustomMappings();

	/// Register the data-only handoff for one aggregate component.
	void addAggregateComponentBinding(AggregateComponentBinding binding);

	/// Aggregate components awaiting post-resolution schema/runtime materialization.
	List<AggregateComponentBinding> aggregateComponentBindings();

	/// Queue custom attribute/value mapping work for the attribute custom-mapping phase.
	void addAttributeCustomMapping(AttributeBindingPhase.CustomMapping binding);

	/// Run and clear queued custom attribute/value mapping work.
	void runAttributeCustomMappings();

	/// Queue value-resolution work that depends on completed custom mapping.
	void addAttributeValueResolution(AttributeBindingPhase.ValueResolution binding);

	/// Queue work that must run after queued value-resolution actions.
	void addPostAttributeValueResolution(AttributeBindingPhase.PostValueResolution binding);

	/// Run and clear queued value-resolution and post-resolution actions.
	void runAttributeValueResolutions();

	/// Queue root-entity state-management work.
	void addStateManagementRootBinding(StateManagementBindingPhase.RootEntity binding);

	/// Run root-entity state-management work.
	void runStateManagementRootBindings();

	/// Queue property state-management work.
	void addStateManagementPropertyBinding(StateManagementBindingPhase.PropertyExclusions binding);

	/// Run property and collection state-management work.
	void runStateManagementPropertyAndCollectionBindings();

	/// Register the contribution handoff for a materialized natural-id property.
	void addNaturalIdPropertyHandoff(NaturalIdPropertyHandoff handoff);

	/// Resolve the contribution handoff for a materialized natural-id property.
	@Nullable NaturalIdPropertyHandoff getNaturalIdPropertyHandoff(Property property);

	/// Resolve materialized property handoffs for one natural-id contribution.
	List<NaturalIdPropertyHandoff> getNaturalIdPropertyHandoffs(NaturalIdContributionView contribution);

	/// Register the contribution handoff for a materialized collation property.
	void addCollationPropertyHandoff(CollationPropertyHandoff handoff);

	/// Resolve the contribution handoff for a materialized collation property.
	@Nullable CollationPropertyHandoff getCollationPropertyHandoff(Property property);

	/// Resolve materialized property handoffs for one collation contribution.
	List<CollationPropertyHandoff> getCollationPropertyHandoffs(CollationContributionView contribution);

	/// Register the semantic-to-materialized handoff for an entity tenant id.
	void addTenantIdPropertyHandoff(TenantIdPropertyHandoff handoff);

	/// Resolve the tenant-id handoff for a materialized root entity.
	@Nullable TenantIdPropertyHandoff getTenantIdPropertyHandoff(RootClass rootClass);

	/// Resolve the tenant-id handoff for a materialized tenant-id property.
	@Nullable TenantIdPropertyHandoff getTenantIdPropertyHandoff(Property property);

	/// Resolve the materialized tenant-id handoff for one semantic binding.
	@Nullable TenantIdPropertyHandoff getTenantIdPropertyHandoff(TenantIdBindingView binding);

	/// Register the semantic-to-materialized handoff for an entity version.
	void addVersionPropertyHandoff(VersionPropertyHandoff handoff);

	/// Resolve the version handoff for a materialized root entity.
	@Nullable VersionPropertyHandoff getVersionPropertyHandoff(RootClass rootClass);

	/// Resolve the version handoff for a materialized version property.
	@Nullable VersionPropertyHandoff getVersionPropertyHandoff(Property property);

	/// Resolve the materialized version handoff for one semantic binding.
	@Nullable VersionPropertyHandoff getVersionPropertyHandoff(VersionBindingView binding);

	/// Queue collection state-management work.
	void addStateManagementCollectionBinding(StateManagementBindingPhase.CollectionMapping binding);

	/// Queue FK-on-child one-to-many collection state-management work.
	void addStateManagementOneToManyCollectionBinding(StateManagementBindingPhase.OneToManyAuditCollection binding);

	/// Queue state-management work that must run after root, property, and collection state-management binding.
	void addStateManagementFinalizer(StateManagementBindingPhase.Finalizer binding);

	/// Run and clear queued state-management finalization work.
	void runStateManagementFinalizers();

	/// Register the identifier binding produced for an entity hierarchy root.
	void addIdentifierBinding(EntityTypeMetadataImpl rootType, IdentifierBinding identifierBinding);

	/// Resolve the identifier binding for an entity hierarchy root.
	IdentifierBinding getIdentifierBinding(EntityTypeMetadataImpl rootType);

	/// Register the semantic-to-materialized handoff for an entity identifier.
	void addEntityIdentifierHandoff(EntityIdentifierHandoff handoff);

	/// Resolve an identifier handoff by its stable applied mapping role.
	@Nullable EntityIdentifierHandoff getEntityIdentifierHandoff(MappingRole role);

	/// Resolve the identifier handoff for a materialized root entity.
	@Nullable EntityIdentifierHandoff getEntityIdentifierHandoff(RootClass rootClass);

	/// Resolve the identifier handoff for a materialized identifier value.
	@Nullable EntityIdentifierHandoff getEntityIdentifierHandoff(KeyValue identifierValue);

	/// Resolve all materialized identifier handoffs in registration order.
	List<EntityIdentifierHandoff> getEntityIdentifierHandoffs();

	/// Register semantic entity-identifier binding state for an entity root.
	default void addEntityIdentifierBinding(EntityTypeMetadataImpl rootType, EntityIdentifierBinding entityIdentifierBinding) {
		getBootBindingModel().addEntityIdentifierBinding( rootType, entityIdentifierBinding );
	}

	/// Resolve semantic entity-identifier binding state for an entity root.
	default EntityIdentifierBinding getEntityIdentifierBinding(EntityTypeMetadataImpl rootType) {
		return getBootBindingModel().getEntityIdentifierBinding( rootType );
	}

	/// Resolve the finalized entity-identifier binding view for an entity root.
	default EntityIdentifierBindingView getEntityIdentifierBindingView(EntityTypeMetadataImpl rootType) {
		return getBootBindingModel().getEntityIdentifierBindingView( rootType );
	}


	/// Register the binder responsible for a categorized managed type.
	void registerTypeBinder(AbstractManagedTypeMetadata type, ManagedTypeBinder binder);

	/// Resolve the binder responsible for a categorized managed type.
	default ManagedTypeBinder getTypeBinder(AbstractManagedTypeMetadata type) {
		return getTypeBinder( type.getClassDetails() );
	}

	/// Resolve the binder responsible for the given managed class.
	ManagedTypeBinder getTypeBinder(ClassDetails type);

	/// Resolve the identifiable-type binder for the super type of the given class.
	IdentifiableTypeBinder getSuperTypeBinder(ClassDetails type);

	/// Visit each registered managed-type binder keyed by type name.
	void forEachType(KeyedConsumer<String,ManagedTypeBinder> consumer);

}
