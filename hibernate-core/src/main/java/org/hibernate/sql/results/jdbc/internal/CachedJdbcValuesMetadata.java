package org.hibernate.sql.results.jdbc.internal;

import java.io.Serializable;

import org.hibernate.sql.results.jdbc.spi.JdbcValuesMapping;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMetadata;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;

public final class CachedJdbcValuesMetadata implements JdbcValuesMetadata, Serializable {
	private final String[] columnNames;
	private final JdbcColumnType[] columnTypes;
	private final ValueType[] valueTypes;
	private final int[] valueIndexesToCacheIndexes;

	// The extracted value precedes any attribute conversion. Use the full type
	// name to distinguish e.g. List<String> from List<Integer>, even after a
	// serialization round trip which loses JavaType descriptor identity.
	private record ValueType(String typeName, String descriptorName) implements Serializable {
		ValueType(JavaType<?> type) {
			this( type.getTypeName(), type.getClass().getName() );
		}

		boolean matches(JavaType<?> type) {
			return typeName.equals( type.getTypeName() ) && descriptorName.equals( type.getClass().getName() );
		}
	}

	public CachedJdbcValuesMetadata(
			String[] columnNames,
			JdbcColumnType[] columnTypes,
			JdbcValuesMapping mapping,
			ResultSetAccess resultSetAccess
	) {
		this.columnNames = columnNames;
		this.columnTypes = columnTypes;
		this.valueIndexesToCacheIndexes = mapping.getValueIndexesToCacheIndexes();
		this.valueTypes = new ValueType[mapping.getRowSize()];
		for ( var selection : mapping.getSqlSelections() ) {
			final int index = selection.getValuesArrayPosition();
			if ( isCached( valueIndexesToCacheIndexes, index ) ) {
				valueTypes[index] = new ValueType( selection.getJdbcJavaType() );
				// Entity results obtain types from the mapping. A tuple reading
				// the same SQL still needs the actual column type for discovery.
				final int position = selection.getJdbcResultSetIndex();
				if ( position > 0 && position <= columnTypes.length && columnTypes[position - 1] == null ) {
					columnTypes[position - 1] = resultSetAccess.getColumnTypeForCache( position );
				}
			}
		}
	}

	public int[] getValueIndexesToCacheIndexes() {
		return valueIndexesToCacheIndexes;
	}

	private static boolean isCached(int[] indexes, int index) {
		return index >= 0 && ( indexes == null || index < indexes.length && indexes[index] >= 0 );
	}

	boolean isCompatibleWith(JdbcValuesMapping mapping) {
		final var required = mapping.getValueIndexesToCacheIndexes();
		for ( var selection : mapping.getSqlSelections() ) {
			final int index = selection.getValuesArrayPosition();
			if ( isCached( required, index ) ) {
				final var stored = index < valueTypes.length ? valueTypes[index] : null;
				if ( stored == null || !stored.matches( selection.getJdbcJavaType() ) ) {
					return false;
				}
			}
		}
		return true;
	}

	@Override
	public int getColumnCount() {
		return columnNames.length;
	}

	@Override
	public int resolveColumnPosition(String columnName) {
		for ( int i = 0; i < columnNames.length; i++ ) {
			if ( columnName.equalsIgnoreCase( columnNames[i] ) ) {
				return i + 1;
			}
		}
		throw new CacheMetadataIncompleteException( "Column unavailable with name: " + columnName );
	}

	@Override
	public String resolveColumnName(int position) {
		final String name = columnNames[position - 1];
		if ( name == null ) {
			throw new CacheMetadataIncompleteException( "Column unavailable at position: " + position );
		}
		return name;
	}

	@Override
	public <J> BasicType<J> resolveType(
			int position,
			JavaType<J> explicitJavaType,
			TypeConfiguration typeConfiguration
	) {
		final var type = columnTypes[position - 1];
		if ( type == null ) {
			throw new CacheMetadataIncompleteException( "Column unavailable at position: " + position );
		}
		return type.resolve( explicitJavaType, typeConfiguration );
	}

	/**
	 * Thrown when the cached metadata does not contain information for a requested column
	 */
	public static class CacheMetadataIncompleteException extends RuntimeException {
		public CacheMetadataIncompleteException(String message) {
			super( message );
		}
	}

}
