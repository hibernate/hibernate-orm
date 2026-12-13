package org.hibernate.boot.model.internal;

import java.lang.annotation.Annotation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.audit.ChangesetListener;
import org.hibernate.audit.spi.ChangelogSupplier;
import org.hibernate.boot.mapping.internal.binders.StateManagementBindingPhase;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.context.MappingResolutionState;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionBuilder;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionDetails;
import org.hibernate.boot.mapping.internal.sources.BasicValueSource;
import org.hibernate.boot.model.naming.PhysicalNamingStrategy;
import org.hibernate.boot.model.naming.internal.ImplicitNamingSourceHelper;
import org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.mapping.AuxiliaryTableHolder;
import org.hibernate.mapping.Backref;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.DependantBasicValue;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PrimaryKey;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Stateful;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.TableOwner;
import org.hibernate.mapping.UnionSubclass;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.persister.state.internal.AuditStateManagement;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import static org.hibernate.annotations.Audited.Table.DEFAULT_CHANGESET_ID_COLUMN_NAME;
import static org.hibernate.annotations.Audited.Table.DEFAULT_INVALIDATING_CHANGESET_ID_COLUMN_NAME;
import static org.hibernate.annotations.Audited.Table.DEFAULT_MODIFICATION_TYPE_COLUMN_NAME;
import static org.hibernate.audit.AuditStrategy.VALIDITY;
import static org.hibernate.cfg.StateManagementSettings.AUDIT_STRATEGY;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.internal.util.StringHelper.nullIfBlank;
import static org.hibernate.metamodel.mapping.internal.CurrentState.readsCurrentState;

/**
 * Helper for building audit log tables in the boot model.
 */
public final class AuditHelper {
	public static final String CHANGESET_ID = "changesetId";
	public static final String MODIFICATION_TYPE = "modificationType";
	public static final String INVALIDATING_CHANGESET_ID = "invalidatingChangesetId";

	private static final String DEFAULT_TABLE_SUFFIX = "_AUD";

	private AuditHelper() {
	}

	public static void bindAuditTable(
			@Nullable Audited.Table auditTable,
			@Nonnull RootClass rootClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		bindAuditTable(
				auditTable,
				rootClass,
				auditTable == null ? "" : auditTable.name(),
				auditTable == null ? "" : auditTable.schema(),
				auditTable == null ? "" : auditTable.catalog(),
				context,
				bindingState
		);
		bindSubclassAuditTables( auditTable, rootClass, context, bindingState );
		bindSecondaryAuditTables( auditTable, rootClass, classDetails, context, bindingState );
	}

	/**
	 * Binds the audit table of a collection, or a middle audit table when given the entity
	 * referenced by a unidirectional {@code @OneToMany} join column. The column names come
	 * from the root's {@code @Audited.Table}, and the schema and catalog from the owning
	 * entity's, but not its table name. Each nonblank member of the {@code @Audited.Override}
	 * collection table wins over the member of the property's collection table.
	 */
	public static void bindCollectionAuditTable(
			@Nonnull Collection collection,
			@Nullable String oneToManyEntityName,
			@Nullable Audited.CollectionTable overrideAuditTable,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		final var owner = collection.getOwner();
		final var rootDetails = findClassDetails( owner.getRootClass(), context );
		final var auditTable =
				rootDetails == null
						? null
						: StateManagementBindingPhase.extract( Audited.Table.class, rootDetails, context );
		final var ownerAuditTable = entityAuditTable( owner, auditTable, context );
		final String name = collectionTableMember(
				Audited.CollectionTable::name,
				overrideAuditTable,
				collectionAuditTable,
				""
		);
		final String schema = collectionTableMember(
				Audited.CollectionTable::schema,
				overrideAuditTable,
				collectionAuditTable,
				ownerAuditTable == null ? "" : ownerAuditTable.schema()
		);
		final String catalog = collectionTableMember(
				Audited.CollectionTable::catalog,
				overrideAuditTable,
				collectionAuditTable,
				ownerAuditTable == null ? "" : ownerAuditTable.catalog()
		);
		if ( oneToManyEntityName == null ) {
			bindAuditTable( auditTable, collection, name, schema, catalog, context, bindingState );
		}
		else {
			bindOneToManyAuditTable(
					auditTable,
					collection,
					oneToManyEntityName,
					name,
					schema,
					catalog,
					context,
					bindingState
			);
		}
	}

	private static void bindAuditTable(
			@Nullable Audited.Table auditTable,
			@Nonnull Stateful auditable,
			@Nonnull String explicitAuditTableName,
			@Nonnull String auditSchema,
			@Nonnull String auditCatalog,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		final var collector = context.getMetadataCollector();
		final var table = auditable.getMainTable();
		final String csIdColumnName =
				auditTable == null ? DEFAULT_CHANGESET_ID_COLUMN_NAME : auditTable.changesetIdColumn();
		final String modTypeColumnName =
				auditTable == null ? DEFAULT_MODIFICATION_TYPE_COLUMN_NAME : auditTable.modificationTypeColumn();
		final boolean hasExplicitAuditTableName = !isBlank( explicitAuditTableName );
		final var auditLogTable = collector.addTable(
				isBlank( auditSchema ) ? table.getSchema() : auditSchema,
				isBlank( auditCatalog ) ? table.getCatalog() : auditCatalog,
				hasExplicitAuditTableName
						? explicitAuditTableName
						: collector.getLogicalTableName( table )
								+ DEFAULT_TABLE_SUFFIX,
				table.getSubselect(),
				table.isAbstract(),
				context,
				hasExplicitAuditTableName
						|| ImplicitNamingSourceHelper.tableName( table ).isExplicit()
		);
		collector.addTableNameBinding( ImplicitNamingSourceHelper.tableName( table ), auditLogTable );
		auditable.setStateManagementType( AuditStateManagement.class );

		// Defer audit column creation to a finalizer so the transaction
		// ID type is resolved after all entities are bound, including any
		// @Changelog contributed by mapping contributors
		bindingState.addStateManagementFinalizer(
				new AuditTableFinalizer(
						auditTable,
						auditable,
						table,
						auditLogTable,
						csIdColumnName,
						modTypeColumnName,
						context
				)
		);
	}

	private record AuditTableFinalizer(
			@Nullable Audited.Table auditTable,
			Stateful auditable,
			Table table,
			Table auditLogTable,
			String csIdColumnName,
			String modTypeColumnName,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			// Auto-exclude @Version property from audit tables
			if ( auditable instanceof RootClass rootClass && rootClass.isVersioned() ) {
				rootClass.getVersion().setAuditedExcluded( true );
			}
			// Resolve exclusions at finalization time so collection-managed FK columns
			// (added during collection binding) are detected
			final var excludedColumns = auditable instanceof RootClass rootClass
					? resolveExcludedColumns( rootClass, table )
					: Set.<PhysicalName>of();
			copyTableColumns( table, auditLogTable, excludedColumns, context );
			final var changesetIdColumn =
					createAuditColumn( csIdColumnName, getChangesetIdType( context ), auditLogTable, context );
			final var modificationTypeColumn =
					createAuditColumn( modTypeColumnName, Byte.class, auditLogTable, context );
			auditLogTable.addColumn( changesetIdColumn );
			auditLogTable.addColumn( modificationTypeColumn );
			if ( auditable instanceof Collection ) {
				// Collection audit PK: (REV, all_source_cols)
				createAuditPrimaryKey( auditLogTable, changesetIdColumn, table.getColumns() );
			}
			else {
				// Entity audit PK: (REV, entity_id_cols) from source table's PK
				createAuditPrimaryKey( auditLogTable, changesetIdColumn, table.getPrimaryKey().getColumns() );
			}
			enableAudit( auditable, auditLogTable, changesetIdColumn, modificationTypeColumn );
			createChangesetForeignKey( auditLogTable, changesetIdColumn, context );
			addTransactionEndColumns( auditTable, auditable, auditLogTable, context );
		}
	}

	private static void bindSecondaryAuditTables(
			@Nullable Audited.Table auditTable,
			@Nonnull RootClass rootClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		final String csIdColumnName =
				auditTable == null ? DEFAULT_CHANGESET_ID_COLUMN_NAME : auditTable.changesetIdColumn();
		bindingState.addStateManagementFinalizer( new SecondaryAuditTablesFinalizer(
				auditTable,
				rootClass,
				classDetails,
				csIdColumnName,
				context
		) );
	}

	private record SecondaryAuditTablesFinalizer(
			@Nullable Audited.Table auditTable,
			RootClass rootClass,
			ClassDetails classDetails,
			String csIdColumnName,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			for ( var join : rootClass.getSubclassJoinClosure() ) {
				final var owner = join.getPersistentClass();
				final var tableOwner = tableOwner( owner );
				final var ownerAuditTable = entityAuditTable( tableOwner, auditTable, context );
				final var sourceTable = join.getTable();
				final var secondaryAuditTable = createAuditTable(
						sourceTable,
						csIdColumnName,
						resolveExcludedColumns( owner, sourceTable ),
						ownerAuditTable == null ? null : nullIfBlank( ownerAuditTable.schema() ),
						ownerAuditTable == null ? null : nullIfBlank( ownerAuditTable.catalog() ),
						secondaryAuditTableName(
								sourceTable,
								owner == rootClass ? null : findClassDetails( owner, context ),
								classDetails,
								context
						),
						context
				);
				createAuditTableForeignKey(
						secondaryAuditTable,
						tableOwner.getEntityName(),
						tableOwner.getAuxiliaryTable()
				);
				// Secondary tables only get tx-id (no mod type, no REVEND)
				join.setAuxiliaryTable( secondaryAuditTable );
				join.addAuxiliaryColumn( CHANGESET_ID, secondaryAuditTable.getPrimaryKey().getColumn( 0 ) );
			}
		}
	}

	private static @Nullable String secondaryAuditTableName(
			@Nonnull Table secondaryTable,
			@Nullable ClassDetails subclassDetails,
			@Nonnull ClassDetails rootDetails,
			@Nonnull MetadataBuildingContext context) {
		final var candidates = subclassDetails == null
				? List.of( rootDetails )
				: List.of( subclassDetails, rootDetails );
		for ( var details : candidates ) {
			final var secondaryAuditTable = details.getNamedAnnotationUsage(
					Audited.SecondaryTable.class,
					secondaryTable.getName(),
					"secondaryTableName",
					context.getModelsContext()
			);
			if ( secondaryAuditTable != null ) {
				return secondaryAuditTable.secondaryAuditTableName();
			}
		}
		return null;
	}

	private static @Nonnull PersistentClass tableOwner(@Nonnull PersistentClass entity) {
		var tableOwner = entity;
		while ( !( tableOwner instanceof TableOwner ) ) {
			tableOwner = tableOwner.getSuperclass();
		}
		return tableOwner;
	}

	private static void bindSubclassAuditTables(
			@Nullable Audited.Table auditTable,
			@Nonnull RootClass rootClass,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		final String csIdColumnName;
		final String modTypeColumnName;
		if ( auditTable != null ) {
			csIdColumnName = auditTable.changesetIdColumn();
			modTypeColumnName = auditTable.modificationTypeColumn();
		}
		else {
			csIdColumnName = DEFAULT_CHANGESET_ID_COLUMN_NAME;
			modTypeColumnName = DEFAULT_MODIFICATION_TYPE_COLUMN_NAME;
		}
		// Defer since subclasses haven't been added to rootClass yet
		bindingState.addStateManagementFinalizer(
				new SubclassAuditTablesFinalizer( rootClass, auditTable, csIdColumnName, modTypeColumnName, context )
		);
	}

	private record SubclassAuditTablesFinalizer(
			RootClass rootClass,
			@Nullable Audited.Table auditTable,
			String csIdColumnName,
			String modTypeColumnName,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			bindSubclassAuditTables( rootClass, auditTable, csIdColumnName, modTypeColumnName, context );
		}
	}

	/**
	 * Create audit tables for direct subclasses of {@code parent},
	 * then recurse into their children.
	 */
	private static void bindSubclassAuditTables(
			@Nonnull PersistentClass parent,
			@Nullable Audited.Table auditTable,
			@Nonnull String csIdColumnName,
			@Nonnull String modTypeColumnName,
			@Nonnull MetadataBuildingContext context) {
		for ( var subclass : parent.getDirectSubclasses() ) {
			if ( subclass instanceof TableOwner ) {
				final var effective = entityAuditTable( subclass, auditTable, context );
				final var subclassAuditTable = createAuditTable(
						subclass.getTable(),
						csIdColumnName,
						resolveExcludedColumns( subclass, subclass.getTable() ),
						effective != null ? nullIfBlank( effective.schema() ) : null,
						effective != null ? nullIfBlank( effective.catalog() ) : null,
						// Only the subclass's own @Audited.Table names its audit table, never the root's
						effective != null && effective != auditTable ? nullIfBlank( effective.name() ) : null,
						context
				);
				subclass.addAuxiliaryColumn( CHANGESET_ID, subclassAuditTable.getPrimaryKey().getColumn( 0 ) );
				if ( subclass instanceof UnionSubclass ) {
					// TABLE_PER_CLASS: each table is self-contained, needs its own REVTYPE and REVEND
					final var modificationTypeColumn =
							createAuditColumn( modTypeColumnName,
									Byte.class, subclassAuditTable, context );
					subclassAuditTable.addColumn( modificationTypeColumn );
					subclass.addAuxiliaryColumn( MODIFICATION_TYPE, modificationTypeColumn );
					addTransactionEndColumns( auditTable, subclass, subclassAuditTable, context );
				}
				else {
					// JOINED: REVTYPE/REVEND only on root table; FK to parent audit table
					createAuditTableForeignKey(
							subclassAuditTable,
							parent.getEntityName(),
							parent.getAuxiliaryTable()
					);
				}
				subclass.setAuxiliaryTable( subclassAuditTable );
				// Recurse into this subclass's children
				bindSubclassAuditTables( subclass, auditTable, csIdColumnName, modTypeColumnName, context );
			}
		}
	}

	static void enableAudit(
			@Nonnull Stateful model,
			@Nonnull Table auditTable,
			@Nonnull Column changesetIdColumn,
			@Nonnull Column modificationTypeColumn) {
		model.setAuxiliaryTable( auditTable );
		model.addAuxiliaryColumn( CHANGESET_ID, changesetIdColumn );
		model.addAuxiliaryColumn( MODIFICATION_TYPE, modificationTypeColumn );
	}

	/**
	 * Create a middle audit table for unidirectional @OneToMany @JoinColumn.
	 * The table tracks collection membership with (parent_key, child_key, index, REV, REVTYPE),
	 * where the index is the order column or map key columns of a list or map.
	 * <p>
	 * The child entity's FK and index columns are on the child table, but from an entity
	 * model perspective the collection is part of the parent entity's state.
	 */
	private static void bindOneToManyAuditTable(
			@Nullable Audited.Table auditTable,
			@Nonnull Collection collection,
			@Nonnull String referencedEntityName,
			@Nonnull String explicitAuditTableName,
			@Nonnull String auditSchema,
			@Nonnull String auditCatalog,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		final var collector = context.getMetadataCollector();
		final var owner = collection.getOwner();
		final var referencedEntity = collector.getEntityBinding( referencedEntityName );
		final String csIdColumnName =
				auditTable == null ? DEFAULT_CHANGESET_ID_COLUMN_NAME : auditTable.changesetIdColumn();
		final String modTypeColumnName =
				auditTable == null ? DEFAULT_MODIFICATION_TYPE_COLUMN_NAME : auditTable.modificationTypeColumn();
		final var middleAuditTable = collector.addTable(
				isBlank( auditSchema ) ? owner.getTable().getSchema() : auditSchema,
				isBlank( auditCatalog ) ? owner.getTable().getCatalog() : auditCatalog,
				isBlank( explicitAuditTableName )
						? owner.getJpaEntityName() + "_" + referencedEntity.getJpaEntityName() + DEFAULT_TABLE_SUFFIX
						: explicitAuditTableName,
				null,
				false,
				context,
				false
		);
		collection.setStateManagementType( AuditStateManagement.class );
		bindingState.addStateManagementFinalizer( new OneToManyAuditTableFinalizer(
				auditTable,
				collection,
				referencedEntity,
				middleAuditTable,
				csIdColumnName,
				modTypeColumnName,
				context
		) );
	}

	private record OneToManyAuditTableFinalizer(
			@Nullable Audited.Table auditTable,
			Collection collection,
			PersistentClass referencedEntity,
			Table middleAuditTable,
			String csIdColumnName,
			String modTypeColumnName,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			final var keyColumns = new ArrayList<Column>();
			// Copy the FK columns (parent key) from the collection's key
			for ( var column : collection.getKey().getColumns() ) {
				keyColumns.add( copyColumnRemovingUnique( column, middleAuditTable, context ) );
			}
			// Copy the child identifier columns from the referenced entity
			for ( var column : referencedEntity.getKey().getColumns() ) {
				keyColumns.add( copyColumnRemovingUnique( column, middleAuditTable, context ) );
			}
			// Copy the order column or map key columns written by the collection
			for ( var column : writtenIndexColumns( collection ) ) {
				keyColumns.add( copyColumnRemovingUnique( column, middleAuditTable, context ) );
			}
			// Audit columns
			final var changesetIdColumn = createAuditColumn(
					csIdColumnName,
					getChangesetIdType( context ),
					middleAuditTable,
					context
			);
			final var modificationTypeColumn = createAuditColumn(
					modTypeColumnName,
					Byte.class,
					middleAuditTable,
					context
			);
			middleAuditTable.addColumn( changesetIdColumn );
			middleAuditTable.addColumn( modificationTypeColumn );
			createAuditPrimaryKey( middleAuditTable, changesetIdColumn, keyColumns );
			createChangesetForeignKey( middleAuditTable, changesetIdColumn, context );
			enableAudit( collection, middleAuditTable, changesetIdColumn, modificationTypeColumn );
			addTransactionEndColumns( auditTable, collection, middleAuditTable, context );
		}
	}

	/**
	 * The columns of the index of a list or map which are written by the collection:
	 * an order column or map key columns, but not a map key which is an attribute of
	 * the element.
	 */
	@Nonnull
	public static List<Column> writtenIndexColumns(@Nonnull Collection collection) {
		final List<Column> columns = new ArrayList<>();
		if ( collection instanceof IndexedCollection indexedCollection
				&& !indexedCollection.hasMapKeyProperty() ) {
			final var index = indexedCollection.getIndex();
			final boolean[] insertable = index.getColumnInsertability();
			final boolean[] updatable = index.getColumnUpdateability();
			final var selectables = index.getSelectables();
			for ( int i = 0; i < selectables.size(); i++ ) {
				if ( selectables.get( i ) instanceof Column column && ( insertable[i] || updatable[i] ) ) {
					columns.add( column );
				}
			}
		}
		return columns;
	}

	public static void bindChangelog(
			@Nonnull Changelog changelog,
			@Nonnull RootClass rootClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context,
			@Nonnull BindingState bindingState) {
		final var modelsContext = context.getModelsContext();

		// note : @Changelog currently requires @Entity as well

		// The entity must not be audited
		if ( classDetails.hasAnnotationUsage( Audited.class, modelsContext ) ) {
			throw new MappingException( "The @Changelog entity cannot be audited" );
		}

		// Scan class members (including supertypes) for @ChangesetId,
		// @Timestamp, and @ModifiedEntities. We need the names
		// and type eagerly to configure the supplier before audit table
		// second passes create the REV column.
		MemberDetails revNumberMember = null;
		MemberDetails revTimestampMember = null;
		MemberDetails modifiedEntityNamesMember = null;
		for ( var current = classDetails; current != null; current = current.getSuperClass() ) {
			for ( var member : current.getFields() ) {
				revNumberMember = checkAnnotation(
						member,
						revNumberMember,
						Changelog.ChangesetId.class,
						classDetails
				);
				revTimestampMember = checkAnnotation(
						member,
						revTimestampMember,
						Changelog.Timestamp.class,
						classDetails
				);
				modifiedEntityNamesMember = checkAnnotation(
						member,
						modifiedEntityNamesMember,
						Changelog.ModifiedEntities.class,
						classDetails
				);
			}
			for ( var member : current.getMethods() ) {
				revNumberMember = checkAnnotation(
						member,
						revNumberMember,
						Changelog.ChangesetId.class,
						classDetails
				);
				revTimestampMember = checkAnnotation(
						member,
						revTimestampMember,
						Changelog.Timestamp.class,
						classDetails
				);
				modifiedEntityNamesMember = checkAnnotation(
						member,
						modifiedEntityNamesMember,
						Changelog.ModifiedEntities.class,
						classDetails
				);
			}
		}

		if ( revNumberMember == null ) {
			throw new MappingException(
					"@Changelog '" + classDetails.getName()
							+ "' must have a property annotated with @Changelog.ChangesetId"
			);
		}
		if ( revTimestampMember == null ) {
			throw new MappingException(
					"@Changelog '" + classDetails.getName()
							+ "' must have a property annotated with @Changelog.Timestamp"
			);
		}

		// Configure the supplier eagerly
		final var listenerClass = changelog.listener();
		final var listener = listenerClass != ChangesetListener.class
				? context.getManagedBeanRegistry().getBean( listenerClass ).getBeanInstance()
				: null;
		final var supplier = new ChangelogSupplier<>(
				classDetails.toJavaClass(),
				revNumberMember.resolveAttributeName(),
				revTimestampMember.resolveAttributeName(),
				modifiedEntityNamesMember != null
						? modifiedEntityNamesMember.resolveAttributeName()
						: null, listener
		);
		final var revNumberType = revNumberMember.getType().determineRawClass().toJavaClass();
		context.getChangesetCoordinator().contributeIdentifierSupplier( supplier, revNumberType );

		// Defer validation (basic type, mapped as Hibernate property) and
		// unique constraint to second pass when entity properties are fully bound
		final String entityName = rootClass.getEntityName();
		final String revNumberName = revNumberMember.resolveAttributeName();
		final String revTimestampName = revTimestampMember.resolveAttributeName();
		bindingState.addStateManagementFinalizer(
				new ChangelogValidationFinalizer( entityName, revNumberName, revTimestampName, context )
		);
	}

	private record ChangelogValidationFinalizer(
			String entityName,
			String revNumberName,
			String revTimestampName,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			validateChangelog( entityName, revNumberName, revTimestampName, context );
		}
	}

	/**
	 * Check if a member has the given annotation. If found, validate no
	 * duplicate and return the member; otherwise return the existing value.
	 */
	@Nullable
	private static MemberDetails checkAnnotation(
			@Nonnull MemberDetails member,
			@Nullable MemberDetails existing,
			@Nonnull Class<? extends Annotation> annotationType,
			@Nonnull ClassDetails classDetails) {
		if ( member.hasDirectAnnotationUsage( annotationType ) ) {
			if ( existing != null ) {
				throw new MappingException(
						"@Changelog '" + classDetails.getName()
								+ "' has multiple members annotated with @"
								+ annotationType.getSimpleName()
				);
			}
			return member;
		}
		return existing;
	}

	/**
	 * Second-pass validation: verify {@code @Changelog.ChangesetId}
	 * and {@code @Changelog.Timestamp} are mapped as basic properties,
	 * and add a unique constraint on non-ID {@code @ChangesetId}.
	 */
	private static void validateChangelog(
			@Nonnull String entityName,
			@Nonnull String revNumberName,
			@Nonnull String revTimestampName,
			@Nonnull MetadataBuildingContext context) {
		final var entityBinding = context.getMetadataCollector().getEntityBinding( entityName );
		if ( entityBinding != null ) {
			final var revNumberProperty = requireBasicProperty(
					entityBinding,
					revNumberName,
					"@Changelog.ChangesetId"
			);
			requireBasicProperty( entityBinding, revTimestampName, "@Changelog.Timestamp" );
			// Add unique constraint on non-ID @ChangesetId
			if ( revNumberProperty != entityBinding.getIdentifierProperty() ) {
				for ( var column : revNumberProperty.getColumns() ) {
					column.setUnique( true );
				}
			}
		}
	}

	/**
	 * Validate that a named property exists and is mapped as a {@link BasicValue}.
	 */
	@Nonnull
	private static Property requireBasicProperty(
			@Nonnull PersistentClass entityBinding,
			@Nonnull String propertyName,
			@Nonnull String annotationName) {
		final Property property;
		try {
			property = entityBinding.getProperty( propertyName );
		}
		catch (MappingException e) {
			throw new MappingException(
					annotationName + " member '" + propertyName
							+ "' is not mapped as a property on @Changelog '"
							+ entityBinding.getEntityName() + "'"
			);
		}
		if ( !( property.getValue() instanceof BasicValue ) ) {
			throw new MappingException(
					annotationName + " property '" + entityBinding.getEntityName()
							+ "." + propertyName + "' must be a basic attribute"
			);
		}
		return property;
	}

	/**
	 * Create an audit table for the given source table: copy columns,
	 * add the REV column, create the composite PK, and add the
	 * REV -> REVINFO FK (if a changelog entity is configured).
	 */
	@Nonnull
	private static Table createAuditTable(
			@Nonnull Table sourceTable,
			@Nonnull String csIdColumnName,
			@Nonnull Set<PhysicalName> excludedColumns,
			@Nullable String schemaOverride,
			@Nullable String catalogOverride,
			@Nullable String customAuditTableName,
			@Nonnull MetadataBuildingContext context) {
		final var collector = context.getMetadataCollector();
		final String auditTableName =
				customAuditTableName != null
						? customAuditTableName
						: collector.getLogicalTableName( sourceTable ) + DEFAULT_TABLE_SUFFIX;
		final var auditTable = collector.addTable(
				schemaOverride != null ? schemaOverride : sourceTable.getSchema(),
				catalogOverride != null ? catalogOverride : sourceTable.getCatalog(),
				auditTableName,
				sourceTable.getSubselect(),
				sourceTable.isAbstract(),
				context,
				ImplicitNamingSourceHelper.tableName( sourceTable ).isExplicit()
		);
		copyTableColumns( sourceTable, auditTable, excludedColumns, context );
		final var revColumn = createAuditColumn( csIdColumnName, getChangesetIdType( context ), auditTable, context );
		auditTable.addColumn( revColumn );
		createAuditPrimaryKey( auditTable, revColumn, sourceTable.getPrimaryKey().getColumns() );
		createChangesetForeignKey( auditTable, revColumn, context );
		return auditTable;
	}

	private static void createAuditPrimaryKey(
			@Nonnull Table auditTable,
			@Nonnull Column changesetIdColumn,
			@Nonnull Iterable<Column> sourceKeyColumns) {
		final var pk = new PrimaryKey( auditTable );
		pk.addColumn( changesetIdColumn );
		for ( var sourceCol : sourceKeyColumns ) {
			pk.addColumn( auditTable.getColumn( sourceCol ) );
		}
		auditTable.setPrimaryKey( pk );
	}

	@Nonnull
	private static Class<?> getChangesetIdType(@Nonnull MetadataBuildingContext context) {
		return context.getChangesetCoordinator().getIdentifierType();
	}

	private static void copyTableColumns(
			@Nonnull Table sourceTable,
			@Nonnull Table targetTable,
			@Nonnull Set<PhysicalName> excludedColumns,
			@Nonnull MetadataBuildingContext context) {
		for ( var column : sourceTable.getColumns() ) {
			if ( !excludedColumns.contains( column.getPhysicalName() ) ) {
				copyColumnRemovingUnique( column, targetTable, context );
			}
		}
		for ( var collection : sourceTable.getAuditedInverseCollections() ) {
			for ( var column : writtenIndexColumns( collection ) ) {
				if ( targetTable.getColumn( column ) == null ) {
					// There is no current index to copy into a deletion revision.
					copyColumnRemovingUnique( column, targetTable, context ).setNullable( true );
				}
			}
		}
	}

	@Nonnull
	private static Column copyColumnRemovingUnique(
			@Nonnull Column sourceColumn,
			@Nonnull Table auditTable,
			@Nonnull MetadataBuildingContext context) {
		final var auditColumn = copyColumn( auditTable, sourceColumn );
		final var names = context.getMetadataCollector().getRelationalModelCorrespondences().columnNames();
		final var sourceTable = sourceColumn.getValue() == null ? null : sourceColumn.getValue().getColumnContainer();
		final var logical = names.findDeclarationName( sourceTable, sourceColumn );
		if ( logical != null ) {
			names.register( auditTable, logical, auditColumn );
		}
		removeUniqueConstraint( auditColumn );
		return auditColumn;
	}

	@Nonnull
	private static Column copyColumn(@Nonnull Table targetTable, @Nonnull Column column) {
		final var targetColumn = targetTable.getColumn( column );
		if ( targetColumn == null ) {
			final var columnCopy = column.clone();
			columnCopy.copy( column );
			targetTable.addColumn( columnCopy );
			return columnCopy;
		}
		else {
			targetColumn.copy( column );
			return targetColumn;
		}
	}

	private static void removeUniqueConstraint(@Nonnull Column column) {
		// Audit tables must not inherit unique constraints from the source,
		// since the same value can appear at different revisions
		column.setUnique( false );
		column.setUniqueKeyName( null );
	}

	@Nonnull
	private static Column createAuditColumn(
			@Nonnull String columnName,
			@Nonnull Class<?> javaType,
			@Nonnull Table table,
			@Nonnull MetadataBuildingContext context) {
		final var collector = context.getMetadataCollector();
		final var database = collector.getDatabase();
		final var column = new Column(
				resolveColumnName(
						columnName,
						database,
						context.getBuildingPlan().getPhysicalNamingStrategy()
				)
		);
		collector.getRelationalModelCorrespondences().columnNames().register(
				table,
				database.toLogicalName( columnName ),
				column
		);
		column.setNullable( false );
		if ( javaType == Instant.class ) {
			bindTimestampValue( column, table, context );
		}
		else {
			final var value = BasicValue.unregistered( context, table );
			column.setValue( value );
			value.addColumn( column );
			applyResolution( BasicValueResolutionDetails.create( value, BasicValueSource.stateManagement( javaType ) ), context );
		}
		return column;
	}

	/**
	 * Binds the value of an {@link Instant} changeset identifier column. The column of an
	 * audit table follows the type of the changeset identifier of the changelog entity, if
	 * there is one, and otherwise the type the dialect uses for an instant audit key.
	 */
	private static void bindTimestampValue(
			@Nonnull Column column,
			@Nonnull Table table,
			@Nonnull MetadataBuildingContext context) {
		final var key = getChangelogKey( context );
		if ( key != null ) {
			final var keyColumn = key.getColumns().get( 0 );
			column.setTemporalPrecision( keyColumn.getTemporalPrecision() );
			column.setSqlType( keyColumn.getSqlType() );
			final var value = new DependantBasicValue( context, table, (BasicValue) key.getValue(), false, false );
			column.setValue( value );
			value.addColumn( column );
			value.applyReferencedResolution( MappingResolutionState.from( context ) );
		}
		else {
			final var value = BasicValue.unregistered( context, table );
			column.setValue( value );
			value.addColumn( column );
			final var support = context.getMetadataCollector().getDatabase().getDialect().getTemporalTableSupport();
			column.setTemporalPrecision( support.getTemporalColumnPrecision() );
			final var details = BasicValueResolutionDetails.create( value, BasicValueSource.stateManagement( Instant.class ) );
			final var preferredType =
					context.getTypeConfiguration().getJdbcTypeRegistry()
							.getDescriptor( context.getBuildingPlan().getPreferredSqlTypeCodeForInstant() );
			final var keyType = auditInstantJdbcType( context );
			if ( keyType != preferredType ) {
				details.setExplicitJdbcType( keyType );
			}
			applyResolution( details, context );
		}
	}

	private static void applyResolution(
			@Nonnull BasicValueResolutionDetails details,
			@Nonnull MetadataBuildingContext context
	) {
		BasicValueResolutionBuilder.applyResolution(
				details,
				context.getServiceComponents(),
				MappingResolutionState.from( context )
		);
	}

	private static JdbcType auditInstantJdbcType(MetadataBuildingContext context) {
		final var support = context.getJdbcServices().getDialect().getTemporalTableSupport();
		final var preferredType = context.getTypeConfiguration().getJdbcTypeRegistry()
				.getDescriptor( context.getBuildingPlan().getPreferredSqlTypeCodeForInstant() );
		final var preserving = MetadataBuildingContext.isTemporalPreservationEnabled( context.getServiceRegistry() )
				&& !support.supportsPreservedInstantAsTemporalColumn()
				? support.getPreservedInstantJdbcTypeForTemporalColumn()
				: null;
		return preserving != null ? preserving : support.getInstantAuditKeyJdbcType( preferredType );
	}

	@Nonnull
	private static PhysicalName resolveColumnName(
			@Nonnull String name,
			@Nonnull Database database,
			@Nonnull PhysicalNamingStrategy physicalNamingStrategy) {
		return PhysicalNamingStrategyHelper.resolve(
				PhysicalNamingStrategyHelper.logicalName( database.toIdentifier( name ) ),
				database.getJdbcEnvironment(),
				physicalNamingStrategy::toPhysicalColumnName,
				"column",
				false
		);
	}

	private static boolean isValidityStrategy(@Nonnull MetadataBuildingContext context) {
		return context.getAuditStrategy() == VALIDITY;
	}

	private static void addTransactionEndColumns(
			@Nullable Audited.Table auditTableAnnotation,
			@Nonnull AuxiliaryTableHolder holder,
			@Nonnull Table auditTable,
			@Nonnull MetadataBuildingContext context) {
		if ( isValidityStrategy( context ) ) {
			final var revEndColumn =
					createAuditColumn(
							auditTableAnnotation == null
									? DEFAULT_INVALIDATING_CHANGESET_ID_COLUMN_NAME
									: auditTableAnnotation.invalidatingChangesetIdColumn(),
							getChangesetIdType( context ), auditTable, context );
			revEndColumn.setNullable( true );
			auditTable.addColumn( revEndColumn );
			holder.addAuxiliaryColumn( INVALIDATING_CHANGESET_ID, revEndColumn );
			createChangesetForeignKey( auditTable, revEndColumn, context );
		}
	}

	/**
	 * Create a FK from the audit table's REV (or REVEND) column to the
	 * changelog entity's changeset identifier. Only applies when {@code @Changelog}
	 * is configured.
	 */
	private static void createChangesetForeignKey(
			@Nonnull Table auditTable,
			@Nonnull Column revColumn,
			@Nonnull MetadataBuildingContext context) {
		final var key = getChangelogKey( context );
		if ( key != null ) {
			final var changelog = key.getPersistentClass();
			final var fk = auditTable.createForeignKey(
					null,
					List.of( revColumn ),
					changelog.getEntityName(),
					null,
					null,
					key == changelog.getIdentifierProperty() ? null : key.getColumns()
			);
			if ( key.getValue().getColumnContainer() instanceof Table keyTable ) {
				fk.setReferencedTable( keyTable );
			}
		}
	}

	/**
	 * Create a FK from one audit table's PK to another audit table's PK.
	 * Used for JOINED inheritance (child_aud -> parent_aud) and
	 * {@code @SecondaryTable} (secondary_aud -> primary_aud).
	 */
	private static void createAuditTableForeignKey(
			@Nonnull Table sourceAuditTable,
			@Nonnull String rootEntityName,
			@Nonnull Table referencedAuditTable) {
		final var fk = sourceAuditTable.createForeignKey(
				null,
				new ArrayList<>( sourceAuditTable.getPrimaryKey().getColumns() ),
				rootEntityName,
				null,
				null,
				null
		);
		fk.setReferencedTable( referencedAuditTable );
	}

	private static @Nullable Property getChangelogKey(@Nonnull MetadataBuildingContext context) {
		final var supplier = ChangelogSupplier.resolve( context.getServiceRegistry() );
		return supplier == null
				? null
				: requireBasicProperty(
						getEntityBinding( context, supplier ),
						supplier.getChangesetIdProperty(),
						"@Changelog.ChangesetId"
				);
	}

	@Nonnull
	private static PersistentClass getEntityBinding(
			@Nonnull MetadataBuildingContext context,
			@Nonnull ChangelogSupplier<?> supplier) {
		final String entityName = supplier.getChangelogClass().getName();
		final var binding =
				context.getMetadataCollector()
						.getEntityBinding( entityName );
		if ( binding == null ) {
			throw new HibernateException( "No changelog entity: " + entityName );
		}
		return binding;
	}

	/**
	 * The {@code @Audited.Table} determining the schema and catalog of the audit table
	 * holding the state of the given entity: the annotation declared directly by the
	 * entity owning its table (the entity itself, or its nearest superclass owning a
	 * table for a SINGLE_TABLE subclass), otherwise the root's. Annotations of other
	 * superclasses do not apply.
	 */
	private static @Nullable Audited.Table entityAuditTable(
			@Nonnull PersistentClass entity,
			@Nullable Audited.Table rootAuditTable,
			@Nonnull MetadataBuildingContext context) {
		final var classDetails = findClassDetails( tableOwner( entity ), context );
		final var ownAuditTable =
				classDetails == null ? null : classDetails.getDirectAnnotationUsage( Audited.Table.class );
		return ownAuditTable == null ? rootAuditTable : ownAuditTable;
	}

	private static @Nullable ClassDetails findClassDetails(
			@Nonnull PersistentClass entity,
			@Nonnull MetadataBuildingContext context) {
		final String className = entity.getClassName();
		return className == null
				? null
				: context.getModelsContext().getClassDetailsRegistry()
						.findClassDetails( className );
	}

	private static @Nonnull String collectionTableMember(
			@Nonnull Function<Audited.CollectionTable, String> member,
			@Nullable Audited.CollectionTable overrideAuditTable,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull String defaultValue) {
		if ( overrideAuditTable != null && !isBlank( member.apply( overrideAuditTable ) ) ) {
			return member.apply( overrideAuditTable );
		}
		else if ( collectionAuditTable != null && !isBlank( member.apply( collectionAuditTable ) ) ) {
			return member.apply( collectionAuditTable );
		}
		else {
			return defaultValue;
		}
	}

	/**
	 * The nearest {@code @Audited.Override} of the named property declared by the owner
	 * entity or its mapped superclasses.
	 */
	public static @Nullable Audited.Override findAuditOverride(
			@Nonnull String propertyName,
			@Nonnull PersistentClass owner,
			@Nonnull MetadataBuildingContext context) {
		final var modelsContext = context.getModelsContext();
		final var superEntity = owner.getSuperclass();
		for ( var current = findClassDetails( owner, context );
				current != null && ( superEntity == null || !current.getName().equals( superEntity.getClassName() ) );
				current = current.getSuperClass() ) {
			final var override = current.getNamedAnnotationUsage(
					Audited.Override.class,
					propertyName,
					"name",
					modelsContext
			);
			if ( override != null ) {
				return override;
			}
		}
		return null;
	}

	/**
	 * Validates the {@code @Audited.Override}s of an entity of an audited hierarchy and of
	 * its mapped superclasses, and applies the nearest override of each property to its
	 * boot model. The search stops at the nearest entity superclass, whose overrides are
	 * applied on its own account, so that an override may only target a property the entity
	 * owns.
	 */
	public static void applyAuditOverrides(
			@Nonnull PersistentClass persistentClass,
			@Nonnull MetadataBuildingContext context) {
		if ( persistentClass.getRootClass().getStateManagementType() != AuditStateManagement.class ) {
			// Only collection overrides take effect here (see StateManagementBindingPhase), and
			// nothing is validated, since a mapped superclass may be shared with audited entities
			return;
		}
		final var modelsContext = context.getModelsContext();
		final var superEntity = persistentClass.getSuperclass();
		final Set<String> applied = new HashSet<>();
		for ( var current = findClassDetails( persistentClass, context );
				current != null && ( superEntity == null || !current.getName().equals( superEntity.getClassName() ) );
				current = current.getSuperClass() ) {
			final var declaringClass = current;
			final Set<String> declared = new HashSet<>();
			current.forEachAnnotationUsage( Audited.Override.class, modelsContext, override -> {
				final String name = override.name();
				if ( isBlank( name ) ) {
					throw new MappingException( "Blank @Audited.Override property name '" + name
							+ "' on class '" + declaringClass.getName() + "'" );
				}
				if ( !declared.add( name ) ) {
					throw new MappingException( "Duplicate @Audited.Override of property '" + name
							+ "' on class '" + declaringClass.getName() + "'" );
				}
				if ( !persistentClass.hasProperty( name ) ) {
					throw new MappingException( "Unknown @Audited.Override property '" + name
							+ "' on class '" + declaringClass.getName() + "'" );
				}
				final var property = persistentClass.getProperty( name );
				if ( property == persistentClass.getIdentifierProperty() || property == persistentClass.getVersion() ) {
					throw new MappingException( "@Audited.Override of identifier or version property '" + name
							+ "' on class '" + declaringClass.getName() + "'" );
				}
				// The property of an entity superclass is shared with it and its other subclasses.
				// A generic specialization is the entity's copy of a generic property of its superclass.
				final var owner = property.isGenericSpecialization()
						? persistentClass.getSuperclass()
						: property.getPersistentClass();
				if ( owner != persistentClass ) {
					throw new MappingException( "@Audited.Override of property '" + name
							+ "' on class '" + declaringClass.getName() + "' inherited from entity '"
							+ owner.getEntityName() + "'" );
				}
				if ( applied.add( name ) ) {
					property.setAuditedExcluded( override.excluded() );
					if ( override.excluded() ) {
						// Like @Audited.Excluded
						property.setOptimisticLocked( false );
					}
				}
			} );
		}
	}

	@Nonnull
	private static Set<PhysicalName> resolveExcludedColumns(@Nonnull PersistentClass owner, @Nonnull Table table) {
		final Set<PhysicalName> auditedColumns = new HashSet<>();
		collectPropertyColumns( owner, table, auditedColumns );
		if ( !( owner instanceof UnionSubclass ) ) {
			for ( var subclass : owner.getSubclasses() ) {
				if ( !( subclass instanceof UnionSubclass ) ) {
					collectPropertyColumns( subclass, table, auditedColumns );
				}
			}
		}
		for ( var column : table.getPrimaryKey().getColumns() ) {
			auditedColumns.add( column.getPhysicalName() );
		}
		final var rootClass = owner.getRootClass();
		if ( table == rootClass.getTable() && rootClass.getDiscriminator() != null ) {
			for ( var column : rootClass.getDiscriminator().getColumns() ) {
				auditedColumns.add( column.getPhysicalName() );
			}
		}
		final Set<PhysicalName> excluded = new HashSet<>();
		for ( var column : table.getColumns() ) {
			if ( !auditedColumns.contains( column.getPhysicalName() ) ) {
				excluded.add( column.getPhysicalName() );
			}
		}
		return excluded;
	}

	private static void collectPropertyColumns(
			@Nonnull PersistentClass persistentClass,
			@Nonnull Table table,
			@Nonnull Set<PhysicalName> auditedColumns) {
		for ( var property : persistentClass.getPropertyClosure() ) {
			if ( mapsTable( persistentClass, property, table )
					&& !( property instanceof Backref )
					&& !property.isAuditedExcluded() ) {
				for ( var column : property.getColumns() ) {
					auditedColumns.add( column.getPhysicalName() );
					// The blind index of an encrypted column is audited along with it
					if ( column.getIndexColumn() != null ) {
						auditedColumns.add( column.getIndexColumn().getPhysicalName() );
					}
				}
			}
		}
	}

	private static boolean mapsTable(
			@Nonnull PersistentClass persistentClass,
			@Nonnull Property property,
			@Nonnull Table table) {
		// A TABLE_PER_CLASS table holds the columns of every property mapped to a table of its
		// hierarchy, including generic specializations, whose value keeps the superclass table
		final var propertyTable = property.getValue().getColumnContainer();
		return propertyTable == table
				|| persistentClass instanceof UnionSubclass && persistentClass.getTable() == table
						&& persistentClass.getTableClosure().contains( propertyTable );
	}

	// --- Runtime helpers ---

	/**
	 * Whether the given fetchable is excluded from auditing and the
	 * current context is loading from an audit table. Returns
	 * {@code false} immediately when there is no temporal identifier
	 * (the common case for non-audit queries).
	 */
	public static boolean isFetchableAuditExcluded(
			@Nonnull FetchParent fetchParent,
			@Nonnull Fetchable fetchable,
			@Nonnull SqlAstCreationState creationState) {
		final var influencers = creationState.getLoadQueryInfluencers();
		if ( influencers.getTemporalIdentifier() == null ) {
			return false;
		}
		final var attr = fetchable.asAttributeMapping();
		if ( attr != null
				&& attr.getStateArrayPosition() >= 0
				&& attr.getDeclaringType() instanceof EntityMappingType entityMappingType ) {
			final var persister = entityMappingType.getEntityPersister();
			return persister.getAuditMapping() != null
					&& persister.isPropertyAuditedExcluded( attr.getStateArrayPosition() )
					&& !readsCurrentState(
							creationState.getFromClauseAccess().findTableGroup( fetchParent.getNavigablePath() ),
							creationState );
		}
		return false;
	}

	@Nonnull
	public static AuditStrategy determineAuditStrategy(@Nonnull Map<String, Object> configurationSettings) {
		final Object setting = configurationSettings.get( AUDIT_STRATEGY );
		if ( setting instanceof AuditStrategy auditStrategy ) {
			return auditStrategy;
		}
		else if ( setting instanceof String string ) {
			for ( var strategy : AuditStrategy.values() ) {
				if ( strategy.name().equalsIgnoreCase( string ) ) {
					return strategy;
				}
			}
		}
		return AuditStrategy.DEFAULT;
	}
}
