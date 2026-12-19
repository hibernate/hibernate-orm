package org.hibernate.tool.schema.extract.internal;

import java.util.HashMap;
import java.util.Map;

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
	private Map<Identifier, ForeignKeyInformation> foreignKeys;
	private Map<Identifier, IndexInformation> indexes;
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
	 * a column with exactly that name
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
		return foreignKeys().values();
	}

	protected Map<Identifier, ForeignKeyInformation> foreignKeys() {
		if ( foreignKeys == null ) {
			final Map<Identifier, ForeignKeyInformation> result = new HashMap<>();
			for ( var foreignKeyInformation : extractor.getForeignKeys( this ) ) {
				result.put( foreignKeyInformation.getForeignKeyIdentifier(), foreignKeyInformation );
			}
			foreignKeys = result;
		}
		return foreignKeys;
	}

	@Override
	public @Nullable ForeignKeyInformation getForeignKey(@Nonnull Identifier fkIdentifier) {
		return foreignKeys().get( new Identifier(
				identifierHelper.toMetaDataObjectName( fkIdentifier ),
				false
		)  );
	}

	@Override
	public @Nonnull Iterable<IndexInformation> getIndexes() {
		return indexes().values();
	}

	protected Map<Identifier, IndexInformation> indexes() {
		if ( indexes == null ) {
			final Map<Identifier, IndexInformation> indexMap = new HashMap<>();
			for ( var index : extractor.getIndexes( this ) ) {
				indexMap.put( index.getIndexIdentifier(), index );
			}
			this.indexes = indexMap;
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
		return indexes().get( new Identifier(
				identifierHelper.toMetaDataObjectName( indexName ),
				false
		) );
	}

	@Override
	public String toString() {
		return "TableInformationImpl(" + tableName.toString() + ')';
	}
}
