package org.hibernate.mapping;

import java.util.function.BiConsumer;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.MappingException;
import org.hibernate.annotations.CacheLayout;
import org.hibernate.annotations.SoftDeleteType;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.boot.spi.ClassLoaderAccess;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.collection.internal.CustomCollectionTypeSemantics;
import org.hibernate.collection.spi.CollectionSemantics;
import org.hibernate.engine.FetchStyle;
import org.hibernate.internal.util.PropertiesHelper;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.jdbc.Expectation;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.persister.state.spi.StateManagement;
import org.hibernate.resource.beans.spi.ManagedBean;
import org.hibernate.resource.beans.spi.ManagedBeanRegistry;
import org.hibernate.type.CollectionType;
import org.hibernate.type.CustomCollectionType;
import org.hibernate.type.MappingContext;
import org.hibernate.type.Type;
import org.hibernate.usertype.UserCollectionType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Supplier;

import static java.util.Collections.emptyList;
import static org.hibernate.internal.util.collections.ArrayHelper.EMPTY_BOOLEAN_ARRAY;
import static org.hibernate.mapping.MappingHelper.classForName;
import static org.hibernate.mapping.MappingHelper.createUserTypeBean;

/**
 * A mapping model object representing a collection. Subclasses specialize to particular kinds of collection.
 *
 * @author Gavin King
 */
public abstract sealed class Collection
		implements Fetchable, Value, AppliedMappingPart, Filterable, SoftDeletable
		permits Set, Bag, IndexedCollection, IdentifierCollection {

	public static final String DEFAULT_ELEMENT_COLUMN_NAME = "elt";
	public static final String DEFAULT_KEY_COLUMN_NAME = "id";

	private MappingRole mappingRole;
	// Runtime bootstrap service; never part of the serialized boot-model graph.
	private transient ClassLoaderAccess classLoaderAccess;
	private transient ManagedBeanRegistry managedBeanRegistry;
	private transient boolean allowExtensionsInCdi;
	private final PersistentClass owner;

	private KeyValue key;
	private Value element;
	private ColumnContainer collectionTable;
	private String role;
	private boolean lazy;
	private boolean extraLazy;
	private boolean inverse;
	private boolean mutable = true;
	private boolean subselectLoadable;
	private String cacheConcurrencyStrategy;
	private String cacheRegionName;
	private CacheLayout queryCacheLayout;
	private String orderBy;
	private String jpaOrderBy;
	private String sqlOrderBy;
	private String where;
	private String manyToManyWhere;
	private String manyToManyOrderBy;
	private String manyToManyJpaOrderBy;
	private String manyToManySqlOrderBy;
	private String referencedPropertyName;
	private String mappedByProperty;
	private boolean sorted;
	private transient Comparator<?> comparator;
	private ClassDetails comparatorClassDetails;
	private String comparatorClassName;
	private boolean orphanDelete;
	private int batchSize = -1;
	private FetchStyle fetchStyle;
	private boolean optimisticLocked = true;

	private String typeName;
	private Properties typeParameters;
	private transient Supplier<ManagedBean<? extends UserCollectionType>> customTypeBeanResolver;
	private transient CollectionType cachedCollectionType;
	private transient CollectionSemantics<?,?> cachedCollectionSemantics;

	private final List<FilterConfiguration> filters = new ArrayList<>();
	private final List<FilterConfiguration> manyToManyFilters = new ArrayList<>();
	private final java.util.Set<String> synchronizedTables = new HashSet<>();

	private CustomSqlMapping customSqlInsert;
	private CustomSqlMapping customSqlUpdate;
	private CustomSqlMapping customSqlDelete;
	private CustomSqlMapping customSqlDeleteAll;

	private SoftDeleteType softDeleteStrategy;

	private Class<? extends StateManagement> stateManagementType;
	private Table auxiliaryTable;
	private boolean partitioned;
	private Map<String, Column> auxiliaryColumns;
	private String auxiliaryColumnInPrimaryKey;
	private boolean primaryKeyDisabled;

	private String loaderName;

	/**
	 * hbm.xml binding
	 */
	protected Collection(MetadataBuildingContext buildingContext, PersistentClass owner) {
		this.classLoaderAccess = buildingContext.getClassLoaderAccess();
		this.managedBeanRegistry = buildingContext.getManagedBeanRegistry();
		this.allowExtensionsInCdi = buildingContext.getBuildingPlan().isAllowExtensionsInCdi();
		this.owner = owner;
	}

	/**
	 * Annotation binding
	 */
	protected Collection(
			Supplier<ManagedBean<? extends UserCollectionType>> customTypeBeanResolver,
			PersistentClass owner,
			MetadataBuildingContext buildingContext) {
		this.customTypeBeanResolver = customTypeBeanResolver;
		this.owner = owner;
		this.classLoaderAccess = buildingContext.getClassLoaderAccess();
		this.managedBeanRegistry = buildingContext.getManagedBeanRegistry();
		this.allowExtensionsInCdi = buildingContext.getBuildingPlan().isAllowExtensionsInCdi();
	}

	protected Collection(Collection original) {
		this.classLoaderAccess = original.classLoaderAccess;
		this.managedBeanRegistry = original.managedBeanRegistry;
		this.allowExtensionsInCdi = original.allowExtensionsInCdi;
		this.owner = original.owner;
		this.key = original.key == null ? null : (KeyValue) original.key.copy();
		this.element = original.element == null ? null : original.element.copy();
		this.collectionTable = original.collectionTable;
		this.role = original.role;
		this.lazy = original.lazy;
		this.extraLazy = original.extraLazy;
		this.inverse = original.inverse;
		this.mutable = original.mutable;
		this.subselectLoadable = original.subselectLoadable;
		this.cacheConcurrencyStrategy = original.cacheConcurrencyStrategy;
		this.cacheRegionName = original.cacheRegionName;
		this.orderBy = original.orderBy;
		this.jpaOrderBy = original.jpaOrderBy;
		this.sqlOrderBy = original.sqlOrderBy;
		this.where = original.where;
		this.manyToManyWhere = original.manyToManyWhere;
		this.manyToManyOrderBy = original.manyToManyOrderBy;
		this.manyToManyJpaOrderBy = original.manyToManyJpaOrderBy;
		this.manyToManySqlOrderBy = original.manyToManySqlOrderBy;
		this.referencedPropertyName = original.referencedPropertyName;
		this.mappedByProperty = original.mappedByProperty;
		this.sorted = original.sorted;
		this.comparator = original.comparator;
		this.comparatorClassDetails = original.comparatorClassDetails;
		this.comparatorClassName = original.comparatorClassName;
		this.orphanDelete = original.orphanDelete;
		this.batchSize = original.batchSize;
		this.fetchStyle = original.fetchStyle;
		this.optimisticLocked = original.optimisticLocked;
		this.typeName = original.typeName;
		this.typeParameters = original.typeParameters == null ? null : new Properties(original.typeParameters);
		this.customTypeBeanResolver = original.customTypeBeanResolver;
		this.filters.addAll( original.filters );
		this.manyToManyFilters.addAll( original.manyToManyFilters );
		this.synchronizedTables.addAll( original.synchronizedTables );
		this.customSqlInsert = original.customSqlInsert;
		this.customSqlUpdate = original.customSqlUpdate;
		this.customSqlDelete = original.customSqlDelete;
		this.customSqlDeleteAll = original.customSqlDeleteAll;
		this.loaderName = original.loaderName;
		this.auxiliaryTable = original.auxiliaryTable;
		this.auxiliaryColumns = original.auxiliaryColumns == null ? null : new HashMap<>( original.auxiliaryColumns );
		this.stateManagementType = original.stateManagementType;
		this.auxiliaryColumnInPrimaryKey = original.auxiliaryColumnInPrimaryKey;
		this.primaryKeyDisabled = original.primaryKeyDisabled;
		this.softDeleteStrategy = original.softDeleteStrategy;
		this.partitioned = original.partitioned;
		this.queryCacheLayout = original.queryCacheLayout;
		this.cachedCollectionType = original.cachedCollectionType;
		this.cachedCollectionSemantics = original.cachedCollectionSemantics;
	}

	@Override
	public MappingRole getMappingRole() {
		return mappingRole;
	}

	@Override
	public void setMappingRole(MappingRole mappingRole) {
		this.mappingRole = mappingRole;
		if ( key instanceof AppliedMappingPart keyPart ) {
			keyPart.setMappingRole( mappingRole == null ? null : mappingRole.append( MappingRole.PartKind.KEY ) );
		}
		if ( element instanceof AppliedMappingPart elementPart ) {
			elementPart.setMappingRole(
					mappingRole == null ? null : mappingRole.append( MappingRole.PartKind.ELEMENT )
			);
		}
	}

	protected ClassLoaderAccess getClassLoaderAccess() {
		return classLoaderAccess;
	}

	public void reattachRuntimeServices(
			ClassLoaderAccess classLoaderAccess,
			ManagedBeanRegistry managedBeanRegistry,
			boolean allowExtensionsInCdi) {
		this.classLoaderAccess = classLoaderAccess;
		this.managedBeanRegistry = managedBeanRegistry;
		this.allowExtensionsInCdi = allowExtensionsInCdi;
		if ( typeName != null ) {
			final Class<? extends UserCollectionType> userCollectionTypeClass;
			try {
				userCollectionTypeClass = classForName( UserCollectionType.class, typeName, classLoaderAccess );
			}
			catch (RuntimeException e) {
				throw new MappingException(
						"Could not restore custom collection type '" + typeName + "' for collection '" + role + "'",
						e
				);
			}
			customTypeBeanResolver = () -> createUserTypeBean(
					role,
					userCollectionTypeClass,
					PropertiesHelper.map( typeParameters ),
					managedBeanRegistry,
					allowExtensionsInCdi
			);
		}
		cachedCollectionType = null;
		cachedCollectionSemantics = null;
	}

	public boolean isSet() {
		return false;
	}

	public KeyValue getKey() {
		return key;
	}

	public Value getElement() {
		return element;
	}

	public boolean isIndexed() {
		return false;
	}

	public ColumnContainer getCollectionColumnContainer() {
		return collectionTable;
	}

	public Table getCollectionTable() {
		return collectionTable == null ? null : collectionTable.requireTable();
	}

	public void setCollectionTable(ColumnContainer table) {
		this.collectionTable = table;
	}

	public boolean isSorted() {
		return sorted;
	}

	public Comparator<?> getComparator() {
		if ( comparator == null && ( comparatorClassDetails != null || comparatorClassName != null ) ) {
			final Class<? extends Comparator> clazz = comparatorClassDetails == null
					? classForName( Comparator.class, comparatorClassName, classLoaderAccess )
					: comparatorClassDetails.toJavaClass().asSubclass( Comparator.class );
			try {
				comparator = clazz.getConstructor().newInstance();
			}
			catch (Exception e) {
				throw new MappingException( "Could not instantiate comparator class ["
						+ comparatorClassName + "] for collection " + getRole() );
			}
		}
		return comparator;
	}

	@Override
	public boolean isLazy() {
		return lazy;
	}

	@Override
	public void setLazy(boolean lazy) {
		this.lazy = lazy;
	}

	public String getRole() {
		return role;
	}

	public abstract CollectionType getDefaultCollectionType();

	public boolean isPrimitiveArray() {
		return false;
	}

	public boolean isArray() {
		return false;
	}

	@Override
	public boolean hasFormula() {
		return false;
	}

	public boolean isOneToMany() {
		return element instanceof OneToMany;
	}

	public boolean isInverse() {
		return inverse;
	}

	public String getOwnerEntityName() {
		return owner.getEntityName();
	}

	public String getOrderBy() {
		return orderBy;
	}

	public String getJpaOrderBy() {
		return jpaOrderBy;
	}

	public String getSqlOrderBy() {
		return sqlOrderBy;
	}

	public void setComparator(@SuppressWarnings("rawtypes") Comparator comparator) {
		this.comparator = comparator;
	}

	public void setElement(Value element) {
		this.element = element;
		if ( element instanceof AppliedMappingPart mappingPart && role != null ) {
			mappingPart.setMappingRole( MappingRole.collection( role ).append( MappingRole.PartKind.ELEMENT ) );
		}
	}

	public void setKey(KeyValue key) {
		this.key = key;
		if ( key instanceof AppliedMappingPart mappingPart && role != null ) {
			mappingPart.setMappingRole( MappingRole.collection( role ).append( MappingRole.PartKind.KEY ) );
		}
	}

	public void setOrderBy(String orderBy) {
		this.orderBy = orderBy;
	}

	public void setJpaOrderBy(String jpaOrderBy) {
		this.jpaOrderBy = jpaOrderBy;
		this.orderBy = jpaOrderBy;
	}

	public void setSqlOrderBy(String sqlOrderBy) {
		this.sqlOrderBy = sqlOrderBy;
		this.orderBy = sqlOrderBy;
	}

	public void setRole(String role) {
		this.role = role;
		if ( role != null ) {
			mappingRole = MappingRole.collection( role );
			if ( key instanceof AppliedMappingPart keyPart ) {
				keyPart.setMappingRole( mappingRole.append( MappingRole.PartKind.KEY ) );
			}
			if ( element instanceof AppliedMappingPart elementPart ) {
				elementPart.setMappingRole( mappingRole.append( MappingRole.PartKind.ELEMENT ) );
			}
		}
	}

	public void setSorted(boolean sorted) {
		this.sorted = sorted;
	}

	public void setInverse(boolean inverse) {
		this.inverse = inverse;
	}

	public PersistentClass getOwner() {
		return owner;
	}

	public String getWhere() {
		return where;
	}

	public void setWhere(String where) {
		this.where = where;
	}

	public String getManyToManyWhere() {
		return manyToManyWhere;
	}

	public void setManyToManyWhere(String manyToManyWhere) {
		this.manyToManyWhere = manyToManyWhere;
	}

	public String getManyToManyOrdering() {
		return manyToManyOrderBy;
	}

	public String getManyToManyJpaOrdering() {
		return manyToManyJpaOrderBy;
	}

	public String getManyToManySqlOrdering() {
		return manyToManySqlOrderBy;
	}

	public void setManyToManyOrdering(String orderFragment) {
		this.manyToManyOrderBy = orderFragment;
	}

	public void setManyToManyJpaOrdering(String orderFragment) {
		this.manyToManyJpaOrderBy = orderFragment;
		this.manyToManyOrderBy = orderFragment;
	}

	public void setManyToManySqlOrdering(String orderFragment) {
		this.manyToManySqlOrderBy = orderFragment;
		this.manyToManyOrderBy = orderFragment;
	}

	public boolean isIdentified() {
		return false;
	}

	public boolean hasOrphanDelete() {
		return orphanDelete;
	}

	public void setOrphanDelete(boolean orphanDelete) {
		this.orphanDelete = orphanDelete;
	}

	public int getBatchSize() {
		return batchSize;
	}

	public void setBatchSize(int batchSize) {
		this.batchSize = batchSize;
	}

	@Override
	public FetchStyle getFetchStyle() {
		return fetchStyle;
	}

	@Override
	public void setFetchStyle(FetchStyle fetchStyle) {
		this.fetchStyle = fetchStyle;
	}

	public void validate(Metadata mappingContext) throws MappingException {
		assert getKey() != null : "Collection key not bound : " + getRole();
		assert getElement() != null : "Collection element not bound : " + getRole();

		if ( !getKey().isValid( mappingContext ) ) {
			throw new MappingException(
					"collection foreign key mappingContext has wrong number of columns: "
							+ getRole()
							+ " type: "
							+ getKey().getType().getName()
			);
		}
		if ( !getElement().isValid( mappingContext ) ) {
			throw new MappingException(
					"collection element mappingContext has wrong number of columns: "
							+ getRole()
							+ " type: "
							+ getElement().getType().getName()
			);
		}

		checkColumnDuplication( mappingContext.getDatabase() );
	}

	private void checkColumnDuplication(Database database) throws MappingException {
		final String owner = "collection '" + getReferencedPropertyName() + "'";
		final HashSet<QualifiedColumnName> cols = new HashSet<>();
		getKey().checkColumnDuplication( cols, owner, database );
		if ( isIndexed() ) {
			( (IndexedCollection) this ).getIndex().checkColumnDuplication( cols, owner, database );
		}
		if ( isIdentified() ) {
			( (IdentifierCollection) this ).getIdentifier().checkColumnDuplication( cols, owner, database );
		}
		if ( !isOneToMany() ) {
			getElement().checkColumnDuplication( cols, owner, database );
		}
	}

	@Override
	public List<Selectable> getSelectables() {
		return emptyList();
	}

	@Override
	public List<Column> getColumns() {
		return emptyList();
	}

	@Override
	public int getColumnSpan() {
		return 0;
	}

	@Override
	public boolean hasColumns() {
		return false;
	}

	@Override
	public Type getType() throws MappingException {
		return getCollectionType();
	}

	public CollectionSemantics<?,?> getCollectionSemantics() {
		if ( cachedCollectionSemantics == null ) {
			cachedCollectionSemantics = resolveCollectionSemantics();
		}
		return cachedCollectionSemantics;
	}

	private CollectionSemantics<?, ?> resolveCollectionSemantics() {
		final CollectionType collectionType;
		if ( cachedCollectionType == null ) {
			collectionType = resolveCollectionType();
			cachedCollectionType = collectionType;
		}
		else {
			collectionType = cachedCollectionType;
		}

		return new CustomCollectionTypeSemantics<>( collectionType );
	}

	private CollectionType resolveCollectionType() {
		if ( cachedCollectionType != null ) {
			return cachedCollectionType;
		}
		else if ( customTypeBeanResolver != null ) {
			return new CustomCollectionType( customTypeBeanResolver.get(), role, referencedPropertyName );
		}
		else if ( typeName == null ) {
			return getDefaultCollectionType();
		}
		else {
			return new CustomCollectionType( userTypeBean(), role, referencedPropertyName );
		}
	}

	private ManagedBean<? extends UserCollectionType> userTypeBean() {
		return createUserTypeBean(
				role,
				classForName( UserCollectionType.class, typeName, classLoaderAccess ),
				PropertiesHelper.map( typeParameters ),
				managedBeanRegistry,
				allowExtensionsInCdi
		);
	}

	public CollectionType getCollectionType() {
		if ( cachedCollectionType == null ) {
			cachedCollectionType = resolveCollectionType();
		}
		return cachedCollectionType;
	}

	@Override
	public boolean isNullable() {
		return true;
	}

	@Override
	public boolean isAlternateUniqueKey() {
		return false;
	}

	@Override
	public Table getColumnContainer() {
		return owner.getTable();
	}

	@Override
	public boolean isSimpleValue() {
		return false;
	}

	@Override
	public boolean isValid(MappingContext mappingContext) {
		return true;
	}

	@Override
	public boolean isSame(Value other) {
		return this == other
			|| other instanceof Collection collection && isSame( collection );
	}

	protected static boolean isSame(Value v1, Value v2) {
		return v1 == v2 || v1 != null && v2 != null && v1.isSame( v2 );
	}

	public boolean isSame(Collection other) {
		return this == other || isSame( key, other.key )
			&& isSame( element, other.element )
			&& Objects.equals( collectionTable, other.collectionTable )
			&& Objects.equals( where, other.where )
			&& Objects.equals( manyToManyWhere, other.manyToManyWhere )
			&& Objects.equals( referencedPropertyName, other.referencedPropertyName )
			&& Objects.equals( mappedByProperty, other.mappedByProperty )
			&& Objects.equals( typeName, other.typeName )
			&& Objects.equals( typeParameters, other.typeParameters );
	}

	/**
	 * @deprecated ORM boot code should use
	 * {@link org.hibernate.boot.mapping.internal.materialize.CollectionKeyMappingMaterializer}
	 * with an explicit resolved collection-table key product instead.
	 */
	@Deprecated(since = "9.0", forRemoval = true)
	void createPrimaryKey() {
		throw new UnsupportedOperationException(
				"Collection primary-key materialization requires CollectionKeyMappingMaterializer"
		);
	}

	/**
	 * Compatibility-only hidden key creation hook.
	 *
	 * @deprecated ORM boot code should use
	 * {@link org.hibernate.boot.mapping.internal.materialize.CollectionKeyMappingMaterializer}
	 * with an explicit resolved collection-table key product instead.
	 */
	@Deprecated(since = "9.0", forRemoval = true)
	public void createPrimaryKeyIfNeeded() {
		throw new UnsupportedOperationException(
				"Collection primary-key materialization requires CollectionKeyMappingMaterializer"
		);
	}

	/**
	 * Compatibility-only hidden key creation hook.
	 *
	 * @deprecated ORM boot code should use
	 * {@link org.hibernate.boot.mapping.internal.materialize.CollectionKeyMappingMaterializer}
	 * with an explicit resolved collection-table key product instead.
	 */
	@Deprecated(since = "9.0", forRemoval = true)
	public void createAllKeys() throws MappingException {
		throw new UnsupportedOperationException(
				"Collection key materialization requires CollectionKeyMappingMaterializer"
		);
	}

	private void adjustTemporalPrimaryKey() {
		if ( isAuxiliaryColumnInPrimaryKey() ) {
			final var startingColumn = getAuxiliaryColumn( auxiliaryColumnInPrimaryKey );
			if ( startingColumn != null ) {
				final var primaryKey = collectionTable.requireTable().getPrimaryKey();
				if ( primaryKey != null ) {
					if ( !primaryKey.containsColumn( startingColumn ) ) {
						primaryKey.addColumn( startingColumn );
					}
				}
				// TODO HHH-20919: Apply period-start only to Hibernate's synthesized set-membership UK,
				// not to every UK on the collection table, including user-declared constraints.
				else if ( !collectionTable.requireTable().getUniqueKeys().isEmpty() ) {
					for ( var uniqueKey : collectionTable.requireTable().getUniqueKeys().values() ) {
						if ( !uniqueKey.containsColumn( startingColumn ) ) {
							uniqueKey.addColumn( startingColumn );
						}
					}
				}
			}
		}
	}

	@Override
	public boolean isPrimaryKeyDisabled() {
		return primaryKeyDisabled;
	}

	@Override
	public void setPrimaryKeyDisabled(boolean disabled) {
		this.primaryKeyDisabled = disabled;
	}

	@Override
	public void setAuxiliaryColumnInPrimaryKey(String key) {
		this.auxiliaryColumnInPrimaryKey = key;
	}

	@Override
	public boolean isAuxiliaryColumnInPrimaryKey() {
		return auxiliaryColumnInPrimaryKey != null;
	}

	public String getAuxiliaryColumnInPrimaryKey() {
		return auxiliaryColumnInPrimaryKey;
	}

	public String getCacheConcurrencyStrategy() {
		return cacheConcurrencyStrategy;
	}

	public void setCacheConcurrencyStrategy(String cacheConcurrencyStrategy) {
		this.cacheConcurrencyStrategy = cacheConcurrencyStrategy;
	}

	@Override
	public void setTypeUsingReflection(
			String className,
			String propertyName,
			ClassLoaderService classLoaderService) {
	}

	public String getCacheRegionName() {
		return cacheRegionName == null ? role : cacheRegionName;
	}

	public void setCacheRegionName(String cacheRegionName) {
		this.cacheRegionName = StringHelper.nullIfEmpty( cacheRegionName );
	}

	public CacheLayout getQueryCacheLayout() {
		return queryCacheLayout;
	}

	public void setQueryCacheLayout(CacheLayout queryCacheLayout) {
		this.queryCacheLayout = queryCacheLayout;
	}

	public void setCustomSQLInsert(String customSQLInsert, boolean callable) {
		setCustomSqlInsert( new CustomSqlMapping( customSQLInsert, callable, null ) );
	}

	public void setCustomSqlInsert(CustomSqlMapping customSqlInsert) {
		this.customSqlInsert = customSqlInsert;
	}

	public CustomSqlMapping getCustomSqlInsert() {
		return customSqlInsert;
	}

	public String getCustomSQLInsert() {
		return customSqlInsert == null ? null : customSqlInsert.sql();
	}

	public boolean isCustomInsertCallable() {
		return customSqlInsert != null && customSqlInsert.callable();
	}

	public void setCustomSQLUpdate(String customSQLUpdate, boolean callable) {
		setCustomSqlUpdate( new CustomSqlMapping( customSQLUpdate, callable, null ) );
	}

	public void setCustomSqlUpdate(CustomSqlMapping customSqlUpdate) {
		this.customSqlUpdate = customSqlUpdate;
	}

	public CustomSqlMapping getCustomSqlUpdate() {
		return customSqlUpdate;
	}

	public String getCustomSQLUpdate() {
		return customSqlUpdate == null ? null : customSqlUpdate.sql();
	}

	public boolean isCustomUpdateCallable() {
		return customSqlUpdate != null && customSqlUpdate.callable();
	}

	public void setCustomSQLDelete(String customSQLDelete, boolean callable) {
		setCustomSqlDelete( new CustomSqlMapping( customSQLDelete, callable, null ) );
	}

	public void setCustomSqlDelete(CustomSqlMapping customSqlDelete) {
		this.customSqlDelete = customSqlDelete;
	}

	public CustomSqlMapping getCustomSqlDelete() {
		return customSqlDelete;
	}

	public String getCustomSQLDelete() {
		return customSqlDelete == null ? null : customSqlDelete.sql();
	}

	public boolean isCustomDeleteCallable() {
		return customSqlDelete != null && customSqlDelete.callable();
	}

	public void setCustomSQLDeleteAll(String customSQLDeleteAll, boolean callable) {
		setCustomSqlDeleteAll( new CustomSqlMapping( customSQLDeleteAll, callable, null ) );
	}

	public void setCustomSqlDeleteAll(CustomSqlMapping customSqlDeleteAll) {
		this.customSqlDeleteAll = customSqlDeleteAll;
	}

	public CustomSqlMapping getCustomSqlDeleteAll() {
		return customSqlDeleteAll;
	}

	public String getCustomSQLDeleteAll() {
		return customSqlDeleteAll == null ? null : customSqlDeleteAll.sql();
	}

	public boolean isCustomDeleteAllCallable() {
		return customSqlDeleteAll != null && customSqlDeleteAll.callable();
	}

	@Override
	public void addFilter(
			String name,
			String condition,
			boolean autoAliasInjection,
			java.util.Map<String, String> aliasTableMap,
			java.util.Map<String, String> aliasEntityMap) {
		filters.add( new FilterConfiguration(
				name,
				condition,
				autoAliasInjection,
				aliasTableMap,
				aliasEntityMap,
				null
		) );
	}

	@Override
	public List<FilterConfiguration> getFilters() {
		return filters;
	}

	public void addManyToManyFilter(
			String name,
			String condition,
			boolean autoAliasInjection,
			java.util.Map<String, String> aliasTableMap,
			java.util.Map<String, String> aliasEntityMap) {
		manyToManyFilters.add( new FilterConfiguration(
				name,
				condition,
				autoAliasInjection,
				aliasTableMap,
				aliasEntityMap,
				null
		) );
	}

	public List<FilterConfiguration> getManyToManyFilters() {
		return manyToManyFilters;
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + '(' + getRole() + ')';
	}

	public java.util.Set<String> getSynchronizedTables() {
		return synchronizedTables;
	}

	public void addSynchronizedTable(String table) {
		synchronizedTables.add( table );
	}

	public String getLoaderName() {
		return loaderName;
	}

	public void setLoaderName(String name) {
		this.loaderName = name;
	}

	public String getReferencedPropertyName() {
		return referencedPropertyName;
	}

	public void setReferencedPropertyName(String propertyRef) {
		this.referencedPropertyName = propertyRef;
	}

	public boolean isOptimisticLocked() {
		return optimisticLocked;
	}

	public void setOptimisticLocked(boolean optimisticLocked) {
		this.optimisticLocked = optimisticLocked;
	}

	public boolean isMap() {
		return false;
	}

	public String getTypeName() {
		return typeName;
	}

	public void setTypeName(String typeName) {
		this.typeName = typeName;
	}

	public void setTypeParameters(java.util.Map<String,String> typeParameters) {
		this.typeParameters = new Properties();
		this.typeParameters.putAll( typeParameters );
	}

	@Override
	public boolean[] getColumnInsertability() {
		return EMPTY_BOOLEAN_ARRAY;
	}

	@Override
	public boolean hasAnyInsertableColumns() {
		return true;
	}

	@Override
	public boolean[] getColumnUpdateability() {
		return EMPTY_BOOLEAN_ARRAY;
	}

	@Override
	public void setNonInsertable() {
	}

	@Override
	public void setNonUpdatable() {
	}

	@Override
	public boolean hasAnyUpdatableColumns() {
		return false;
	}

	public boolean isSubselectLoadable() {
		return subselectLoadable;
	}

	public void setSubselectLoadable(boolean subqueryLoadable) {
		this.subselectLoadable = subqueryLoadable;
	}

	public boolean isMutable() {
		return mutable;
	}

	public void setMutable(boolean mutable) {
		this.mutable = mutable;
	}

	public boolean isExtraLazy() {
		return extraLazy;
	}

	public void setExtraLazy(boolean extraLazy) {
		this.extraLazy = extraLazy;
	}

	public boolean hasOrder() {
		return orderBy != null || manyToManyOrderBy != null;
	}

	public void setComparatorClassName(String comparatorClassName) {
		this.comparatorClassName = comparatorClassName;
		this.comparatorClassDetails = null;
	}

	public String getComparatorClassName() {
		return comparatorClassDetails == null ? comparatorClassName : comparatorClassDetails.getClassName();
	}

	public ClassDetails getComparatorClassDetails() {
		return comparatorClassDetails;
	}

	public void setComparatorClassDetails(ClassDetails comparatorClassDetails) {
		this.comparatorClassDetails = comparatorClassDetails;
		this.comparatorClassName = comparatorClassDetails == null ? null : comparatorClassDetails.getClassName();
	}

	public String getMappedByProperty() {
		return mappedByProperty;
	}

	public void setMappedByProperty(String mappedByProperty) {
		this.mappedByProperty = mappedByProperty;
	}

	@Override
	public boolean isColumnInsertable(int index) {
		return false;
	}

	@Override
	public boolean isColumnUpdateable(int index) {
		return false;
	}

	@Override
	public void enableSoftDelete(Column indicatorColumn, SoftDeleteType strategy) {
		SoftDeletable.super.enableSoftDelete( indicatorColumn, strategy );
		this.softDeleteStrategy = strategy;
	}

	@Override
	public SoftDeleteType getSoftDeleteStrategy() {
		return softDeleteStrategy;
	}

	@Override
	public Table getMainTable() {
		return getCollectionTable();
	}

	@Override
	public boolean isMainTablePartitioned() {
		return partitioned;
	}

	@Override
	public void setMainTablePartitioned(boolean partitioned) {
		this.partitioned = partitioned;
	}

	public Supplier<? extends Expectation> getInsertExpectation() {
		return customSqlInsert == null ? null : customSqlInsert.expectation();
	}

	public void setInsertExpectation(Supplier<? extends Expectation> insertExpectation) {
		this.customSqlInsert = new CustomSqlMapping(
				getCustomSQLInsert(),
				isCustomInsertCallable(),
				insertExpectation
		);
	}

	public Supplier<? extends Expectation> getUpdateExpectation() {
		return customSqlUpdate == null ? null : customSqlUpdate.expectation();
	}

	public void setUpdateExpectation(Supplier<? extends Expectation> updateExpectation) {
		this.customSqlUpdate = new CustomSqlMapping(
				getCustomSQLUpdate(),
				isCustomUpdateCallable(),
				updateExpectation
		);
	}

	public Supplier<? extends Expectation> getDeleteExpectation() {
		return customSqlDelete == null ? null : customSqlDelete.expectation();
	}

	public void setDeleteExpectation(Supplier<? extends Expectation> deleteExpectation) {
		this.customSqlDelete = new CustomSqlMapping(
				getCustomSQLDelete(),
				isCustomDeleteCallable(),
				deleteExpectation
		);
	}

	public Supplier<? extends Expectation> getDeleteAllExpectation() {
		return customSqlDeleteAll == null ? null : customSqlDeleteAll.expectation();
	}

	public void setDeleteAllExpectation(Supplier<? extends Expectation> deleteAllExpectation) {
		this.customSqlDeleteAll = new CustomSqlMapping(
				getCustomSQLDeleteAll(),
				isCustomDeleteAllCallable(),
				deleteAllExpectation
		);
	}

	@Override
	public void visitAuxiliaryColumns(BiConsumer<String, Column> consumer) {
		if ( auxiliaryColumns != null ) {
			auxiliaryColumns.forEach( consumer );
		}
	}

	@Override
	public boolean isPartitionKey() {
		return false;
	}

	public void setStateManagementType(Class<? extends StateManagement> stateManagementType) {
		this.stateManagementType = stateManagementType;
	}

	public Class<? extends StateManagement> getStateManagementType() {
		return stateManagementType;
	}

	public Table getAuxiliaryTable() {
		return auxiliaryTable;
	}

	public void setAuxiliaryTable(Table auxiliaryTable) {
		this.auxiliaryTable = auxiliaryTable;
	}

	public Column getAuxiliaryColumn(String column) {
		return auxiliaryColumns == null ? null
				: auxiliaryColumns.get( column );
	}

	public void addAuxiliaryColumn(String name, Column column) {
		if ( auxiliaryColumns == null ) {
			auxiliaryColumns = new HashMap<>();
		}
		auxiliaryColumns.put( name, column );
	}
}
