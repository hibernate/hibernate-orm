package org.hibernate.sql.results.graph.entity.internal;

import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.Fetch;

import jakarta.annotation.Nullable;

/// A fetch that can also supply the foreign key from the row.
public interface FetchWithKey extends Fetch {
	@Nullable DomainResult<?> getForeignKeyResult();
}
