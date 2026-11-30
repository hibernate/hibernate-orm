package org.hibernate;

import jakarta.persistence.FetchOption;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Cache;

/**
 * Enumerates methods for fetching an association from the database,
 * allowing a fetching method to be specified as a {@link FetchOption}
 * of an {@linkplain org.hibernate.graph.AttributeNode#addOption
 * attribute node of an entity graph}.
 * <pre>
 * var bookWithAuthors = session.createEntityGraph(Book.class);
 * bookWithAuthors.addAttributeNode(Book_.authors) // fetch authors
 *                .addOption(FetchMethod.SELECT);  // using separate SQL select
 * Book book = session.get(bookWithAuthors, isbn);
 * </pre>
 * <p>
 * The JPA-defined {@link jakarta.persistence.FetchType} enumerates the
 * possibilities for <em>when</em> an association might be fetched. This
 * enumeration defines <em>how</em> fetching is realized in terms of the
 * actual SQL executed by the database.
 *
 * @see org.hibernate.graph.AttributeNode#addOption(FetchOption)
 * @see jakarta.persistence.FetchType
 *
 * @author Gavin King
 * @author Steve Ebersole
 *
 * @since 8.0
 */
@Incubating(since = "8.0")
public enum FetchMethod implements FetchOption {
	/**
	 * Use a secondary select to load a single associated entity or
	 * collection, at some point after an initial query is executed.
	 * <p>
	 * This is the default fetching strategy for any association
	 * or collection in Hibernate, unless the association or
	 * collection is {@linkplain jakarta.persistence.FetchType#EAGER
	 * explicitly marked for eager fetching}.
	 * <p>
	 * This fetching strategy is vulnerable to the "N+1 selects"
	 * bugbear, though the impact may be alleviated somewhat via:
	 * <ul>
	 * <li>enabling batch fetching using {@link org.hibernate.annotations.BatchSize}, or
	 * <li>ensuring that the associated entity or collection may be
	 *     retrieved from the {@linkplain Cache second-level cache}.
	 * </ul>
	 * <p>
	 * This fetching strategy is, in principle, compatible with both
	 * {@linkplain jakarta.persistence.FetchType#EAGER eager} and
	 * {@linkplain jakarta.persistence.FetchType#LAZY lazy} fetching.
	 * On the other hand, performance considerations dictate that it
	 * should only be used in combination with {@code EAGER} fetching
	 * when it is almost certain that the associated data will be
	 * available in the second-level cache.
	 */
	BY_ID,

	/**
	 * Use an outer join to load all instances of the related entity
	 * or collection at once, as part of the execution of a query.
	 * No subsequent queries are executed.
	 * <p>
	 * This is the default fetching strategy for an association or
	 * collection that is {@linkplain jakarta.persistence.FetchType#EAGER
	 * explicitly marked for eager fetching}.
	 * <p>
	 * This fetching strategy is incompatible with
	 * {@linkplain  jakarta.persistence.FetchType#LAZY lazy fetching}
	 * since the associated data is retrieved as part of the initial
	 * query.
	 */
	JOIN,

	/**
	 * Use a secondary select with a subselect that re-executes an
	 * initial query to load all instances of the related entity or
	 * collection at once, at some point after the initial query is
	 * executed.
	 * <p>
	 * This advanced fetching strategy is compatible with both
	 * {@linkplain jakarta.persistence.FetchType#EAGER eager} and
	 * {@linkplain jakarta.persistence.FetchType#LAZY lazy} fetching.
	 * <p>
	 * Subselect fetching may be contrasted with {@linkplain BatchSize
	 * batch fetching}:
	 * <ul>
	 * <li>In batch fetching, a list of primary key values is sent to
	 *     the database, bound within a SQL {@code in} condition.
	 * <li>In subselect fetching, the primary keys are determined by
	 *     re-execution of the initial query within a SQL subselect.
	 * </ul>
	 */
	BY_SUBQUERY,

	/**
	 * Use a correlated subquery in the projection list of the initial
	 * query to load all instances of the related collection as a single
	 * aggregated value per owner, for example, using
	 * {@code json_arrayagg(json_array(...))}. No subsequent queries are
	 * executed, and, unlike {@link #JOIN}, the result set does not grow
	 * with the size of the collection, so that several collections may
	 * be fetched at once without a cartesian product.
	 * <p>
	 * This fetching strategy is only available for element collections and
	 * for one-to-many associations without a join table, mapped as a set,
	 * bag, or list, and only when the {@linkplain org.hibernate.dialect.Dialect#supportsNestedCollectionFetch
	 * dialect supports it}. Where it is not available, the collection is
	 * fetched using a secondary select. Collections belonging to the elements
	 * of the collection are never joined.
	 * <p>
	 * This fetching strategy may be requested by an entity graph, or by a
	 * {@linkplain org.hibernate.annotations.FetchProfile fetch profile}, using
	 * {@link org.hibernate.annotations.FetchMode#NESTED}.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	NESTED
}
