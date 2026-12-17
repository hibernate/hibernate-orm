package org.hibernate.action.queue.internal.constraint;

import java.io.Serializable;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/// Complete model of database constraints (foreign keys and unique constraints)
/// needed for ActionQueue graph building and scheduling.
///
/// @author Steve Ebersole
public record ConstraintModel(
		List<ForeignKey> foreignKeys,
		Map<String, List<ForeignKey>> generatedIdentifierReferencesByTargetTable,
		List<UniqueConstraint> uniqueConstraints,
		Map<String, List<UniqueConstraint>> uniqueConstraintsByTable,
		Map<String, List<ForeignKey>> inboundForeignKeysByTable,
		Map<String, List<ForeignKey>> outboundForeignKeysByTable,
		java.util.Set<String> tablesWithCyclicForeignKeys,
		java.util.Set<ForeignKey> foreignKeysOnCycles,
		java.util.Set<String> selfReferentialTables) implements Serializable {

	/// Get unique constraints for a specific table
	public List<UniqueConstraint> getUniqueConstraintsForTable(String tableName) {
		List<UniqueConstraint> constraints = uniqueConstraintsByTable.get( tableName );
		if ( constraints != null ) {
			return constraints;
		}

		constraints = uniqueConstraintsByTable.get( normalizeTableExpression( tableName ) );
		return constraints == null ? List.of() : constraints;
	}

	public List<ForeignKey> getOutboundForeignKeysForTable(String tableName) {
		return getForeignKeysForTable( outboundForeignKeysByTable, tableName );
	}

	/// References that need a generated identifier even though schema export omits the constraint.
	public List<ForeignKey> getGeneratedIdentifierReferences(String targetTable) {
		return getForeignKeysForTable( generatedIdentifierReferencesByTargetTable, targetTable );
	}

	public List<ForeignKey> getInboundForeignKeysForTable(String tableName) {
		return getForeignKeysForTable( inboundForeignKeysByTable, tableName );
	}

	private List<ForeignKey> getForeignKeysForTable(Map<String, List<ForeignKey>> foreignKeysByTable, String tableName) {
		List<ForeignKey> foreignKeys = foreignKeysByTable.get( tableName );
		if ( foreignKeys != null ) {
			return foreignKeys;
		}

		foreignKeys = foreignKeysByTable.get( normalizeTableExpression( tableName ) );
		return foreignKeys == null ? List.of() : foreignKeys;
	}

	/// Check if a table is on a foreign key cycle, that is whether it can reach itself by following foreign keys.
	/// Useful for determining if DELETE operations need ordinal-based grouping.
	public boolean hasTableCyclicForeignKeys(String tableName) {
		if ( tablesWithCyclicForeignKeys.contains( tableName ) ) {
			return true;
		}

		return tablesWithCyclicForeignKeys.contains( normalizeTableExpression( tableName ) );
	}

	/// Whether the target table of the foreign key reaches its key table, so that the foreign key is on a cycle.
	public boolean isOnCycle(ForeignKey foreignKey) {
		return foreignKeysOnCycles.contains( foreignKey );
	}

	public boolean hasSelfReferentialTable(String tableName) {
		if ( selfReferentialTables.contains( tableName ) ) {
			return true;
		}

		return selfReferentialTables.contains( normalizeTableExpression( tableName ) );
	}

	static boolean tableNamesMatch(String tableName1, String tableName2) {
		if ( tableName1 == null || tableName2 == null ) {
			return tableName1 == tableName2;
		}
		final String normalized1 = normalizeTableExpression( tableName1 );
		final String normalized2 = normalizeTableExpression( tableName2 );
		return normalized1.equals( normalized2 )
				|| normalized1.endsWith( "." + normalized2 )
				|| normalized2.endsWith( "." + normalized1 );
	}

	static String normalizeTableExpression(String tableExpression) {
		if ( tableExpression == null ) {
			return "";
		}
		final String[] parts = tableExpression.split( "\\." );
		for ( int i = 0; i < parts.length; i++ ) {
			parts[i] = normalizeIdentifier( parts[i] );
		}
		return String.join( ".", parts );
	}

	static String normalizeIdentifier(String identifier) {
		if ( identifier == null ) {
			return "";
		}
		final String trimmed = identifier.trim();
		if ( trimmed.length() > 1 ) {
			final char first = trimmed.charAt( 0 );
			final char last = trimmed.charAt( trimmed.length() - 1 );
			if ( ( first == '`' && last == '`' )
					|| ( first == '"' && last == '"' )
					|| ( first == '[' && last == ']' ) ) {
				return trimmed.substring( 1, trimmed.length() - 1 ).toLowerCase( Locale.ROOT );
			}
		}
		return trimmed.toLowerCase( Locale.ROOT );
	}
}
