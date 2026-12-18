package org.hibernate.dialect.temptable.internal;

import jakarta.annotation.Nonnull;

import org.hibernate.dialect.temptable.spi.TemporaryTableColumnDescriptor;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;

import jakarta.annotation.Nullable;

/**
 * A column in a IdTable.  As these columns mirror the entity id columns, we know a few things about it inherently,
 * such as being non-nullable
 *
 * @author Steve Ebersole
 */
public class TemporaryTableColumn implements TemporaryTableColumnDescriptor, SqlTypedMapping {
	private final TemporaryTable containingTable;
	private final String columnName;
	private final JdbcMapping jdbcMapping;
	private final String sqlTypeName;
	private final Size size;
	private final boolean nullable;
	private final boolean primaryKey;
	private final int sqlTypeCode;
	private final @Nullable ColumnValueTransformer valueTransformer;

	public TemporaryTableColumn(
			TemporaryTable containingTable,
			String columnName,
			JdbcMapping jdbcMapping,
			String sqlTypeName,
			Size size,
			boolean nullable) {
		this( containingTable, columnName, jdbcMapping, sqlTypeName, size, nullable, false );
	}

	public TemporaryTableColumn(
			TemporaryTable containingTable,
			String columnName,
			JdbcMapping jdbcMapping,
			String sqlTypeName,
			Size size,
			boolean nullable,
			boolean primaryKey) {
		this( containingTable, columnName, jdbcMapping, sqlTypeName, size, nullable, primaryKey,
				jdbcMapping.getJdbcType().getDdlTypeCode(), null );
	}

	public TemporaryTableColumn(
			TemporaryTable containingTable,
			String columnName,
			JdbcMapping jdbcMapping,
			String sqlTypeName,
			Size size,
			boolean nullable,
			boolean primaryKey,
			int sqlTypeCode,
			@Nullable ColumnValueTransformer valueTransformer) {
		this.containingTable = containingTable;
		this.columnName = columnName;
		this.jdbcMapping = jdbcMapping;
		this.sqlTypeName = sqlTypeName;
		this.size = size;
		this.nullable = nullable;
		this.primaryKey = primaryKey;
		this.sqlTypeCode = sqlTypeCode;
		this.valueTransformer = valueTransformer;
	}

	public TemporaryTable getContainingTable() {
		return containingTable;
	}

	@Override
	public String getColumnName() {
		return columnName;
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	public String getDefaultValue() {
		return null;
	}

	@Override
	public String getSqlTypeDefinition() {
		return sqlTypeName;
	}

	@Override
	public Size getSize() {
		return size;
	}

	@Override
	public boolean isNullable() {
		return nullable;
	}

	@Override
	public boolean isPrimaryKey() {
		return primaryKey;
	}

	@Override
	public int getSqlTypeCode() {
		return sqlTypeCode;
	}

	/// The transformation applied to values written to the mirrored column,
	/// which is also applied to values written to this column.
	public @Nullable ColumnValueTransformer getValueTransformer() {
		return valueTransformer;
	}

	public @Nullable String getColumnDefinition() {
		return sqlTypeName;
	}

	@Override
	public @Nullable Long getLength() {
		return size.getLength();
	}

	@Override
	public @Nullable Integer getArrayLength() {
		return size.getArrayLength();
	}

	@Override
	public @Nullable Integer getPrecision() {
		return size.getPrecision();
	}

	@Override
	public @Nullable Integer getScale() {
		return size.getScale();
	}

	@Override
	public @Nullable Integer getTemporalPrecision() {
		return getJdbcMapping().getJdbcType().isTemporal() ? size.getPrecision() : null;
	}
}
