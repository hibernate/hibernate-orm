package org.hibernate.persister.state.spi;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;

/// The table in which a mutation query saves the identifiers of the entities
/// whose rows it updates or deletes, before it modifies any row.
///
/// A table shared by the sessions of a session factory distinguishes the rows
/// saved by each session by a column holding a [session uid][#getSessionUid].
///
/// @see EntityMutationQuerySupport
///
/// @author Gavin King
/// @since 8.1
@Incubating(since = "8.1")
public interface MatchingIdTable {
	/// The qualified name of the table, as rendered in SQL.
	@Nonnull
	String getTableName();

	/// The columns which hold the identifier of an entity, in the order of
	/// the key columns of the identifier table of the entity.
	@Nonnull
	List<String> getIdColumnNames();

	/// The column which holds the uid of the session which saved a row, or
	/// `null` if every row of the table was saved by the current session.
	@Nullable
	String getSessionUidColumnName();

	/// The JDBC mapping of the [session uid column][#getSessionUidColumnName],
	/// if there is one.
	@Nullable
	JdbcMapping getSessionUidJdbcMapping();

	/// The value of the [session uid column][#getSessionUidColumnName] in the
	/// rows saved by the given session, if there is such a column.
	@Nullable
	Object getSessionUid(@Nonnull SharedSessionContractImplementor session);
}
