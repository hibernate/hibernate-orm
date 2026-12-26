package org.hibernate.sql.results.jdbc.internal;

import java.io.Serializable;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMapping;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMetadata;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.internal.CustomCacheType;
import org.hibernate.type.spi.TypeConfiguration;

public final class CachedJdbcValuesMetadata implements JdbcValuesMetadata, Serializable {
	// Fully mapped queries can cache value representations without consulting JDBC metadata.
	private final @Nullable String[] columnNames;
	private final @Nullable JdbcColumnType[] columnTypes;
	private final ValueType[] valueTypes;
	private final int[] valueIndexesToCacheIndexes;
	private final boolean customCacheTypes;

	// The extracted value precedes any attribute conversion. Use the full type
	// name to distinguish e.g. List<String> from List<Integer>, even after a
	// serialization round trip which loses JavaType descriptor identity.
	private record ValueType(
			@Nonnull String typeName,
			@Nonnull String descriptorName,
			@Nullable Serializable cacheMetadata
	) implements Serializable {
		boolean matches(@Nonnull SqlSelection selection, @Nonnull SessionFactoryImplementor factory) {
			final var type = selection.getJdbcJavaType();
			if ( !typeName.equals( type.getTypeName() ) || !descriptorName.equals( type.getClass().getName() ) ) {
				return false;
			}
			final var custom = customCacheType( selection );
			return custom == null ? cacheMetadata == null
					: cacheMetadata != null && custom.isCacheCompatible( cacheMetadata, factory );
		}
	}

	static @Nullable CustomCacheType<?> customCacheType(@Nonnull SqlSelection selection) {
		final var type = selection.getExpressionType();
		return type != null && type.getSingleJdbcMapping() instanceof CustomCacheType<?> custom ? custom : null;
	}

	public static boolean hasCustomCacheTypes(
			@Nonnull JdbcValuesMapping mapping,
			@Nonnull SessionFactoryImplementor factory
	) {
		if ( factory.getExtension( CustomCacheType.Registry.class ) == null ) {
			return false;
		}
		final var indexes = mapping.getValueIndexesToCacheIndexes();
		for ( var selection : mapping.getSqlSelections() ) {
			if ( isCached( indexes, selection.getValuesArrayPosition() )
					&& customCacheType( selection ) != null ) {
				return true;
			}
		}
		return false;
	}

	public CachedJdbcValuesMetadata(
			@Nullable String[] columnNames,
			@Nullable JdbcColumnType[] columnTypes,
			@Nonnull JdbcValuesMapping mapping,
			@Nonnull ResultSetAccess resultSetAccess,
			@Nonnull SessionFactoryImplementor factory
	) {
		this.columnNames = columnNames;
		this.columnTypes = columnTypes;
		this.valueIndexesToCacheIndexes = mapping.getValueIndexesToCacheIndexes();
		this.valueTypes = new ValueType[mapping.getRowSize()];
		boolean hasCustomTypes = false;
		for ( var selection : mapping.getSqlSelections() ) {
			final int index = selection.getValuesArrayPosition();
			if ( isCached( valueIndexesToCacheIndexes, index ) ) {
				final var type = selection.getJdbcJavaType();
				final var custom = customCacheType( selection );
				hasCustomTypes |= custom != null;
				valueTypes[index] = new ValueType(
						type.getTypeName(),
						type.getClass().getName(),
						custom == null ? null : custom.getCacheMetadata( factory )
				);
				// Entity results obtain types from the mapping. A tuple reading
				// the same SQL still needs the actual column type for discovery.
				final int position = selection.getJdbcResultSetIndex();
				if ( columnTypes != null && position > 0 && position <= columnTypes.length
						&& columnTypes[position - 1] == null ) {
					columnTypes[position - 1] = resultSetAccess.getColumnTypeForCache( position );
				}
			}
		}
		customCacheTypes = hasCustomTypes;
	}

	boolean hasCustomCacheTypes() {
		return customCacheTypes;
	}

	public int[] getValueIndexesToCacheIndexes() {
		return valueIndexesToCacheIndexes;
	}

	private static boolean isCached(@Nullable int[] indexes, int index) {
		return index >= 0 && ( indexes == null || index < indexes.length && indexes[index] >= 0 );
	}

	boolean isCompatibleWith(@Nonnull JdbcValuesMapping mapping, @Nonnull SessionFactoryImplementor factory) {
		final var required = mapping.getValueIndexesToCacheIndexes();
		for ( var selection : mapping.getSqlSelections() ) {
			final int index = selection.getValuesArrayPosition();
			if ( isCached( required, index ) ) {
				final var stored = index < valueTypes.length ? valueTypes[index] : null;
				if ( stored == null || !stored.matches( selection, factory ) ) {
					return false;
				}
			}
		}
		return true;
	}

	@Override
	public int getColumnCount() {
		if ( columnNames == null ) {
			throw new CacheMetadataIncompleteException( "Column count unavailable" );
		}
		return columnNames.length;
	}

	@Override
	public int resolveColumnPosition(String columnName) {
		if ( columnNames != null ) {
			for ( int i = 0; i < columnNames.length; i++ ) {
				if ( columnName.equalsIgnoreCase( columnNames[i] ) ) {
					return i + 1;
				}
			}
		}
		throw new CacheMetadataIncompleteException( "Column unavailable with name: " + columnName );
	}

	@Override
	public String resolveColumnName(int position) {
		final String name = columnNames == null ? null : columnNames[position - 1];
		if ( name == null ) {
			throw new CacheMetadataIncompleteException( "Column unavailable at position: " + position );
		}
		return name;
	}

	@Override
	public <J> @Nonnull BasicType<J> resolveType(
			int position,
			@Nullable JavaType<J> explicitJavaType,
			@Nonnull TypeConfiguration typeConfiguration
	) {
		final var type = columnTypes == null ? null : columnTypes[position - 1];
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
