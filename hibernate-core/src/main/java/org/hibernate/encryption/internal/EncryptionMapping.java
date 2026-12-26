package org.hibernate.encryption.internal;

import java.util.Arrays;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.model.naming.NamingHelper;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.SelectableMappingImpl;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformerFactory;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer.AdditionalWrite;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.encryption.internal.EncryptionKeys.Binding.CURRENT_INDEX;
import static org.hibernate.encryption.internal.EncryptionKeys.Binding.NEXT_INDEX;
import static org.hibernate.encryption.internal.EncryptionKeys.Binding.WRITE_INDEX;

/// Boot mapping of an encrypted column. Each session factory resolves its own
/// [EncryptionPlan.Attribute] with the blind indexes needed for reads and writes.
public final class EncryptionMapping implements ColumnValueTransformerFactory {
	private final @Nonnull String entityName;
	private final @Nonnull String context;
	private final boolean binary;

	private final @Nullable Column indexColumn;

	private final @Nonnull EncryptedJdbcType jdbcType;
	private final @Nonnull EncryptedBasicType<?> type;

	/// @param javaType the plaintext attribute type
	/// @param context the encryption context of the attribute
	/// @param indexColumn the column holding the blind index, if any
	/// @param storage the type of the column holding the ciphertext
	public EncryptionMapping(
			@Nonnull String entityName,
			@Nonnull JavaType<?> javaType,
			@Nonnull String context,
			@Nullable Column indexColumn,
			@Nonnull BasicType<byte[]> storage,
			@Nonnull Dialect dialect
	) {
		this.entityName = entityName;
		this.context = context;
		this.binary = javaType.getJavaTypeClass() == byte[].class;
		this.indexColumn = indexColumn;
		jdbcType = new EncryptedJdbcType( this, storage, dialect );
		type = new EncryptedBasicType<>( javaType, this );
	}

	@Nonnull EncryptedBasicType<?> type() {
		return type;
	}

	public void bindType(@Nonnull BasicValue value, @Nonnull BootstrapContext context) {
		context.registerAdHocBasicType( type );
		value.setExplicitTypeName( type.getName() );
		value.setExplicitMutabilityPlanAccess( ignored -> type.getMutabilityPlan() );
	}

	// Both equality and the cached hash code must be derived from the blind
	// index. Randomized ciphertext would never match a subsequent lookup.
	void addToCacheKey(
			@Nonnull MutableCacheKeyBuilder cacheKey,
			@Nullable Object value,
			@Nullable SharedSessionContractImplementor session
	) {
		final var index = value == null ? null
				: EncryptionKeys.operations( session, this ).cacheIndex( bytes( value ) );
		cacheKey.addValue( index );
		cacheKey.addHashCode( Arrays.hashCode( index ) );
	}

	public @Nonnull JdbcType jdbcType() {
		return jdbcType;
	}

	@Override
	public @Nonnull ColumnValueTransformer forSessionFactory(@Nonnull SessionFactoryImplementor factory) {
		final var plan = factory.getExtension( EncryptionPlan.class );
		assert plan != null;
		return plan.attribute( this );
	}

	@Nonnull EncryptionPlan.Attribute createAttribute(
			int slot,
			boolean tenantSpecific,
			@Nonnull SessionFactoryImplementor factory,
			boolean rotating
	) {
		if ( indexColumn == null ) {
			return new EncryptionPlan.Attribute( slot, tenantSpecific, context, null, List.of() );
		}
		final var dialect = factory.getJdbcServices().getDialect();
		final var binaryType = factory.getTypeConfiguration().getBasicTypeRegistry().resolve( StandardBasicTypes.BINARY );
		final var table = indexColumn.getValue().getTable();
		final var tableName = factory.getSqlStringGenerationContext().format( table.getQualifiedTableName() );
		final var column = indexMapping( tableName, indexColumn, binaryType, dialect );
		final var current = jdbcType.getIndexBinder( binaryType, CURRENT_INDEX );
		final var comparison = new BlindIndex.Comparison(
				new BlindIndex( this, column, current ),
				rotating ? new BlindIndex( this, column, jdbcType.getIndexBinder( binaryType, NEXT_INDEX ) ) : null
		);
		final var permanent = new BlindIndex( this, column, jdbcType.getIndexBinder( binaryType, WRITE_INDEX ) );
		final List<AdditionalWrite> writes;
		if ( rotating && isUniqueIndex( table, indexColumn ) ) {
			final var temporary = indexMapping( tableName, temporaryColumn( indexColumn, dialect ), binaryType, dialect );
			writes = List.of( permanent, new BlindIndex( this, temporary, current ) );
		}
		else {
			writes = List.of( permanent );
		}
		return new EncryptionPlan.Attribute( slot, tenantSpecific, context, comparison, writes );
	}

	private @Nonnull SelectableMapping indexMapping(
			@Nonnull String table,
			@Nonnull Column column,
			@Nonnull JdbcMapping type,
			@Nonnull Dialect dialect
	) {
		final var value = indexColumn.getValue();
		return new SelectableMappingImpl(
				table,
				column.getQuotedName( dialect ),
				null,
				null,
				indexColumn.getLength(),
				null,
				null,
				null,
				false,
				indexColumn.isNullable(),
				value.isColumnInsertable( 0 ),
				value.isColumnUpdateable( 0 ),
				false,
				false,
				type
		);
	}

	public @Nullable Column indexColumn() {
		return indexColumn;
	}

	public static @Nonnull Column temporaryColumn(@Nonnull Column column, @Nonnull Dialect dialect) {
		final var candidate = column.getName() + "_old";
		final var name = candidate.length() <= dialect.getIdentifierSupport().getMaxIdentifierLength()
				? candidate
				: "hbi_" + NamingHelper.INSTANCE.hashedName( column.getQuotedName() );
		final var temporary = new Column( column.isQuoted() ? "`" + name + "`" : name );
		temporary.setSqlType( column.getSqlType() );
		return temporary;
	}

	// Unique keys, including composite natural ids, are bound in a second pass.
	public static boolean isUniqueIndex(@Nonnull Table table, @Nonnull Column column) {
		return column.isUnique()
			|| table.getUniqueKeys().values().stream().anyMatch( key -> key.getColumns().contains( column ) )
			|| table.getIndexes().values().stream().anyMatch( key -> key.isUnique() && key.getSelectables().contains( column ) );
	}

	public @Nonnull String entityName() {
		return entityName;
	}

	public @Nonnull String context() {
		return context;
	}

	@Nonnull byte[] bytes(@Nonnull Object value) {
		return binary ? (byte[]) value : ( (String) value ).getBytes( UTF_8 );
	}

	@Nonnull Object plaintext(@Nonnull byte[] value) {
		return binary ? value : new String( value, UTF_8 );
	}

	public boolean binary() {
		return binary;
	}
}
