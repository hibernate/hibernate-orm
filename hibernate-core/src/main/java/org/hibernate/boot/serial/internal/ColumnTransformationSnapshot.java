package org.hibernate.boot.serial.internal;

import org.hibernate.mapping.List.IndexTransformerFactory;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.hibernate.dialect.Dialect;
import org.hibernate.encryption.internal.EncryptionMapping;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.ColumnNameLifecycle;
import org.hibernate.metamodel.mapping.transform.internal.ListIndexTransformer;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformerFactory;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.type.BasicType;
import org.hibernate.type.internal.BasicTypeImpl;
import org.hibernate.type.internal.NamedBasicTypeImpl;
import org.hibernate.type.internal.ImmutableNamedBasicTypeImpl;
import org.hibernate.mapping.AppliedMappingPart;

/// Data-only column transformations, retaining canonical references within the boot graph.
/// Runtime factories and types are reconstructed independently for each consumer.
///
/// @author Steve Ebersole
final class ColumnTransformationSnapshot implements Serializable {
	private final List<Entry> entries;

	private ColumnTransformationSnapshot(List<Entry> entries) {
		this.entries = List.copyOf( entries );
	}

	static ColumnTransformationSnapshot capture(ColumnNameLifecycle graph, TypeConfiguration types) {
		validateIdentifierDelegations( graph );
		final var entries = new ArrayList<Entry>();
		graph.visitColumns( column -> {
			final var factory = column.getDeclaredValueTransformerFactory();
			if ( factory != null ) {
				entries.add( new Entry( column, recipe( column, factory, types ) ) );
			}
		} );
		return new ColumnTransformationSnapshot( entries );
	}

	private static Recipe recipe(Column column, ColumnValueTransformerFactory factory, TypeConfiguration types) {
		if ( factory instanceof Column.IdentifierTransformerFactory identifier ) {
			return new IdentifierRecipe( identifier.target() );
		}
		if ( factory instanceof EncryptionMapping mapping ) {
			return new EncryptionRecipe(
					mapping.entityName(),
					mapping.binary(),
					mapping.context(),
					mapping.indexColumn(),
					typeRecipe( column, mapping.storage(), types )
			);
		}
		if ( factory instanceof IndexTransformerFactory index ) {
			final BasicType<?> type = index.basicTypeName() != null
					? types.getBasicTypeRegistry().getRegisteredType( index.basicTypeName() )
					: index.sqlTypeCode() == null ? types.getBasicTypeForJavaType( Integer.class )
							: types.getBasicTypeRegistry().resolve( Integer.class, index.sqlTypeCode() );
			return new IndexRecipe( index.base(), typeRecipe( column, type, types ) );
		}
		if ( factory instanceof Column.SharedTransformerFactory shared ) {
			if ( shared.transformer() instanceof SqlColumnTransformer sql ) {
				return new SqlRecipe( sql.columnName(), sql.readTemplate(), sql.writeTemplate(), sql.identifier() );
			}
			if ( shared.transformer() instanceof ListIndexTransformer index ) {
				return new IndexRecipe( index.base(), typeRecipe( column, index.type(), types ) );
			}
			throw unsupported( column, shared.transformer().getClass() );
		}
		throw unsupported( column, factory.getClass() );
	}

	private static TypeRecipe typeRecipe(Column column, BasicType<?> type, TypeConfiguration types) {
		if ( type == null ) {
			throw new IllegalStateException( "Missing archive transformation type for column '" + column.getName() + "'" );
		}
		final var implementation = type.getClass();
		if ( implementation != BasicTypeImpl.class && implementation != NamedBasicTypeImpl.class
				&& implementation != ImmutableNamedBasicTypeImpl.class ) {
			throw unsupported( column, implementation );
		}
		final var registered = types.getBasicTypeRegistry().getRegisteredType( type.getName() );
		final var code = type.getJdbcType().getDefaultSqlTypeCode();
		if ( registered == type ) {
			return new TypeRecipe( type.getName(), code );
		}
		if ( implementation != BasicTypeImpl.class
				|| type.getJavaTypeDescriptor() != types.getJavaTypeRegistry().getDescriptor( type.getJavaType() )
				|| type.getJdbcType() != types.getJdbcTypeRegistry().getDescriptor( code ) ) {
			throw unsupported( column, implementation );
		}
		return new TypeRecipe( null, code );
	}

	private static IllegalStateException unsupported(Column column, Class<?> type) {
		final var role = column.getValue() instanceof BasicValue basic
				? basic.getOwnerName() + "." + basic.getPropertyName()
				: String.valueOf( column.getValue() );
		return new IllegalStateException( "Cannot archive column transformation for mapping role '" + role
				+ "', column '" + column.getName() + "': unsupported stateful type '" + type.getName() + "'" );
	}

	void restore(ColumnNameLifecycle graph, TypeConfiguration types, Dialect dialect) {
		final Set<Column> columns = Collections.newSetFromMap( new IdentityHashMap<>() );
		graph.visitColumns( columns::add );
		final Set<Column> restored = Collections.newSetFromMap( new IdentityHashMap<>() );
		for ( var entry : entries ) {
			if ( !columns.contains( entry.column() ) || !entry.column().hasDeclaredValueTransformation()
					|| !restored.add( entry.column() ) ) {
				throw new IllegalStateException( "Noncanonical or duplicate archived transformation column" );
			}
			if ( entry.recipe() instanceof EncryptionRecipe encryption
					&& encryption.indexColumn() != null && !columns.contains( encryption.indexColumn() ) ) {
				throw new IllegalStateException( "Noncanonical archived encryption index column" );
			}
			if ( entry.recipe() instanceof IdentifierRecipe identifier && !columns.contains( identifier.target() ) ) {
				throw new IllegalStateException( "Noncanonical archived identifier transformation column" );
			}
			try {
				entry.column().setValueTransformerFactory( entry.recipe().resolve( types, dialect ) );
			}
			catch (RuntimeException e) {
				final var value = entry.column().getValue();
				final var role = value instanceof AppliedMappingPart applied ? applied.getMappingRole() : null;
				throw new IllegalStateException( "Could not restore transformation for column '" + entry.column().getName()
						+ "', mapping role '" + role + "'", e );
			}
		}
		for ( var column : columns ) {
			if ( column.hasDeclaredValueTransformation() && !restored.contains( column ) ) {
				throw new IllegalStateException( "Missing archived transformation for column '" + column.getName() + "'" );
			}
		}
		validateIdentifierDelegations( graph );
	}

	private static void validateIdentifierDelegations(ColumnNameLifecycle graph) {
		final Set<Column> columns = Collections.newSetFromMap( new IdentityHashMap<>() );
		graph.visitColumns( columns::add );
		for ( var origin : columns ) {
			if ( !( origin.getDeclaredValueTransformerFactory() instanceof Column.IdentifierTransformerFactory ) ) {
				continue;
			}
			final Set<Column> visited = Collections.newSetFromMap( new IdentityHashMap<>() );
			var column = origin;
			while ( column.getDeclaredValueTransformerFactory() instanceof Column.IdentifierTransformerFactory identifier ) {
				if ( !visited.add( column ) || !columns.contains( identifier.target() ) ) {
					throw new IllegalStateException( "Cyclic or noncanonical identifier transformation for column '"
							+ origin.getName() + "'" );
				}
				column = identifier.target();
			}
		}
	}

	private record IdentifierRecipe(Column target) implements Recipe {
		@Override
		public ColumnValueTransformerFactory resolve(TypeConfiguration types, Dialect dialect) {
			return new Column.IdentifierTransformerFactory( target );
		}
	}

	private record Entry(Column column, Recipe recipe) implements Serializable {
	}

	private sealed interface Recipe extends Serializable {
		ColumnValueTransformerFactory resolve(TypeConfiguration types, Dialect dialect);
	}

	private record SqlRecipe(
			String columnName,
			String read,
			String write,
			boolean identifier
	) implements Recipe {
		@Override
		public ColumnValueTransformerFactory resolve(TypeConfiguration types, Dialect dialect) {
			final var sql = new SqlColumnTransformer( columnName, read, write );
			return new Column.SharedTransformerFactory( identifier ? SqlColumnTransformer.forIdentifier( sql ) : sql );
		}
	}

	private record IndexRecipe(int base, TypeRecipe type) implements Recipe {
		@Override
		public ColumnValueTransformerFactory resolve(TypeConfiguration types, Dialect dialect) {
			return new IndexTransformerFactory( base, type.name(), type.sqlTypeCode() );
		}
	}

	private record EncryptionRecipe(
			String entityName,
			boolean binary,
			String context,
			Column indexColumn,
			TypeRecipe storage
	) implements Recipe {
		@Override
		public ColumnValueTransformerFactory resolve(TypeConfiguration types, Dialect dialect) {
			return new EncryptionMapping(
					entityName,
					binary,
					context,
					indexColumn,
					storage.resolve( types, byte[].class ),
					dialect
			);
		}
	}

	private record TypeRecipe(String name, int sqlTypeCode) implements Serializable {
		<T> BasicType<T> resolve(TypeConfiguration types, Class<T> javaClass) {
			if ( name == null ) {
				return types.getBasicTypeRegistry().resolve( javaClass, sqlTypeCode );
			}
			final var type = types.getBasicTypeRegistry().getRegisteredType( name );
			if ( type == null || type.getJavaType() != javaClass || type.getJdbcType().getDefaultSqlTypeCode() != sqlTypeCode ) {
				throw new IllegalStateException( "Incompatible archived transformation type '" + name + "'; rebuild the archive" );
			}
			@SuppressWarnings("unchecked")
			final var compatible = (BasicType<T>) type;
			return compatible;
		}
	}
}
