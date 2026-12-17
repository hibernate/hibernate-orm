package org.hibernate.sql.ast.internal.encryption;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.model.naming.NamingHelper;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.ColumnValueTransformer.Index;
import org.hibernate.metamodel.mapping.ColumnValueTransformerFactory;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Binding.CURRENT_INDEX;
import static org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Binding.NEXT_INDEX;
import static org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Binding.WRITE_INDEX;

/// Boot mapping of an encrypted column. Each session factory resolves its own
/// [EncryptionPlan.Attribute] with the blind indexes needed for reads and writes.
public final class EncryptionMapping implements ColumnValueTransformerFactory {
	private final String entityName;
	private final String context;
	private final boolean binary;

	private final @Nullable Column indexColumn;

	private final EncryptedJdbcType jdbcType;

	/// @param binary whether the plaintext is binary, rather than character, data
	/// @param context the encryption context of the attribute
	/// @param indexColumn the column holding the blind index, if any
	/// @param storage the type of the column holding the ciphertext
	public EncryptionMapping(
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

	@Override
	public ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory) {
		final var plan = factory.getExtension( EncryptionPlan.class );
		assert plan != null;
		return plan.attribute( this );
	}

	EncryptionPlan.Attribute createAttribute(
			int slot,
			boolean tenantSpecific,
			Dialect dialect,
			TypeConfiguration types,
			boolean rotating
	) {
		if ( indexColumn == null ) {
			return new EncryptionPlan.Attribute( slot, tenantSpecific, context, null, List.of() );
		}
		final var binaryType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.BINARY );
		final var current = jdbcType.getIndexBinder( binaryType, CURRENT_INDEX );
		final var next = rotating ? jdbcType.getIndexBinder( binaryType, NEXT_INDEX ) : null;
		final var write = jdbcType.getIndexBinder( binaryType, WRITE_INDEX );
		final var name = indexColumn.getQuotedName( dialect );
		final var alternate = next == null ? null : new BlindIndex( name, binaryType, next, null );
		final var index = new BlindIndex( name, binaryType, current, alternate );
		final var permanent = new BlindIndex( name, binaryType, write, null );
		final List<Index> writes;
		if ( rotating && isUniqueIndex( indexColumn.getValue().getTable(), indexColumn ) ) {
			final var temporary = temporaryColumn( indexColumn, dialect ).getQuotedName( dialect );
			writes = List.of( permanent, new BlindIndex( temporary, binaryType, current, null ) );
		}
		else {
			writes = List.of( permanent );
		}
		return new EncryptionPlan.Attribute( slot, tenantSpecific, context, index, writes );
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

	public String entityName() {
		return entityName;
	}

	public String context() {
		return context;
	}

	public boolean binary() {
		return binary;
	}
}
