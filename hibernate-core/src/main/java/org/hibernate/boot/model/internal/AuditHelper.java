package org.hibernate.boot.model.internal;

import java.lang.annotation.Annotation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.hibernate.AnnotationException;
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
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantBasicValue;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PrimaryKey;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Stateful;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.TableOwner;
import org.hibernate.mapping.UnionSubclass;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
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
		bindAuditTable(
				auditTable,
				rootClass,
				auditTable == null ? "" : auditTable.name(),
				auditTable == null ? "" : auditTable.schema(),
				auditTable == null ? "" : auditTable.catalog(),
				context
		);
		bindSubclassAuditTables( auditTable, rootClass, context );
		bindSecondaryAuditTables( auditTable, rootClass, classDetails, context );
	}

	/**
	 * Binds the audit table of a collection, or a middle audit table when given the entity
	 * referenced by a unidirectional {@code @OneToMany} join column. The column names come
	 * from the root's {@code @Audited.Table}, and the schema and catalog from the owning
	 * entity's, but not its table name. Each nonblank member of the {@code @Audited.Override}
	 * collection table wins over the member of the property's collection table.
	 */
	static void bindCollectionAuditTable(
			@Nonnull Collection collection,
			@Nullable String oneToManyEntityName,
			@Nullable Audited.CollectionTable overrideAuditTable,
			@Nullable Audited.CollectionTable collectionAuditTable,
			@Nonnull MetadataBuildingContext context) {
		final var owner = collection.getOwner();
		final var rootDetails = findClassDetails( owner.getRootClass(), context );
		final var auditTable =
				rootDetails == null ? null : EntityBinder.extract( Audited.Table.class, rootDetails, context );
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
			bindAuditTable( auditTable, collection, name, schema, catalog, context );
		}
		else {
			bindOneToManyAuditTable( auditTable, collection, oneToManyEntityName, name, schema, catalog, context );
		}
	}

	private static void bindAuditTable(
			@Nullable Audited.Table auditTable,
			@Nonnull Stateful auditable,
			@Nonnull String explicitAuditTableName,
			@Nonnull String auditSchema,
			@Nonnull String auditCatalog,
			@Nonnull MetadataBuildingContext context) {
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
						|| table.getNameIdentifier().isExplicit()
		);
		collector.addTableNameBinding( table.getNameIdentifier(), auditLogTable );
		auditable.setStateManagementType( AuditStateManagement.class );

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
					? resolveExcludedColumns( rootClass, table )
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
			if ( auditable instanceof Collection collection && !table.hasPrimaryKey() ) {
				// A bag may contain equal elements, and a set may have nullable element columns.
				final var columns = new ArrayList<Column>();
				for ( var column : collection.getKey().getColumns() ) {
					columns.add( auditLogTable.getColumn( column ) );
				}
				columns.add( changesetIdColumn );
				new IndexBinder( context ).bindIndex( auditLogTable, columns );
			}
			else {
				createAuditPrimaryKey( auditLogTable, changesetIdColumn, table.getPrimaryKey().getColumns() );
				if ( auditable instanceof Collection collection && ( collection.isIndexed() || collection.isIdentified() ) ) {
					// A replacement may have both a DEL and an ADD for the same key and revision.
					auditLogTable.getPrimaryKey().addColumn( modificationTypeColumn );
				}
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
		final String csIdColumnName =
				auditTable == null ? DEFAULT_CHANGESET_ID_COLUMN_NAME : auditTable.changesetIdColumn();
		context.getMetadataCollector().addSecondPass( (OptionalDeterminationSecondPass) ignored -> {
			for ( var join : rootClass.getSubclassJoinClosure() ) {
				if ( findOwningJoin( join, context.getMetadataCollector().getEntityBindingMap().values() ) != null ) {
					// The audit table belongs to the owning side of the association
					continue;
				}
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
				if ( join.isOptional() ) {
					makeNonKeyColumnsNullable( secondaryAuditTable );
				}
				// Secondary tables only get tx-id (no mod type, no REVEND)
				join.setAuxiliaryTable( secondaryAuditTable );
				join.addAuxiliaryColumn( CHANGESET_ID, secondaryAuditTable.getPrimaryKey().getColumn( 0 ) );
			}
		} );
	}

	/**
	 * For the join table of a one-to-one association joined by the unowned side, the join
	 * by which the owning side writes the table, or {@code null} for any other join.
	 */
	public static @Nullable Join findOwningJoin(
			@Nonnull Join join, @Nonnull java.util.Collection<PersistentClass> entityBindings) {
		if ( join.isInverse() ) {
			for ( var entityBinding : entityBindings ) {
				for ( var candidate : entityBinding.getJoins() ) {
					if ( !candidate.isInverse() && candidate.getTable() == join.getTable() ) {
						return candidate;
					}
				}
			}
		}
		return null;
	}

	/**
	 * Every changeset which modifies an entity writes a row to the audit table of each of
	 * its secondary tables and to-one join tables. When the current row is absent, the
	 * audit row records its absence by holding only nulls, whether or not the columns of
	 * the current table are nullable.
	 */
	private static void makeNonKeyColumnsNullable(@Nonnull Table auditTable) {
		final var primaryKey = auditTable.getPrimaryKey();
		for ( var column : auditTable.getColumns() ) {
			if ( !primaryKey.containsColumn( column ) ) {
				column.setNullable( true );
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
					context.getBootstrapContext().getModelsContext()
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
			@Nonnull MetadataBuildingContext context) {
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
	 * Check that the audit log of the child records the foreign key of a {@code @OneToMany}
	 * which is {@code mappedBy} the child, or has a read-only join column, since there is no
	 * other record of the membership of the collection.
	 */
	static void checkForeignKeyAudited(
			@Nonnull Collection collection,
			@Nonnull PersistentClass child,
			@Nonnull MetadataBuildingContext context) {
		if ( child.getRootClass().getStateManagementType() == AuditStateManagement.class ) {
			// Runs after the audit tables of the child are built, since their second passes
			// were added when the entity was bound
			context.getMetadataCollector().addSecondPass( (OptionalDeterminationSecondPass) ignored -> {
				final var auditTable = auditTable( child, collection.getCollectionTable() );
				if ( auditTable != null ) {
					for ( var column : collection.getKey().getColumns() ) {
						if ( auditTable.getColumn( column ) == null ) {
							throw new AnnotationException( "Audited collection '" + collection.getRole()
									+ "' has a foreign key column '" + column.getName()
									+ "' which is not audited by the associated entity '" + child.getEntityName()
									+ "' (audit the attribute of the associated entity which maps the column,"
									+ " or annotate the collection '@Audited.Excluded')" );
						}
					}
				}
			} );
		}
	}

	private static @Nullable Table auditTable(@Nonnull PersistentClass entity, @Nonnull Table table) {
		for ( var current = entity; current != null; current = current.getSuperclass() ) {
			if ( current.getTable() == table && current.getAuxiliaryTable() != null ) {
				return current.getAuxiliaryTable();
			}
		}
		return null;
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
		// with temporal preservation enabled, where the column cannot have the type
		// an Instant is otherwise stored in, the Dialect may name the descriptor
		// which preserves it in this one
		final var preserving =
				MetadataBuildingContext.isTemporalPreservationEnabled( context.getBootstrapContext().getServiceRegistry() )
						&& !support.supportsPreservedInstantAsTemporalColumn()
						? support.getPreservedInstantJdbcTypeForTemporalColumn()
						: null;
		final var keyType = preserving != null ? preserving : support.getInstantAuditKeyJdbcType( preferredType );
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
				: context.getBootstrapContext().getModelsContext().getClassDetailsRegistry()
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
	static @Nullable Audited.Override findAuditOverride(
			@Nonnull String propertyName,
			@Nonnull PersistentClass owner,
			@Nonnull MetadataBuildingContext context) {
		final var modelsContext = context.getBootstrapContext().getModelsContext();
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
	 * boot model. The search stops at the nearest entity superclass, whose overrides were
	 * applied when it was bound, so that an override may only target a property the entity
	 * owns.
	 */
	static void applyAuditOverrides(
			@Nonnull PersistentClass persistentClass,
			@Nonnull ClassDetails classDetails,
			@Nonnull MetadataBuildingContext context) {
		if ( persistentClass.getRootClass().getStateManagementType() != AuditStateManagement.class ) {
			// Only collection overrides take effect here (see CollectionBinder), and nothing is
			// validated, since a mapped superclass may be shared with audited entities
			return;
		}
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		final var superEntity = persistentClass.getSuperclass();
		final Set<String> applied = new HashSet<>();
		for ( var current = classDetails;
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
	private static Set<String> resolveExcludedColumns(@Nonnull PersistentClass owner, @Nonnull Table table) {
		final Set<String> auditedColumns = new HashSet<>();
		collectPropertyColumns( owner, table, auditedColumns );
		if ( !( owner instanceof UnionSubclass ) ) {
			for ( var subclass : owner.getSubclasses() ) {
				if ( !( subclass instanceof UnionSubclass ) ) {
					collectPropertyColumns( subclass, table, auditedColumns );
				}
			}
		}
		for ( var column : table.getPrimaryKey().getColumns() ) {
			auditedColumns.add( column.getCanonicalName() );
		}
		final var rootClass = owner.getRootClass();
		if ( table == rootClass.getTable() && rootClass.getDiscriminator() != null ) {
			collectColumns( rootClass.getDiscriminator(), auditedColumns );
		}
		final Set<String> excluded = new HashSet<>();
		for ( var column : table.getColumns() ) {
			if ( !auditedColumns.contains( column.getCanonicalName() ) ) {
				excluded.add( column.getCanonicalName() );
			}
		}
		return excluded;
	}

	private static void collectPropertyColumns(
			@Nonnull PersistentClass persistentClass,
			@Nonnull Table table,
			@Nonnull Set<String> auditedColumns) {
		for ( var property : persistentClass.getPropertyClosure() ) {
			if ( mapsTable( persistentClass, property, table )
					&& !( property instanceof Backref )
					&& !property.isAuditedExcluded() ) {
				collectColumns( property.getValue(), auditedColumns );
			}
		}
	}

	private static void collectColumns(@Nonnull Value value, @Nonnull Set<String> auditedColumns) {
		if ( value instanceof Component component ) {
			// An aggregate occupies a single column, even when nested in a flat embeddable.
			if ( component.getAggregateColumn() != null ) {
				auditedColumns.add( component.getAggregateColumn().getCanonicalName() );
			}
			else {
				for ( var property : component.getProperties() ) {
					if ( !property.isAuditedExcluded() ) {
						collectColumns( property.getValue(), auditedColumns );
					}
				}
				if ( component.getDiscriminator() != null ) {
					collectColumns( component.getDiscriminator(), auditedColumns );
				}
			}
			return;
		}
		// Formulas are evaluated against the audit row and have no column of their own.
		for ( var selectable : value.getSelectables() ) {
			if ( selectable instanceof Column column ) {
				auditedColumns.add( column.getCanonicalName() );
				// The blind index of an encrypted column is audited along with it
				if ( column.getIndexColumn() != null ) {
					auditedColumns.add( column.getIndexColumn().getCanonicalName() );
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
		return property.getValue().getTable() == table
				|| persistentClass instanceof UnionSubclass && persistentClass.getTable() == table
						&& persistentClass.getTableClosure().contains( property.getValue().getTable() );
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
		if ( attr == null || attr.getStateArrayPosition() < 0 ) {
			return false;
		}
		final int position = attr.getStateArrayPosition();
		final var declaringType = attr.getDeclaringType();
		final boolean excluded = declaringType instanceof EntityMappingType entity
				? entity.getEntityPersister().isPropertyAuditedExcluded( position )
				: declaringType instanceof EmbeddableMappingType embeddable
						&& embeddable.isAttributeAuditedExcluded( position );
		if ( !excluded ) {
			return false;
		}
		final var owner = attr.findContainingEntityMapping();
		return owner != null && owner.getAuditMapping() != null
				&& !readsCurrentState(
						creationState.getFromClauseAccess().findTableGroup( fetchParent.getNavigablePath() ),
						creationState
				);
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
