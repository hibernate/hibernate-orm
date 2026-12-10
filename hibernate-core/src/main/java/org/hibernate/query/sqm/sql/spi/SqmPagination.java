package org.hibernate.query.sqm.sql.spi;

/// Where the pagination requested for the results of an SQM select is applied.
/// This is an outcome of translation, after collection fetches and query
/// transformations have been resolved.
public enum SqmPagination {
	/// No pagination was requested.
	NONE,
	/// The ordinary SQL translation and JDBC execution apply the page.
	QUERY,
	/// A completed rewrite placed the page inside a derived table.
	DERIVED_TABLE,
	/// The page is applied after assembling the results.
	MEMORY
}
