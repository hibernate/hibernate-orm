package org.hibernate.tool.schema.extract.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.engine.jdbc.env.spi.IdentifierHelper;
import org.hibernate.tool.schema.extract.spi.ColumnInformation;
import org.hibernate.tool.schema.extract.spi.ForeignKeyInformation;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.extract.spi.InformationExtractor;
import org.hibernate.tool.schema.extract.spi.PrimaryKeyInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;

/**
 * Provides access to information about existing schema objects (tables, sequences etc) of existing database.
 *
 * @author Christoph Sturm
 * @author Max Rydahl Andersen
 * @author Steve Ebersole
 */
public class TableInformationImpl implements TableInformation {
	private final InformationExtractor extractor;
	private final IdentifierHelper identifierHelper;

	private final QualifiedTableName tableName;
	private final boolean physicalTable;
	private final String comment;
	private final boolean quotedColumnNamesCaseSensitive;

	private PrimaryKeyInformation primaryKey;
	// not keyed by name, since names may differ only in case, and foreign keys may be unnamed
	private List<ForeignKeyInformation> foreignKeys;
	private List<IndexInformation> indexes;
	// keyed case-insensitively
	private final Map<Identifier, ColumnInformation> columns = new HashMap<>();
	// keyed by the exact name, since a table may have distinct
	// quoted columns whose names differ only in case
	private final Map<String, ColumnInformation> columnsByName = new HashMap<>();

	private boolean wasPrimaryKeyLoaded = false; // to avoid multiple db reads since primary key can be null.

	public TableInformationImpl(
			InformationExtractor extractor,
			IdentifierHelper identifierHelper,
			QualifiedTableName tableName,
			boolean physicalTable,
			String comment ) {
		this( extractor, identifierHelper, tableName, physicalTable, comment, false );
	}

	/**
	 * @param quotedColumnNamesCaseSensitive whether the database is known to compare
	 * quoted column names case-sensitively, so that a quoted column name only matches
	 * a column with exactly that name; likewise for the names of indexes and foreign keys
	 *
	 * @since 8.1
	 */
	public TableInformationImpl(
			InformationExtractor extractor,
			IdentifierHelper identifierHelper,
			QualifiedTableName tableName,
			boolean physicalTable,
			String comment,
			boolean quotedColumnNamesCaseSensitive) {
		this.extractor = extractor;
		this.identifierHelper = identifierHelper;
		this.tableName = tableName;
		this.physicalTable = physicalTable;
		this.comment = comment;
		this.quotedColumnNamesCaseSensitive = quotedColumnNamesCaseSensitive;
	}

	@Override
	public @Nonnull QualifiedTableName getName() {
		return tableName;
	}

	@Override
	public boolean isPhysicalTable() {
		return physicalTable;
	}

	@Override
	public @Nullable String getComment() {
		return comment;
	}

	@Override
	public @Nullable ColumnInformation getColumn(@Nonnull Identifier columnIdentifier) {
		final String name = identifierHelper.toMetaDataObjectName( columnIdentifier );
		final var column = columnsByName.get( name );
		if ( column != null ) {
			return column;
		}
		else if ( columnIdentifier.isQuoted() && quotedColumnNamesCaseSensitive ) {
			// a column whose name differs only in case is another column
			return null;
		}
		else {
			return columns.get( new Identifier( name, false ) );
		}
	}

	@Override
	public @Nonnull Iterable<ColumnInformation> getColumns() {
		// not the case-insensitive map, which keeps only one of
		// several quoted columns whose names differ only in case
		return columnsByName.values();
	}

	@Override
	public @Nullable PrimaryKeyInformation getPrimaryKey() {
		if ( ! wasPrimaryKeyLoaded ) {
			primaryKey = extractor.getPrimaryKey( this );
			wasPrimaryKeyLoaded = true;
		}
		return primaryKey;
	}

	@Override
	public @Nonnull Iterable<ForeignKeyInformation> getForeignKeys() {
		return foreignKeys();
	}

	protected List<ForeignKeyInformation> foreignKeys() {
		if ( foreignKeys == null ) {
			final List<ForeignKeyInformation> result = new ArrayList<>();
			extractor.getForeignKeys( this ).forEach( result::add );
			foreignKeys = result;
		}
		return foreignKeys;
	}

	@Override
	public @Nullable ForeignKeyInformation getForeignKey(@Nonnull Identifier fkIdentifier) {
		return findByName( foreignKeys(), ForeignKeyInformation::getForeignKeyIdentifier, fkIdentifier );
	}

	/**
	 * Find the object with exactly the given name, or else the only one whose name
	 * differs just in case. There is no such fallback for a quoted name if the database
	 * is known to compare quoted names case-sensitively. If several names differ just in
	 * case, the database evidently distinguishes them, and the given name is none of them.
	 */
	private <T> @Nullable T findByName(
			List<T> objects,
			Function<T, Identifier> identifierOf,
			Identifier mappedIdentifier) {
		final String name = identifierHelper.toMetaDataObjectName( mappedIdentifier );
		T candidate = null;
		boolean ambiguous = false;
		for ( var object : objects ) {
			final var identifier = identifierOf.apply( object );
			if ( identifier != null ) {
				if ( identifier.getText().equals( name ) ) {
					return object;
				}
				else if ( identifier.getText().equalsIgnoreCase( name ) ) {
					ambiguous = candidate != null;
					candidate = object;
				}
			}
		}
		return ambiguous || mappedIdentifier.isQuoted() && quotedColumnNamesCaseSensitive
				? null
				: candidate;
	}

	@Override
	public @Nonnull Iterable<IndexInformation> getIndexes() {
		return indexes();
	}

	protected List<IndexInformation> indexes() {
		if ( indexes == null ) {
			final List<IndexInformation> result = new ArrayList<>();
			extractor.getIndexes( this ).forEach( result::add );
			indexes = result;
		}
		return indexes;
	}

	@Override
	public void addColumn(@Nonnull ColumnInformation columnIdentifier) {
		columns.put( columnIdentifier.getColumnIdentifier(), columnIdentifier );
		columnsByName.put( columnIdentifier.getColumnIdentifier().getText(), columnIdentifier );
	}

	@Override
	public @Nullable IndexInformation getIndex(@Nonnull Identifier indexName) {
		return findByName( indexes(), IndexInformation::getIndexIdentifier, indexName );
	}

	@Override
	public String toString() {
		return "TableInformationImpl(" + tableName.toString() + ')';
	}
}
