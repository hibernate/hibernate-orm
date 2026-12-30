package org.hibernate.persister.state.internal;

import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.action.queue.internal.decompose.collection.AuditCollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.CollectionEndpoint;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.internal.decompose.entity.AuditEntityMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.entity.EntityMutationPlanContributor;
import org.hibernate.audit.ModificationType;
import org.hibernate.boot.model.internal.AuditHelper;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.AuxiliaryTableHolder;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UnionSubclass;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.AuditMappingImpl;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.metamodel.mapping.internal.SelectableMappingImpl;
import org.hibernate.persister.collection.AuditElementMutationSupport;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.collection.OneToManyPersister;
import org.hibernate.persister.collection.mutation.DeleteRowsCoordinator;
import org.hibernate.persister.collection.mutation.InsertRowsCoordinator;
import org.hibernate.persister.collection.mutation.InsertRowsCoordinatorAudit;
import org.hibernate.persister.collection.mutation.InsertRowsCoordinatorNoOp;
import org.hibernate.persister.collection.mutation.RemoveCoordinator;
import org.hibernate.persister.collection.mutation.RemoveCoordinatorAudit;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinator;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.persister.entity.mutation.DeleteCoordinator;
import org.hibernate.persister.entity.mutation.DeleteCoordinatorAudit;
import org.hibernate.persister.entity.mutation.EntityBulkAuditSupport;
import org.hibernate.persister.entity.mutation.InsertCoordinator;
import org.hibernate.persister.entity.mutation.InsertCoordinatorAudit;
import org.hibernate.persister.entity.mutation.MergeCoordinatorAudit;
import org.hibernate.persister.entity.mutation.UpdateCoordinator;
import org.hibernate.persister.entity.mutation.UpdateCoordinatorAudit;
import org.hibernate.persister.state.spi.ElementMutationSupport;
import org.hibernate.persister.state.spi.RowRestrictionCollector;
import org.hibernate.persister.state.spi.StateManagement;
import org.hibernate.persister.state.spi.StateManagementGraphIntegration;
import org.hibernate.persister.state.spi.StateManagementLegacyIntegration;
import org.hibernate.persister.state.spi.StateManagementMutationQueryIntegration;
import org.hibernate.type.spi.TypeConfiguration;

import jakarta.annotation.Nullable;

import static org.hibernate.boot.model.internal.AuditHelper.MODIFICATION_TYPE;
import static org.hibernate.boot.model.internal.AuditHelper.INVALIDATING_CHANGESET_ID;
import static org.hibernate.boot.model.internal.AuditHelper.CHANGESET_ID;
import static org.hibernate.boot.model.internal.AuditHelper.findOwningJoin;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getTableIdentifierExpression;
import static org.hibernate.persister.state.internal.AbstractStateManagement.resolveMutationTarget;

/**
 * State management for {@linkplain org.hibernate.annotations.Audited audited}
 * entities and collections.
 *
 * @author Gavin King
 * @since 7.4
 */
public class AuditStateManagement implements StateManagement, StateManagementLegacyIntegration {
	public static final AuditStateManagement INSTANCE = new AuditStateManagement();

	private final StateManagementLegacyIntegration standardLegacyIntegration =
			StandardStateManagement.INSTANCE.getLegacyIntegration();

	private final StateManagementGraphIntegration graphIntegration = new StateManagementGraphIntegration() {
		@Nonnull
		@Override
		public EntityMutationPlanContributor createEntityMutationPlanContributor(@Nonnull EntityPersister persister) {
			return new AuditEntityMutationPlanContributor( persister );
		}

		@Nonnull
		@Override
		public CollectionMutationPlanContributor createCollectionMutationPlanContributor(@Nonnull CollectionPersister persister) {
			return new AuditCollectionMutationPlanContributor( persister, persister.getFactory() );
		}
	};

	private AuditStateManagement() {
	}

	@Nonnull
	@Override
	public StateManagementLegacyIntegration getLegacyIntegration() {
		return this;
	}

	@Nonnull
	@Override
	public ElementMutationSupport createElementMutationSupport(
			@Nonnull CollectionPersister collection,
			@Nonnull Collection bootDescriptor
	) {
		final var oneToMany = (OneToManyPersister) collection;
		return oneToMany.isDoWriteEvenWhenInverse()
				&& bootDescriptor.getCollectionTable().getAuditedInverseCollections().contains( bootDescriptor )
				? new AuditElementMutationSupport( oneToMany )
				: ElementMutationSupport.NONE;
	}

	@Override
	public boolean prepareCollectionSnapshot(
			@Nonnull CollectionEndpoint endpoint,
			@Nonnull PersistentCollection<?> collection,
			boolean removing,
			@Nonnull SharedSessionContractImplementor session
	) {
		// Clearing or replacing a collection with a non-nullable foreign key can
		// discard its snapshot without issuing collection SQL. Keep the first
		// snapshot in case the owner is deleted later in the same transaction.
		final var persister = endpoint.persister();
		final var id = endpoint.key();
		if ( id != null && persister.isOneToMany() && !persister.isInverse()
				&& persister.isRowInsertEnabled() && !persister.isRowDeleteEnabled()
				&& !persister.hasOrphanDelete() ) {
			final var owner = collection.getOwner();
			final var entry = owner == null ? null : session.getPersistenceContextInternal().getEntry( owner );
			return session.getAuditWorkQueue().prepareRemovalSnapshot( persister, id, collection, entry, removing );
		}
		return false;
	}

	@Override
	public void contributeRowRestrictions(
			@Nonnull EntityPersister persister,
			@Nonnull RowRestrictionCollector restrictions) {
		final var auditMapping = castNonNull( persister.getAuditMapping() );
		for ( var table : persister.getTableMappings() ) {
			if ( !table.isInverse() ) {
				final String tableName = table.getTableName();
				final var invalidatingMapping = auditMapping.getInvalidatingChangesetIdMapping( tableName );
				if ( invalidatingMapping != null ) {
					// the latest audit row of an instance is the row which is not yet invalidated
					restrictions.addAuxiliaryNullRestriction( tableName, invalidatingMapping );
				}
			}
		}
	}

	@Nonnull
	@Override
	public InsertCoordinator createInsertCoordinator(@Nonnull EntityPersister persister) {
		return new InsertCoordinatorAudit( persister, persister.getFactory(),
				standardLegacyIntegration.createInsertCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public UpdateCoordinator createUpdateCoordinator(@Nonnull EntityPersister persister) {
		return new UpdateCoordinatorAudit( persister, persister.getFactory(),
				standardLegacyIntegration.createUpdateCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public UpdateCoordinator createMergeCoordinator(@Nonnull EntityPersister persister) {
		return new MergeCoordinatorAudit( persister, persister.getFactory(),
				standardLegacyIntegration.createMergeCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public DeleteCoordinator createDeleteCoordinator(@Nonnull EntityPersister persister) {
		return new DeleteCoordinatorAudit( persister, persister.getFactory(),
				standardLegacyIntegration.createDeleteCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public StateManagementGraphIntegration getGraphIntegration() {
		return graphIntegration;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Mutation query integration

	private final StateManagementMutationQueryIntegration mutationQueryIntegration =
			new StateManagementMutationQueryIntegration() {
				@Nonnull
				@Override
				public EntityMutationQuerySupport createEntityMutationQuerySupport(
						@Nonnull EntityPersister rootEntityDescriptor,
						@Nonnull RuntimeModelCreationContext creationContext) {
					return new EntityBulkAuditSupport( rootEntityDescriptor, creationContext );
				}
			};

	@Nonnull
	@Override
	public StateManagementMutationQueryIntegration getMutationQueryIntegration() {
		return mutationQueryIntegration;
	}

	@Nonnull
	@Override
	public InsertRowsCoordinator createInsertRowsCoordinator(@Nonnull CollectionPersister persister) {
		final var mutationTarget = resolveMutationTarget( persister );
		if ( !AbstractStateManagement.isInsertAllowed( persister ) ) {
			return new InsertRowsCoordinatorNoOp( mutationTarget );
		}
		else {
			return new InsertRowsCoordinatorAudit(
					mutationTarget,
					standardLegacyIntegration.createInsertRowsCoordinator( persister ),
					persister.getIndexColumnIsSettable(),
					persister.getElementColumnIsSettable(),
					persister.getFactory()
			);
		}
	}

	@Nonnull
	@Override
	public UpdateRowsCoordinator createUpdateRowsCoordinator(@Nonnull CollectionPersister persister) {
		// Collection audit rows are always ADD/DEL (never MOD).
		// The semantic diff in InsertRowsCoordinatorAudit handles all audit writes.
		return standardLegacyIntegration.createUpdateRowsCoordinator( persister );
	}

	@Nonnull
	@Override
	public DeleteRowsCoordinator createDeleteRowsCoordinator(@Nonnull CollectionPersister persister) {
		// Collection audit rows are always ADD/DEL (never MOD).
		// The semantic diff in InsertRowsCoordinatorAudit handles all audit writes.
		return standardLegacyIntegration.createDeleteRowsCoordinator( persister );
	}

	@Nonnull
	@Override
	public RemoveCoordinator createRemoveCoordinator(@Nonnull CollectionPersister persister) {
		// Even a no-op coordinator may accompany deletion of the children.
		return new RemoveCoordinatorAudit(
				resolveMutationTarget( persister ),
				standardLegacyIntegration.createRemoveCoordinator( persister ),
				persister.getIndexColumnIsSettable(),
				persister.getElementColumnIsSettable(),
				persister.getFactory()
		);
	}

	@Nullable
	@Override
	public AuditMapping createAuxiliaryMapping(
			@Nonnull EntityPersister persister,
			@Nonnull RootClass rootClass,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var aep = (AbstractEntityPersister) persister;
		final var tableAuditInfoMap = buildTableAuditInfoMap( rootClass, aep, creationProcess );
		return new AuditMappingImpl( tableAuditInfoMap, persister, creationProcess );
	}

	@Nonnull
	private static Map<String, AuditMappingImpl.TableAuditInfo> buildTableAuditInfoMap(
			@Nonnull RootClass rootClass,
			@Nonnull AbstractEntityPersister persister,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var creationContext = creationProcess.getCreationContext();
		final var typeConfiguration = creationContext.getTypeConfiguration();
		final var csIdJdbcMapping = ((BasicValue) rootClass.getAuxiliaryColumn( CHANGESET_ID ).getValue())
				.resolve().getLegacyResolvedBasicType();
		final var modTypeJdbcMapping = resolveJdbcMapping( typeConfiguration, ModificationType.class );

		final var map = new HashMap<String, AuditMappingImpl.TableAuditInfo>();

		// Root table entry
		addTableAuditInfo(
				map,
				rootClass.getTable(),
				rootClass.getAuxiliaryTable(),
				rootClass,
				persister,
				csIdJdbcMapping,
				modTypeJdbcMapping,
				creationProcess
		);

		// For TABLE_PER_CLASS, prepare audit subquery generation context
		final List<String> extraColumns;
		if ( persister instanceof UnionSubclassEntityPersister ) {
			final var rootInfo = map.values().iterator().next();
			final var extras = new ArrayList<>( List.of(
					rootInfo.changesetIdMapping().getSelectionExpression(),
					rootInfo.modificationTypeMapping().getSelectionExpression()
			) );
			if ( rootInfo.invalidatingChangesetMapping() != null ) {
				extras.add( rootInfo.invalidatingChangesetMapping().getSelectionExpression() );
			}
			extraColumns = extras;
		}
		else {
			extraColumns = null;
		}

		// Secondary table entries (@SecondaryTable joins)
		for ( var join : rootClass.getSubclassJoinClosure() ) {
			if ( join.getAuxiliaryTable() != null ) {
				addTableAuditInfo(
						map,
						join.getTable(),
						join.getAuxiliaryTable(),
						join,
						persister,
						csIdJdbcMapping,
						modTypeJdbcMapping,
						creationProcess
				);
			}
		}

		// Join tables of one-to-one associations joined by the unowned side
		for ( var join : rootClass.getSubclassJoinClosure() ) {
			final var owningJoin = findOwningJoin( join, creationContext.getMetadata().getEntityBindings() );
			if ( owningJoin != null ) {
				// the owning side might belong to the same hierarchy
				final String tableName = persister.determineTableName( join.getTable() );
				map.put(
						tableName,
						createInverseTableAuditInfo(
								map.get( tableName ),
								join,
								owningJoin,
								rootClass,
								persister,
								csIdJdbcMapping,
								modTypeJdbcMapping,
								creationProcess
						)
				);
			}
		}

		// Subclass table entries (JOINED / TABLE_PER_CLASS)
		for ( var subclass : rootClass.getSubclasses() ) {
			if ( subclass.getAuxiliaryTable() != null ) {
				addTableAuditInfo(
						map,
						subclass.getTable(),
						subclass.getAuxiliaryTable(),
						subclass,
						persister,
						csIdJdbcMapping,
						modTypeJdbcMapping,
						creationProcess
				);
			}
			// For TABLE_PER_CLASS intermediate classes, build audit subquery inline
			if ( extraColumns != null && subclass.hasSubclasses() ) {
				addAuditSubquery( map, subclass, extraColumns, creationProcess );
			}
		}

		// Root's audit subquery
		if ( extraColumns != null && rootClass.hasSubclasses() ) {
			addAuditSubquery( map, rootClass, extraColumns, creationProcess );
		}

		return map;
	}

	private static void addAuditSubquery(
			@Nonnull Map<String, AuditMappingImpl.TableAuditInfo> map,
			@Nonnull PersistentClass bootClass,
			@Nonnull List<String> extraColumns,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		assert !bootClass.getSubclasses().isEmpty();
		final var unionPersister = (UnionSubclassEntityPersister)
				creationProcess.getEntityPersister( bootClass.getEntityName() );
		final var rootInfo = map.values().iterator().next();
		final String originalSubquery = unionPersister.getTableName();
		final String auditSubquery = unionPersister.generateAuxiliarySubquery(
				bootClass,
				extraColumns,
				creationProcess.getCreationContext().getMetadata()
		);
		map.put(
				originalSubquery,
				new AuditMappingImpl.TableAuditInfo(
						auditSubquery,
						rootInfo.changesetIdMapping(),
						rootInfo.modificationTypeMapping(),
						rootInfo.invalidatingChangesetMapping()
				)
		);
	}

	private static void addTableAuditInfo(
			@Nonnull Map<String, AuditMappingImpl.TableAuditInfo> map,
			@Nonnull Table originalTable,
			@Nonnull Table auditTable,
			@Nonnull AuxiliaryTableHolder holder,
			@Nonnull AbstractEntityPersister persister,
			@Nonnull JdbcMapping csIdJdbcMapping,
			@Nonnull JdbcMapping modTypeJdbcMapping,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final String originalTableName = persister.determineTableName( originalTable );
		final String auditTableName = persister.determineTableName( auditTable );
		// An audit row copies each column which its table shares with the table holding current data.
		// That includes the order column or map key column of an audited inverse collection,
		// and leaves out a column which the database computes again in the audit table.
		final var dialect = creationProcess.getCreationContext().getDialect();
		final List<String> copiedColumns = new ArrayList<>();
		for ( var column : auditTable.getColumns() ) {
			if ( column.getGeneratedAs() == null && originalTable.getColumn( column ) != null ) {
				copiedColumns.add( column.getQuotedName( dialect ) );
			}
		}
		map.put(
				originalTableName,
				createTableAuditInfo( auditTableName, holder, csIdJdbcMapping, modTypeJdbcMapping, copiedColumns, creationProcess )
		);
	}

	/**
	 * The audit info of the join table of a one-to-one association, for the unowned side.
	 * Its history is recorded in the audit table of the owning side, if there is one, and
	 * is read from there unless the unowned side is excluded from auditing.
	 *
	 * @param owningInfo the audit info for the owning side, if it belongs to the same hierarchy,
	 *        in which case both sides read the audit table, even if the unowned side is excluded
	 */
	@Nonnull
	private static AuditMappingImpl.TableAuditInfo createInverseTableAuditInfo(
			@Nullable AuditMappingImpl.TableAuditInfo owningInfo,
			@Nonnull Join join,
			@Nonnull Join owningJoin,
			@Nonnull RootClass rootClass,
			@Nonnull AbstractEntityPersister persister,
			@Nonnull JdbcMapping csIdJdbcMapping,
			@Nonnull JdbcMapping modTypeJdbcMapping,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var auditTable = owningJoin.getAuxiliaryTable();
		final boolean audited = auditTable != null
				&& join.getKey().getColumns().stream().allMatch( column -> auditTable.getColumn( column ) != null );
		if ( owningInfo != null ) {
			return !audited ? owningInfo
					: owningInfo.withInverseTableInfo( new AuditMappingImpl.InverseTableInfo(
							createOwnerAuditInfo(
									owningJoin,
									owningInfo.auditTableName(),
									persister,
									csIdJdbcMapping,
									modTypeJdbcMapping,
									creationProcess
							),
							true
					) );
		}
		else if ( audited && join.getProperties().stream().noneMatch( Property::isAuditedExcluded ) ) {
			final String tableName = persister.determineTableName( auditTable );
			return inverseTableAuditInfo(
					tableName,
					owningJoin,
					createOwnerAuditInfo( owningJoin, tableName, persister, csIdJdbcMapping, modTypeJdbcMapping, creationProcess ),
					csIdJdbcMapping,
					creationProcess
			);
		}
		else {
			return inverseTableAuditInfo(
					persister.determineTableName( join.getTable() ), rootClass, null, csIdJdbcMapping, creationProcess );
		}
	}

	@Nonnull
	private static AuditMappingImpl.TableAuditInfo inverseTableAuditInfo(
			@Nonnull String tableName,
			@Nonnull AuxiliaryTableHolder holder,
			@Nullable AuditMappingImpl.OwnerAuditInfo owner,
			@Nonnull JdbcMapping csIdJdbcMapping,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		return new AuditMappingImpl.TableAuditInfo(
				tableName,
				castNonNull( toSelectableMapping(
						tableName,
						holder.getAuxiliaryColumn( CHANGESET_ID ),
						csIdJdbcMapping,
						creationProcess
				) ),
				null,
				null,
				List.of(),
				new AuditMappingImpl.InverseTableInfo( owner, false )
		);
	}

	@Nonnull
	private static AuditMappingImpl.OwnerAuditInfo createOwnerAuditInfo(
			@Nonnull Join owningJoin,
			@Nonnull String joinTableName,
			@Nonnull AbstractEntityPersister persister,
			@Nonnull JdbcMapping csIdJdbcMapping,
			@Nonnull JdbcMapping modTypeJdbcMapping,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var owner = owningJoin.getPersistentClass();
		// the modification type is recorded in the audit table of the root class,
		// except that each concrete table of a union hierarchy records its own
		final var holder = owner instanceof UnionSubclass ? owner : owner.getRootClass();
		final String ownerTableName = persister.determineTableName( holder.getAuxiliaryTable() );
		return new AuditMappingImpl.OwnerAuditInfo(
				ownerTableName,
				keyMappings( joinTableName, owningJoin.getKey().getColumns(), creationProcess ),
				keyMappings( ownerTableName, holder.getIdentifier().getColumns(), creationProcess ),
				castNonNull( toSelectableMapping(
						ownerTableName,
						holder.getAuxiliaryColumn( CHANGESET_ID ),
						csIdJdbcMapping,
						creationProcess
				) ),
				castNonNull( toSelectableMapping(
						ownerTableName,
						holder.getAuxiliaryColumn( MODIFICATION_TYPE ),
						modTypeJdbcMapping,
						creationProcess
				) )
		);
	}

	@Nonnull
	private static List<SelectableMapping> keyMappings(
			@Nonnull String tableName,
			@Nonnull List<Column> columns,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final List<SelectableMapping> mappings = new ArrayList<>( columns.size() );
		for ( var column : columns ) {
			mappings.add( castNonNull(
					toSelectableMapping( tableName, column, column.getType(), creationProcess ) ) );
		}
		return List.copyOf( mappings );
	}

	@Nonnull
	private static AuditMappingImpl.TableAuditInfo createTableAuditInfo(
			@Nonnull String auditTableName,
			@Nonnull AuxiliaryTableHolder holder,
			@Nonnull JdbcMapping csIdJdbcMapping,
			@Nonnull JdbcMapping modTypeJdbcMapping,
			List<String> copiedColumns,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		return new AuditMappingImpl.TableAuditInfo(
				auditTableName,
				toSelectableMapping(
						auditTableName,
						holder.getAuxiliaryColumn( CHANGESET_ID ),
						csIdJdbcMapping,
						creationProcess
				),
				toSelectableMapping(
						auditTableName,
						holder.getAuxiliaryColumn( MODIFICATION_TYPE ),
						modTypeJdbcMapping,
						creationProcess
				),
				toSelectableMapping(
						auditTableName,
						holder.getAuxiliaryColumn( INVALIDATING_CHANGESET_ID ),
						csIdJdbcMapping,
						creationProcess
				),
				List.copyOf( copiedColumns ),
				null
		);
	}

	private static @Nullable SelectableMapping toSelectableMapping(
			@Nonnull String tableName,
			@Nullable Column column,
			@Nonnull JdbcMapping jdbcMapping,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		if ( column == null ) {
			return null;
		}
		else {
			return SelectableMappingImpl.from(
					tableName,
					column,
					column.isFormula() ? column.getText() : null,
					null,
					jdbcMapping,
					true,
					false,
					false,
					false,
					creationProcess.getCreationContext()
			);
		}
	}

	@Nonnull
	private static JdbcMapping resolveJdbcMapping(@Nonnull TypeConfiguration typeConfiguration, @Nonnull Class<?> javaType) {
		final var basicType = typeConfiguration.getBasicTypeForJavaType( javaType );
		return basicType != null ? basicType : typeConfiguration.standardBasicTypeForJavaType( javaType );
	}

	@Nullable
	@Override
	public AuditMapping createAuxiliaryMapping(
			@Nonnull PluralAttributeMapping pluralAttributeMapping,
			@Nonnull Collection bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var auditTable = bootDescriptor.getAuxiliaryTable();
		if ( auditTable == null ) {
			// No audit table for this collection (e.g. @OneToMany @JoinColumn --
			// the child entity's audit table handles FK auditing)
			return null;
		}
		// For a one-to-many with table-per-class inheritance the persister
		// refers to the union of the child tables when resolving the audit table.
		final var originalTableName = pluralAttributeMapping.getCollectionDescriptor().getTableName();
		final String auditTableName = getTableIdentifierExpression( auditTable, creationProcess );
		final var creationContext = creationProcess.getCreationContext();
		final var typeConfiguration = creationContext.getTypeConfiguration();
		final var csIdJdbcMapping = ((BasicValue) bootDescriptor.getAuxiliaryColumn( CHANGESET_ID ).getValue())
				.resolve().getLegacyResolvedBasicType();
		final var modTypeJdbcMapping = resolveJdbcMapping( typeConfiguration, ModificationType.class );
		return new AuditMappingImpl(
				Map.of(
						originalTableName,
						createTableAuditInfo(
								auditTableName,
								bootDescriptor,
								csIdJdbcMapping,
								modTypeJdbcMapping,
								List.of(),
								creationProcess
						)
				),
				pluralAttributeMapping,
				membershipColumns( bootDescriptor, creationProcess ),
				creationProcess
		);
	}

	private static List<String> membershipColumns(
			Collection collection,
			AuxiliaryMappingCreationContext context
	) {
		if ( !collection.isOneToMany() ) {
			return List.of();
		}
		final var dialect = context.getCreationContext().getDialect();
		final var columns = new ArrayList<String>();
		for ( var column : collection.getKey().getColumns() ) {
			columns.add( column.getQuotedName( dialect ) );
		}
		for ( var column : AuditHelper.writtenIndexColumns( collection ) ) {
			columns.add( column.getQuotedName( dialect ) );
		}
		return List.copyOf( columns );
	}

}
