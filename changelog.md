# Hibernate ORM Changelog

## 8.0.0.CR3 (December 11, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/40549)


### Bug
* [HHH-21352](https://hibernate.atlassian.net/browse/HHH-21352) - Graph action queue can run an entity's post-insert/post-update handling before all of that entity's statements have executed
* [HHH-21300](https://hibernate.atlassian.net/browse/HHH-21300) - Collection element added and removed in one transaction fails with a history table
* [HHH-21298](https://hibernate.atlassian.net/browse/HHH-21298) - Multi-column BETWEEN fails on MySQL and MariaDB
* [HHH-21289](https://hibernate.atlassian.net/browse/HHH-21289) - Stateless upsert loses the incoming value of an update-only column
* [HHH-21288](https://hibernate.atlassian.net/browse/HHH-21288) - Stateless upsert of a missing row with @ExcludedFromVersioning executes an update
* [HHH-21285](https://hibernate.atlassian.net/browse/HHH-21285) - HISTORY_TABLE revisions can contain different generated property values from the live row
* [HHH-21283](https://hibernate.atlassian.net/browse/HHH-21283) - Updating an optional secondary table deletes a row which has data in a column that is not updated
* [HHH-21282](https://hibernate.atlassian.net/browse/HHH-21282) - Updating a @Temporal entity with a @PartitionKey leaves the partition key parameter unbound
* [HHH-21281](https://hibernate.atlassian.net/browse/HHH-21281) - Upsert and optional secondary table update name the @PartitionKey column twice
* [HHH-21280](https://hibernate.atlassian.net/browse/HHH-21280) - A @PartitionKey in a secondary table is added to the primary key of the primary table
* [HHH-21279](https://hibernate.atlassian.net/browse/HHH-21279) - StatelessSession and the legacy action queue fail to update or delete entities with a @PartitionKey
* [HHH-21277](https://hibernate.atlassian.net/browse/HHH-21277) - Temporal HISTORY_TABLE loses subclass columns and types with TABLE_PER_CLASS inheritance
* [HHH-21276](https://hibernate.atlassian.net/browse/HHH-21276) - Removing a temporal entity in the transaction that inserted or updated it fails when the session is flushed in between
* [HHH-21275](https://hibernate.atlassian.net/browse/HHH-21275) - Graph action queue cannot persist temporal entities with table-per-class inheritance and a history table
* [HHH-21274](https://hibernate.atlassian.net/browse/HHH-21274) - Removing an unloaded versioned temporal entity leaves a JDBC parameter unbound
* [HHH-21272](https://hibernate.atlassian.net/browse/HHH-21272) - Graph action queue fails to update or delete entities with null partition keys
* [HHH-21271](https://hibernate.atlassian.net/browse/HHH-21271) - Graph action queue uses the query table expression for version checks on TABLE_PER_CLASS entities
* [HHH-21267](https://hibernate.atlassian.net/browse/HHH-21267) - AuditLog matches the given identifier against an attribute named id instead of the identifier of the entity
* [HHH-21264](https://hibernate.atlassian.net/browse/HHH-21264) - Removing an unloaded instance fails with the legacy action queue
* [HHH-21263](https://hibernate.atlassian.net/browse/HHH-21263) - A stale soft delete is not detected with @OptimisticLocking(type = ALL) and the graph-based action queue
* [HHH-21262](https://hibernate.atlassian.net/browse/HHH-21262) - Removing an entity with @SoftDelete and a non-null @PartitionKey fails with the graph-based action queue
* [HHH-21260](https://hibernate.atlassian.net/browse/HHH-21260) - The index of a one-to-many list with @OrderColumn(updatable = false) is never written, and the flush fails with the graph-based action queue
* [HHH-21259](https://hibernate.atlassian.net/browse/HHH-21259) - Removing an entity with @SoftDelete and @Version fails with the graph-based action queue
* [HHH-21258](https://hibernate.atlassian.net/browse/HHH-21258) - A right join of a many-to-many association does not return every associated entity, or returns one twice
* [HHH-21257](https://hibernate.atlassian.net/browse/HHH-21257) - An entity joined through a join table which references a unique key is compared by its primary key with the unique key
* [HHH-21256](https://hibernate.atlassian.net/browse/HHH-21256) - Validity audit strategy fails with JDBC batching when the audit rows are written by the mutation coordinators
* [HHH-21255](https://hibernate.atlassian.net/browse/HHH-21255) - Audited entity with an IDENTITY id fails at commit when changed in the transaction that inserts it, with the graph flush queue
* [HHH-21254](https://hibernate.atlassian.net/browse/HHH-21254) - Xml mapping ignores <map-key-foreign-key> 
* [HHH-21252](https://hibernate.atlassian.net/browse/HHH-21252) - Xml mapping ignores <primary-key-foreign-key> 
* [HHH-21249](https://hibernate.atlassian.net/browse/HHH-21249) - Querying a COUNT on a @MappedSuperclass root returns duplicated results for entities whose direct parent is an intermediate @MappedSuperclass nested under an entity
* [HHH-21248](https://hibernate.atlassian.net/browse/HHH-21248) - Removing an element of a set joined by a unique key of the element fails with the graph-based action queue
* [HHH-21238](https://hibernate.atlassian.net/browse/HHH-21238) - Collection mutation tries to bind UNFETCHED_PROPERTY when the collection key refers to a lazy attribute of its owner
* [HHH-21237](https://hibernate.atlassian.net/browse/HHH-21237) - Map entry insert binds a null composite foreign key when the map key is an enhanced reference
* [HHH-21231](https://hibernate.atlassian.net/browse/HHH-21231) - Detaching a historical proxy in an ALL_CHANGESETS session also detaches the current entity with the same ID
* [HHH-21227](https://hibernate.atlassian.net/browse/HHH-21227) - Updating a temporal entity with an unfetched lazy basic attribute throws ClassCastException
* [HHH-21226](https://hibernate.atlassian.net/browse/HHH-21226) - Cacheable historical HQL returns a result from a different changeset
* [HHH-21221](https://hibernate.atlassian.net/browse/HHH-21221) - Updating a temporal entity with an IDENTITY-generated id fails
* [HHH-21220](https://hibernate.atlassian.net/browse/HHH-21220) - Changing a temporal entity twice in one transaction fails when the session is flushed in between
* [HHH-21219](https://hibernate.atlassian.net/browse/HHH-21219) - Removing a temporal entity and the same-type entity it references in one flush fails
* [HHH-21189](https://hibernate.atlassian.net/browse/HHH-21189) - @TimeZoneStorage(COLUMN) on a getter maps no columns and silently loses the value
* [HHH-21187](https://hibernate.atlassian.net/browse/HHH-21187) - StatementOrTypedQuery.asStatement() does not throw IllegalStateException for a native SELECT query that returns a result set
* [HHH-21162](https://hibernate.atlassian.net/browse/HHH-21162) - StatelessSession: Upserting a BLOB column is also not possible on Oracle
* [HHH-21143](https://hibernate.atlassian.net/browse/HHH-21143) - audit row of an UPDATE misses values of BeforeExecutionGenerator properties generated on UPDATE
* [HHH-21097](https://hibernate.atlassian.net/browse/HHH-21097) - Interceptor#instantiate is no longer called for an entity assembled from the second-level cache
* [HHH-21089](https://hibernate.atlassian.net/browse/HHH-21089) - Read batch size from session instead of session owner
* [HHH-21078](https://hibernate.atlassian.net/browse/HHH-21078) - GROUP BY on a to-one association with @SQLRestriction on the target renders PK of a joined table instead of the FK column (since 7.4.8)

### 
* [](https://hibernate.atlassian.net/browse/) - 

### Bug
* [HHH-21067](https://hibernate.atlassian.net/browse/HHH-21067) - Bulk UPDATE assigning NULL to a to-one writes the joined target's PK column instead of the FK when the target forces a join (@SQLRestriction since 7.4.8 / HHH-20806, @SoftDelete)
* [HHH-21060](https://hibernate.atlassian.net/browse/HHH-21060) - @Audited entity with GenerationType.IDENTITY id fails on persist: "cannot generate an EntityKey when id is null"
* [HHH-20971](https://hibernate.atlassian.net/browse/HHH-20971) - Stale update of a versioned entity with @Generated(UPDATE) fails with HibernateException instead of StaleObjectStateException
* [HHH-20874](https://hibernate.atlassian.net/browse/HHH-20874) - Align AltibaseDialect Java Time JDBC support and timestamp precision semantics with the driver
* [HHH-20835](https://hibernate.atlassian.net/browse/HHH-20835) - StatelessSession: Upserting a CLOB isn't possible with Oracle and long Strings
* [HHH-20360](https://hibernate.atlassian.net/browse/HHH-20360) - MySQL: Handling of server based foreign keys 
* [HHH-20202](https://hibernate.atlassian.net/browse/HHH-20202) - Bulk UPDATE assigning to-one association produces incorrect SQL with @SoftDelete
* [HHH-20142](https://hibernate.atlassian.net/browse/HHH-20142) - NPE in BaseSqmToSqlAstConverter.withTreatRestriction when using treat() with @ElementCollection join on SINGLE_TABLE inheritance
* [HHH-18766](https://hibernate.atlassian.net/browse/HHH-18766) - Differences of @ManyToOne @JoinColumn between v5 and v6.
* [HHH-17819](https://hibernate.atlassian.net/browse/HHH-17819) - Using hibernate-core 6.4.4.final query is going in infinite loop
* [HHH-17785](https://hibernate.atlassian.net/browse/HHH-17785) - NPE when merging detached entity with partition key
* [HHH-14459](https://hibernate.atlassian.net/browse/HHH-14459) - Wrong SQL is generated when UPDATE query
* [HHH-13988](https://hibernate.atlassian.net/browse/HHH-13988) - Entity which refers to itself: invalid update statement created
* [HHH-13399](https://hibernate.atlassian.net/browse/HHH-13399) - updatable = false on @JoinColumn breaks update of @OrderColumn

### Improvement
* [HHH-21360](https://hibernate.atlassian.net/browse/HHH-21360) - Pin Jakarta Persistence API and TCK to use same version
* [HHH-21359](https://hibernate.atlassian.net/browse/HHH-21359) - Avoid binding bytes/String as Blob/Clob/NClob for direct assignments on Oracle
* [HHH-21299](https://hibernate.atlassian.net/browse/HHH-21299) - SQL MERGE and @DynamicInsert/@DynamicUpdate
* [HHH-21290](https://hibernate.atlassian.net/browse/HHH-21290) - Validate @ExcludedFromVersioning on versioned HISTORY_TABLE entities
* [HHH-21266](https://hibernate.atlassian.net/browse/HHH-21266) - Update to Hibernate Models 1.3.5
* [HHH-21265](https://hibernate.atlassian.net/browse/HHH-21265) - Update to Hibernate Accessor 0.1.0
* [HHH-21242](https://hibernate.atlassian.net/browse/HHH-21242) - Additional stabilization work for SqlAstTranslator
* [HHH-21192](https://hibernate.atlassian.net/browse/HHH-21192) - Upgrade to Models 1.3.5

### New Feature
* [HHH-21241](https://hibernate.atlassian.net/browse/HHH-21241) - Allow integrators to replace the lazy loading interceptors of enhanced entities

### Task
* [HHH-21373](https://hibernate.atlassian.net/browse/HHH-21373) - Upgrade Micrometer to 1.18.0
* [HHH-21291](https://hibernate.atlassian.net/browse/HHH-21291) - Guard against assigning an unchanged primary-key version in a history update

## 8.0.0.CR2 (November 24, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/40542)


### Bug
* [HHH-21244](https://hibernate.atlassian.net/browse/HHH-21244) - Adding an element to an idbag at an index loses rows of the collection table
* [HHH-21243](https://hibernate.atlassian.net/browse/HHH-21243) - Replacing an element of an idbag updates the wrong row with the graph-based action queue
* [HHH-21240](https://hibernate.atlassian.net/browse/HHH-21240) - Updates of a loaded one-to-many map or array are lost or fail with the graph-based action queue
* [HHH-21239](https://hibernate.atlassian.net/browse/HHH-21239) - Writing a one-to-many collection fails for TABLE_PER_CLASS elements
* [HHH-21233](https://hibernate.atlassian.net/browse/HHH-21233) - Session factory fails to start with an @Audited entity on MariaDB and Db2
* [HHH-21232](https://hibernate.atlassian.net/browse/HHH-21232) - Custom SQL fails for a temporal or audited entity or collection
* [HHH-21229](https://hibernate.atlassian.net/browse/HHH-21229) - Foreign key referring to an unfetched lazy unique key is written as null
* [HHH-21228](https://hibernate.atlassian.net/browse/HHH-21228) - Audited mappedBy list or map with an index column cannot be read at a changeset
* [HHH-21225](https://hibernate.atlassian.net/browse/HHH-21225) - HQL inserts into a to-one association fail with an enabled load-by-key filter
* [HHH-21224](https://hibernate.atlassian.net/browse/HHH-21224) - Hibernate.get() can compare the value identifier when looking up an entity-valued map key
* [HHH-21223](https://hibernate.atlassian.net/browse/HHH-21223) - Hibernate.size() miscounts an empty list with a positive index base and embeddables with a null first column
* [HHH-21222](https://hibernate.atlassian.net/browse/HHH-21222) - Hibernate.size() and Hibernate.isEmpty() return stale counts for initialized or modified collections
* [HHH-21218](https://hibernate.atlassian.net/browse/HHH-21218) - Historical find() overflows the stack when fetching mutually referencing temporal entities
* [HHH-21217](https://hibernate.atlassian.net/browse/HHH-21217) - Inserting and updating temporal entities in one flush can close the replacement row
* [HHH-21216](https://hibernate.atlassian.net/browse/HHH-21216) - Historical collection left joins expose obsolete memberships and size() counts rows across audit revisions
* [HHH-21215](https://hibernate.atlassian.net/browse/HHH-21215) - size(), member of and max/min(elements()) over a collection ignore soft delete and many-to-many restrictions
* [HHH-21214](https://hibernate.atlassian.net/browse/HHH-21214) - A restriction on the join table of a many-to-many association is lost when the table of the associated entity is not joined
* [HHH-21213](https://hibernate.atlassian.net/browse/HHH-21213) - An implicit join of a collection with soft delete is rendered as a left join
* [HHH-21209](https://hibernate.atlassian.net/browse/HHH-21209) - HbmXmlTransformer drops unique and sql-type from the column of a <many-to-one>
* [HHH-21206](https://hibernate.atlassian.net/browse/HHH-21206) - Mapping XSD rejects <generated> together with an explicit type in <basic>, so a transformed hbm.xml property cannot be read back
* [HHH-21203](https://hibernate.atlassian.net/browse/HHH-21203) - @OnDelete on an entity class which is not a JOINED subclass is not rejected
* [HHH-21196](https://hibernate.atlassian.net/browse/HHH-21196) - Schema script URL failures hide the IOException and can leak the opened stream
* [HHH-21195](https://hibernate.atlassian.net/browse/HHH-21195) - TimeUtcAsJdbcTimeJdbcType doesn't handle times going before EPOCH
* [HHH-21186](https://hibernate.atlassian.net/browse/HHH-21186) - Removing entries inflates the LRU access queue count in BoundedConcurrentHashMap
* [HHH-21178](https://hibernate.atlassian.net/browse/HHH-21178) - EDB: current_timestamp treated as stable within a transaction
* [HHH-21177](https://hibernate.atlassian.net/browse/HHH-21177) - toHqlString() renders a with clause which the HQL translator does not accept
* [HHH-21176](https://hibernate.atlassian.net/browse/HHH-21176) - toHqlString() renders a correlation as an element of the from clause of a subquery
* [HHH-21174](https://hibernate.atlassian.net/browse/HHH-21174) - toHqlString() fails for a join of a correlated root which is not an attribute join
* [HHH-21173](https://hibernate.atlassian.net/browse/HHH-21173) - ProcedureCall accepts an embeddable Type for a parameter or function return without a single-column mapping
* [HHH-21172](https://hibernate.atlassian.net/browse/HHH-21172) - Multi-column BETWEEN renders row-value syntax on dialects without row ordering support
* [HHH-21170](https://hibernate.atlassian.net/browse/HHH-21170) - Oracle: null nested XML aggregate is read as an empty embeddable, and is null predicates miss it
* [HHH-21169](https://hibernate.atlassian.net/browse/HHH-21169) - SQL Server: explicit fractional-second precision is ignored for TIME columns
* [HHH-21168](https://hibernate.atlassian.net/browse/HHH-21168) - Cast type sizing uses the converter’s domain Java type instead of the relational type
* [HHH-21167](https://hibernate.atlassian.net/browse/HHH-21167) - Oracle: binding a null @Struct value fails because the object type name is not passed
* [HHH-21166](https://hibernate.atlassian.net/browse/HHH-21166) - Audit work queue keeps pending work after a transaction rollback
* [HHH-21165](https://hibernate.atlassian.net/browse/HHH-21165) - An inner join of a collection of soft-deleted entities is rendered as a left join
* [HHH-21164](https://hibernate.atlassian.net/browse/HHH-21164) - json_value failing in some cases
* [HHH-21163](https://hibernate.atlassian.net/browse/HHH-21163) - A restriction given with on() to a join of a correlated root is ignored
* [HHH-21161](https://hibernate.atlassian.net/browse/HHH-21161) - Key-based pagination with a case-insensitive order skips and repeats rows
* [HHH-21160](https://hibernate.atlassian.net/browse/HHH-21160) - Copying an xmltable() function modifies the original and fails with ConcurrentModificationException
* [HHH-21159](https://hibernate.atlassian.net/browse/HHH-21159) - Structural comparison of SQM maps accepts a missing key, so queries with different JSON PASSING names are treated as the same query
* [HHH-21157](https://hibernate.atlassian.net/browse/HHH-21157) - An empty criteria junction used as an operand generates invalid SQL or matches every row
* [HHH-21156](https://hibernate.atlassian.net/browse/HHH-21156) - Negating an already negated criteria comparison predicate leaves it negated
* [HHH-21155](https://hibernate.atlassian.net/browse/HHH-21155) - Use the SQM tree as the query plan cache key for key-based pagination
* [HHH-21153](https://hibernate.atlassian.net/browse/HHH-21153) - getResultCount() / createCountQuery() fails for a distinct or grouped criteria query with no explicit selection
* [HHH-21152](https://hibernate.atlassian.net/browse/HHH-21152) - distinct(true) on a criteria query with no explicit selection is not rendered in SQL, so setMaxResults() limits joined rows instead of distinct roots
* [HHH-21151](https://hibernate.atlassian.net/browse/HHH-21151) - Versioned entity with @PreUpdate: auto-flush writes the old version to the database, the next update fails with OptimisticLockException
* [HHH-21135](https://hibernate.atlassian.net/browse/HHH-21135) - A filter on a collection which names an undefined filter is silently accepted
* [HHH-21133](https://hibernate.atlassian.net/browse/HHH-21133) - Removing an entity which references itself through a non-optional @ManyToOne with @OnDelete(CASCADE) fails with PropertyValueException on MariaDB
* [HHH-21132](https://hibernate.atlassian.net/browse/HHH-21132) - {alias} placeholder is not replaced in a @Filter on a to-one association with deduceAliasInjectionPoints = false
* [HHH-21130](https://hibernate.atlassian.net/browse/HHH-21130) - A filter condition containing a top-level OR is combined with other restrictions without parentheses
* [HHH-21129](https://hibernate.atlassian.net/browse/HHH-21129) - hibernate.validate_xml is documented as defaulting to true, but mapping XML is not validated unless it is set
* [HHH-21128](https://hibernate.atlassian.net/browse/HHH-21128) - Negated comparison predicate has the same HQL string as the unnegated one, giving wrong results from key-based pagination with the criteria plan cache
* [HHH-21120](https://hibernate.atlassian.net/browse/HHH-21120) - Static metamodel field for a @CompositeType attribute is generated as TemporalAttribute and left null at runtime (HHH005001)
* [HHH-21118](https://hibernate.atlassian.net/browse/HHH-21118) - Callback registered with EntityManagerFactory.addListener fires twice for an hbm.xml class mapped with entity-name
* [HHH-21112](https://hibernate.atlassian.net/browse/HHH-21112) - hibernate.transform_hbm_xml.enabled changes the schema of a constrained hbm.xml one-to-one and drops on-delete
* [HHH-21111](https://hibernate.atlassian.net/browse/HHH-21111) - on-delete declared for a one-to-one in mapping XML is silently ignored
* [HHH-21105](https://hibernate.atlassian.net/browse/HHH-21105) - AltibaseDialect renders "case end" for a CASE expression without WHEN fragments
* [HHH-21102](https://hibernate.atlassian.net/browse/HHH-21102) - Prevent lost mutations when legacy JDBC executors alternate batch keys
* [HHH-21101](https://hibernate.atlassian.net/browse/HHH-21101) - Correct collection history maintenance during action queue mutations
* [HHH-21061](https://hibernate.atlassian.net/browse/HHH-21061) - Session.isDirty() throws ConcurrentModificationException when a mapped getter initializes a lazy association
* [HHH-20980](https://hibernate.atlassian.net/browse/HHH-20980) - StandardLockingSupports.parameterized(..., supportsInnerJoins, resolver) passes supportsInnerJoins as readsWaitForUncommittedWrites

### Improvement
* [HHH-21235](https://hibernate.atlassian.net/browse/HHH-21235) - Custom SQL on a mappedBy collection is silently ignored
* [HHH-21202](https://hibernate.atlassian.net/browse/HHH-21202) - Reject @Table on an abstract entity class in a TABLE_PER_CLASS hierarchy
* [HHH-21175](https://hibernate.atlassian.net/browse/HHH-21175) - Remove unused private and package-private code
* [HHH-21171](https://hibernate.atlassian.net/browse/HHH-21171) - Resolve the audit changeset identifier mapping from the audit column
* [HHH-21148](https://hibernate.atlassian.net/browse/HHH-21148) - Route entity and embeddable instantiation through the accessor factory
* [HHH-21122](https://hibernate.atlassian.net/browse/HHH-21122) - @Cache on a @ManyToOne is silently ignored
* [HHH-21113](https://hibernate.atlassian.net/browse/HHH-21113) - @Column on a @CompositeType attribute is silently ignored
* [HHH-21100](https://hibernate.atlassian.net/browse/HHH-21100) - Enable Types.NULL binding for untyped nulls in PostgreSQLLegacyDialect
* [HHH-20759](https://hibernate.atlassian.net/browse/HHH-20759) - Update MySQL JDBC driver to 26.7.0
* [HHH-20616](https://hibernate.atlassian.net/browse/HHH-20616) - Improvements to Spanner Dialects
* [HHH-20592](https://hibernate.atlassian.net/browse/HHH-20592) - comparing embeddables to tuples
* [HHH-20549](https://hibernate.atlassian.net/browse/HHH-20549) - Update Jackson 3 to 3.2.1

### New Feature
* [HHH-20999](https://hibernate.atlassian.net/browse/HHH-20999) - Update Spanner emulator to 1.5.59 and enable supported features

### Sub-task
* [HHH-21158](https://hibernate.atlassian.net/browse/HHH-21158) - Remove support for HSQLDB versions older than 2.7
* [HHH-21063](https://hibernate.atlassian.net/browse/HHH-21063) - Remove support for PostgreSQL Advanced Server versions older than 14
* [HHH-21057](https://hibernate.atlassian.net/browse/HHH-21057) - Remove support for PostgreSQL versions older than 14

### Task
* [HHH-21201](https://hibernate.atlassian.net/browse/HHH-21201) - Update Agroal to 3.3
* [HHH-21185](https://hibernate.atlassian.net/browse/HHH-21185) - reject nonsensical join types
* [HHH-21147](https://hibernate.atlassian.net/browse/HHH-21147) - Upgrade c3p0 to 0.15.0
* [HHH-21126](https://hibernate.atlassian.net/browse/HHH-21126) - Update Spanner JDBC driver to 2.49.0
* [HHH-21125](https://hibernate.atlassian.net/browse/HHH-21125) - Update Jackson 3 to 3.3.0 and Jackson 2 to 2.23.0
* [HHH-21069](https://hibernate.atlassian.net/browse/HHH-21069) - Update Spanner JDBC driver to 2.47.0
* [HHH-21068](https://hibernate.atlassian.net/browse/HHH-21068) - Update Oracle JDBC driver to 23.26.4.0.0
* [HHH-21059](https://hibernate.atlassian.net/browse/HHH-21059) - Remove support for database versions that are unsupported by vendors 8.0 edition
* [HHH-21046](https://hibernate.atlassian.net/browse/HHH-21046) - Update MariaDB JDBC driver to 4.0.0
* [HHH-21045](https://hibernate.atlassian.net/browse/HHH-21045) - Update MySQL JDBC driver to 26.10.0
* [HHH-21040](https://hibernate.atlassian.net/browse/HHH-21040) - Update Spanner JDBC driver to 2.46.0
* [HHH-20930](https://hibernate.atlassian.net/browse/HHH-20930) - Update SAP HANA JDBC driver to 2.30.11
* [HHH-20888](https://hibernate.atlassian.net/browse/HHH-20888) - Update SQL Server JDBC driver to 13.6.0.jre11
* [HHH-20859](https://hibernate.atlassian.net/browse/HHH-20859) - Update Spanner JDBC driver to 2.44.0
* [HHH-19927](https://hibernate.atlassian.net/browse/HHH-19927) - Add Kotlin testing capability to ORM

## 8.0.0.CR1 (November 12, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/40500)


### Bug
* [HHH-21109](https://hibernate.atlassian.net/browse/HHH-21109) - EntityAgent skips @PostLoad on find(), refresh(), and JPQL entity loads
* [HHH-21096](https://hibernate.atlassian.net/browse/HHH-21096) - Untyped native query plan cache collisions cause parameter binding errors and incorrect results
* [HHH-21095](https://hibernate.atlassian.net/browse/HHH-21095) - Hibernate Processor infers an inaccessible nested entity as a named query result type
* [HHH-21093](https://hibernate.atlassian.net/browse/HHH-21093) - Fetching a sequence value executes the pending JDBC batch
* [HHH-21082](https://hibernate.atlassian.net/browse/HHH-21082) - NullPointerException when applying Jakarta Data expression sorts
* [HHH-21081](https://hibernate.atlassian.net/browse/HHH-21081) - IndexOutOfBoundsException for an empty CursoredPage beyond page 1
* [HHH-21072](https://hibernate.atlassian.net/browse/HHH-21072) - NullPointerException in BaseSqmToSqlAstConverter.visitLiteral for CriteriaBuilder.literal() of an enum constant with a class body
* [HHH-21071](https://hibernate.atlassian.net/browse/HHH-21071) - TABLE_PER_CLASS union generates unaliased derived tables for @Subselect subclasses (fails on MySQL: "Every derived table must have its own alias")
* [HHH-21066](https://hibernate.atlassian.net/browse/HHH-21066) - Entity join to an audited entity reuses its SQL alias in the point-in-time subquery
* [HHH-21065](https://hibernate.atlassian.net/browse/HHH-21065) - Index options of orm.xml are ignored
* [HHH-21058](https://hibernate.atlassian.net/browse/HHH-21058) - SqlServerGeographyType reads and binds SQL Server geography values with latitude and longitude swapped
* [HHH-21056](https://hibernate.atlassian.net/browse/HHH-21056) - CTE referenced without an alias gets an invalid SQL alias when its name is quoted
* [HHH-21055](https://hibernate.atlassian.net/browse/HHH-21055) - Array stored as VARBINARY gets its element type's default column length
* [HHH-21053](https://hibernate.atlassian.net/browse/HHH-21053) - Support @MapKeyFormula and <map-key-formula> for map keys
* [HHH-21052](https://hibernate.atlassian.net/browse/HHH-21052) - <caching includeLazy="false"/> is ignored in XML mappings
* [HHH-21047](https://hibernate.atlassian.net/browse/HHH-21047) - Disable DTD processing and external entity resolution by default when parsing XML
* [HHH-21043](https://hibernate.atlassian.net/browse/HHH-21043) - XML-mapped lifecycle callbacks pre-merge, pre/post-insert, pre/post-upsert and pre/post-delete are ignored 
* [HHH-21032](https://hibernate.atlassian.net/browse/HHH-21032) - Cached lock-timeout actions retain execution-specific state
* [HHH-21031](https://hibernate.atlassian.net/browse/HHH-21031) - Managed pessimistic force increment bypasses extended-scope acquisition
* [HHH-21030](https://hibernate.atlassian.net/browse/HHH-21030) - Wider pessimistic lock scope is ignored when the existing mode is equal or stronger
* [HHH-21029](https://hibernate.atlassian.net/browse/HHH-21029) - Follow-on rereading leaves entity and persistence-context versions inconsistent
* [HHH-21028](https://hibernate.atlassian.net/browse/HHH-21028) - Reject skip-locked requests requiring follow-on locking
* [HHH-21027](https://hibernate.atlassian.net/browse/HHH-21027) - Follow-on acquisition reports missing rows as successfully locked
* [HHH-21026](https://hibernate.atlassian.net/browse/HHH-21026) - Scalar projections can silently bypass pessimistic locking when follow-on acquisition is used
* [HHH-21010](https://hibernate.atlassian.net/browse/HHH-21010) - Repeated `refresh(..., PESSIMISTIC_WRITE)` can restore stale state on MySQL/MariaDB
* [HHH-21005](https://hibernate.atlassian.net/browse/HHH-21005) - Inconsistency in generate_series for H2
* [HHH-20975](https://hibernate.atlassian.net/browse/HHH-20975) - HbmXmlTransformer does not transfer <list-index base="N"/> to mapping.xml
* [HHH-20949](https://hibernate.atlassian.net/browse/HHH-20949) - @ConcreteProxy on JOINED hierarchy: filtering by a lazy @ManyToOne renders an empty `case end` in SQL
* [HHH-20944](https://hibernate.atlassian.net/browse/HHH-20944) - JpaPath interface is not overriding get() methods returning new *Expression interfaces
* [HHH-20939](https://hibernate.atlassian.net/browse/HHH-20939) - Restriction.greaterThan does not work with java.time.LocalDate
* [HHH-20926](https://hibernate.atlassian.net/browse/HHH-20926) - Envers MapCollectionMapper compares map keys using owner key type instead of index type
* [HHH-20910](https://hibernate.atlassian.net/browse/HHH-20910) - NullPointerException ordering collection updates when an uninitialized inverse collection is cleared
* [HHH-20871](https://hibernate.atlassian.net/browse/HHH-20871) - Nested @Any on treated subclass is not resolved after HHH-20632
* [HHH-20410](https://hibernate.atlassian.net/browse/HHH-20410) - @EnumeratedValue type resolving failed
* [HHH-20328](https://hibernate.atlassian.net/browse/HHH-20328) - NullPointerException when querying null values with result type = List.class
* [HHH-11931](https://hibernate.atlassian.net/browse/HHH-11931) - hibernate-processor generates invalid JPA metamodel classes for Spatial types

### Deprecation
* [HHH-20902](https://hibernate.atlassian.net/browse/HHH-20902) - Deprecations related to ImplicitNamingStrategy

### Improvement
* [HHH-21098](https://hibernate.atlassian.net/browse/HHH-21098) - Update to Hibernate Accessor 0.1.0.CR1
* [HHH-21076](https://hibernate.atlassian.net/browse/HHH-21076) - Managed-only cursor results can bypass locking acquisition callbacks
* [HHH-21075](https://hibernate.atlassian.net/browse/HHH-21075) - Direct-query pessimistic force increment precedes extended-scope acquisition
* [HHH-21050](https://hibernate.atlassian.net/browse/HHH-21050) - Drop deprecated Session get()/lock()/refresh() forms
* [HHH-21049](https://hibernate.atlassian.net/browse/HHH-21049) - Support follow-on locking with composite keys
* [HHH-21048](https://hibernate.atlassian.net/browse/HHH-21048) - New OuterJoinLockingType.NON_NULL_TARGETS
* [HHH-21038](https://hibernate.atlassian.net/browse/HHH-21038) - Fail transaction completion when closed SessionFactory prevents flushing (possible) pending changes
* [HHH-21016](https://hibernate.atlassian.net/browse/HHH-21016) - HbmXmlTransformer, support <timestamp source="db"> in hbm to xml transformation
* [HHH-21008](https://hibernate.atlassian.net/browse/HHH-21008) - Support @UpdateTimestamp in orm.xml via a new <update-timestamp> element
* [HHH-10470](https://hibernate.atlassian.net/browse/HHH-10470) - Mark bytecode enhancement fields as synthetic

### New Feature
* [HHH-21018](https://hibernate.atlassian.net/browse/HHH-21018) - TenantDataSourceMapper
* [HHH-20905](https://hibernate.atlassian.net/browse/HHH-20905) - Allow @Filter and @SQLRestriction on to-one associations
* [HHH-20617](https://hibernate.atlassian.net/browse/HHH-20617) - XSD support for @Temporal and @Audited
* [HHH-2737](https://hibernate.atlassian.net/browse/HHH-2737) - Support @SQLRestriction on ToOne attributes

### Task
* [HHH-21127](https://hibernate.atlassian.net/browse/HHH-21127) - Revert the default for hibernate.type.java_time_use_direct_jdbc
* [HHH-21104](https://hibernate.atlassian.net/browse/HHH-21104) - Upgrade to Jakarta Data 1.1 M4
* [HHH-21103](https://hibernate.atlassian.net/browse/HHH-21103) - Upgrade to Jakarta Persistence 4.0 M8
* [HHH-21036](https://hibernate.atlassian.net/browse/HHH-21036) - Align locking documentation with observable guarantees
* [HHH-21035](https://hibernate.atlassian.net/browse/HHH-21035) - Validate concurrency guarantees and optimistic locking lifecycle across database configurations
* [HHH-21033](https://hibernate.atlassian.net/browse/HHH-21033) - Verify lock-timeout cleanup across failures and early result closure
* [HHH-21025](https://hibernate.atlassian.net/browse/HHH-21025) - Review and strengthen Hibernate locking contracts

## 8.0.0.Beta4 (October 28, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/40489)


### Bug
* [HHH-21022](https://hibernate.atlassian.net/browse/HHH-21022) -  <exclude-from-versioning/> orm xml element is not processed by the XML mapping binder
* [HHH-21017](https://hibernate.atlassian.net/browse/HHH-21017) - Derive embeddable access from the containing class independently of attribute access overrides
* [HHH-21015](https://hibernate.atlassian.net/browse/HHH-21015) - StatelessSession: optional @OneToOne with a missing row throws EntityNotFoundException instead of yielding null (regression in 8.0.0.Beta3)
* [HHH-21013](https://hibernate.atlassian.net/browse/HHH-21013) - JTA completion callbacks lose the original transaction completion status
* [HHH-21012](https://hibernate.atlassian.net/browse/HHH-21012) - Stale updates using generated-value returning report missing generated values instead of optimistic locking failures
* [HHH-21011](https://hibernate.atlassian.net/browse/HHH-21011) - Locking.FollowOn options are ignored by lock() and refresh()
* [HHH-21004](https://hibernate.atlassian.net/browse/HHH-21004) - Fix Sybase locking bug
* [HHH-21002](https://hibernate.atlassian.net/browse/HHH-21002) - JSON-B auto-discovery fails when the API is present without a provider
* [HHH-21001](https://hibernate.atlassian.net/browse/HHH-21001) - @GenericGenerator on an attribute of a composite id fails with "Unsupported generated ModelPart"
* [HHH-21000](https://hibernate.atlassian.net/browse/HHH-21000) - NPE in StatelessFindByKeyOperation.loadFromSecondLevelCache() when LockMode is not defined
* [HHH-20997](https://hibernate.atlassian.net/browse/HHH-20997) - EntityAgent does not process @ElementCollection declared inside @Embeddable on insert/update/upsert
* [HHH-20996](https://hibernate.atlassian.net/browse/HHH-20996) - Graph-based ActionQueue writes deletes to the inverse side of a many-to-many association
* [HHH-20995](https://hibernate.atlassian.net/browse/HHH-20995) - Javadoc for JpaComplianceSettings incorrectly states default value
* [HHH-20994](https://hibernate.atlassian.net/browse/HHH-20994) - Graph-based ActionQueue executes each entity delete in its own JDBC batch
* [HHH-20993](https://hibernate.atlassian.net/browse/HHH-20993) - Fix cache-region enumeration and prepared-statement release statistics
* [HHH-20992](https://hibernate.atlassian.net/browse/HHH-20992) - @ExcludeDefaultListeners incorrectly suppresses discovered @EntityListener callbacks
* [HHH-20991](https://hibernate.atlassian.net/browse/HHH-20991) - @ExcludeDefaultListeners does not exclude package- and module-level listeners
* [HHH-20990](https://hibernate.atlassian.net/browse/HHH-20990) - HibernatePersistenceConfiguration bootstraps the SessionFactory twice
* [HHH-20985](https://hibernate.atlassian.net/browse/HHH-20985) - Schema tooling - targeting a URL ignores append setting
* [HHH-20983](https://hibernate.atlassian.net/browse/HHH-20983) - Hibernate Processor generates invalid code for `KeyedResultList` and `CursoredPage` methods of reactive repositories
* [HHH-20981](https://hibernate.atlassian.net/browse/HHH-20981) - Jakarta Data repo fails to find primary entity of reactive `@Find` method
* [HHH-20976](https://hibernate.atlassian.net/browse/HHH-20976) - Follow-on locking doesn't work with scrollable results
* [HHH-20972](https://hibernate.atlassian.net/browse/HHH-20972) - Processor fails on record projections of entities being compiled
* [HHH-20970](https://hibernate.atlassian.net/browse/HHH-20970) - Named native queries fail to implicitly instantiate record result classes
* [HHH-20951](https://hibernate.atlassian.net/browse/HHH-20951) - Inherited Quarkus Data entity metamodels generate incompatible static repository accessors
* [HHH-20947](https://hibernate.atlassian.net/browse/HHH-20947) - HbmXmlTransformer, NPE when transforming <one-to-one/> with property-ref and no class/entity-name
* [HHH-20935](https://hibernate.atlassian.net/browse/HHH-20935) - HbmXmlTransformer duplicates map-key join columns for element-collection maps with <map-key-many-to-many>
* [HHH-20934](https://hibernate.atlassian.net/browse/HHH-20934) - SQL Server date_trunc() emulation for versions before 2022 (16.x) issues
* [HHH-20931](https://hibernate.atlassian.net/browse/HHH-20931) - Unnesting array, JSON or XML with HANA in subquery fails
* [HHH-20906](https://hibernate.atlassian.net/browse/HHH-20906) - Bug in combination of @Audited, Joined Inheritance and @SecondaryTable
* [HHH-20901](https://hibernate.atlassian.net/browse/HHH-20901) - HbmXmlTransformer ignores batch-size attribute on collection mappings
* [HHH-20900](https://hibernate.atlassian.net/browse/HHH-20900) - HbmXmlTransformer does not transform foreign-key attribute from many-to-many element
* [HHH-20854](https://hibernate.atlassian.net/browse/HHH-20854) - HbmXmlTransformer does not preserve not-null="true" on collection <key> elements 
* [HHH-20852](https://hibernate.atlassian.net/browse/HHH-20852) - HbmXmlTransformer should convert many-to-one with unique="true" and orphan-removal to one-to-one
* [HHH-20850](https://hibernate.atlassian.net/browse/HHH-20850) - MySQL enum column gets ALTERed on every startup with hbm2ddl.auto=update, even with no schema change
* [HHH-20823](https://hibernate.atlassian.net/browse/HHH-20823) - HbmXmlTransformer does not transform hbm entity loaders
* [HHH-20818](https://hibernate.atlassian.net/browse/HHH-20818) - Missing join on parent class table in criteria
* [HHH-20810](https://hibernate.atlassian.net/browse/HHH-20810) - Database snapshot of a detached entity invokes the custom `EmbeddableInstantiator` with a bogus value array (regression in 7.4.x, works in 7.3.x)
* [HHH-20787](https://hibernate.atlassian.net/browse/HHH-20787) - NPEs in criteria multiselect when producing enum parameters
* [HHH-20753](https://hibernate.atlassian.net/browse/HHH-20753) - LinkageError during runtime enhancement from recursive loading of Byte Buddy classes
* [HHH-20646](https://hibernate.atlassian.net/browse/HHH-20646) - ClassCastException when selecting an entity from a lateral derived table
* [HHH-20440](https://hibernate.atlassian.net/browse/HHH-20440) - ConcreteSqmSelectQueryPlan forces TupleTransformer to provided suiteable constructor
* [HHH-19959](https://hibernate.atlassian.net/browse/HHH-19959) - `default-cascade` in hbm.xml is ignored in Hibernate 7
* [HHH-18532](https://hibernate.atlassian.net/browse/HHH-18532) - Date/time related JavaType's are not always properly unwrapping into java.util.Date subclasses
* [HHH-17354](https://hibernate.atlassian.net/browse/HHH-17354) - HQL queries do not handle quoted identifiers from sub-queries
* [HHH-14702](https://hibernate.atlassian.net/browse/HHH-14702) - NPE in JPA Criteria when use selectCase that return an enumerated
* [HHH-13537](https://hibernate.atlassian.net/browse/HHH-13537) - Identifier access override incorrectly determines access for embeddable collection elements and map keys
* [HHH-12184](https://hibernate.atlassian.net/browse/HHH-12184) - NPE selectCase LiteralExpression enumerated value
* [HHH-11977](https://hibernate.atlassian.net/browse/HHH-11977) - Wrong parameter binding when explicitly joining association targeting a non-PK
* [HHH-10875](https://hibernate.atlassian.net/browse/HHH-10875) - Iterator.remove not calling beforeRemove on PersistentIdentifierBag

### Improvement
* [HHH-20988](https://hibernate.atlassian.net/browse/HHH-20988) - Support Formula-Based Joins for @OneToOne Associations
* [HHH-20982](https://hibernate.atlassian.net/browse/HHH-20982) - Holistic review of the User Guide
* [HHH-20977](https://hibernate.atlassian.net/browse/HHH-20977) - Improve handling for cases where an entity class cannot use runtime proxying 
* [HHH-20960](https://hibernate.atlassian.net/browse/HHH-20960) - Adjust mapping.xsd based on JPA 4 correction for exclude-from-versioning
* [HHH-20959](https://hibernate.atlassian.net/browse/HHH-20959) - Use HTTPS for mapping.xsd namespace for 8.0
* [HHH-20954](https://hibernate.atlassian.net/browse/HHH-20954) - Remove relocation coordinates from hibernate-platform
* [HHH-20948](https://hibernate.atlassian.net/browse/HHH-20948) - HbmXmlTransformer, transform collection foreign keys referencing an alternate key (property-ref) in hbm.xml 
* [HHH-20946](https://hibernate.atlassian.net/browse/HHH-20946) - Update to Hibernate Accessor 0.1.0.Alpha6
* [HHH-20937](https://hibernate.atlassian.net/browse/HHH-20937) - Remove source file headers
* [HHH-20908](https://hibernate.atlassian.net/browse/HHH-20908) - HbmXmlTransformer should throw exception for unsupported `proxy` attribute
* [HHH-20907](https://hibernate.atlassian.net/browse/HHH-20907) - HbmXmlTransformer should reject unsupported cascade styles
* [HHH-20814](https://hibernate.atlassian.net/browse/HHH-20814) - HbmXmlTransformer does not transform hbm collection loaders
* [HHH-20565](https://hibernate.atlassian.net/browse/HHH-20565) - Update to CDI 5
* [HHH-20542](https://hibernate.atlassian.net/browse/HHH-20542) - Allow instantiation of IdClass types (and others?) even with --illegal-final-field-mutation=deny
* [HHH-20479](https://hibernate.atlassian.net/browse/HHH-20479) - Add documentation and checks for final persistent fields
* [HHH-19492](https://hibernate.atlassian.net/browse/HHH-19492) - Log message when scanning is triggered but only standard scanning is available
* [HHH-13784](https://hibernate.atlassian.net/browse/HHH-13784) - PrimitiveByteArrayJavaType should not write whole data to log
* [HHH-10607](https://hibernate.atlassian.net/browse/HHH-10607) - More visible logging for unscheduled deletions
* [HHH-9246](https://hibernate.atlassian.net/browse/HHH-9246) - Apply BeanValidation prior to JPA generateSchema()

### New Feature
* [HHH-20950](https://hibernate.atlassian.net/browse/HHH-20950) - Introduce proper hibernate-processor SPI
* [HHH-19821](https://hibernate.atlassian.net/browse/HHH-19821) - Add @GeneratorOptimizer
* [HHH-19722](https://hibernate.atlassian.net/browse/HHH-19722) - "Skinny" / non-platform BOM

### Sub-task
* [HHH-12168](https://hibernate.atlassian.net/browse/HHH-12168) - Support for Interceptors as CDI beans

### Task
* [HHH-21014](https://hibernate.atlassian.net/browse/HHH-21014) - Clean up deprecation warnings
* [HHH-20974](https://hibernate.atlassian.net/browse/HHH-20974) - Upgrade H2 to 2.5.252
* [HHH-20957](https://hibernate.atlassian.net/browse/HHH-20957) - Upgrade ByteBuddy to 1.18.14 (latest micro update) for Java 27
* [HHH-20858](https://hibernate.atlassian.net/browse/HHH-20858) - Upgrade H2 to 2.5.250

## 8.0.0.Beta4 (October 28, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/40489)


### Bug
* [HHH-21022](https://hibernate.atlassian.net/browse/HHH-21022) -  <exclude-from-versioning/> orm xml element is not processed by the XML mapping binder
* [HHH-21017](https://hibernate.atlassian.net/browse/HHH-21017) - Derive embeddable access from the containing class independently of attribute access overrides
* [HHH-21015](https://hibernate.atlassian.net/browse/HHH-21015) - StatelessSession: optional @OneToOne with a missing row throws EntityNotFoundException instead of yielding null (regression in 8.0.0.Beta3)
* [HHH-21013](https://hibernate.atlassian.net/browse/HHH-21013) - JTA completion callbacks lose the original transaction completion status
* [HHH-21012](https://hibernate.atlassian.net/browse/HHH-21012) - Stale updates using generated-value returning report missing generated values instead of optimistic locking failures
* [HHH-21011](https://hibernate.atlassian.net/browse/HHH-21011) - Locking.FollowOn options are ignored by lock() and refresh()
* [HHH-21004](https://hibernate.atlassian.net/browse/HHH-21004) - Fix Sybase locking bug
* [HHH-21002](https://hibernate.atlassian.net/browse/HHH-21002) - JSON-B auto-discovery fails when the API is present without a provider
* [HHH-21001](https://hibernate.atlassian.net/browse/HHH-21001) - @GenericGenerator on an attribute of a composite id fails with "Unsupported generated ModelPart"
* [HHH-21000](https://hibernate.atlassian.net/browse/HHH-21000) - NPE in StatelessFindByKeyOperation.loadFromSecondLevelCache() when LockMode is not defined
* [HHH-20997](https://hibernate.atlassian.net/browse/HHH-20997) - EntityAgent does not process @ElementCollection declared inside @Embeddable on insert/update/upsert
* [HHH-20996](https://hibernate.atlassian.net/browse/HHH-20996) - Graph-based ActionQueue writes deletes to the inverse side of a many-to-many association
* [HHH-20995](https://hibernate.atlassian.net/browse/HHH-20995) - Javadoc for JpaComplianceSettings incorrectly states default value
* [HHH-20994](https://hibernate.atlassian.net/browse/HHH-20994) - Graph-based ActionQueue executes each entity delete in its own JDBC batch
* [HHH-20993](https://hibernate.atlassian.net/browse/HHH-20993) - Fix cache-region enumeration and prepared-statement release statistics
* [HHH-20992](https://hibernate.atlassian.net/browse/HHH-20992) - @ExcludeDefaultListeners incorrectly suppresses discovered @EntityListener callbacks
* [HHH-20991](https://hibernate.atlassian.net/browse/HHH-20991) - @ExcludeDefaultListeners does not exclude package- and module-level listeners
* [HHH-20990](https://hibernate.atlassian.net/browse/HHH-20990) - HibernatePersistenceConfiguration bootstraps the SessionFactory twice
* [HHH-20985](https://hibernate.atlassian.net/browse/HHH-20985) - Schema tooling - targeting a URL ignores append setting
* [HHH-20983](https://hibernate.atlassian.net/browse/HHH-20983) - Hibernate Processor generates invalid code for `KeyedResultList` and `CursoredPage` methods of reactive repositories
* [HHH-20981](https://hibernate.atlassian.net/browse/HHH-20981) - Jakarta Data repo fails to find primary entity of reactive `@Find` method
* [HHH-20976](https://hibernate.atlassian.net/browse/HHH-20976) - Follow-on locking doesn't work with scrollable results
* [HHH-20972](https://hibernate.atlassian.net/browse/HHH-20972) - Processor fails on record projections of entities being compiled
* [HHH-20970](https://hibernate.atlassian.net/browse/HHH-20970) - Named native queries fail to implicitly instantiate record result classes
* [HHH-20951](https://hibernate.atlassian.net/browse/HHH-20951) - Inherited Quarkus Data entity metamodels generate incompatible static repository accessors
* [HHH-20947](https://hibernate.atlassian.net/browse/HHH-20947) - HbmXmlTransformer, NPE when transforming <one-to-one/> with property-ref and no class/entity-name
* [HHH-20935](https://hibernate.atlassian.net/browse/HHH-20935) - HbmXmlTransformer duplicates map-key join columns for element-collection maps with <map-key-many-to-many>
* [HHH-20934](https://hibernate.atlassian.net/browse/HHH-20934) - SQL Server date_trunc() emulation for versions before 2022 (16.x) issues
* [HHH-20931](https://hibernate.atlassian.net/browse/HHH-20931) - Unnesting array, JSON or XML with HANA in subquery fails
* [HHH-20906](https://hibernate.atlassian.net/browse/HHH-20906) - Bug in combination of @Audited, Joined Inheritance and @SecondaryTable
* [HHH-20901](https://hibernate.atlassian.net/browse/HHH-20901) - HbmXmlTransformer ignores batch-size attribute on collection mappings
* [HHH-20900](https://hibernate.atlassian.net/browse/HHH-20900) - HbmXmlTransformer does not transform foreign-key attribute from many-to-many element
* [HHH-20854](https://hibernate.atlassian.net/browse/HHH-20854) - HbmXmlTransformer does not preserve not-null="true" on collection <key> elements 
* [HHH-20852](https://hibernate.atlassian.net/browse/HHH-20852) - HbmXmlTransformer should convert many-to-one with unique="true" and orphan-removal to one-to-one
* [HHH-20850](https://hibernate.atlassian.net/browse/HHH-20850) - MySQL enum column gets ALTERed on every startup with hbm2ddl.auto=update, even with no schema change
* [HHH-20823](https://hibernate.atlassian.net/browse/HHH-20823) - HbmXmlTransformer does not transform hbm entity loaders
* [HHH-20818](https://hibernate.atlassian.net/browse/HHH-20818) - Missing join on parent class table in criteria
* [HHH-20810](https://hibernate.atlassian.net/browse/HHH-20810) - Database snapshot of a detached entity invokes the custom `EmbeddableInstantiator` with a bogus value array (regression in 7.4.x, works in 7.3.x)
* [HHH-20787](https://hibernate.atlassian.net/browse/HHH-20787) - NPEs in criteria multiselect when producing enum parameters
* [HHH-20753](https://hibernate.atlassian.net/browse/HHH-20753) - LinkageError during runtime enhancement from recursive loading of Byte Buddy classes
* [HHH-20646](https://hibernate.atlassian.net/browse/HHH-20646) - ClassCastException when selecting an entity from a lateral derived table
* [HHH-20440](https://hibernate.atlassian.net/browse/HHH-20440) - ConcreteSqmSelectQueryPlan forces TupleTransformer to provided suiteable constructor
* [HHH-19959](https://hibernate.atlassian.net/browse/HHH-19959) - `default-cascade` in hbm.xml is ignored in Hibernate 7
* [HHH-18532](https://hibernate.atlassian.net/browse/HHH-18532) - Date/time related JavaType's are not always properly unwrapping into java.util.Date subclasses
* [HHH-17354](https://hibernate.atlassian.net/browse/HHH-17354) - HQL queries do not handle quoted identifiers from sub-queries
* [HHH-14702](https://hibernate.atlassian.net/browse/HHH-14702) - NPE in JPA Criteria when use selectCase that return an enumerated
* [HHH-13537](https://hibernate.atlassian.net/browse/HHH-13537) - Identifier access override incorrectly determines access for embeddable collection elements and map keys
* [HHH-12184](https://hibernate.atlassian.net/browse/HHH-12184) - NPE selectCase LiteralExpression enumerated value
* [HHH-11977](https://hibernate.atlassian.net/browse/HHH-11977) - Wrong parameter binding when explicitly joining association targeting a non-PK
* [HHH-10875](https://hibernate.atlassian.net/browse/HHH-10875) - Iterator.remove not calling beforeRemove on PersistentIdentifierBag

### Improvement
* [HHH-20988](https://hibernate.atlassian.net/browse/HHH-20988) - Support Formula-Based Joins for @OneToOne Associations
* [HHH-20982](https://hibernate.atlassian.net/browse/HHH-20982) - Holistic review of the User Guide
* [HHH-20977](https://hibernate.atlassian.net/browse/HHH-20977) - Improve handling for cases where an entity class cannot use runtime proxying 
* [HHH-20960](https://hibernate.atlassian.net/browse/HHH-20960) - Adjust mapping.xsd based on JPA 4 correction for exclude-from-versioning
* [HHH-20959](https://hibernate.atlassian.net/browse/HHH-20959) - Use HTTPS for mapping.xsd namespace for 8.0
* [HHH-20954](https://hibernate.atlassian.net/browse/HHH-20954) - Remove relocation coordinates from hibernate-platform
* [HHH-20948](https://hibernate.atlassian.net/browse/HHH-20948) - HbmXmlTransformer, transform collection foreign keys referencing an alternate key (property-ref) in hbm.xml 
* [HHH-20946](https://hibernate.atlassian.net/browse/HHH-20946) - Update to Hibernate Accessor 0.1.0.Alpha6
* [HHH-20937](https://hibernate.atlassian.net/browse/HHH-20937) - Remove source file headers
* [HHH-20908](https://hibernate.atlassian.net/browse/HHH-20908) - HbmXmlTransformer should throw exception for unsupported `proxy` attribute
* [HHH-20907](https://hibernate.atlassian.net/browse/HHH-20907) - HbmXmlTransformer should reject unsupported cascade styles
* [HHH-20814](https://hibernate.atlassian.net/browse/HHH-20814) - HbmXmlTransformer does not transform hbm collection loaders
* [HHH-20565](https://hibernate.atlassian.net/browse/HHH-20565) - Update to CDI 5
* [HHH-20542](https://hibernate.atlassian.net/browse/HHH-20542) - Allow instantiation of IdClass types (and others?) even with --illegal-final-field-mutation=deny
* [HHH-20479](https://hibernate.atlassian.net/browse/HHH-20479) - Add documentation and checks for final persistent fields
* [HHH-19492](https://hibernate.atlassian.net/browse/HHH-19492) - Log message when scanning is triggered but only standard scanning is available
* [HHH-13784](https://hibernate.atlassian.net/browse/HHH-13784) - PrimitiveByteArrayJavaType should not write whole data to log
* [HHH-10607](https://hibernate.atlassian.net/browse/HHH-10607) - More visible logging for unscheduled deletions
* [HHH-9246](https://hibernate.atlassian.net/browse/HHH-9246) - Apply BeanValidation prior to JPA generateSchema()

### New Feature
* [HHH-20950](https://hibernate.atlassian.net/browse/HHH-20950) - Introduce proper hibernate-processor SPI
* [HHH-19821](https://hibernate.atlassian.net/browse/HHH-19821) - Add @GeneratorOptimizer
* [HHH-19722](https://hibernate.atlassian.net/browse/HHH-19722) - "Skinny" / non-platform BOM

### Sub-task
* [HHH-12168](https://hibernate.atlassian.net/browse/HHH-12168) - Support for Interceptors as CDI beans

### Task
* [HHH-21014](https://hibernate.atlassian.net/browse/HHH-21014) - Clean up deprecation warnings
* [HHH-20974](https://hibernate.atlassian.net/browse/HHH-20974) - Upgrade H2 to 2.5.252
* [HHH-20957](https://hibernate.atlassian.net/browse/HHH-20957) - Upgrade ByteBuddy to 1.18.14 (latest micro update) for Java 27
* [HHH-20858](https://hibernate.atlassian.net/browse/HHH-20858) - Upgrade H2 to 2.5.250

## 8.0.0.Beta3 (September 25, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/40456)


### Bug
* [HHH-20941](https://hibernate.atlassian.net/browse/HHH-20941) - Hibernate Processor IllegalArgumentException when processing @Query on repository with wildcard types in their type hierarchy
* [HHH-20933](https://hibernate.atlassian.net/browse/HHH-20933) - Entity with generic and join properties leads to different orders in getPropertyClosure / propertyAccessMap
* [HHH-20923](https://hibernate.atlassian.net/browse/HHH-20923) - ORDER BY clause missing from outer query when combining pagination with pessimistic locking on Oracle dialect

### Improvement
* [HHH-20940](https://hibernate.atlassian.net/browse/HHH-20940) - Allow configuring the accessor factory to "fallback" to reflection
* [HHH-20938](https://hibernate.atlassian.net/browse/HHH-20938) - Unify bootstrap divergence between bootstrap entry points
* [HHH-20929](https://hibernate.atlassian.net/browse/HHH-20929) - Changes for bootstrap logging
* [HHH-20922](https://hibernate.atlassian.net/browse/HHH-20922) - Upgrade to Hibernate Models 1.3.4
* [HHH-20866](https://hibernate.atlassian.net/browse/HHH-20866) - Clean up retrieval of packages/modules from ClassDetails

### Task
* [HHH-20932](https://hibernate.atlassian.net/browse/HHH-20932) - Add hibernate-accessor to hibernate-platform

## 8.0.0.Beta2 (September 23, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/39688)


### Bug
* [HHH-20896](https://hibernate.atlassian.net/browse/HHH-20896) - AdditionalMappingContributor with contributor name defined may not apply the XML mappings
* [HHH-20895](https://hibernate.atlassian.net/browse/HHH-20895) - Parameter.getParameterType() returns null for declared Criteria types and query parameters
* [HHH-20894](https://hibernate.atlassian.net/browse/HHH-20894) - StatelessSession upsert and upsertMultiple concurrency problem
* [HHH-20882](https://hibernate.atlassian.net/browse/HHH-20882) - Redact credentials from database connection info logging
* [HHH-20880](https://hibernate.atlassian.net/browse/HHH-20880) - Implement version locking for StatelessSession and EntityAgent
* [HHH-20879](https://hibernate.atlassian.net/browse/HHH-20879) - Correct exception conversion and transaction rollback handling for locking failures
* [HHH-20878](https://hibernate.atlassian.net/browse/HHH-20878) - Correct lock upgrades for managed entities returned by queries
* [HHH-20877](https://hibernate.atlassian.net/browse/HHH-20877) - Prevent read and write skew with LockModeType.OPTIMISTIC
* [HHH-20876](https://hibernate.atlassian.net/browse/HHH-20876) - StatelessSession: Interceptor#onLoad isn't called
* [HHH-20863](https://hibernate.atlassian.net/browse/HHH-20863) - ActionQueue.clear() does not clear transactionCompletionCallbacks on rollback, causing HHH90010101
* [HHH-20861](https://hibernate.atlassian.net/browse/HHH-20861) - HHH100503 logged at INFO for normal constraint violation scenarios
* [HHH-20860](https://hibernate.atlassian.net/browse/HHH-20860) - USE_SERVER_TRANSACTION_TIMESTAMPS=true doesn't work without TX
* [HHH-20857](https://hibernate.atlassian.net/browse/HHH-20857) - Bug with @Audited.Excluded and TABLE_PER_CLASS inheritance
* [HHH-20855](https://hibernate.atlassian.net/browse/HHH-20855) - SQL Server temporal rounding causing trouble with sub-micro input values
* [HHH-20849](https://hibernate.atlassian.net/browse/HHH-20849) - org.hibernate.query.range.Range#suffix wrongly expects pattern
* [HHH-20827](https://hibernate.atlassian.net/browse/HHH-20827) - Lazy @ManyToOne reference behaves eagerly when targeting an abstract @ConcreteProxy entity with bytecode enhancement disabled
* [HHH-20826](https://hibernate.atlassian.net/browse/HHH-20826) - Emit MERGE for on conflict do nothing on H2, Oracle, and SQL Server instead of silently dropping the conflict clause
* [HHH-20825](https://hibernate.atlassian.net/browse/HHH-20825) - Cache package-info resolution during metadata bootstrap
* [HHH-20822](https://hibernate.atlassian.net/browse/HHH-20822) - Follow-on pessimistic locking fails when an optional join-table row is absent
* [HHH-20816](https://hibernate.atlassian.net/browse/HHH-20816) - Ensure arguments to JSON functions don't allow SQL injection
* [HHH-20813](https://hibernate.atlassian.net/browse/HHH-20813) - Entity-level <sql-select> / <hql-select> were defined in the XSD but never processed
* [HHH-20806](https://hibernate.atlassian.net/browse/HHH-20806) - Join elimination in 7.x skips @SQLRestriction when querying by to-one association id
* [HHH-20805](https://hibernate.atlassian.net/browse/HHH-20805) - MySQL schema update fails, if foreignkey related index is unique
* [HHH-20804](https://hibernate.atlassian.net/browse/HHH-20804) - StatefulPersistenceContext.clear() does not release newEntityHolder
* [HHH-20801](https://hibernate.atlassian.net/browse/HHH-20801) - AnyType.guessEntityPersister uses the wrapped proxy instead of the unwrapped implementation in its fallback → UnknownEntityTypeException during flush logging
* [HHH-20800](https://hibernate.atlassian.net/browse/HHH-20800) -  HbmXmlTransformer emits invalid <transient> for inherited getters when a property-access entity extends an unmapped superclass
* [HHH-20795](https://hibernate.atlassian.net/browse/HHH-20795) -  <optimistic-locking> element in mapping XML is ignored (entity-level optimistic lock style not applied)
* [HHH-20791](https://hibernate.atlassian.net/browse/HHH-20791) - HbmXmlTransformer drops the <composite-id> generator
* [HHH-20788](https://hibernate.atlassian.net/browse/HHH-20788) - [Quarkus 3.20.5 / Hibernate ORM 6.6.40.Final] quarkus.otel.logs.enabled=true fails SessionFactory build for TABLE_PER_CLASS collections
* [HHH-20783](https://hibernate.atlassian.net/browse/HHH-20783) - hibernate.transactions{result="failure"} metric can transiently go negative due to non-atomic counter reads, breaking the whole Prometheus scrape on Micrometer 1.14+
* [HHH-20782](https://hibernate.atlassian.net/browse/HHH-20782) - @FilterJoinTable throws NPE when used with explicit HQL join
* [HHH-20779](https://hibernate.atlassian.net/browse/HHH-20779) - Envers: unwrap proxies in collection-change audit work units
* [HHH-20777](https://hibernate.atlassian.net/browse/HHH-20777) - HbmXmlTransformer fails to transform result set mappings with <return-scalar>
* [HHH-20776](https://hibernate.atlassian.net/browse/HHH-20776) - CriteriaBuilder.literal() mistypes an enum constant declared with a class body
* [HHH-20775](https://hibernate.atlassian.net/browse/HHH-20775) - hasHandwrittenMetamodel incorrectly skips Jakarta Data static metamodel generation on incremental builds
* [HHH-20774](https://hibernate.atlassian.net/browse/HHH-20774) - <dynamic-update> and <dynamic-insert> elements in XML mappings are silently ignored
* [HHH-20773](https://hibernate.atlassian.net/browse/HHH-20773) - @Basic(fetch=LAZY) field not served from 2LC for @Immutable entities with associations
* [HHH-20772](https://hibernate.atlassian.net/browse/HHH-20772) - ARRAY_AGG column in Jakarta Data query method cannot be mapped to result type property
* [HHH-20764](https://hibernate.atlassian.net/browse/HHH-20764) - Many-to-many order-by should fall back to join-table column names
* [HHH-20762](https://hibernate.atlassian.net/browse/HHH-20762) -  HbmXmlTransformer does not transfer order-by for <idbag> and <bag> collections
* [HHH-20752](https://hibernate.atlassian.net/browse/HHH-20752) -  XML <generic-generator> at entity-mappings level not resolved for collection-id generators
* [HHH-20750](https://hibernate.atlassian.net/browse/HHH-20750) - addInnerClass overwriting implementation with query metamodel for nested interfaces
* [HHH-20749](https://hibernate.atlassian.net/browse/HHH-20749) - HbmXmlTransformer: fix mapped-superclass generation for sibling entities with diverging mappings
* [HHH-20744](https://hibernate.atlassian.net/browse/HHH-20744) - UnknownTableReferenceException when querying the non-owning side of a one-to-one-mapping with a pessimistic lock mode
* [HHH-20743](https://hibernate.atlassian.net/browse/HHH-20743) - `hibernate-maven-plugin` `enhance` goal computes wrong class names when `fileSets` directory differs from `classesDirectory`
* [HHH-20726](https://hibernate.atlassian.net/browse/HHH-20726) - HbmXmlTransformer does not set discriminator column length when values exceed JPA default
* [HHH-20725](https://hibernate.atlassian.net/browse/HHH-20725) - EntityBinder, ToOneBinder and MapBinder do not read FK name from individual join column elements
* [HHH-20724](https://hibernate.atlassian.net/browse/HHH-20724) - HbmXmlTransformer loses secondary table key column name from nested <column> element
* [HHH-20723](https://hibernate.atlassian.net/browse/HHH-20723) - HbmXmlTransformer loses column name from nested <column> element in joined-subclass <key>
* [HHH-20720](https://hibernate.atlassian.net/browse/HHH-20720) - Hibernate processor: @Transactional annotation should be copied for all repositories, not just Jakarta Data
* [HHH-20718](https://hibernate.atlassian.net/browse/HHH-20718) - Invalid SQL when a to-one foreign key references an ancestor table in a JOINED hierarchy
* [HHH-20717](https://hibernate.atlassian.net/browse/HHH-20717) - HbmXmlTransformer does not set the required rename attribute for <import>
* [HHH-20716](https://hibernate.atlassian.net/browse/HHH-20716) - xml <hql-import> elements are parsed but never processed
* [HHH-20715](https://hibernate.atlassian.net/browse/HHH-20715) - HbmXmlTransformer does not generate mapped-superclass for entities with inherited members
* [HHH-20712](https://hibernate.atlassian.net/browse/HHH-20712) -  HbmXmlTransformer does not transfer on-delete="cascade" for many-to-one associations
* [HHH-20711](https://hibernate.atlassian.net/browse/HHH-20711) - HbmXmlTransformer does not support composite-id with id-class 
* [HHH-20709](https://hibernate.atlassian.net/browse/HHH-20709) - HbmXmlTransformer generates fetch-mode=JOIN for lazy collections causing eager initialization
* [HHH-20707](https://hibernate.atlassian.net/browse/HHH-20707) - Missing import for inner interface type in CDI accessor metamodel methods
* [HHH-20703](https://hibernate.atlassian.net/browse/HHH-20703) - HbmXmlTransformer does not resolve typedef alias for collection-type attribute
* [HHH-20699](https://hibernate.atlassian.net/browse/HHH-20699) - HbmXmlTransformer sets EAGER fetch on composite-id key-many-to-one instead of LAZY
* [HHH-20697](https://hibernate.atlassian.net/browse/HHH-20697) - HbmXmlTransformer generates spurious unique constraint on individual composite-id key-property column
* [HHH-20696](https://hibernate.atlassian.net/browse/HHH-20696) - Implicit name of list index columns not applied by MetadataBuilder
* [HHH-20694](https://hibernate.atlassian.net/browse/HHH-20694) -  HbmXmlTransformer fails to resolve mapped-by for inverse one-to-many when FK maps to composite-id key-property
* [HHH-20691](https://hibernate.atlassian.net/browse/HHH-20691) - Subclass not-null check constraint is inverted for null discriminator value
* [HHH-20690](https://hibernate.atlassian.net/browse/HHH-20690) - HbmXmlTransformer generates transient for mapped property when property name case differs from JavaBean convention
* [HHH-20687](https://hibernate.atlassian.net/browse/HHH-20687) - HbmXmlTransformer does not generate primary-key-join-column for shared PK one-to-one
* [HHH-20686](https://hibernate.atlassian.net/browse/HHH-20686) - HbmXmlTransformer does not transfer join tables for discriminator subclasses
* [HHH-20684](https://hibernate.atlassian.net/browse/HHH-20684) - HbmXmlTransformer does not generate transient markers for unmapped fields on discriminator subclasses
* [HHH-20683](https://hibernate.atlassian.net/browse/HHH-20683) -  HbmXmlTransformer does not set name on id element for dynamic entities with unnamed id
* [HHH-20682](https://hibernate.atlassian.net/browse/HHH-20682) - HbmXmlTransformer drops nullable column for natural-id properties without explicit column element
* [HHH-20675](https://hibernate.atlassian.net/browse/HHH-20675) - @FilterDef(applyToLoadByKey = true) breaks JOIN FETCH of a JOINED-inheritance to-one association: subclass table joins dropped from FROM while their columns remain in SELECT (invalid SQL)
* [HHH-20674](https://hibernate.atlassian.net/browse/HHH-20674) - HbmXmlTransformer does not transfer callable attribute for custom SQL statements
* [HHH-20673](https://hibernate.atlassian.net/browse/HHH-20673) -  HbmXmlTransformer drops unique and not-null constraints for properties without explicit column
* [HHH-20668](https://hibernate.atlassian.net/browse/HHH-20668) - AdditionalMappingContributor xml bindings lose contributor name
* [HHH-20666](https://hibernate.atlassian.net/browse/HHH-20666) - HbmXmlTransformer generates invalid java-type and jdbc-type-code for converted properties
* [HHH-20665](https://hibernate.atlassian.net/browse/HHH-20665) - In loadJackson3Modules, the ObjectMapper check incorrectly compares against a Jackson 2 instead of a Jackson 3 mapper class
* [HHH-20661](https://hibernate.atlassian.net/browse/HHH-20661) - HQL UNION fails when unioning java.util.Date from different attribute paths
* [HHH-20659](https://hibernate.atlassian.net/browse/HHH-20659) - HbmXmlTransformer loses immutability for properties using `imm_` type aliases
* [HHH-20658](https://hibernate.atlassian.net/browse/HHH-20658) - Null elements in inverse indexed one-to-many collections are silently compacted on write since 6.2 — list positions no longer survive a round-trip
* [HHH-20656](https://hibernate.atlassian.net/browse/HHH-20656) - HbmXmlTranformer should generate mapped-by for constrained one-to-one inverse side
* [HHH-20655](https://hibernate.atlassian.net/browse/HHH-20655) - HbmXmlTransformer drops index attributes from properties and many-to-one associations
* [HHH-20650](https://hibernate.atlassian.net/browse/HHH-20650) - CTE names/columns and generated recursive search/cycle columns are not quoted when they are reserved words
* [HHH-20649](https://hibernate.atlassian.net/browse/HHH-20649) -  HbmXmlTransformer loses not-null, unique, length, precision and scale on element collection columns
* [HHH-20648](https://hibernate.atlassian.net/browse/HHH-20648) -  HbmXmlTransformer generates duplicate transient declarations for inherited properties on subclass entities
* [HHH-20647](https://hibernate.atlassian.net/browse/HHH-20647) - Binding an NClob attribute fails on PostgreSQL with "Could not convert 'java.sql.NClob' to 'java.sql.Clob'"
* [HHH-20645](https://hibernate.atlassian.net/browse/HHH-20645) - HbmXmlTransformer loses insert="false"/update="false" for component properties without explicit column
* [HHH-20644](https://hibernate.atlassian.net/browse/HHH-20644) - HbmXmlTransformer crashes with AssertionFailure when shared embeddable has formula property
* [HHH-20640](https://hibernate.atlassian.net/browse/HHH-20640) - HbmXmlTransformer does not generate mapped-by for inverse many-to-many collections
* [HHH-20639](https://hibernate.atlassian.net/browse/HHH-20639) - HbmXmlTransformer drops filters defined on the <many-to-many> element
* [HHH-20638](https://hibernate.atlassian.net/browse/HHH-20638) - HbmXmlTransformer does not resolve HBM type names in filter-def parameters
* [HHH-20635](https://hibernate.atlassian.net/browse/HHH-20635) - HbmXmlTransformer does not set the access type on composite-element embeddables
* [HHH-20634](https://hibernate.atlassian.net/browse/HHH-20634) - Property based id generator configuration no longer working for EmbeddedId
* [HHH-20633](https://hibernate.atlassian.net/browse/HHH-20633) - Unnecessary cast to SessionFactoryImplementor in AuditLogFactory
* [HHH-20632](https://hibernate.atlassian.net/browse/HHH-20632) - Regression: UnknownTableReferenceException fetching an @Any discriminator through treat() (since 7.4.0, HHH-16730)
* [HHH-20627](https://hibernate.atlassian.net/browse/HHH-20627) - HbmXmlTransformer does not generate <attribute-override> when multiple components share the same embeddable class
* [HHH-20626](https://hibernate.atlassian.net/browse/HHH-20626) - HbmXmlTransformer does not generate <composite-user-type> for CompositeUserType components
* [HHH-20625](https://hibernate.atlassian.net/browse/HHH-20625) - Process composite-user-type XML registrations
* [HHH-20624](https://hibernate.atlassian.net/browse/HHH-20624) - StackOverflowError when creating entity manager with attribute converter hierarchy with generic parameter
* [HHH-20621](https://hibernate.atlassian.net/browse/HHH-20621) - NullPointerException in CacheEntityLoaderHelper.loadFromSessionCache with JOINED inheritance, lazy ManyToOne proxy to parent type, and join fetch on subtype query
* [HHH-20620](https://hibernate.atlassian.net/browse/HHH-20620) - The HbmXmlTransformer shoud add a map-key-type for User types and not for basic types

### Bug
* [HHH-20615](https://hibernate.atlassian.net/browse/HHH-20615) - The HbmXml transformer should set the correct access value for <embeddable>.
* [HHH-20614](https://hibernate.atlassian.net/browse/HHH-20614) - AnnotationBasedGenerator is not initialized when the interface is implemented by an (abstract) superclass instead of the concrete class (after upgrading to hibernate 7.3/7.4)
* [HHH-20606](https://hibernate.atlassian.net/browse/HHH-20606) - Single `@Id` from `@MappedSuperclass` is lost when an `@IdClass` entity shares the same superclass
* [HHH-20605](https://hibernate.atlassian.net/browse/HHH-20605) -  XML Mapping, property-ref on many-to-one is not propagated to the inverse one-to-many collection
* [HHH-20600](https://hibernate.atlassian.net/browse/HHH-20600) - HbmXmlTransformer does not generate <transient/> declarations for unmapped embeddable properties
* [HHH-20599](https://hibernate.atlassian.net/browse/HHH-20599) - HbmXmlTransformer sets wrong table attribute on composite-element columns causing secondary table error
* [HHH-20598](https://hibernate.atlassian.net/browse/HHH-20598) - HbmXmlTransformer converts sort="natural" as a comparator class name instead of <sort-natural/>
* [HHH-20596](https://hibernate.atlassian.net/browse/HHH-20596) - HbmXmlTransformer does not support key-many-to-one in non-aggregated composite-id
* [HHH-20593](https://hibernate.atlassian.net/browse/HHH-20593) -  HbmXmlTransformer does not convert one-to-one property-ref to mapped-by when the referenced property is a back-reference association
* [HHH-20591](https://hibernate.atlassian.net/browse/HHH-20591) - HbmXmlTransformer fails to resolve mapped-by for inverse one-to-many when back-reference is a key-many-to-one inside composite-id
* [HHH-20590](https://hibernate.atlassian.net/browse/HHH-20590) - HbmXmlTransformer does not transfer optimistic-lock attribute on collections
* [HHH-20588](https://hibernate.atlassian.net/browse/HHH-20588) - @Formula properties generate invalid SQL when used with paginated queries that include collection fetches
* [HHH-20587](https://hibernate.atlassian.net/browse/HHH-20587) - Log "Attempt to stop an already-stopped RegionFactory" is a warning but should just be debug
* [HHH-20586](https://hibernate.atlassian.net/browse/HHH-20586) - GlobalRegistrationsImpl is not extracting query hints correctly
* [HHH-20584](https://hibernate.atlassian.net/browse/HHH-20584) - HbmXmlTransformer does not generate transient mappings for unmapped entity properties
* [HHH-20583](https://hibernate.atlassian.net/browse/HHH-20583) - Spurious HHH90010101 / HHH90010108 warnings on every bulk operation under container-managed JTA (Hibernate 7.3 / WildFly)
* [HHH-20582](https://hibernate.atlassian.net/browse/HHH-20582) - Envers `ToOneRelationMetadataGenerator.checkMappedByAudited` fails when inverse `@OneToOne` mappedBy points to a property declared on a superclass `@Entity`
* [HHH-20581](https://hibernate.atlassian.net/browse/HHH-20581) - ORM XML reader does not process <table-expression> for subselect entity mappings
* [HHH-20580](https://hibernate.atlassian.net/browse/HHH-20580) -  HbmXmlTransformer should not add a table attribute for entities mapped to a <subselect>
* [HHH-20574](https://hibernate.atlassian.net/browse/HHH-20574) - ORM XML reader package-qualifies target-entity for dynamic entity associations
* [HHH-20573](https://hibernate.atlassian.net/browse/HHH-20573) - XML mapping, Exception in BasicValueBinder when processing collections on dynamic entities
* [HHH-20570](https://hibernate.atlassian.net/browse/HHH-20570) - missing option support with StatelessSession
* [HHH-20561](https://hibernate.atlassian.net/browse/HHH-20561) - NullPointerException in Query.setCacheRetrieveMode() and Query.setCacheStoreMode()
* [HHH-20556](https://hibernate.atlassian.net/browse/HHH-20556) - hibernate-processor fails if @OrderBy is used with constant from static metamodel
* [HHH-20550](https://hibernate.atlassian.net/browse/HHH-20550) - SqmSelectStatement.createCountQuery() doesn't copy CTE statements
* [HHH-20524](https://hibernate.atlassian.net/browse/HHH-20524) - Inline dirty checking + @DynamicUpdate: a dirty scalar sorting after a nested-embeddable path is omitted from the UPDATE (silent data loss)
* [HHH-20522](https://hibernate.atlassian.net/browse/HHH-20522) - Json array and object construction doesn't handle values of type UUID, timestamp, binary well
* [HHH-20515](https://hibernate.atlassian.net/browse/HHH-20515) - Adjust default for SessionCheckMode on Session.findMultiple()
* [HHH-20511](https://hibernate.atlassian.net/browse/HHH-20511) - Oracle JSON value handling of UUID broken
* [HHH-20509](https://hibernate.atlassian.net/browse/HHH-20509) - Hibernate Data Repositories generates a BasicRepository impl that can't 'saveAll' entities with null ids
* [HHH-20472](https://hibernate.atlassian.net/browse/HHH-20472) - Generated metamodel class missing `List` import
* [HHH-20467](https://hibernate.atlassian.net/browse/HHH-20467) - StackOverflow with Converters with unbounded Generics
* [HHH-20452](https://hibernate.atlassian.net/browse/HHH-20452) - @OneToMany mapping silently dropped when orm.xml contributes a partial overlay (entity-listeners only) to an entity whose @Id is inherited from a @MappedSuperclass
* [HHH-20438](https://hibernate.atlassian.net/browse/HHH-20438) - Basic-array body predicates fail with AssertionError from SqmMappingModelHelper.resolveSqmPath
* [HHH-20348](https://hibernate.atlassian.net/browse/HHH-20348) - `DataException` / `ClassCastException` when aggregating primitive
* [HHH-20343](https://hibernate.atlassian.net/browse/HHH-20343) - HTE (Bulk ID) temporary table ignores PhysicalNamingStrategy when using SequenceGenerator
* [HHH-20318](https://hibernate.atlassian.net/browse/HHH-20318) - Unable to update CLOB column
* [HHH-20223](https://hibernate.atlassian.net/browse/HHH-20223) - DB2 Json value handling of UUID, binary and timestamp with time zone broken
* [HHH-20146](https://hibernate.atlassian.net/browse/HHH-20146) - Cascade delete with bytecode enhancement throws transient exception
* [HHH-20043](https://hibernate.atlassian.net/browse/HHH-20043) - NodeBuilder#treat(Join, Class) wrongly assumes always singular joins
* [HHH-19930](https://hibernate.atlassian.net/browse/HHH-19930) - CascadeType on key-to-one attributes ignored when no id class is present
* [HHH-19569](https://hibernate.atlassian.net/browse/HHH-19569) - Hibernate 6 alias injection in native query problem when using Joined Inheritance
* [HHH-19566](https://hibernate.atlassian.net/browse/HHH-19566) - EntityFilterException not thrown (due to filter not applied)
* [HHH-19565](https://hibernate.atlassian.net/browse/HHH-19565) - @SQLRestriction leads to column being updated to null
* [HHH-19486](https://hibernate.atlassian.net/browse/HHH-19486) - SQLGrammarException when joining to subquery with Case expression
* [HHH-19485](https://hibernate.atlassian.net/browse/HHH-19485) - AssertionError when using Subquery with Case in Criteria API
* [HHH-19202](https://hibernate.atlassian.net/browse/HHH-19202) - array_intersects doesn't work with an array as a parameter
* [HHH-18911](https://hibernate.atlassian.net/browse/HHH-18911) - Usage of ConcreteProxy in lazy loaded ManyToOne reference
* [HHH-17020](https://hibernate.atlassian.net/browse/HHH-17020) - Can't use enum as string in join column when field is part of composite primary key
* [HHH-13347](https://hibernate.atlassian.net/browse/HHH-13347) - delimited-identifiers in orm.xml has no effect 
* [HHH-13010](https://hibernate.atlassian.net/browse/HHH-13010) - Metamodel Generator chooses wrong default access type when child entity in hierarchy hasn't own access type annotation
* [HHH-4451](https://hibernate.atlassian.net/browse/HHH-4451) - StatefulPersistenceContext.deserialize must re-inject field interceptors after reading the entities from the input stream

### Deprecation
* [HHH-20862](https://hibernate.atlassian.net/browse/HHH-20862) - Deprecate reflection optimizer and related property access APIs
* [HHH-20746](https://hibernate.atlassian.net/browse/HHH-20746) - Deprecate additional boot and mapping APIs removed in 9.0
* [HHH-20740](https://hibernate.atlassian.net/browse/HHH-20740) - Deprecate the ability to disable strict generator naming
* [HHH-20739](https://hibernate.atlassian.net/browse/HHH-20739) - Deprecate IdentifierGeneratorDefinition and friends
* [HHH-20738](https://hibernate.atlassian.net/browse/HHH-20738) - Deprecate GlobalRegistrations and friends
* [HHH-20734](https://hibernate.atlassian.net/browse/HHH-20734) - Deprecate SessionFactoryServiceRegistry, SessionFactoryServiceContributor and friends
* [HHH-20732](https://hibernate.atlassian.net/browse/HHH-20732) - Deprecate access to BootstrapContext on Integrator
* [HHH-20730](https://hibernate.atlassian.net/browse/HHH-20730) - Deprecate IdentifierGenerator extending ExportableProducer
* [HHH-20702](https://hibernate.atlassian.net/browse/HHH-20702) - Deprecate Component#setComponentClassName and Component#setDynamic
* [HHH-20700](https://hibernate.atlassian.net/browse/HHH-20700) - Deprecate broad arguments on UserTypeCreationContext
* [HHH-20678](https://hibernate.atlassian.net/browse/HHH-20678) - Deprecate methods on BootstrapContext
* [HHH-20676](https://hibernate.atlassian.net/browse/HHH-20676) - Deprecate MetadataSources, MetadataSourcesContributor , MetadataBuilder, MetadataBuilderInitializer, MetadataBuilderContributor, MetadataBuilderFactory
* [HHH-20672](https://hibernate.atlassian.net/browse/HHH-20672) - Deprecate MetadataBuildingOptions
* [HHH-20671](https://hibernate.atlassian.net/browse/HHH-20671) - Deprecate MetadataBuildingContext methods
* [HHH-20602](https://hibernate.atlassian.net/browse/HHH-20602) - Deprecate hibernate.mapping.default_list_semantics
* [HHH-20576](https://hibernate.atlassian.net/browse/HHH-20576) - deprecate @OptimisticLock

### Epic
* [HHH-19568](https://hibernate.atlassian.net/browse/HHH-19568) - summary of bugs related to the use @ManyToOne associations to entities with a @SQLRestriction

### Improvement
* [HHH-20909](https://hibernate.atlassian.net/browse/HHH-20909) - (Re)introduce client (extended) enhancement
* [HHH-20886](https://hibernate.atlassian.net/browse/HHH-20886) - Drop all OSGi metadata from artifacts
* [HHH-20883](https://hibernate.atlassian.net/browse/HHH-20883) - mutation SQL should consistently include the tenant id
* [HHH-20881](https://hibernate.atlassian.net/browse/HHH-20881) - Introduce TransactionConcurrency
* [HHH-20873](https://hibernate.atlassian.net/browse/HHH-20873) - Fix API->SPI violations on SessionFactory
* [HHH-20872](https://hibernate.atlassian.net/browse/HHH-20872) - Classify Interceptor as SPI
* [HHH-20868](https://hibernate.atlassian.net/browse/HHH-20868) - Move SQL AST and translators out of incubation
* [HHH-20867](https://hibernate.atlassian.net/browse/HHH-20867) - Implement support for JPA 4 distinction for class, package-descriptor and model-descriptor
* [HHH-20865](https://hibernate.atlassian.net/browse/HHH-20865) - Upgrade to hibernate-models 1.3
* [HHH-20856](https://hibernate.atlassian.net/browse/HHH-20856) - MySQLDialect#getCurrentTimestampSelection() should use now(6) for precision
* [HHH-20845](https://hibernate.atlassian.net/browse/HHH-20845) -  HbmXmlTransformer: Named queries inside <class> not prefixed with entity name 
* [HHH-20841](https://hibernate.atlassian.net/browse/HHH-20841) - Expose ClassDetailsRegistry and ModuleDetailsRegistry from Integrator.Context
* [HHH-20836](https://hibernate.atlassian.net/browse/HHH-20836) -  HbmXmlTransformer should transform the on-delete attribute from HBM <key> elements for <set>/<list>/<bag><key on-delete="cascade"/> 
* [HHH-20834](https://hibernate.atlassian.net/browse/HHH-20834) - HbmXmlTransformer: Map <key on-delete="..."> in <joined-subclass> to <on-delete> inside <entity>
* [HHH-20833](https://hibernate.atlassian.net/browse/HHH-20833) - Support @OnDelete annotation at the entity level in XML mappings
* [HHH-20831](https://hibernate.atlassian.net/browse/HHH-20831) - getLockMode() outside transactions
* [HHH-20829](https://hibernate.atlassian.net/browse/HHH-20829) - JPA requires IAE instead of QueryTypeMismatchException
* [HHH-20828](https://hibernate.atlassian.net/browse/HHH-20828) - @ExcludedFromVersioning and EntityAgent
* [HHH-20824](https://hibernate.atlassian.net/browse/HHH-20824) - EnumeratedValueConverter silently maps an unknown column value to null
* [HHH-20817](https://hibernate.atlassian.net/browse/HHH-20817) - HbmXmlTransformer translates callable <sql-query> to <named-native-query> instead of <named-stored-procedure-query>
* [HHH-20815](https://hibernate.atlassian.net/browse/HHH-20815) - Integrate Hibernate Accessor
* [HHH-20812](https://hibernate.atlassian.net/browse/HHH-20812) - Support <sql-select> / <hql-select> on collections in orm xml mapping 
* [HHH-20811](https://hibernate.atlassian.net/browse/HHH-20811) - HbmXmlTransformer, handle hbm polymorphism="explicit"
* [HHH-20808](https://hibernate.atlassian.net/browse/HHH-20808) - Support for bootstrap-safe and non-reusable beans in ManagedBeanRegistry
* [HHH-20792](https://hibernate.atlassian.net/browse/HHH-20792) - Flip the default for hibernate.type.java_time_use_direct_jdbc
* [HHH-20790](https://hibernate.atlassian.net/browse/HHH-20790) - Allow a generator to be declared on an <embedded-id> XML mapping
* [HHH-20767](https://hibernate.atlassian.net/browse/HHH-20767) - Improve cascade processing
* [HHH-20766](https://hibernate.atlassian.net/browse/HHH-20766) - Improve collection flush handling
* [HHH-20721](https://hibernate.atlassian.net/browse/HHH-20721) - JPQL IN-parameter binding throws/catches CoercionException on every execution
* [HHH-20719](https://hibernate.atlassian.net/browse/HHH-20719) - Allow contributors to define support for UUID-based id generation
* [HHH-20637](https://hibernate.atlassian.net/browse/HHH-20637) - HbmXmlTransformer does not transform <parent> declarations in component and composite-element mappings

### Improvement
* [HHH-20619](https://hibernate.atlassian.net/browse/HHH-20619) - Support SqlTypes constant for MapKeyJdbcType variant in XML mapping
* [HHH-20611](https://hibernate.atlassian.net/browse/HHH-20611) - Disallow quoted @Entity(name)
* [HHH-20610](https://hibernate.atlassian.net/browse/HHH-20610) - Default SessionCheckMode changed to ENABLED
* [HHH-20597](https://hibernate.atlassian.net/browse/HHH-20597) - Upgrade to hibernate-models 1.3
* [HHH-20595](https://hibernate.atlassian.net/browse/HHH-20595) - Make VersionJavaType not directly depend on SharedSessionContractImplementor
* [HHH-20572](https://hibernate.atlassian.net/browse/HHH-20572) - make EnabledFetchProfile an EntityManager.Option
* [HHH-20563](https://hibernate.atlassian.net/browse/HHH-20563) - missing covariant overrides on subtypes of CommonBuilder
* [HHH-20551](https://hibernate.atlassian.net/browse/HHH-20551) - Release JDBC resources after statement execution when no transaction is active
* [HHH-20538](https://hibernate.atlassian.net/browse/HHH-20538) - Improve AltibaseDialect compatibility with Hibernate ORM 8.0/7.4
* [HHH-20447](https://hibernate.atlassian.net/browse/HHH-20447) - Add since() and group() to @Incubating
* [HHH-20421](https://hibernate.atlassian.net/browse/HHH-20421) - NativeGenerator doesn't honor SequenceStyleGenerator's default increment_size
* [HHH-17990](https://hibernate.atlassian.net/browse/HHH-17990) - More advanced "proxy" classes (and tests) for session/statelessSession for use in other libraries
* [HHH-833](https://hibernate.atlassian.net/browse/HHH-833) - AbstractPersistentCollection should define a serialVersionUID

### New Feature
* [HHH-20893](https://hibernate.atlassian.net/browse/HHH-20893) - Add @DefaultListSemantics
* [HHH-20842](https://hibernate.atlassian.net/browse/HHH-20842) - Update Spanner emulator to 1.5.57 and enable supported features
* [HHH-20807](https://hibernate.atlassian.net/browse/HHH-20807) - AdjustableSettings API
* [HHH-20802](https://hibernate.atlassian.net/browse/HHH-20802) - Support annotations on module descriptors (module-info)
* [HHH-20751](https://hibernate.atlassian.net/browse/HHH-20751) - HbmXmlTransformer does not transform <idbag> collection-id elements
* [HHH-20748](https://hibernate.atlassian.net/browse/HHH-20748) - New @SPI annotation to clarify expectations around SPI providers
* [HHH-20692](https://hibernate.atlassian.net/browse/HHH-20692) - Copy jakarta.annotations.security annotations from Data Repository interfaces to implementations
* [HHH-20657](https://hibernate.atlassian.net/browse/HHH-20657) - Add <mutable> element to <basic> in mapping XSD
* [HHH-20651](https://hibernate.atlassian.net/browse/HHH-20651) - JP4 @PostCreate and @PreClose events
* [HHH-20636](https://hibernate.atlassian.net/browse/HHH-20636) - XSD add support for @Parent
* [HHH-20618](https://hibernate.atlassian.net/browse/HHH-20618) - XSD add support for @MapKeyJavaType, @MapKeyJdbcType, @MapKeyJdbcTypeCode
* [HHH-20571](https://hibernate.atlassian.net/browse/HHH-20571) - introduce EnabledFilter
* [HHH-20559](https://hibernate.atlassian.net/browse/HHH-20559) - query options
* [HHH-20558](https://hibernate.atlassian.net/browse/HHH-20558) - StatementBatchSize session option
* [HHH-20539](https://hibernate.atlassian.net/browse/HHH-20539) - subselect fetching as a FetchOption
* [HHH-20473](https://hibernate.atlassian.net/browse/HHH-20473) - package-level @EntityListeners
* [HHH-19555](https://hibernate.atlassian.net/browse/HHH-19555) - @SQLRestriction @JoinTable @ManyToOne
* [HHH-12016](https://hibernate.atlassian.net/browse/HHH-12016) - Support non-primary table columns in @SQLRestriction

### Proposal
* [HHH-20685](https://hibernate.atlassian.net/browse/HHH-20685) - Support Kotlin's covariant List in @Find repository parameters
* [HHH-20654](https://hibernate.atlassian.net/browse/HHH-20654) - Support for alternative nullability annotations in processor

### Remove Feature
* [HHH-20770](https://hibernate.atlassian.net/browse/HHH-20770) - Drop support for custom CascadeStyle and CascadeAction implementations
* [HHH-20769](https://hibernate.atlassian.net/browse/HHH-20769) - Drop LOCK cascading
* [HHH-20760](https://hibernate.atlassian.net/browse/HHH-20760) - Stop publishing relocation poms from `org.hibernate`

### Task
* [HHH-20851](https://hibernate.atlassian.net/browse/HHH-20851) - Upgrade to ant 1.10.18
* [HHH-20848](https://hibernate.atlassian.net/browse/HHH-20848) - Drop meaningless "provided" dependency to ant in hibernate-envers
* [HHH-20765](https://hibernate.atlassian.net/browse/HHH-20765) - Move cascade handling into a dedicated package 
* [HHH-20747](https://hibernate.atlassian.net/browse/HHH-20747) - Reorganize stuff needed for Dialect implementors to make them SPI
* [HHH-20736](https://hibernate.atlassian.net/browse/HHH-20736) - Tune the content of javadocs to reduce the size of files published to Maven Central
* [HHH-20653](https://hibernate.atlassian.net/browse/HHH-20653) - JPA4 BatchSize as renamed to BatchFetch
* [HHH-20642](https://hibernate.atlassian.net/browse/HHH-20642) - Handle renaming of Panache Next to Quarkus Data in hibernate-processor and add name SPI
* [HHH-20630](https://hibernate.atlassian.net/browse/HHH-20630) - Reverse engineering DTD is resolved over the network instead of from the classpath
* [HHH-20609](https://hibernate.atlassian.net/browse/HHH-20609) - Guard against connection leaks
* [HHH-20604](https://hibernate.atlassian.net/browse/HHH-20604) - Allow Hibernate Reactive to call NativeQueryImpl#resolveNonSelectQueryPlan
* [HHH-20594](https://hibernate.atlassian.net/browse/HHH-20594) - Allow Hibernate Reactive to ovveride a NonSelectQueryPlan

## 8.0.0.Beta1 (June 16, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/37640)


### Bug
* [HHH-20579](https://hibernate.atlassian.net/browse/HHH-20579) - Remove org.moditect.jfrunit dependency
* [HHH-20566](https://hibernate.atlassian.net/browse/HHH-20566) - HbmXmlTransformer uses wrong inheritance strategy for nested joined-subclass and union-subclass
* [HHH-20564](https://hibernate.atlassian.net/browse/HHH-20564) - HbmXmlTransformer does not transfer the generated attribute on basic properties
* [HHH-20557](https://hibernate.atlassian.net/browse/HHH-20557) - Dynamic XML mapping does not work with embeddable mappings
* [HHH-20544](https://hibernate.atlassian.net/browse/HHH-20544) - Remove proxy and polymorphism XML mapping attributes from entity mappings
* [HHH-20543](https://hibernate.atlassian.net/browse/HHH-20543) - The mutable="true" attribute of <natural-id> in xml mapping is not applied
* [HHH-20537](https://hibernate.atlassian.net/browse/HHH-20537) - XML embeddable mapping ignores access attribute when processing attributes
* [HHH-20536](https://hibernate.atlassian.net/browse/HHH-20536) - <read> and <write> element inside <attribute-override> are silently ignored in XML mappings
* [HHH-20518](https://hibernate.atlassian.net/browse/HHH-20518) - After updating from 7.3.6 to 7.4.0 hibernate enhance fails
* [HHH-20517](https://hibernate.atlassian.net/browse/HHH-20517) - FOR UPDATE ... SKIP LOCKED on Oracle 23+ fails if there's a lob column
* [HHH-20514](https://hibernate.atlassian.net/browse/HHH-20514) - XML mapping does not apply optimistic-lock attribute for <many-to-many> associations
* [HHH-20513](https://hibernate.atlassian.net/browse/HHH-20513) - XML entity mapping ignores `<mutable>false</mutable>` configuration
* [HHH-20504](https://hibernate.atlassian.net/browse/HHH-20504) - DataException (Parameter is not set) when updating only a collection of a versioned entity with with a @SQLUpdate
* [HHH-20502](https://hibernate.atlassian.net/browse/HHH-20502) - Validator-derived 'not null' constraints not propagated to history table
* [HHH-20491](https://hibernate.atlassian.net/browse/HHH-20491) - Persisting and then removing OneToOne entities in same flush throws StaleObjectStateException
* [HHH-20489](https://hibernate.atlassian.net/browse/HHH-20489) - ResultSetMapping/resultClass ignored in StoredProcedureQuery.getSingleResult(..)
* [HHH-20488](https://hibernate.atlassian.net/browse/HHH-20488) - Find by "IdClass" fails under JPA compliance mode enabled
* [HHH-20487](https://hibernate.atlassian.net/browse/HHH-20487) - setLockMode/Scope should throw IllegalStateException instead of UnsupportedOperationException
* [HHH-20484](https://hibernate.atlassian.net/browse/HHH-20484) - HbmXmlTransformer Generates Invalid <generic-generator> for <generator class="native"/>
* [HHH-20483](https://hibernate.atlassian.net/browse/HHH-20483) - HbmXmlTransformer removes quotes from table names
* [HHH-20481](https://hibernate.atlassian.net/browse/HHH-20481) - HbmXmlTransformer should normalize <map-key> type attribute values to Java type names during XML Conversion 
* [HHH-20477](https://hibernate.atlassian.net/browse/HHH-20477) - HbmXmlTransformer Ignores Cascade Attributes for <many-to-many> Mappings
* [HHH-20466](https://hibernate.atlassian.net/browse/HHH-20466) - Remove orphan-removal attribute for many-to-many xml mapping
* [HHH-20465](https://hibernate.atlassian.net/browse/HHH-20465) - Full Stateless Session mutation support for @Audited entities
* [HHH-20454](https://hibernate.atlassian.net/browse/HHH-20454) - HbmXmlTransformer generates an incorrect mapping for an HBM file containing a <many-to-one> association with a property-ref attribute.
* [HHH-20453](https://hibernate.atlassian.net/browse/HHH-20453) - Combining @Temporal entity mappings and a @Changelog leads to CCE
* [HHH-20451](https://hibernate.atlassian.net/browse/HHH-20451) - Hbm <map-key-many-to-many> is ignored during HbmXmlTransformer conversion
* [HHH-20434](https://hibernate.atlassian.net/browse/HHH-20434) - Selecting a MapAttribute should return map values and not the map itself
* [HHH-20425](https://hibernate.atlassian.net/browse/HHH-20425) - Identifier not detected while `@Id` is placed in `@MappedSuperClass` and combined with `@Access`
* [HHH-20357](https://hibernate.atlassian.net/browse/HHH-20357) - Component.sortProperties() reorders Envers originalId key, breaking joined audit-table FK/joins for JOINED inheritance
* [HHH-20324](https://hibernate.atlassian.net/browse/HHH-20324) - AnnotationException: overrides mapping specified using '@JoinColumnOrFormula' thrown when join column is overridden via XML mapping
* [HHH-20182](https://hibernate.atlassian.net/browse/HHH-20182) - OracleLegacyDialect try to deploy an unknown time type
* [HHH-20042](https://hibernate.atlassian.net/browse/HHH-20042) - unnecessary quoting of implicit column names when table name is quoted
* [HHH-19567](https://hibernate.atlassian.net/browse/HHH-19567) - EntityGraph.removeAttributeNode() should suppress EAGER fetching
* [HHH-9912](https://hibernate.atlassian.net/browse/HHH-9912) - ProcedureCall and multiple result-set mappings

### Deprecation
* [HHH-20578](https://hibernate.atlassian.net/browse/HHH-20578) - Deprecate SessionFactoryBuilder SPI
* [HHH-20406](https://hibernate.atlassian.net/browse/HHH-20406) - Deprecate hibernate-envers

### Improvement
* [HHH-20575](https://hibernate.atlassian.net/browse/HHH-20575) - Update HikariCP to 7.1.0
* [HHH-20554](https://hibernate.atlassian.net/browse/HHH-20554) - Upgrade to Jandex 3.6
* [HHH-20553](https://hibernate.atlassian.net/browse/HHH-20553) - Upgrade to hibernate-models 1.2
* [HHH-20548](https://hibernate.atlassian.net/browse/HHH-20548) - Update Micrometer to 1.17.0
* [HHH-20535](https://hibernate.atlassian.net/browse/HHH-20535) - Update Jackson 2 to 2.22.0
* [HHH-20534](https://hibernate.atlassian.net/browse/HHH-20534) - Update c3p0 to 0.14.1
* [HHH-20533](https://hibernate.atlassian.net/browse/HHH-20533) - Update Agroal to 3.2
* [HHH-20532](https://hibernate.atlassian.net/browse/HHH-20532) - Update EHCache to 3.12.0
* [HHH-20531](https://hibernate.atlassian.net/browse/HHH-20531) - Update Alitbase JDBC driver to 8.1.0.0.3
* [HHH-20528](https://hibernate.atlassian.net/browse/HHH-20528) - Upgrade Oracle Test Pilot Setup GitHub action to v1.0.24
* [HHH-20527](https://hibernate.atlassian.net/browse/HHH-20527) - Raise CUBRIDDialect minimum version to 10.2 and align capability flags
* [HHH-20508](https://hibernate.atlassian.net/browse/HHH-20508) - sort out all the Fetch[Mode|Style] enums
* [HHH-20503](https://hibernate.atlassian.net/browse/HHH-20503) - Support for JPA 4 @Fetch
* [HHH-20496](https://hibernate.atlassian.net/browse/HHH-20496) - Deprecate ValidationMode.DDL
* [HHH-20495](https://hibernate.atlassian.net/browse/HHH-20495) - Make sure we release resources (if needed) after stateless session operations
* [HHH-20493](https://hibernate.atlassian.net/browse/HHH-20493) - Complete the implementation of jakarta.persistence.Parameter
* [HHH-20492](https://hibernate.atlassian.net/browse/HHH-20492) - Closing ProcedureCall should not try resolving outputs 
* [HHH-20486](https://hibernate.atlassian.net/browse/HHH-20486) - Account for new validation group options introduced by Jakarta Persistence 4 and the change in their default values
* [HHH-20476](https://hibernate.atlassian.net/browse/HHH-20476) - EntityExistsException in JPA 4
* [HHH-20471](https://hibernate.atlassian.net/browse/HHH-20471) - IF [NOT] EXISTS DDL for 19.28+ versions of Oracle Database
* [HHH-20470](https://hibernate.atlassian.net/browse/HHH-20470) - Update Geolatte to 1.12
* [HHH-20469](https://hibernate.atlassian.net/browse/HHH-20469) - Update Agroal to 3.1.2
* [HHH-20464](https://hibernate.atlassian.net/browse/HHH-20464) - Support for custom EntityManager.CreationOption, EntityManager.Option, EntityAgent.CreationOption and EntityAgent.Option
* [HHH-20463](https://hibernate.atlassian.net/browse/HHH-20463) - Update Jackson 3 to 3.1.3
* [HHH-20462](https://hibernate.atlassian.net/browse/HHH-20462) - Update Jackson 2 to 2.21.3
* [HHH-20461](https://hibernate.atlassian.net/browse/HHH-20461) - Bugfix updates for various JDBC drivers
* [HHH-20460](https://hibernate.atlassian.net/browse/HHH-20460) - Update SQL Server JDBC driver to 13.4.0.jre11
* [HHH-20459](https://hibernate.atlassian.net/browse/HHH-20459) - Update Informix JDBC driver to 15.0.1.1
* [HHH-20458](https://hibernate.atlassian.net/browse/HHH-20458) - Update SAP HANA JDBC driver to 2.28.7
* [HHH-20457](https://hibernate.atlassian.net/browse/HHH-20457) - Update DB2 JDBC driver to 12.1.4.0
* [HHH-20456](https://hibernate.atlassian.net/browse/HHH-20456) - Update dom4j to 2.2.0
* [HHH-20455](https://hibernate.atlassian.net/browse/HHH-20455) - Update Log4j to 2.26.0
* [HHH-20450](https://hibernate.atlassian.net/browse/HHH-20450) - Branch Autonomous databases for Oracle Test Pilot
* [HHH-20449](https://hibernate.atlassian.net/browse/HHH-20449) - treat static queries as named queries
* [HHH-20445](https://hibernate.atlassian.net/browse/HHH-20445) - implement support for Jakarta Data 1.1
* [HHH-20442](https://hibernate.atlassian.net/browse/HHH-20442) - Add support for collection immutability in XML mapping
* [HHH-20437](https://hibernate.atlassian.net/browse/HHH-20437) - Review the list of Jakarta Validation constraints that should influence the DDL
* [HHH-20436](https://hibernate.atlassian.net/browse/HHH-20436) - Complete the implementation to support new lifecycle events (@PreMerge,@Pre/PostUpsert ...)
* [HHH-20435](https://hibernate.atlassian.net/browse/HHH-20435) - Sync the updates from Jakarta Persistence 4 XSDs to corresponding ORM extended equivalents
* [HHH-20431](https://hibernate.atlassian.net/browse/HHH-20431) - SchemaManagementAction in PersistenceConfiguration
* [HHH-20430](https://hibernate.atlassian.net/browse/HHH-20430) - JPA exception conversion for EntityAgent
* [HHH-20423](https://hibernate.atlassian.net/browse/HHH-20423) - Relax the strict JPQL compliance and make `select` optional
* [HHH-20420](https://hibernate.atlassian.net/browse/HHH-20420) - Upgrade Oracle JDBC driver to version 23.26.2.0.0 and Oracle Jackson OSON JDBC Extension to version 1.0.6
* [HHH-20415](https://hibernate.atlassian.net/browse/HHH-20415) - get rid of IntegralDataTypeHolder
* [HHH-20403](https://hibernate.atlassian.net/browse/HHH-20403) - Update Jandex to 3.5.3
* [HHH-20402](https://hibernate.atlassian.net/browse/HHH-20402) - Update JBoss Logging to 3.6.3
* [HHH-20401](https://hibernate.atlassian.net/browse/HHH-20401) - Update c3p0 to 0.13.0
* [HHH-20340](https://hibernate.atlassian.net/browse/HHH-20340) - Do not issue any statement when performing DDL and there is nothing to do
* [HHH-20295](https://hibernate.atlassian.net/browse/HHH-20295) - Add a true observer alternative to StatementInspector
* [HHH-20210](https://hibernate.atlassian.net/browse/HHH-20210) - Redesign ProcedureCall and Outputs
* [HHH-20141](https://hibernate.atlassian.net/browse/HHH-20141) - Add Session#getReference based on natural-id
* [HHH-20139](https://hibernate.atlassian.net/browse/HHH-20139) - Revamp scanning in lieu of JPA 4 changes
* [HHH-20135](https://hibernate.atlassian.net/browse/HHH-20135) - Implement support for <default-to-one-fetch-type/>
* [HHH-20134](https://hibernate.atlassian.net/browse/HHH-20134) - Implement support for @ExcludedFromVersioning
* [HHH-20097](https://hibernate.atlassian.net/browse/HHH-20097) - infer @Immutable for final fields of immutable type
* [HHH-20062](https://hibernate.atlassian.net/browse/HHH-20062) - `Class` overload for `jarFileUrl`
* [HHH-19951](https://hibernate.atlassian.net/browse/HHH-19951) - introduce DetachedObjectException
* [HHH-19509](https://hibernate.atlassian.net/browse/HHH-19509) - throw when session methods are invoked from a callback
* [HHH-19424](https://hibernate.atlassian.net/browse/HHH-19424) - Continue switching tests using hbm.xml to use mapping.xml
* [HHH-19417](https://hibernate.atlassian.net/browse/HHH-19417) - FetchProfile not properly overridden in mapping.xml
* [HHH-17922](https://hibernate.atlassian.net/browse/HHH-17922) - Redesign ActionQueue
* [HHH-12235](https://hibernate.atlassian.net/browse/HHH-12235) - Translate GenericJdbcException Oracle error code 08177

### New Feature
* [HHH-20526](https://hibernate.atlassian.net/browse/HHH-20526) - @Asynchronous repositories

### New Feature
* [HHH-20525](https://hibernate.atlassian.net/browse/HHH-20525) - Jakarta Data events for stateful repos
* [HHH-20516](https://hibernate.atlassian.net/browse/HHH-20516) - enforce discriminator-based multi-tenancy using native RLS
* [HHH-20512](https://hibernate.atlassian.net/browse/HHH-20512) - bytecode enhancer should unfinal entity classes and their methods
* [HHH-20510](https://hibernate.atlassian.net/browse/HHH-20510) - Bring back hibernate-ucp module
* [HHH-20505](https://hibernate.atlassian.net/browse/HHH-20505) - support CacheStoreMode, CacheRetrieveMode, BatchSize as FetchOptions
* [HHH-20490](https://hibernate.atlassian.net/browse/HHH-20490) - introduce MutationOrSelectionQuery
* [HHH-20475](https://hibernate.atlassian.net/browse/HHH-20475) - JPA4 converted parameters
* [HHH-20426](https://hibernate.atlassian.net/browse/HHH-20426) - @NamedNativeQuery result set mapping members
* [HHH-20389](https://hibernate.atlassian.net/browse/HHH-20389) - Flush-time (eventuality-based) bidirectional association management
* [HHH-20374](https://hibernate.atlassian.net/browse/HHH-20374) - Trigger entity listeners on changes to owned collections and owned associations
* [HHH-20372](https://hibernate.atlassian.net/browse/HHH-20372) - Support improvements to @Index and @XxxTable
* [HHH-20371](https://hibernate.atlassian.net/browse/HHH-20371) - Support for @EntityResult, @ColumnResult, and @ConstructorResult on a @StaticNativeQuery method
* [HHH-20370](https://hibernate.atlassian.net/browse/HHH-20370) - Support for @StaticQueryOptions
* [HHH-20369](https://hibernate.atlassian.net/browse/HHH-20369) - Allow entity listener to declare multiple callback methods of the same event type, for different entity types
* [HHH-20368](https://hibernate.atlassian.net/browse/HHH-20368) - Support for @Discoverable
* [HHH-20367](https://hibernate.atlassian.net/browse/HHH-20367) - Support for StatementOrTypedQuery
* [HHH-20366](https://hibernate.atlassian.net/browse/HHH-20366) - Support extended flush control
* [HHH-20364](https://hibernate.atlassian.net/browse/HHH-20364) - Support for creation of Criteria from JPQL strings
* [HHH-20363](https://hibernate.atlassian.net/browse/HHH-20363) - Support for expanded criteria and metamodel types
* [HHH-20362](https://hibernate.atlassian.net/browse/HHH-20362) - Support for @EntityListener
* [HHH-20342](https://hibernate.atlassian.net/browse/HHH-20342) - Implementation of "Safe Mode" for AI Assistant

### Proposal
* [HHH-20521](https://hibernate.atlassian.net/browse/HHH-20521) - EntityManager and EntityAgent injection in Jakarta Data
* [HHH-17558](https://hibernate.atlassian.net/browse/HHH-17558) - HQL queries returning detached collections

### Remove Feature
* [HHH-20568](https://hibernate.atlassian.net/browse/HHH-20568) - Make hibernate-micrometer dependency to Micrometer provided (compileOnly)
* [HHH-20545](https://hibernate.atlassian.net/browse/HHH-20545) - Remove remaining parts of the deprecated org.hibernate.transform package
* [HHH-20485](https://hibernate.atlassian.net/browse/HHH-20485) - remove @Cascade and CascadeType
* [HHH-20474](https://hibernate.atlassian.net/browse/HHH-20474) - clean up deprecated methods of Graph and RootGraph
* [HHH-20446](https://hibernate.atlassian.net/browse/HHH-20446) - Remove the requirement for setter/getter implementations to be Serializable
* [HHH-20429](https://hibernate.atlassian.net/browse/HHH-20429) - kill off FlushModeType
* [HHH-20413](https://hibernate.atlassian.net/browse/HHH-20413) - removal of many deprecated SPIs for H8
* [HHH-20412](https://hibernate.atlassian.net/browse/HHH-20412) - rework GenericGenerator
* [HHH-20136](https://hibernate.atlassian.net/browse/HHH-20136) - Remove Session.replicate() methods
* [HHH-20083](https://hibernate.atlassian.net/browse/HHH-20083) - Remove ExecuteUpdateResultCheckStyle and friends
* [HHH-18183](https://hibernate.atlassian.net/browse/HHH-18183) - Remove @Comment / @Comments

### Sub-task
* [HHH-20439](https://hibernate.atlassian.net/browse/HHH-20439) - enable ci for spanner

### Task
* [HHH-20482](https://hibernate.atlassian.net/browse/HHH-20482) - Avoid mutating any final field in tests
* [HHH-20375](https://hibernate.atlassian.net/browse/HHH-20375) - Prepare for JPA 4.0 M2 development
* [HHH-19990](https://hibernate.atlassian.net/browse/HHH-19990) - Move FindMultipleOptions enums as inner

## 8.0.0.Alpha1 (February 02, 2026)

[Full changelog](https://hibernate.atlassian.net/projects/HHH/versions/32326)


### Improvement
* [HHH-20129](https://hibernate.atlassian.net/browse/HHH-20129) - Move JPA callbacks to EntityPersister
* [HHH-20074](https://hibernate.atlassian.net/browse/HHH-20074) - Adapt Hibernate Query contracts to new JPA 4.0 structure

### Task
* [HHH-20028](https://hibernate.atlassian.net/browse/HHH-20028) - Update to Jakarta Persistence 4.0
