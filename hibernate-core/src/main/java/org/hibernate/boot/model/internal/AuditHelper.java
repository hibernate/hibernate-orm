package org.hibernate.boot.model.internal;

import java.lang.annotation.Annotation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.audit.ChangesetListener;
import org.hibernate.audit.spi.ChangelogSupplier;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.PhysicalNamingStrategy;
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
import org.hibernate.resource.beans.spi.ManagedBeanRegistry;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.temporal.spi.ChangesetCoordinator;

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

	static void bindAuditTable(
			@Nullable Audited.Table auditTable,
			@Nonnull RootClass rootClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context) {
		bindAuditTable( auditTable, null, rootClass, context );
		bindSecondaryAuditTables( auditTable, rootClass, classDetails, context );
		bindSubclassAuditTables( auditTable, rootClass, context );
	}

	static void bindAuditTable(
			@Nullable Audited.Table auditTable,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull Collection collection,
			@Nonnull MetadataBuildingContext context) {
		bindAuditTable( auditTable, collectionAuditTable, (Stateful) collection, context );
	}

	private static void bindAuditTable(
			@Nullable Audited.Table auditTable,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull Stateful auditable,
			@Nonnull MetadataBuildingContext context) {
		final var collector = context.getMetadataCollector();
		final var table = auditable.getMainTable();
		final String explicitAuditTableName =
				collectionAuditTable != null ? collectionAuditTable.name()
						: auditable instanceof Collection || auditTable == null ? "" : auditTable.name();
		final String auditSchema;
		final String auditCatalog;
		final String csIdColumnName;
		final String modTypeColumnName;
		if ( auditTable != null ) {
			auditSchema = auditTable.schema();
			auditCatalog = auditTable.catalog();
			csIdColumnName = auditTable.changesetIdColumn();
			modTypeColumnName = auditTable.modificationTypeColumn();
		}
		else {
			auditSchema = "";
			auditCatalog = "";
			csIdColumnName = DEFAULT_CHANGESET_ID_COLUMN_NAME;
			modTypeColumnName = DEFAULT_MODIFICATION_TYPE_COLUMN_NAME;
		}
		final String schema =
				collectionAuditTable != null && !isBlank( collectionAuditTable.schema() )
						? collectionAuditTable.schema()
						: !isBlank( auditSchema ) ? auditSchema : table.getSchema();
		final String catalog =
				collectionAuditTable != null && !isBlank( collectionAuditTable.catalog() )
						? collectionAuditTable.catalog()
						: !isBlank( auditCatalog ) ? auditCatalog : table.getCatalog();
		final boolean hasExplicitAuditTableName = !isBlank( explicitAuditTableName );
		final var auditLogTable = collector.addTable(
				schema,
				catalog,
				hasExplicitAuditTableName
						? explicitAuditTableName
						: collector.getLogicalTableName( table )
								+ DEFAULT_TABLE_SUFFIX,
				table.getSubselect(),
				table.isAbstract(),
				context,
				hasExplicitAuditTableName
						|| table.getNameIdentifier().isExplicit()
		);
		collector.addTableNameBinding( table.getNameIdentifier(), auditLogTable );

		// Defer audit column creation to a second pass so the transaction
		// ID type is resolved after all entities are bound, including any
		// @Changelog contributed by mapping contributors
		collector.addSecondPass( (OptionalDeterminationSecondPass) ignored -> {
			// Auto-exclude @Version property from audit tables
			if ( auditable instanceof RootClass rootClass && rootClass.isVersioned() ) {
				rootClass.getVersion().setAuditedExcluded( true );
			}
			// Resolve exclusions at second-pass time so collection-managed FK columns
			// (added during collection binding) are detected
			final var excludedColumns = auditable instanceof RootClass rootClass
					? resolveExcludedColumns( rootClass )
					: Set.<String>of();
			copyTableColumns( table, auditLogTable, excludedColumns );
			final var changesetIdColumn =
					createAuditColumn( csIdColumnName,
							getChangesetIdType( context ), auditLogTable, context );
			final var modificationTypeColumn =
					createAuditColumn( modTypeColumnName,
							Byte.class, auditLogTable, context );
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
		} );
	}

	private static void bindSecondaryAuditTables(
			@Nullable Audited.Table auditTable,
			@Nonnull RootClass rootClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context) {
		final String csIdColumnName;
		final String auditSchema;
		final String auditCatalog;
		if ( auditTable != null ) {
			csIdColumnName = auditTable.changesetIdColumn();
			auditSchema = auditTable.schema();
			auditCatalog = auditTable.catalog();
		}
		else {
			csIdColumnName = DEFAULT_CHANGESET_ID_COLUMN_NAME;
			auditSchema = null;
			auditCatalog = null;
		}
		final Map<String, String> secondaryAuditTableNames = new HashMap<>();
		classDetails.forEachAnnotationUsage(
				Audited.SecondaryTable.class,
				context.getBootstrapContext().getModelsContext(),
				sat -> secondaryAuditTableNames.put( sat.secondaryTableName(), sat.secondaryAuditTableName() )
		);
		context.getMetadataCollector().addSecondPass( (OptionalDeterminationSecondPass) ignored -> {
			for ( var join : rootClass.getJoins() ) {
				final var sourceTable = join.getTable();
				final String customName = secondaryAuditTableNames.get( sourceTable.getName() );
				final var secondaryAuditTable = createAuditTable(
						sourceTable,
						csIdColumnName,
						resolveExcludedColumns( join.getProperties() ),
						nullIfBlank( auditSchema ),
						nullIfBlank( auditCatalog ),
						customName,
						context
				);
				createAuditTableForeignKey( secondaryAuditTable, rootClass.getEntityName(), rootClass.getAuxiliaryTable() );
				// Secondary tables only get tx-id (no mod type, no REVEND)
				join.setAuxiliaryTable( secondaryAuditTable );
				join.addAuxiliaryColumn( CHANGESET_ID, secondaryAuditTable.getPrimaryKey().getColumn( 0 ) );
			}
		} );
	}

	private static void bindSubclassAuditTables(
			@Nullable Audited.Table auditTable,
			@Nonnull RootClass rootClass,
			@Nonnull MetadataBuildingContext context) {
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
		// Defer to second pass since subclasses haven't been added to rootClass yet
		context.getMetadataCollector().addSecondPass( (OptionalDeterminationSecondPass) ignored ->
				bindSubclassAuditTables(
						rootClass,
						auditTable,
						csIdColumnName,
						modTypeColumnName,
						context
				)
		);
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
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		for ( var subclass : parent.getDirectSubclasses() ) {
			if ( subclass instanceof TableOwner ) {
				// Check if the subclass has its own @Audited.Table for table name/schema/catalog override
				final var subclassDetails = modelsContext.getClassDetailsRegistry()
						.getClassDetails( subclass.getClassName() );
				final var subclassTable = subclassDetails.getDirectAnnotationUsage( Audited.Table.class );
				final var effective = subclassTable != null ? subclassTable : auditTable;
				final var subclassAuditTable = createAuditTable(
						subclass.getTable(),
						csIdColumnName,
						resolveExcludedColumns( subclass.getPropertyClosure() ),
						effective != null ? nullIfBlank( effective.schema() ) : null,
						effective != null ? nullIfBlank( effective.catalog() ) : null,
						effective != null ? nullIfBlank( effective.name() ) : null,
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
		model.setStateManagementType( AuditStateManagement.class );
	}

	/**
	 * Create a middle audit table for unidirectional @OneToMany @JoinColumn.
	 * The table tracks collection membership with (parent_key, child_key, index, REV, REVTYPE),
	 * where the index is the order column or map key columns of a list or map.
	 * <p>
	 * The child entity's FK and index columns are on the child table, but from an entity
	 * model perspective the collection is part of the parent entity's state.
	 */
	static void bindOneToManyAuditTable(
			@Nullable Audited.Table auditTable,
			@Nonnull Collection collection,
			@Nonnull String referencedEntityName,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull MetadataBuildingContext context) {
		final var collector = context.getMetadataCollector();
		final var ownerTable = collection.getOwner().getTable();

		// Table name: @Audited.CollectionTable name, or {OwnerJpaEntityName}_{ChildJpaEntityName}_AUD
		final var referencedEntity = collector.getEntityBinding( referencedEntityName );
		final String auditTableName =
				auditTableName( collection, collectionAuditTable, referencedEntity );

		final String auditSchema;
		final String auditCatalog;
		final String csIdColumnName;
		final String modTypeColumnName;
		if ( auditTable != null ) {
			auditSchema = auditTable.schema();
			auditCatalog = auditTable.catalog();
			csIdColumnName = auditTable.changesetIdColumn();
			modTypeColumnName = auditTable.modificationTypeColumn();
		}
		else {
			auditSchema = "";
			auditCatalog = "";
			csIdColumnName = DEFAULT_CHANGESET_ID_COLUMN_NAME;
			modTypeColumnName = DEFAULT_MODIFICATION_TYPE_COLUMN_NAME;
		}
		final String schema =
				collectionAuditTable != null && !isBlank( collectionAuditTable.schema() )
						? collectionAuditTable.schema()
						: !isBlank( auditSchema ) ? auditSchema : ownerTable.getSchema();
		final String catalog =
				collectionAuditTable != null && !isBlank( collectionAuditTable.catalog() )
						? collectionAuditTable.catalog()
						: !isBlank( auditCatalog ) ? auditCatalog : ownerTable.getCatalog();
		final var middleAuditTable = collector.addTable(
				schema,
				catalog,
				auditTableName,
				null,
				false,
				context,
				false
		);
		collector.addSecondPass( (OptionalDeterminationSecondPass) ignored -> {
			final var keyColumns = new ArrayList<Column>();
			// Copy the FK columns (parent key) from the collection's key
			for ( var column : collection.getKey().getColumns() ) {
				keyColumns.add( copyColumnRemovingUnique( column, middleAuditTable ) );
			}
			// Copy the child identifier columns from the referenced entity
			for ( var column : referencedEntity.getKey().getColumns() ) {
				keyColumns.add( copyColumnRemovingUnique( column, middleAuditTable ) );
			}
			// Copy the order column or map key columns written by the collection
			for ( var column : writtenIndexColumns( collection ) ) {
				keyColumns.add( copyColumnRemovingUnique( column, middleAuditTable ) );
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
		} );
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

	@Nonnull
	private static String auditTableName(
			@Nonnull Collection collection,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull PersistentClass referencedEntity) {
		if ( collectionAuditTable != null && !isBlank( collectionAuditTable.name() ) ) {
			return collectionAuditTable.name();
		}
		else {
			final String ownerSimpleName = collection.getOwner().getJpaEntityName();
			final String childSimpleName = referencedEntity.getJpaEntityName();
			return ownerSimpleName + "_" + childSimpleName + DEFAULT_TABLE_SUFFIX;
		}
	}

	static void bindChangelog(
			@Nonnull Changelog changelog,
			@Nonnull RootClass rootClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context) {
		final var modelsContext = context.getBootstrapContext().getModelsContext();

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
		final var serviceRegistry = context.getBootstrapContext().getServiceRegistry();
		final var listenerClass = changelog.listener();
		final var listener = listenerClass != ChangesetListener.class
				? serviceRegistry.requireService( ManagedBeanRegistry.class )
						.getBean( listenerClass ).getBeanInstance()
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
		serviceRegistry.requireService( ChangesetCoordinator.class )
				.contributeIdentifierSupplier( supplier, revNumberType );

		// Defer validation (basic type, mapped as Hibernate property) and
		// unique constraint to second pass when entity properties are fully bound
		final String entityName = rootClass.getEntityName();
		final String revNumberName = revNumberMember.resolveAttributeName();
		final String revTimestampName = revTimestampMember.resolveAttributeName();
		context.getMetadataCollector().addSecondPass( (OptionalDeterminationSecondPass) ignored ->
				validateChangelog( entityName, revNumberName, revTimestampName, context )
		);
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
		final var entityBinding =
				context.getMetadataCollector()
						.getEntityBinding( entityName );
		if ( entityBinding != null ) {
			final var revNumberProperty =
					requireBasicProperty( entityBinding, revNumberName,
							"@Changelog.ChangesetId" );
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
			@Nonnull Set<String> excludedColumns,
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
				sourceTable.getNameIdentifier().isExplicit()
		);
		copyTableColumns( sourceTable, auditTable, excludedColumns );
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
		return context.getBootstrapContext().getServiceRegistry()
				.requireService( ChangesetCoordinator.class )
				.getIdentifierType();
	}

	private static void copyTableColumns(
			@Nonnull Table sourceTable,
			@Nonnull Table targetTable,
			@Nonnull Set<String> excludedColumns) {
		for ( var column : sourceTable.getColumns() ) {
			if ( !excludedColumns.contains( column.getCanonicalName() ) ) {
				copyColumnRemovingUnique( column, targetTable );
			}
		}
		for ( var collection : sourceTable.getAuditedInverseCollections() ) {
			for ( var column : writtenIndexColumns( collection ) ) {
				if ( targetTable.getColumn( column ) == null ) {
					// There is no current index to copy into a deletion revision.
					copyColumnRemovingUnique( column, targetTable ).setNullable( true );
				}
			}
		}
	}

	@Nonnull
	private static Column copyColumnRemovingUnique(@Nonnull Column sourceColumn, @Nonnull Table auditTable) {
		final var auditColumn = copyColumn( auditTable, sourceColumn );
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
		final var column = new Column();
		column.setNullable( false );
		final var value = javaType == Instant.class
				? createTimestampValue( column, table, context )
				: new BasicValue( context, table );
		value.setImplicitJavaTypeAccess( typeConfiguration -> javaType );
		value.addColumn( column );

		final var database = context.getMetadataCollector().getDatabase();
		setColumnName( columnName, column, database,
				context.getBuildingOptions().getPhysicalNamingStrategy() );
		return column;
	}

	@Nonnull
	private static BasicValue createTimestampValue(
			@Nonnull Column column,
			@Nonnull Table table,
			@Nonnull MetadataBuildingContext context) {
		final var key = getChangelogKey( context );
		if ( key != null ) {
			final var keyColumn = key.getColumns().get( 0 );
			column.setTemporalPrecision( keyColumn.getTemporalPrecision() );
			column.setSqlType( keyColumn.getSqlType() );
			return new DependantBasicValue( context, table, (BasicValue) key.getValue(), false, false );
		}

		final var value = new BasicValue( context, table );
		final var support = value.getDialect().getTemporalTableSupport();
		column.setTemporalPrecision( support.getTemporalColumnPrecision() );
		final var preferredType = value.getJdbcType( value.getPreferredSqlTypeCodeForInstant() );
		final var keyType = support.getInstantAuditKeyJdbcType( preferredType );
		if ( keyType != preferredType ) {
			value.setExplicitJdbcTypeAccess( typeConfiguration -> keyType );
		}
		return value;
	}

	private static void setColumnName(
			@Nonnull String name,
			@Nonnull Column column,
			@Nonnull Database database,
			@Nonnull PhysicalNamingStrategy physicalNamingStrategy) {
		final Identifier physicalColumnName =
				physicalNamingStrategy.toPhysicalColumnName(
						database.toIdentifier( name ),
						database.getJdbcEnvironment()
				);
		column.setName( physicalColumnName.render( database.getDialect() ) );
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
					null, List.of( revColumn ), changelog.getEntityName(), null, null,
					key == changelog.getIdentifierProperty() ? null : key.getColumns()
			);
			fk.setReferencedTable( key.getValue().getTable() );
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
				null
		);
		fk.setReferencedTable( referencedAuditTable );
	}

	private static @Nullable Property getChangelogKey(@Nonnull MetadataBuildingContext context) {
		final var supplier =
				ChangelogSupplier.resolve( context.getBootstrapContext().getServiceRegistry() );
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

	@Nonnull
	private static Set<String> resolveExcludedColumns(@Nonnull Iterable<Property> properties) {
		final Set<String> excluded = new HashSet<>();
		for ( var property : properties ) {
			if ( property.isAuditedExcluded() || property instanceof Backref ) {
				for ( var column : property.getColumns() ) {
					excluded.add( column.getCanonicalName() );
					if ( column.getIndexColumn() != null ) {
						excluded.add( column.getIndexColumn().getCanonicalName() );
					}
				}
			}
		}
		return excluded;
	}

	@Nonnull
	private static Set<String> resolveExcludedColumns(@Nonnull RootClass rootClass) {
		final Set<String> excluded = new HashSet<>();
		final Set<String> mappedColumns = new HashSet<>();
		// Identifier columns
		for ( var column : rootClass.getIdentifier().getColumns() ) {
			mappedColumns.add( column.getCanonicalName() );
		}
		// Discriminator column
		if ( rootClass.getDiscriminator() != null ) {
			for ( var column : rootClass.getDiscriminator().getColumns() ) {
				mappedColumns.add( column.getCanonicalName() );
			}
		}
		// All properties in the hierarchy (root + subclasses for SINGLE_TABLE)
		collectPropertyColumns( rootClass, mappedColumns, excluded );
		for ( var subclass : rootClass.getSubclasses() ) {
			collectPropertyColumns( subclass, mappedColumns, excluded );
		}
		// Exclude unmapped columns (e.g. FK from unidirectional @OneToMany @JoinColumn)
		for ( var column : rootClass.getMainTable().getColumns() ) {
			if ( !mappedColumns.contains( column.getCanonicalName() ) ) {
				excluded.add( column.getCanonicalName() );
			}
		}
		return excluded;
	}

	private static void collectPropertyColumns(
			@Nonnull PersistentClass persistentClass,
			@Nonnull Set<String> mappedColumns,
			@Nonnull Set<String> excluded) {
		for ( var property : persistentClass.getProperties() ) {
			final var target = property.isAuditedExcluded() || property instanceof Backref ? excluded : mappedColumns;
			for ( var column : property.getColumns() ) {
				target.add( column.getCanonicalName() );
				// The blind index of an encrypted column is audited along with it
				if ( column.getIndexColumn() != null ) {
					target.add( column.getIndexColumn().getCanonicalName() );
				}
			}
		}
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
