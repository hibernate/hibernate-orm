package org.hibernate.sql.ast.internal.encryption;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.model.naming.NamingHelper;
import org.hibernate.dialect.Dialect;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.query.SemanticException;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.sql.ast.internal.encryption.EncryptedJdbcType.Binding.CURRENT_INDEX;
import static org.hibernate.sql.ast.internal.encryption.EncryptedJdbcType.Binding.NEXT_INDEX;
import static org.hibernate.sql.ast.internal.encryption.EncryptedJdbcType.Binding.WRITE_INDEX;

/// Maintain blind indexes and restrict SQL operations on encrypted columns.
/// The JDBC type encrypts and authenticates the values.
public final class EncryptionTransformer implements ColumnValueTransformer {
	private final String entityName;
	private final String context;
	private final boolean binary;

	private final @Nullable Column indexColumn;

	private final EncryptedJdbcType jdbcType;
	private @Nullable Index index;
	private List<Index> writes = List.of();

	/// @param binary whether the plaintext is binary, rather than character, data
	/// @param context the encryption context of the attribute
	/// @param indexColumn the column holding the blind index, if any
	/// @param storage the type of the column holding the ciphertext
	public EncryptionTransformer(
			@Nonnull String entityName,
			boolean binary,
			@Nonnull String context,
			@Nullable Column indexColumn,
			@Nonnull BasicType<byte[]> storage,
			@Nonnull Dialect dialect
	) {
		this.entityName = entityName;
		this.context = context;
		this.binary = binary;
		this.indexColumn = indexColumn;
		jdbcType = new EncryptedJdbcType( this, storage, dialect );
	}

	public JdbcType jdbcType() {
		return jdbcType;
	}

	synchronized void initialize(
			Dialect dialect,
			TypeConfiguration types,
			KeyVersions versions,
			Map<String, Integer> contexts
	) {
		final int slot = contexts.computeIfAbsent( context, ignored -> contexts.size() );
		jdbcType.initialize( versions, slot );
		if ( indexColumn == null || index != null ) {
			return;
		}
		final var binaryType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.BINARY );
		final UnaryOperator<Expression> current = value -> jdbcType.index( value, binaryType, CURRENT_INDEX );
		final UnaryOperator<Expression> next = versions.next() == null ? null
				: value -> jdbcType.index( value, binaryType, NEXT_INDEX );
		final UnaryOperator<Expression> write = value -> jdbcType.index( value, binaryType, WRITE_INDEX );
		final var name = indexColumn.getQuotedName( dialect );
		final var alternate = next == null ? null : new BlindIndex( name, binaryType, next, null );
		index = new BlindIndex( name, binaryType, current, alternate );
		final var permanent = new BlindIndex( name, binaryType, write, null );
		writes = next == null ? List.of( permanent ) : List.of(
				permanent,
				new BlindIndex( temporaryColumn( indexColumn, dialect ).getQuotedName( dialect ), binaryType, current, null )
		);
	}

	public @Nullable Column indexColumn() {
		return indexColumn;
	}

	public static Column temporaryColumn(Column column, Dialect dialect) {
		final var candidate = column.getName() + "_old";
		final var name = candidate.length() <= dialect.getIdentifierSupport().getMaxIdentifierLength()
				? candidate
				: "hbi_" + NamingHelper.INSTANCE.hashedName( column.getQuotedName() );
		final var temporary = new Column( column.isQuoted() ? "`" + name + "`" : name );
		temporary.setSqlType( column.getSqlType() );
		return temporary;
	}

	// Unique keys, including composite natural ids, are bound in a second pass.
	public static boolean isUniqueIndex(Table table, Column column) {
		return column.isUnique()
			|| table.getUniqueKeys().values().stream().anyMatch( key -> key.getColumns().contains( column ) )
			|| table.getIndexes().values().stream().anyMatch( key -> key.isUnique() && key.getSelectables().contains( column ) );
	}

	@Override
	public List<Index> getWriteIndexes() {
		if ( writes.size() == 2
				&& !isUniqueIndex( indexColumn.getValue().getTable(), indexColumn ) ) {
			return List.of( writes.get( 0 ) );
		}
		return writes;
	}

	@Override
	public Expression read(ColumnReference column) {
		throw new SemanticException( "Cannot use encrypted attribute '" + context + "' in a SQL expression" );
	}

	@Override
	public Expression write(Expression value) {
		if ( value instanceof ColumnValueParameter ) {
			return value;
		}
		throw new SemanticException( "Cannot assign encrypted attribute '" + context + "' in bulk DML" );
	}

	@Override
	public @Nullable Index getIndex() {
		return index;
	}

	public String entityName() {
		return entityName;
	}

	public String context() {
		return context;
	}

	public boolean binary() {
		return binary;
	}

	/// An HMAC-SHA256 of the value, keyed by a key derived for the encryption context
	private record BlindIndex(
			String columnName,
			JdbcMapping jdbcMapping,
			UnaryOperator<Expression> expression,
			@Nullable Index alternate
	) implements Index {
		@Override
		public String getColumnName() {
			return columnName;
		}

		@Override
		public JdbcMapping getJdbcMapping() {
			return jdbcMapping;
		}

		@Override
		public Expression of(Expression value) {
			return expression.apply( value );
		}
	}
}
