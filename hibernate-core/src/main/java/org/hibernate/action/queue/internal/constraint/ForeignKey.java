package org.hibernate.action.queue.internal.constraint;

import org.hibernate.metamodel.mapping.SelectableMappings;

import java.io.Serializable;
import java.util.Set;

/// Describes a foreign-key in terms needed by graph creation and scheduling.
///
/// @param keyTable The table which holds the foreign-key column(s) - `orders`.
/// @param targetTable The table which the foreign-key targets - `customers`.
/// @param keyColumns The foreign-key column(s) - `orders.customer_fk`.
/// @param targetColumns The column(s) which the foreign-key targets or points to - `customers.id`.
/// @param targetType What type of constraint the foreign-key targets (primary key, unique key, or non-unique).
/// @param isAssociation Whether the foreign-key is mapping an association, as opposed to secondary or hierarchy tables.
/// @param nullable Whether the foreign-key is nullable - that is, all of its column(s) are nullable.
/// @param deferrability Deferrability of the foreign-key in the database.  Currently not used.
/// @param nullKeyEntityNames The entity types whose rows hold null in the key column(s), since no type sharing
/// 	their rows writes them.
/// @param requiredKeyEntityNames The single-table subtypes whose check constraint requires a non-null key for their
/// 	rows, although its column(s) are nullable.
///
/// @author Steve Ebersole
public record ForeignKey(
		String keyTable,
		String targetTable,
		SelectableMappings keyColumns,
		SelectableMappings targetColumns,
		TargetType targetType,
		boolean isAssociation,
		boolean nullable,
		Deferrability deferrability,
		Set<String> nullKeyEntityNames,
		Set<String> requiredKeyEntityNames,
		String normalizedKeyTable,
		String normalizedTargetTable) implements Constraint, Serializable {

	public ForeignKey(
			String keyTable,
			String targetTable,
			SelectableMappings keyColumns,
			SelectableMappings targetColumns,
			TargetType targetType,
			boolean isAssociation,
			boolean nullable,
			Deferrability deferrability) {
		this( keyTable, targetTable, keyColumns, targetColumns, targetType, isAssociation, nullable, deferrability, Set.of(), Set.of() );
	}

	public ForeignKey(
			String keyTable,
			String targetTable,
			SelectableMappings keyColumns,
			SelectableMappings targetColumns,
			TargetType targetType,
			boolean isAssociation,
			boolean nullable,
			Deferrability deferrability,
			Set<String> nullKeyEntityNames,
			Set<String> requiredKeyEntityNames) {
		this(
				keyTable,
				targetTable,
				keyColumns,
				targetColumns,
				targetType,
				isAssociation,
				nullable,
				deferrability,
				nullKeyEntityNames,
				requiredKeyEntityNames,
				ConstraintModel.normalizeTableExpression( keyTable ),
				ConstraintModel.normalizeTableExpression( targetTable )
		);
	}

	public enum TargetType {
		/// Foreign key targets a primary key
		PRIMARY_KEY,

		/// Foreign key targets a unique key (not primary key)
		UNIQUE_KEY,

		/// Foreign key targets non-unique column(s)
		NON_UNIQUE
	}

	/// Check if this foreign key targets a unique constraint (either primary key or unique key)
	public boolean targetsUniqueConstraint() {
		return targetType == TargetType.PRIMARY_KEY || targetType == TargetType.UNIQUE_KEY;
	}

	@Override
	public String getConstrainedTableName() {
		return keyTable;
	}

	@Override
	public SelectableMappings getConstrainedColumnMappings() {
		return keyColumns;
	}

	@Override
	public boolean isNullable() {
		return nullable;
	}

	@Override
	public Deferrability getDeferrability() {
		return deferrability;
	}

	@Override
	public boolean isDeferrable() {
		return deferrability.isDeferrable();
	}
}
