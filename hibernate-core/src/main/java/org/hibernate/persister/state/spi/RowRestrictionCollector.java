package org.hibernate.persister.state.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;

/// Collects the restrictions by which an `UPDATE` or `DELETE` locates the
/// row of an instance of an entity, in addition to the identifier of the
/// instance.
///
/// The restrictions collected here are applied to every statement which
/// updates or deletes the row of an instance, by both action queues, along
/// with the restrictions which Hibernate itself derives from the partition
/// key and the tenant id of the entity. That includes the statements which
/// maintain the rows of an instance in an auxiliary table.
///
/// @see StateManagement#contributeRowRestrictions
/// @see org.hibernate.persister.entity.mutation.RowLocator
///
/// @author Gavin King
/// @since 8.0
@Incubating(since = "8.0")
public interface RowRestrictionCollector {
	/// Declares that the columns of the given attribute belong, along with
	/// the identifier, to the key of a row. A statement which updates or
	/// deletes the row of an instance is restricted to the row whose columns
	/// hold the values the attribute had when the instance was loaded.
	///
	/// This is needed when a table holds more than one row with a given
	/// identifier which a statement might otherwise affect.
	///
	/// @param attribute an attribute of the entity
	void addKeyRestriction(@Nonnull AttributeMapping attribute);

	/// Declares that a statement which updates or deletes the row of an
	/// instance is restricted to the row in which the given column is null.
	///
	/// This is needed when the current row of an instance is distinguished
	/// from its other rows by a null column, such as the end of a period of
	/// validity.
	///
	/// @param column a column of a table of the entity
	void addNullRestriction(@Nonnull SelectableMapping column);

	/// Declares that a statement which updates or deletes the row of an
	/// instance in an auxiliary table is restricted to the row in which the
	/// given column is null.
	///
	/// An [auxiliary table][org.hibernate.metamodel.mapping.AuxiliaryMapping#resolveTableName],
	/// such as a history table or an audit log table, holds copies of the
	/// rows of a table of the entity, and so may hold many rows for a given
	/// instance. This is needed when one of them is distinguished from the
	/// others by a null column, such as a revision which has not ended.
	///
	/// The row is also located by the key columns of the table of the entity
	/// which the auxiliary table
	/// [copies][org.hibernate.metamodel.mapping.AuxiliaryMapping#getCopiedColumns].
	///
	/// @param tableName the name of a table of the entity
	/// @param column a column of the auxiliary table of that table
	void addAuxiliaryNullRestriction(@Nonnull String tableName, @Nonnull SelectableMapping column);
}
