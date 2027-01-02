package org.hibernate.tool.schema.extract.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import org.hibernate.tool.schema.extract.spi.ForeignKeyInformation;
import org.hibernate.tool.schema.extract.spi.ForeignKeyInformation.ColumnReferenceMapping;
import org.hibernate.tool.schema.extract.spi.TableInformation;

/// Reconstructs foreign keys from the rows of a JDBC result set which reports no
/// `FK_NAME`, using the referenced table and the `KEY_SEQ` of each row.
///
/// JDBC orders the rows by referenced table and `KEY_SEQ`, so the rows of several
/// composite foreign keys referencing the same table may be interleaved, with nothing
/// to tell which rows belong together. In that case each row is kept as a foreign key
/// of its own. This preserves every column reference, which schema migration relies on
/// to detect existing foreign keys, without combining the columns of unrelated ones.
class UnnamedForeignKeys {
	private record Tables(String referencing, String referenced) {
	}

	private record Row(int position, ColumnReferenceMapping mapping) {
	}

	private static class Group {
		private final TableInformation referencingTable;
		private final List<Row> rows = new ArrayList<>();

		private Group(TableInformation referencingTable) {
			this.referencingTable = referencingTable;
		}
	}

	private final Map<Tables, Group> groups = new LinkedHashMap<>();

	/// @param position the `KEY_SEQ` of the row, starting at 1
	void addRow(
			TableInformation referencingTable,
			TableInformation referencedTable,
			int position,
			ColumnReferenceMapping mapping) {
		// rendered, since the equality of the names is case-insensitive
		final var tables = new Tables(
				referencingTable.getName().render(),
				referencedTable.getName().render()
		);
		groups.computeIfAbsent( tables, key -> new Group( referencingTable ) )
				.rows.add( new Row( position, mapping ) );
	}

	/// Passes each reconstructed foreign key to the consumer, with its referencing table.
	void forEach(BiConsumer<TableInformation, ForeignKeyInformation> consumer) {
		for ( var group : groups.values() ) {
			for ( var foreignKeyRows : split( group.rows ) ) {
				final List<ColumnReferenceMapping> mappings = new ArrayList<>( foreignKeyRows.size() );
				for ( var row : foreignKeyRows ) {
					mappings.add( row.mapping );
				}
				consumer.accept( group.referencingTable, new ForeignKeyInformationImpl( null, mappings ) );
			}
		}
	}

	/// Splits the rows of one pair of tables into the rows of each foreign key.
	private static List<List<Row>> split(List<Row> rows) {
		final var sorted = new ArrayList<>( rows );
		sorted.sort( Comparator.comparingInt( Row::position ) );
		if ( isSequence( sorted ) ) {
			return List.of( sorted );
		}
		// If the rows are sorted by position, a row after the first position could
		// belong to any of the foreign keys. Otherwise, the driver returned the
		// rows of each foreign key together.
		if ( !rows.equals( sorted ) ) {
			final var sequences = new ArrayList<List<Row>>();
			for ( var row : rows ) {
				if ( row.position == 1 || sequences.isEmpty() ) {
					sequences.add( new ArrayList<>() );
				}
				sequences.get( sequences.size() - 1 ).add( row );
			}
			if ( sequences.stream().allMatch( UnnamedForeignKeys::isSequence ) ) {
				return sequences;
			}
		}
		final var single = new ArrayList<List<Row>>( rows.size() );
		for ( var row : rows ) {
			single.add( List.of( row ) );
		}
		return single;
	}

	/// Whether the positions are exactly 1, 2, 3, and so on.
	private static boolean isSequence(List<Row> rows) {
		for ( int i = 0; i < rows.size(); i++ ) {
			if ( rows.get( i ).position != i + 1 ) {
				return false;
			}
		}
		return true;
	}
}
