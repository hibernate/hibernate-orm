package org.hibernate;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.FindOption;
import jakarta.persistence.StatementReference;
import jakarta.persistence.TransactionRequiredException;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.CriteriaSelect;
import jakarta.persistence.criteria.CriteriaStatement;
import jakarta.persistence.sql.ResultSetMapping;
import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.batch.UndefinedBatchSizeException;
import org.hibernate.graph.RootGraph;
import org.hibernate.jdbc.ReturningWork;
import org.hibernate.jdbc.Work;
import org.hibernate.procedure.ProcedureCall;
import org.hibernate.query.IllegalMutationQueryException;
import org.hibernate.query.IllegalSelectQueryException;
import org.hibernate.query.MutationOrSelectionQuery;
import org.hibernate.query.MutationQuery;
import org.hibernate.query.NativeQuery;
import org.hibernate.query.Query;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.UnknownNamedQueryException;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaInsert;

import java.io.Serializable;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.hibernate.internal.TransactionManagement.manageTransaction;

/**
 * Declares operations that are common between {@link Session} and {@link StatelessSession}.
 *
 * @author Steve Ebersole
 */
public interface SharedSessionContract extends EntityHandler, AutoCloseable, Serializable {

	/**
	 * Obtain the tenant identifier associated with this session, as a string.
	 *
	 * @return The tenant identifier associated with this session, or {@code null}
	 *
	 * @see org.hibernate.context.spi.CurrentTenantIdentifierResolver
	 * @see SessionBuilder#tenantIdentifier(Object)
	 * @see SessionCreationOption.TenantId
	 */
	@Nullable
	String getTenantIdentifier();

	/**
	 * Obtain the tenant identifier associated with this session.
	 *
	 * @return The tenant identifier associated with this session, or {@code null}
	 * @since 6.4
	 *
	 * @see org.hibernate.context.spi.CurrentTenantIdentifierResolver
	 * @see SessionBuilder#tenantIdentifier(Object)
	 * @see SessionCreationOption.TenantId
	 */
	@Nullable
	Object getTenantIdentifierValue();

	/**
	 * Get the current {@linkplain CacheMode cache mode} for this session.
	 *
	 * @return the current cache mode
	 */
	@Nonnull
	CacheMode getCacheMode();

	/**
	 * Set the current {@linkplain CacheMode cache mode} for this session.
	 * <p>
	 * The cache mode determines the manner in which this session can interact with
	 * the second-level cache.
	 *
	 * @param cacheMode the new cache mode
	 */
	void setCacheMode(@Nonnull CacheMode cacheMode);

	/**
	 * End the session by releasing the JDBC connection and cleaning up.
	 *
	 * @throws HibernateException Indicates problems cleaning up.
	 */
	@Override
	void close() throws HibernateException;

	/**
	 * Check if the session is still open.
	 *
	 * @return {@code true} if it is open
	 */
	boolean isOpen();

	/**
	 * Check if the session is currently connected.
	 *
	 * @return {@code true} if it is connected
	 */
	boolean isConnected();

	/**
	 * Begin a unit of work and return the associated {@link Transaction} object.
	 * If a new underlying transaction is required, begin the transaction. Otherwise,
	 * continue the new work in the context of the existing underlying transaction.
	 *
	 * @apiNote
	 * The JPA-standard way to begin a new resource-local transaction is by calling
	 * {@link #getTransaction getTransaction().begin()}. But it's not always safe to
	 * execute this idiom.
	 * <ul>
	 * <li>JPA doesn't allow an {@link jakarta.persistence.EntityTransaction
	 * EntityTransaction} to represent a JTA transaction context. Therefore, when
	 * {@linkplain org.hibernate.jpa.spi.JpaCompliance#isJpaTransactionComplianceEnabled
	 * strict JPA transaction compliance} is enabled via, for example, setting
	 * {@value org.hibernate.cfg.JpaComplianceSettings#JPA_TRANSACTION_COMPLIANCE},
	 * the call to {@code getTransaction()} fails if transactions are managed by JTA.
	 * <p>
	 * On the other hand, this method does not fail when JTA transaction management
	 * is used, not even if strict JPA transaction compliance is enabled.
	 * <li>Even when resource-local transactions are in use, and even when strict JPA
	 * transaction compliance is <em>disabled</em>, the call to {@code begin()}
	 * fails if a transaction is already {@linkplain Transaction#isActive active}.
	 * <p>
	 * This method never fails when a transaction is already active. Instead,
	 * {@code beginTransaction()} simply returns the {@link Transaction} object
	 * representing the active transaction.
	 * </ul>
	 *
	 * @return an instance of {@link Transaction} representing the new transaction
	 *
	 * @see #getTransaction()
	 * @see Transaction#begin()
	 */
	@Nonnull
	Transaction beginTransaction();

	/**
	 * Get the {@link Transaction} instance associated with this session.
	 *
	 * @apiNote
	 * This method is the JPA-standard way to obtain an instance of
	 * {@link jakarta.persistence.EntityTransaction EntityTransaction}
	 * representing a resource-local transaction. But JPA doesn't allow an
	 * {@code EntityTransaction} to represent a JTA transaction. Therefore, when
	 * {@linkplain org.hibernate.jpa.spi.JpaCompliance#isJpaTransactionComplianceEnabled
	 * strict JPA transaction compliance} is enabled via, for example, setting
	 * {@value org.hibernate.cfg.JpaComplianceSettings#JPA_TRANSACTION_COMPLIANCE},
	 * this method fails if transactions are managed by JTA.
	 * <p>
	 * On the other hand, when JTA transaction management is used, and when
	 * strict JPA transaction compliance is <em>disabled</em>, this method happily
	 * returns a {@link Transaction} representing the current JTA transaction context.
	 *
	 * @return an instance of {@link Transaction} representing the transaction
	 *         associated with this session
	 *
	 * @see jakarta.persistence.EntityManager#getTransaction()
	 */
	@Nonnull
	Transaction getTransaction();

	/**
	 * Join the currently active JTA transaction.
	 *
	 * @see jakarta.persistence.EntityManager#joinTransaction()
	 *
	 * @since 6.2
	 */
	void joinTransaction();

	/**
	 * Check if the session is joined to the current transaction.
	 *
	 * @see #joinTransaction()
	 * @see jakarta.persistence.EntityManager#isJoinedToTransaction()
	 *
	 * @since 6.2
	 */
	boolean isJoinedToTransaction();

	/// Corollary to [#find(Class,Object)] for dynamic models.
	///
	/// @param entityName The entity name
	/// @param id The identifier
	/// @return The persistent instance, or null
	/// @throws IllegalArgumentException If the given name does not match
	/// a mapped dynamic entity
	/// @see SessionFactory#createGraphForDynamicEntity(String)
	/// @see #find(EntityGraph, Object, FindOption...)
	@Nullable
	default Object find(@Nonnull String entityName, @Nonnull Object id) {
		return find( entityName, id, LockMode.NONE );
	}

	/// Corollary to [#find(Class,Object,FindOption...)] for dynamic models.
	///
	/// @param entityName The entity name
	/// @param key The key (primary or natural, based on [KeyType])
	/// @param findOptions Options for the load operation.
	///
	/// @return The persistent instance, or null
	///
	/// @throws IllegalArgumentException If the given name does not match
	/// a mapped dynamic entity
	///
	/// @see SessionFactory#createGraphForDynamicEntity(String)
	/// @see #find(EntityGraph,Object,FindOption...)
	@Nullable
	Object find(@Nonnull String entityName, @Nonnull Object key, @Nullable FindOption... findOptions);

	/// Form of [#find(String,Object)] throwing [jakarta.persistence.EntityNotFoundException]
	/// if no entity exists for that id rather than returning null.
	///
	/// @param entityName The entity name
	/// @param id The identifier
	/// @return The persistent instance
	/// @throws IllegalArgumentException If the given name does not match
	/// a mapped dynamic entity
	/// @throws jakarta.persistence.EntityNotFoundException if no entity
	/// was found for the given `id`
	/// @see SessionFactory#createGraphForDynamicEntity(String)
	/// @see #get(EntityGraph, Object, FindOption...)
	@Nonnull
	default Object get(@Nonnull String entityName, @Nonnull Object id) {
		return get( entityName, id, LockMode.NONE );
	}

	/// Form of [#find(String,Object,FindOption...)] throwing [jakarta.persistence.EntityNotFoundException]
	/// if no entity exists for that id rather than returning null.
	///
	/// @param entityName The entity name
	/// @param key The key (primary or natural, based on [KeyType])
	/// @param findOptions Options for the load operation.
	///
	/// @return a persistent instance
	///
	/// @throws IllegalArgumentException If the given name does not match
	/// a mapped dynamic entity
	/// @throws jakarta.persistence.EntityNotFoundException if no entity
	/// was found for the given `key`
	///
	/// @see SessionFactory#createGraphForDynamicEntity(String)
	/// @see #get(EntityGraph,Object,FindOption...)
	@Nonnull
	Object get(@Nonnull String entityName, @Nonnull Object key, @Nullable FindOption... findOptions);

	/**
	 * Create a typed {@link Query} instance for the given HQL query
	 * string and given query result type.
	 * <ul>
	 * <li>If the query has a single item in the {@code select} list,
	 *     then the select item must be assignable to the given result
	 *     type.
	 * <li>Otherwise, if there are multiple select items, then the
	 *     select items will be packaged into an instance of the
	 *     result type. The result type must have an appropriate
	 *     constructor with parameter types matching the select items,
	 *     or it must be one of the types {@code Object[]},
	 *     {@link java.util.List}, {@link java.util.Map}, or
	 *     {@link jakarta.persistence.Tuple}.
	 * </ul>
	 * <p>
	 * If a query has no explicit {@code select} list, the select list
	 * is inferred from the given query result type:
	 * <ul>
	 * <li>if the result type is an entity type, the query must have
	 *     exactly one root entity in the {@code from} clause, it must
	 *     be assignable to the result type, and the inferred select
	 *     list will contain just that entity, or
	 * <li>otherwise, the select list contains every root entity and
	 *     every non-{@code fetch} joined entity, and each query result
	 *     will be packaged into an instance of the result type, just
	 *     as specified above.
	 * </ul>
	 * <p>
	 * If a query has no explicit {@code from} clause, and the given
	 * result type is an entity type, the root entity is inferred to
	 * be the result type.
	 * <p>
	 * Passing {@code Object.class} as the query result type is not
	 * recommended.
	 * <p>
	 * The returned {@code Query} may be executed by calling
	 * {@link SelectionQuery#getResultList()} or
	 * {@link SelectionQuery#getSingleResult()}.
	 *
	 * @param queryString The HQL query
	 * @param resultClass The {@link Class} object representing the
	 *                    query result type, which should not be
	 *                    {@code Object.class}
	 * @return The {@link Query} instance for manipulation and execution
	 *
	 * @see jakarta.persistence.EntityManager#createQuery(String,Class)
	 */
	@Override
	@Nonnull
	<R> SelectionQuery<R> createQuery(@Nonnull String queryString, @Nonnull Class<R> resultClass);

	/// Synonym for {@linkplain #createQuery(String,Class)}, offering generally easier
	/// readability for use code.  For example
	///
	/// ```java
	/// var peeps = session.createQuery(Person.class, "some really long query string" )
	/// 		...
	/// 		.list();
	/// ```
	/// as opposed to
	///
	/// ```java
	/// var peeps = session.createQuery("some really long query string", Person.class)
	/// 		...
	/// 		.list();
	/// ```
	@Nonnull
	default <R> SelectionQuery<R> createQuery(@Nonnull Class<R> resultClass, @Nonnull String hqlString) {
		return createQuery( hqlString, resultClass );
	}

	/**
	 * @see jakarta.persistence.EntityHandler#createQuery(String,EntityGraph)
	 */
	@Override
	@Nonnull
	<T> SelectionQuery<T> createQuery(@Nonnull String hqlString, @Nonnull EntityGraph<T> entityGraph);

	/**
	 * Create a {@link SelectionQuery} instance for the given HQL query
	 * string and given query result type.
	 * <ul>
	 * <li>If the query has a single item in the {@code select} list,
	 *     then the select item must be assignable to the given result
	 *     type.
	 * <li>Otherwise, if there are multiple select items, then the
	 *     select items will be packaged into an instance of the
	 *     result type. The result type must have an appropriate
	 *     constructor with parameter types matching the select items,
	 *     or it must be one of the types {@code Object[]},
	 *     {@link java.util.List}, {@link java.util.Map}, or
	 *     {@link jakarta.persistence.Tuple}.
	 * </ul>
	 * <p>
	 * If a query has no explicit {@code select} list, the select list
	 * is inferred from the given query result type:
	 * <ul>
	 * <li>if the result type is an entity type, the query must have
	 *     exactly one root entity in the {@code from} clause, it must
	 *     be assignable to the result type, and the inferred select
	 *     list will contain just that entity, or
	 * <li>otherwise, the select list contains every root entity and
	 *     every non-{@code fetch} joined entity, and each query result
	 *     will be packaged into an instance of the result type, just
	 *     as specified above.
	 * </ul>
	 * <p>
	 * If a query has no explicit {@code from} clause, and the given
	 * result type is an entity type, the root entity is inferred to
	 * be the result type.
	 * <p>
	 * Passing {@code Object.class} as the query result type is not
	 * recommended.
	 * <p>
	 * The returned {@code Query} may be executed by calling
	 * {@link SelectionQuery#getResultList()} or
	 * {@link SelectionQuery#getSingleResult()}.

	 * @param hqlString The HQL {@code select} query as a string
	 * @param resultType The {@link Class} object representing the
	 *                   query result type, which should not be
	 *                   {@code Object.class}
	 *
	 * @see jakarta.persistence.EntityManager#createQuery(String)
	 *
	 * @throws IllegalSelectQueryException if the given HQL query
	 *         is an {@code insert}, {@code update} or {@code delete}
	 *         statement
	 */
	<R> SelectionQuery<R> createSelectionQuery(String hqlString, Class<R> resultType);

	/**
	 * Create a {@link SelectionQuery} instance for the given HQL query
	 * string and given {@link EntityGraph}, which is interpreted as a
	 * {@linkplain org.hibernate.graph.GraphSemantic#LOAD load graph}.
	 * The query result type is the root entity of the given graph.
	 * <ul>
	 * <li>If the query has an explicit {@code select} clause, there must
	 *     be a single item in the {@code select} list, and the select
	 *     item must be assignable to the root type of the given graph.
	 * <li>Otherwise, if a query has no explicit {@code select} list, the
	 *     select list is inferred from the given entity graph. The query
	 *     must have exactly one root entity in the {@code from} clause,
	 *     it must be assignable to the root type of the given graph, and
	 *     the inferred select list will contain just that entity.
	 * </ul>
	 * <p>
	 * If a query has no explicit {@code from} clause, and the given
	 * result type is an entity type, the root entity is inferred to
	 * be the result type.
	 * <p>
	 * The returned {@code Query} may be executed by calling
	 * {@link SelectionQuery#getResultList()} or
	 * {@link SelectionQuery#getSingleResult()}.

	 * @param hqlString The HQL {@code select} query as a string
	 * @param resultGraph An {@link EntityGraph} whose root type is the
	 *                    query result type, which is interpreted as a
	 *                    {@linkplain org.hibernate.graph.GraphSemantic#LOAD
	 *                    load graph}
	 *
	 * @see jakarta.persistence.EntityManager#createQuery(String)
	 *
	 * @throws IllegalSelectQueryException if the given HQL query
	 *         is an {@code insert}, {@code update} or {@code delete}
	 *         statement
	 *
	 * @since 7.0
	 */
	<R> SelectionQuery<R> createSelectionQuery(String hqlString, EntityGraph<R> resultGraph);

	/**
	 * Create a {@link MutationQuery} reference for the given HQL insert,
	 * update, or delete statement.
	 *
	 * @param hqlString The HQL {@code insert}, {@code update}, or
	 *                  {@code delete} statement
	 *
	 * @throws IllegalMutationQueryException if the given HQL query
	 *         is a {@code select} query
	 */
	MutationQuery createMutationQuery(String hqlString);

	@Override
	@Nonnull
	MutationQuery createStatement(@Nonnull String hqlString);

	@Override
	@Nonnull
	MutationQuery createStatement(@Nonnull StatementReference statementReference);

	/**
	 * Create a typed {@link Query} instance for the given typed query reference.
	 *
	 * @param typedQueryReference the type query reference
	 *
	 * @return The {@link Query} instance for execution
	 *
	 * @throws IllegalArgumentException if a query has not been
	 * defined with the name of the typed query reference or if
	 * the query result is found to not be assignable to
	 * result class of the typed query reference
	 *
	 * @see jakarta.persistence.EntityManager#createQuery(TypedQueryReference)
	 */
	@Override
	@Nonnull
	<R> SelectionQuery<R> createQuery(@Nonnull TypedQueryReference<R> typedQueryReference);

	/**
	 * {@inheritDoc}
	 *
	 * @see #createSelectionQuery(CriteriaSelect)
	 * @see jakarta.persistence.EntityHandler#createQuery(CriteriaSelect)
	 */
	@Override
	@Nonnull
	<T> SelectionQuery<T> createQuery(@Nonnull CriteriaSelect<T> criteriaSelect);

	/**
	 * {@inheritDoc}
	 *
	 * @see #createMutationQuery(CriteriaStatement)
	 * @see jakarta.persistence.EntityHandler#createStatement(CriteriaStatement)
	 */
	@Override
	@Nonnull
	MutationQuery createStatement(@Nonnull CriteriaStatement<?> criteriaStatement);

	/**
	 * Create a {@link SelectionQuery} reference for the given
	 * {@link CriteriaQuery}.
	 *
	 * @see jakarta.persistence.EntityManager#createQuery(CriteriaSelect)
	 */
	@Nonnull
	<R> SelectionQuery<R> createSelectionQuery(@Nonnull CriteriaSelect<R> criteria);

	/**
	 * Create a {@link SelectionQuery} reference for the given
	 * {@link CriteriaQuery}.
	 *
	 * @see jakarta.persistence.EntityManager#createQuery(CriteriaSelect)
	 */
	@Nonnull
	<R> SelectionQuery<R> createSelectionQuery(@Nonnull CriteriaQuery<R> criteria);

	/**
	 * Create a {@link MutationQuery} from the given update criteria tree
	 */
	@Nonnull
	MutationQuery createMutationQuery(@Nonnull CriteriaStatement<?> criteriaStatement);

	/**
	 * Create a {@link MutationQuery} from the given insert criteria tree
	 */
	@Nonnull
	MutationQuery createMutationQuery(@Nonnull JpaCriteriaInsert<?> insert);

	/**
	 * Create a {@link Batch} for repeated execution of the given HQL insert, update, or delete statement,
	 * each time with different parameter values, via JDBC batching.
	 * <p>
	 * An {@code insert} statement with an {@code on conflict do update} clause, that is, an upsert, is a typical use:
	 * <pre>
	 * session.createBatch(
	 *         "insert into Item (id, name, quantity) values (:id, :name, :quantity)"
	 *                 + " on conflict (id) do update set quantity = excluded.quantity",
	 *         new Batch.Size(50)
	 * )
	 * </pre>
	 * <p>
	 * The statement is completely validated by this method, and no SQL is sent to the database until rows
	 * are {@linkplain Batch#add added} to the batch.
	 *
	 * @param hqlString The HQL {@code insert}, {@code update}, or {@code delete} statement.
	 * 		An {@code insert} statement may have an {@code on conflict} clause, and so may be an upsert.
	 * @param options Options controlling the batch
	 *
	 * @return The batch, which must be {@linkplain Batch#execute() executed}
	 * 		or {@linkplain Batch#close() closed} before the current transaction is committed
	 *
	 * @throws IllegalMutationQueryException if the given HQL query is a {@code select} query
	 * @throws TransactionRequiredException if there is no active transaction
	 * @throws UndefinedBatchSizeException if no JDBC batch size is defined
	 * @throws UnbatchableStatementException if the statement cannot be executed via JDBC batching
	 *
	 * @see Batch
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	@Nonnull
	Batch createBatch(@Nonnull String hqlString, Batch.Option... options);

	/**
	 * Create a {@link Batch} for repeated execution of the given criteria
	 * insert, update, or delete statement, each time with different
	 * parameter values, via JDBC batching.
	 * <p>
	 * The statement is completely validated by this method, and no SQL is
	 * sent to the database until rows are {@linkplain Batch#add added} to
	 * the batch.
	 *
	 * @param criteriaStatement The criteria statement
	 * @param options Options controlling the batch
	 *
	 * @return The batch, which must be {@linkplain Batch#execute() executed}
	 * 		or {@linkplain Batch#close() closed} before the current transaction is committed
	 *
	 * @throws TransactionRequiredException if there is no active transaction
	 * @throws UndefinedBatchSizeException if no JDBC batch size is defined
	 * @throws UnbatchableStatementException if the statement cannot be executed via JDBC batching
	 *
	 * @see Batch
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	@Nonnull
	Batch createBatch(@Nonnull CriteriaStatement<?> criteriaStatement, Batch.Option... options);

	/**
	 * Create a {@link NativeQuery} instance for the given native SQL query.
	 *
	 * @param sqlString The native (SQL) query string
	 *
	 * @return The {@link NativeQuery} instance for manipulation and execution
	 *
	 * @see jakarta.persistence.EntityHandler#createNativeQuery(String)
	 */
	@Override
	@Nonnull
	NativeQuery<?> createNativeQuery(@Nonnull String sqlString);

	/**
	 * Create a {@link NativeQuery} instance for the given native SQL query
	 * using an implicit mapping to the specified Java type.
	 * <ul>
	 * <li>If the given class is an entity class, this method is equivalent
	 *     to {@code createNativeQuery(sqlString).addEntity(resultClass)}.
	 * <li>If the given class has a registered
	 *     {@link org.hibernate.type.descriptor.java.JavaType}, then the
	 *     query must return a result set with a single column whose
	 *     {@code JdbcType} is compatible with that {@code JavaType}.
	 * <li>Otherwise, the select items will be packaged into an instance of
	 *     the result type. The result type must have an appropriate
	 *     constructor with parameter types matching the select items, or it
	 *     must be one of the types {@code Object[]}, {@link java.util.List},
	 *     {@link java.util.Map}, or {@link jakarta.persistence.Tuple}.
	 * </ul>
	 *
	 * @param sqlString The native (SQL) query string
	 * @param resultClass The Java type to map results to
	 *
	 * @return The {@link NativeQuery} instance for manipulation and execution
	 *
	 * @see jakarta.persistence.EntityHandler#createNativeQuery(String,Class)
	 */
	@Override
	@Nonnull
	<R> NativeQuery<R> createNativeQuery(@Nonnull String sqlString, @Nonnull Class<R> resultClass);

	/// Synonym for {@linkplain #createNativeQuery(String,Class)}, offering generally easier
	/// readability for use code.  For example
	///
	/// ```java
	/// var peeps = session.createNativeQuery(Person.class, "some really long query string" )
	/// 		...
	/// 		.list();
	/// ```
	/// as opposed to
	///
	/// ```java
	/// var peeps = session.createNativeQuery("some really long query string", Person.class)
	/// 		...
	/// 		.list();
	/// ```
	default <R> NativeQuery<R> createNativeQuery(Class<R> resultClass, String queryString) {
		return createNativeQuery( queryString, resultClass );
	}

	/**
	 * Create a {@link NativeQuery} instance for the given native SQL query
	 * using an implicit mapping to the specified Java entity type.
	 * <p>
	 * The given class must be an entity class. This method is equivalent to
	 * {@code createNativeQuery(sqlString).addEntity(tableAlias, resultClass)}.
	 *
	 * @param sqlString Native (SQL) query string
	 * @param resultClass The Java entity class to map results to
	 * @param tableAlias The table alias for columns in the result set
	 *
	 * @return The {@link NativeQuery} instance for manipulation and execution
	 *
	 * @see jakarta.persistence.EntityManager#createNativeQuery(String,Class)
	 */
	<R> NativeQuery<R> createNativeQuery(String sqlString, Class<R> resultClass, String tableAlias);

	/**
	 * Create a {@link NativeQuery} instance for the given native SQL query
	 * using an explicit mapping to the specified Java type.
	 * <p>
	 * The given result set mapping name must identify a mapping defined by
	 * a {@link jakarta.persistence.SqlResultSetMapping} annotation.
	 *
	 * @param sqlString The native (SQL) query string
	 * @param resultSetMappingName The explicit result mapping name
	 *
	 * @return The {@link NativeQuery} instance for manipulation and execution
	 *
	 * @see jakarta.persistence.EntityManager#createNativeQuery(String,Class)
	 * @see jakarta.persistence.SqlResultSetMapping
	 */
	<R> NativeQuery<R> createNativeQuery(String sqlString, String resultSetMappingName, Class<R> resultClass);

	/**
	 * Create a {@link NativeQuery} instance for the given native SQL statement.
	 *
	 * @param sqlString a native SQL statement string
	 *
	 * @return The NativeQuery instance for manipulation and execution
	 */
	MutationQuery createNativeMutationQuery(String sqlString);

	/**
	 * Create a typed {@link Query} instance for the given named query.
	 * The named query might be defined in HQL or in native SQL.
	 *
	 * @param name the name of a query defined in metadata
	 * @param resultClass the type of the query result
	 *
	 * @return The {@link Query} instance for manipulation and execution
	 *
	 * @throws IllegalArgumentException if a query has not been
	 * defined with the given name or if the query string is
	 * found to be invalid or if the query result is found to
	 * not be assignable to the specified type
	 *
	 * @see jakarta.persistence.EntityManager#createNamedQuery(String,Class)
	 */
	@Override
	@Nonnull
	<R> SelectionQuery<R> createNamedQuery(@Nonnull String name, @Nonnull Class<R> resultClass);

	@Override
	@Nonnull
	MutationQuery createNamedStatement(@Nonnull String name);

	@Nonnull
	<R> NativeQuery<R> createNamedQuery(@Nonnull String name, @Nonnull String resultSetMappingName);

	@Nonnull
	<R> NativeQuery<R> createNamedQuery(@Nonnull String name, @Nonnull String resultSetMappingName, @Nonnull Class<R> resultClass);

	@Override
	@Nonnull
	MutationQuery createNativeStatement(@Nonnull String sql);

	@Override
	@Nonnull
	NativeQuery<?> createNativeQuery(@Nonnull String sql, @Nonnull String resultSetMapping);

	@Override
	@Nonnull
	<T> TypedQuery<T> createNativeQuery(@Nonnull String sql, @Nonnull ResultSetMapping<T> resultSetMapping);

	/**
	 * Create a {@link SelectionQuery} instance for the named
	 * {@link jakarta.persistence.NamedQuery} with the given result type.
	 *
	 * @throws IllegalSelectQueryException if the given HQL query is not a select query
	 * @throws UnknownNamedQueryException if no query has been defined with the given name
	 */
	@Nonnull
	<R> SelectionQuery<R> createNamedSelectionQuery(@Nonnull String name, @Nonnull Class<R> resultType);

	/**
	 * Create a {@link MutationQuery} instance for the given named insert,
	 * update, or delete HQL query. The named query might be defined as
	 * {@linkplain  jakarta.persistence.NamedQuery HQL}) or
	 * {@linkplain  jakarta.persistence.NamedNativeQuery native-SQL}.
	 *
	 * @throws IllegalMutationQueryException if the given HQL query is a select query
	 * @throws UnknownNamedQueryException if no query has been defined with the given name
	 */
	@Nonnull
	MutationQuery createNamedMutationQuery(@Nonnull String name);

	/**
	 * Obtain a {@link ProcedureCall} based on a named template
	 *
	 * @param name The name given to the template
	 *
	 * @return The ProcedureCall
	 *
	 * @see jakarta.persistence.NamedStoredProcedureQuery
	 */
	@Nonnull
	ProcedureCall getNamedProcedureCall(@Nonnull String name);

	/**
	 * Create a {@link ProcedureCall} to a stored procedure.
	 *
	 * @param procedureName The name of the procedure.
	 *
	 * @return The representation of the procedure call.
	 */
	@Nonnull
	ProcedureCall createStoredProcedureCall(@Nonnull String procedureName);

	/**
	 * Create a {@link ProcedureCall} to a stored procedure with the given result
	 * set entity mappings. Each given class is considered a "root return".
	 *
	 * @param procedureName The name of the procedure.
	 * @param resultClasses The entity(s) to map the result on to.
	 *
	 * @return The representation of the procedure call.
	 */
	@Nonnull
	ProcedureCall createStoredProcedureCall(@Nonnull String procedureName, @Nonnull Class<?>... resultClasses);

	/**
	 * Create a {@link ProcedureCall} to a stored procedure with the given result
	 * set entity mappings.
	 *
	 * @param procedureName The name of the procedure.
	 * @param resultSetMappings The explicit result set mapping(s) to use for mapping the results
	 *
	 * @return The representation of the procedure call.
	 */
	@Nonnull
	ProcedureCall createStoredProcedureCall(@Nonnull String procedureName, @Nonnull String... resultSetMappings);

	/**
	 * Obtain a {@link ProcedureCall} based on a named template
	 *
	 * @param name The name given to the template
	 *
	 * @return The ProcedureCall
	 *
	 * @see jakarta.persistence.NamedStoredProcedureQuery
	 */
	@Nonnull
	ProcedureCall createNamedStoredProcedureQuery(@Nonnull String name);

	/**
	 * Create a {@link ProcedureCall} to a stored procedure.
	 *
	 * @param procedureName The name of the procedure.
	 *
	 * @return The representation of the procedure call.
	 */
	@Nonnull
	ProcedureCall createStoredProcedureQuery(@Nonnull String procedureName);

	/**
	 * Create a {@link ProcedureCall} to a stored procedure with the given result
	 * set entity mappings. Each given class is considered a "root return".
	 *
	 * @param procedureName The name of the procedure.
	 * @param resultClasses The entity(s) to map the result on to.
	 *
	 * @return The representation of the procedure call.
	 */
	@Nonnull
	ProcedureCall createStoredProcedureQuery(@Nonnull String procedureName, @Nonnull Class<?>... resultClasses);

	/**
	 * Create a {@link ProcedureCall} to a stored procedure with the given result set
	 * entity mappings.
	 *
	 * @param procedureName The name of the procedure.
	 * @param resultSetMappings The explicit result set mapping(s) to use for mapping the results
	 *
	 * @return The representation of the procedure call.
	 */
	@Nonnull
	ProcedureCall createStoredProcedureQuery(@Nonnull String procedureName, @Nonnull String... resultSetMappings);

	/**
	 * Get the session-level JDBC batch size for the current session.
	 *
	 * @return the current session-level JDBC batch size
	 *
	 * @since 5.2
	 *
	 * @see org.hibernate.boot.spi.SessionFactoryOptions#getJdbcBatchSize
	 * @see org.hibernate.boot.SessionFactoryBuilder#applyJdbcBatchSize
	 */
	@Nullable
	Integer getJdbcBatchSize();

	/**
	 * Set the session-level JDBC batch size. Override the
	 * {@linkplain org.hibernate.boot.spi.SessionFactoryOptions#getJdbcBatchSize
	 * factory-level} JDBC batch size controlled by the configuration property
	 * {@value org.hibernate.cfg.AvailableSettings#STATEMENT_BATCH_SIZE}.
	 *
	 * @apiNote Setting a session-level JDBC batch size for a
	 * {@link StatelessSession} triggers a sort of write-behind behaviour
	 * where operations are batched and executed asynchronously, undermining
	 * the semantics of the stateless programming model. We recommend the use
	 * of explicitly batching operations like
	 * {@link StatelessSession#insertMultiple insertMultiple()},
	 * {@link StatelessSession#updateMultiple updateMultiple()}, and
	 * {@link StatelessSession#deleteMultiple deleteMultiple()} instead.
	 *
	 * @param jdbcBatchSize the new session-level JDBC batch size
	 *
	 * @since 5.2
	 *
	 * @see org.hibernate.cfg.AvailableSettings#STATEMENT_BATCH_SIZE
	 * @see org.hibernate.boot.spi.SessionFactoryOptions#getJdbcBatchSize
	 * @see org.hibernate.boot.SessionFactoryBuilder#applyJdbcBatchSize
	 */
	void setJdbcBatchSize(@Nullable Integer jdbcBatchSize);

	/**
	 * Obtain a {@link HibernateCriteriaBuilder} which may be used to
	 * {@linkplain HibernateCriteriaBuilder#createQuery(Class) construct}
	 * {@linkplain org.hibernate.query.criteria.JpaCriteriaQuery criteria
	 * queries}.
	 *
	 * @return an instance of {@link HibernateCriteriaBuilder}
	 *
	 * @throws IllegalStateException if the session has been closed
	 *
	 * @see SessionFactory#getCriteriaBuilder()
	 */
	@Nonnull
	HibernateCriteriaBuilder getCriteriaBuilder();

	/**
	 * Perform work using the {@link java.sql.Connection} underlying by this session.
	 *
	 * @param work The work to be performed.
	 *
	 * @throws HibernateException Generally indicates wrapped {@link java.sql.SQLException}
	 *
	 * @apiNote This method competes with the JPA-defined method
	 *          {@link jakarta.persistence.EntityManager#runWithConnection}
	 */
	void doWork(@Nonnull Work work) throws HibernateException;

	/**
	 * Perform work using the {@link java.sql.Connection} underlying by this session,
	 * and return a result.
	 *
	 * @param work The work to be performed.
	 * @param <T> The type of the result returned from the work
	 *
	 * @return the result of calling {@link ReturningWork#execute}.
	 *
	 * @throws HibernateException Generally indicates wrapped {@link java.sql.SQLException}
	 *
	 * @apiNote This method competes with the JPA-defined method
	 *          {@link jakarta.persistence.EntityManager#callWithConnection}
	 */
	<T> T doReturningWork(@Nonnull ReturningWork<T> work);

	/**
	 * Create a new mutable instance of {@link EntityGraph}, with only
	 * a root node, allowing programmatic definition of the graph from
	 * scratch.
	 *
	 * @param rootType the root entity class of the graph
	 *
	 * @since 6.3
	 *
	 * @see org.hibernate.graph.EntityGraphs#createGraph(jakarta.persistence.metamodel.EntityType)
	 */
	@Nonnull
	<T> RootGraph<T> createEntityGraph(@Nonnull Class<T> rootType);

	/**
	 * Create a new mutable instance of {@link EntityGraph}, based on
	 * a predefined {@linkplain jakarta.persistence.NamedEntityGraph
	 * named entity graph}, allowing customization of the graph, or
	 * return {@code null} if there is no predefined graph with the
	 * given name.
	 *
	 * @param graphName the name of the graph
	 *
	 * @deprecated Use {@link #getEntityGraph(String)} instead.
	 *
	 * @since 6.3
	 */
	@Deprecated(since = "8.0", forRemoval = true)
	@Nullable
	RootGraph<?> createEntityGraph(@Nonnull String graphName);

	/**
	 * Create a new mutable instance of {@link EntityGraph}, based on
	 * a predefined {@linkplain jakarta.persistence.NamedEntityGraph
	 * named entity graph}, allowing customization of the graph, or
	 * return {@code null} if there is no predefined graph with the
	 * given name.
	 *
	 * @param rootType the root entity class of the graph
	 * @param graphName the name of the predefined named entity graph
	 * @throws IllegalArgumentException if the graph with the given
	 *         name does not have the given entity type as its root
	 *
	 * @deprecated Use {@link #getEntityGraph(Class, String)} instead.
	 *
	 * @since 6.3
	 */
	@Deprecated(since = "8.0", forRemoval = true)
	@Nullable
	<T> RootGraph<T> createEntityGraph(@Nonnull Class<T> rootType, @Nonnull String graphName);

	/**
	 * Obtain a mutable copy of a predefined
	 * {@linkplain jakarta.persistence.NamedEntityGraph named entity graph}.
	 *
	 * @param graphName the name of the predefined named entity graph
	 * @throws IllegalArgumentException if there is no predefined graph
	 *         with the given name
	 *
	 * @apiNote This method returns {@code RootGraph<?>}, requiring an
	 * unchecked typecast before use. It's cleaner to obtain a graph using
	 * the static metamodel for the class which defines the graph, by
	 * calling {@link #getEntityGraph(Class, String)}, or by calling
	 * {@link SessionFactory#getNamedEntityGraphs(Class)}.
	 *
	 * @see jakarta.persistence.EntityManager#getEntityGraph(String)
	 * @see SessionFactory#getNamedEntityGraphs(Class)
	 * @see jakarta.persistence.EntityManagerFactory#addNamedEntityGraph(String, EntityGraph)
	 *
	 * @since 6.3
	 */
	@Nonnull
	RootGraph<?> getEntityGraph(@Nonnull String graphName);

	/**
	 * Obtain a mutable copy of a predefined
	 * {@linkplain jakarta.persistence.NamedEntityGraph named entity graph}
	 * whose root type is exactly the given entity type.
	 *
	 * @param rootType the root entity class of the graph
	 * @param graphName the name of the predefined named entity graph
	 * @throws IllegalArgumentException if there is no predefined graph
	 *         with the given name, or if the graph with the given name
	 *         does not have the given entity type as its root
	 *
	 * @see jakarta.persistence.EntityManager#getEntityGraph(Class,String)
	 * @see SessionFactory#getNamedEntityGraphs(Class)
	 * @see jakarta.persistence.EntityManagerFactory#addNamedEntityGraph(String, EntityGraph)
	 *
	 * @since 8.0
	 */
	@Nonnull
	<T> RootGraph<T> getEntityGraph(@Nonnull Class<T> rootType, @Nonnull String graphName);

	/**
	 * Retrieve all named {@link EntityGraph}s with the given root entity type.
	 *
	 * @see jakarta.persistence.EntityManagerFactory#getNamedEntityGraphs(Class)
	 * @see jakarta.persistence.EntityManagerFactory#addNamedEntityGraph(String, EntityGraph)
	 *
	 * @since 6.3
	 */
	@Nonnull
	<T> List<EntityGraph<? super T>> getEntityGraphs(@Nonnull Class<T> entityClass);

	/**
	 * Enable the named {@linkplain Filter filter} for this current session.
	 * <p>
	 * The returned {@link Filter} object must be used to bind arguments
	 * to parameters of the filter, and every parameter must be set before
	 * any other operation of this session is called.
	 *
	 * @apiNote Filters should be enabled at the beginning of a persistence
	 *          context, before any entity data is read into the first-level
	 *          cache. Mutating the filters of a stateful session which has
	 *          already read entities whose state is affected by the filters
	 *          leads to undefined behavior.
	 *
	 * @param filterName the name of the filter to be enabled.
	 *
	 * @return the {@link Filter} instance representing the enabled filter.
	 *
	 * @throws UnknownFilterException if there is no such filter
	 *
	 * @see org.hibernate.annotations.FilterDef
	 */
	@Nonnull
	Filter enableFilter(@Nonnull String filterName);

	/**
	 * Retrieve a currently enabled {@linkplain Filter filter} by name.
	 *
	 * @param filterName the name of the filter to be retrieved.
	 *
	 * @return the {@link Filter} instance representing the enabled filter.
	 */
	@Nullable
	Filter getEnabledFilter(@Nonnull String filterName);

	/**
	 * Disable the named {@linkplain Filter filter} for the current session.
	 *
	 * @param filterName the name of the filter to be disabled.
	 */
	void disableFilter(@Nonnull String filterName);

	/**
	 * The factory which created this session.
	 */
	@Nonnull
	SessionFactory getFactory();

	/**
	 * Perform an action within the bounds of a {@linkplain Transaction
	 * transaction} associated with this session.
	 *
	 * @param action a void function which accepts the {@link Transaction}
	 *
	 * @since 7.0
	 */
	default void inTransaction(@Nonnull Consumer<? super Transaction> action) {
		final Transaction transaction = beginTransaction();
		manageTransaction( transaction, transaction, action );
	}

	/**
	 * Obtain a value within the bounds of a {@linkplain Transaction
	 * transaction} associated with this session.
	 *
	 * @param action a function which accepts the {@link Transaction} and
	 *        returns the value
	 *
	 * @since 7.0
	 */
	default <R> R fromTransaction(@Nonnull Function<? super Transaction,R> action) {
		final Transaction transaction = beginTransaction();
		return manageTransaction( transaction, transaction, action );
	}

	/**
	 * Obtain a {@link StatelessSession} builder with the ability to copy certain
	 * information from this session.
	 *
	 * @return the session builder
	 *
	 * @since 7.2
	 */
	@Incubating(since = "7.2")
	SharedStatelessSessionBuilder statelessWithOptions();

	/**
	 * Obtain a {@link Session} builder with the ability to copy certain
	 * information from this session.
	 *
	 * @return the session builder
	 */
	@Nonnull
	SharedSessionBuilder sessionWithOptions();


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Deprecations

	/**
	 * Create an instance of {@link Query} for the given HQL query or statement,
	 * without indicating the expected result type, if any, nor whether the query
	 * is a {@linkplain TypedQuery typed query} which returns a result list, or an
	 * update, delete, or insert {@linkplain jakarta.persistence.Statement statement}.
	 */
	@Override
	@Nonnull
	MutationOrSelectionQuery createQuery(@Nonnull String queryString);

	/**
	 * Create an instance of {@link Query} for the given named query or statement,
	 * without indicating the expected result type, if any, nor whether the query
	 * is a {@linkplain TypedQuery typed query} which returns a result list, or an
	 * update, delete, or insert {@linkplain jakarta.persistence.Statement statement}.
	 */
	@Override
	@Nonnull
	MutationOrSelectionQuery createNamedQuery(@Nonnull String name);

}
