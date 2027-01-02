package org.hibernate.annotations;

import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.spi.Discoverable;
import org.hibernate.CacheMode;
import jakarta.persistence.QueryFlushMode;

import static java.lang.annotation.ElementType.MODULE;
import static java.lang.annotation.ElementType.PACKAGE;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Declares a named query written in native SQL.
 * <p>
 * Whereas the JPA {@link jakarta.persistence.NamedNativeQuery @NamedNativeQuery}
 * annotation allows custom settings specific to Hibernate to be specified via
 * stringly-typed {@linkplain jakarta.persistence.QueryHint query hints}, this
 * annotation is completely typesafe.
 * <p>
 * Note that the members of this annotation correspond to hints enumerated by
 * {@link org.hibernate.jpa.AvailableHints}.
 * <p>
 * This annotation may also be applied to a {@code package-info.java} or {@code module-info.java},
 * which is a convenient location for query declarations not specific to any
 * particular entity.
 *
 * <p>
 * <strong>Security:</strong> The SQL declared by this annotation is trusted application code.
 * Runtime values bound to its query parameters may be untrusted and retain their
 * protection against query injection when used as data values.
 * If the declared SQL interprets a bound value as executable code, the application is responsible
 * for making that interpretation safe.
 * <p>
 * For example, SQL Server's {@code EXEC sys.sp_executesql @stmt = :statement}
 * executes the supplied {@code statement} as SQL, even when it is passed as
 * a bound parameter.
 * <p>
 * Hibernate does not add tenant predicates to native SQL. For discriminator-based
 * tenancy, use explicit tenant restrictions or effective database row-level security policies.
 * See the <a href="https://docs.hibernate.org/orm/current/userguide/html_single/#security-model">security model</a>.
 *
 * @author Emmanuel Bernard
 *
 * @see org.hibernate.query.NativeQuery
 * @see org.hibernate.annotations.NamedQuery
 * @see jakarta.persistence.NamedNativeQuery
 */
@Target({TYPE, PACKAGE, MODULE})
@Retention(RUNTIME)
@Repeatable(NamedNativeQueries.class)
@Discoverable
public @interface NamedNativeQuery {
	/**
	 * The name of this query. Must be unique within a persistence unit.
	 *
	 * @see org.hibernate.SessionFactory#addNamedQuery
	 * @see org.hibernate.Session#createNamedQuery
	 */
	String name();

	/**
	 * The text of the SQL query.
	 */
	String query();

	/**
	 * The resulting {@code Class}.
	 * <p>
	 * Should not be used in conjunction with {@link #resultSetMapping()}
	 */
	Class<?> resultClass() default void.class;

	/**
	 * The name of a {@link jakarta.persistence.SqlResultSetMapping}.
	 * <p>
	 * Should not be used in conjunction with {@link #resultClass()}.
	 */
	String resultSetMapping() default "";

	/**
	 * Determines whether the session should be flushed before
	 * executing the query.
	 *
	 * @see org.hibernate.query.CommonQueryContract#setQueryFlushMode(QueryFlushMode)
	 *
	 * @since 7.0
	 */
	QueryFlushMode flush() default QueryFlushMode.DEFAULT;

	/**
	 * Whether the query results are cacheable.
	 * Default is {@code false}, that is, not cacheable.
	 *
	 * @see org.hibernate.query.SelectionQuery#setCacheable(boolean)
	 * @see org.hibernate.jpa.HibernateHints#HINT_CACHEABLE
	 */
	boolean cacheable() default false;

	/**
	 * If the query results are cacheable, the name of the query cache region.
	 *
	 * @see org.hibernate.query.SelectionQuery#setCacheRegion(String)
	 * @see org.hibernate.jpa.HibernateHints#HINT_CACHE_REGION
	 */
	String cacheRegion() default "";

	/**
	 * The number of rows fetched by the JDBC driver per trip.
	 *
	 * @see org.hibernate.query.SelectionQuery#setFetchSize(int)
	 * @see org.hibernate.jpa.HibernateHints#HINT_FETCH_SIZE
	 */
	int fetchSize() default -1;

	/**
	 * The query timeout in seconds.
	 * Default is no timeout.
	 *
	 * @see org.hibernate.query.CommonQueryContract#setTimeout(int)
	 * @see org.hibernate.jpa.HibernateHints#HINT_TIMEOUT
	 * @see org.hibernate.jpa.SpecHints#HINT_SPEC_QUERY_TIMEOUT
	 */
	int timeout() default -1;

	/**
	 * A comment added to the SQL query.
	 * Useful when engaging with DBA.
	 *
	 * @see org.hibernate.query.CommonQueryContract#setComment(String)
	 * @see org.hibernate.jpa.HibernateHints#HINT_COMMENT
	 */
	String comment() default "";

	/**
	 * The cache storage mode for objects returned by this query.
	 *
	 * @see org.hibernate.query.Query#setCacheMode(CacheMode)
	 * @see org.hibernate.jpa.SpecHints#HINT_SPEC_CACHE_STORE_MODE
	 *
	 * @since 6.2
	 */
	CacheStoreMode cacheStoreMode() default CacheStoreMode.USE;

	/**
	 * The cache retrieval mode for objects returned by  this query.
	 *
	 * @see org.hibernate.query.Query#setCacheMode(CacheMode)
	 * @see org.hibernate.jpa.SpecHints#HINT_SPEC_CACHE_RETRIEVE_MODE
	 *
	 * @since 6.2
	 */
	CacheRetrieveMode cacheRetrieveMode() default CacheRetrieveMode.USE;

	/**
	 * The cache interaction mode for this query.
	 *
	 * @see org.hibernate.query.SelectionQuery#setCacheMode(CacheMode)
	 * @see org.hibernate.jpa.HibernateHints#HINT_CACHE_MODE
	 */
	CacheMode cacheMode() default CacheMode.NORMAL;

	/**
	 * Whether the results should be loaded in read-only mode.
	 * Default is {@code false}.
	 *
	 * @see org.hibernate.query.SelectionQuery#setReadOnly(boolean)
	 * @see org.hibernate.jpa.HibernateHints#HINT_READ_ONLY
	 */
	boolean readOnly() default false;

	/**
	 * The {@linkplain org.hibernate.query.SynchronizeableQuery query spaces}
	 * involved in this query.
	 * <p>
	 * Typically, the names of tables which are referenced by the query.
	 *
	 * @see org.hibernate.query.SynchronizeableQuery#addSynchronizedQuerySpace
	 * @see org.hibernate.jpa.HibernateHints#HINT_NATIVE_SPACES
	 * @see Synchronize
	 */
	String[] querySpaces() default {};
}
