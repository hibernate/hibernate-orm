package org.hibernate.action.queue.internal.constraint;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;

import org.hibernate.action.queue.internal.decompose.entity.EntityDeleteBindPlan;
import org.hibernate.action.queue.internal.decompose.entity.EntityInsertBindPlan;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer;
import org.hibernate.engine.internal.FilteredAssociationState;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.dialect.type.spi.PostgreSQLJdbcTypes;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.BasicEntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart.JdbcValueConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectableMappings;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.EntityTableMapping;
import org.hibernate.type.descriptor.java.ByteJavaType;
import org.hibernate.type.descriptor.java.IntegerJavaType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.LongJavaType;
import org.hibernate.type.descriptor.java.ShortJavaType;
import org.hibernate.type.descriptor.java.UUIDJavaType;
import org.hibernate.type.descriptor.jdbc.BigIntJdbcType;
import org.hibernate.type.descriptor.jdbc.IntegerJdbcType;
import org.hibernate.type.descriptor.jdbc.SmallIntJdbcType;
import org.hibernate.type.descriptor.jdbc.TinyIntJdbcType;
import org.hibernate.type.descriptor.jdbc.UUIDJdbcType;
import org.hibernate.type.internal.BasicTypeImpl;
import org.hibernate.type.internal.NamedBasicTypeImpl;

import static org.hibernate.action.queue.internal.constraint.ConstraintModel.normalizeIdentifier;
import static org.hibernate.action.queue.internal.constraint.ConstraintModel.normalizeTableExpression;

/// Extracts foreign-key values from entity rows removed by DELETE, or from a limited set of INSERT operations.
///
/// Each method returns `null` when it cannot tell, for example for collection rows, for a proxy removed
/// without being initialized or a read-only entity, whose loaded state is unknown, for a row with a to-one hidden
/// by a filter or referencing a unique key, or for a column mapped twice with values that differ.
/// The values compare through the Java types of the key columns.
public class ForeignKeyValueExtractor {
	private static final ColumnValue CONFLICTING = new ColumnValue( null, null );

	private final SharedSessionContractImplementor session;

	public ForeignKeyValueExtractor(SharedSessionContractImplementor session) {
		this.session = session;
	}

	/// The values the deleted rows hold in the key columns of the foreign key; rows holding null are left out.
	public @Nullable Set<List<Object>> extractKeyValues(ForeignKey foreignKey, List<FlushOperation> operations) {
		final List<JavaType<Object>> javaTypes = javaTypes( foreignKey );
		if ( javaTypes == null ) {
			return null;
		}
		final Set<List<Object>> values = new LinkedHashSet<>();
		for ( FlushOperation operation : operations ) {
			if ( !( operation.getBindPlan() instanceof EntityDeleteBindPlan bindPlan ) ) {
				return null;
			}
			final boolean resolved;
			if ( !foreignKey.isAssociation() ) {
				// a secondary or subclass table references the row of the same entity in another table
				resolved = addIdentifierValues( bindPlan, foreignKey.keyColumns(), javaTypes, values );
			}
			else if ( foreignKey.nullKeyEntityNames().contains( bindPlan.getEntityPersister().getEntityName() ) ) {
				resolved = true;
			}
			else {
				resolved = addColumnValues( bindPlan, foreignKey.keyColumns(), javaTypes, values );
			}
			if ( !resolved ) {
				return null;
			}
		}
		return values;
	}

	/// The values the deleted rows expose to the target columns of the foreign key.
	public @Nullable Set<List<Object>> extractTargetValues(ForeignKey foreignKey, List<FlushOperation> operations) {
		final List<JavaType<Object>> javaTypes = javaTypes( foreignKey );
		if ( javaTypes == null ) {
			return null;
		}
		final Set<List<Object>> values = new LinkedHashSet<>();
		for ( FlushOperation operation : operations ) {
			if ( !( operation.getBindPlan() instanceof EntityDeleteBindPlan bindPlan ) ) {
				return null;
			}
			final boolean resolved = foreignKey.targetType() == ForeignKey.TargetType.PRIMARY_KEY
					? addIdentifierValues( bindPlan, foreignKey.targetColumns(), javaTypes, values )
					: addColumnValues( bindPlan, foreignKey.targetColumns(), javaTypes, values );
			if ( !resolved ) {
				return null;
			}
		}
		return values;
	}

	/// Values of explicitly bound single-column primary-key associations during INSERT.
	/// An unresolved identifier or column, a generated value, a collection row, or an
	/// ambiguous mapping must retain the original table-level dependency.
	public @Nullable Set<List<Object>> extractInsertedKeyValues(ForeignKey foreignKey, List<FlushOperation> operations) {
		final List<JavaType<Object>> javaTypes = insertJavaTypes( foreignKey );
		if ( javaTypes == null ) {
			return null;
		}
		final Set<List<Object>> values = new LinkedHashSet<>();
		final var keySelectable = foreignKey.keyColumns().getSelectable( 0 );
		final var key = ColumnKey.from( keySelectable );
		final var expectedMapping = keySelectable.getJdbcMapping();
		for ( FlushOperation operation : operations ) {
			if ( !( operation.getBindPlan() instanceof EntityInsertBindPlan bindPlan ) ) {
				return null;
			}
			final var table = bindPlan.getTableDescriptor();
			if ( bindPlan.requiresMatchedRow() || table.insertDetails().getCustomSql() != null ) {
				return null;
			}
			final var binding = operation.getJdbcOperation().findValueDescriptor(
					keySelectable.getSelectionExpression(), ParameterUsage.SET );
			if ( foreignKey.nullKeyEntityNames().contains( bindPlan.getEntityPersister().getEntityName() ) ) {
				// Only trust the modeled-null subtype when no column or parameter is written.
				if ( binding != null || table.columns().stream().anyMatch( column -> key.equals( ColumnKey.from( column ) ) )
						|| table.keyDescriptor().columns().stream().anyMatch( column -> key.equals( ColumnKey.from( column ) ) ) ) {
					return null;
				}
				continue;
			}
			if ( binding == null || !sameStandardMapping( binding.getJdbcMapping(), expectedMapping ) ) {
				return null;
			}
			final var attributes = table.attributes();
			int matchingIndex = -1;
			for ( int i = 0; i < attributes.size(); i++ ) {
				final var attribute = attributes.get( i );
				for ( int j = 0; j < attribute.getJdbcTypeCount(); j++ ) {
					final var selectable = attribute.getSelectable( j );
					if ( selectable.isInsertable() && key.equals( ColumnKey.from( selectable ) ) ) {
						if ( matchingIndex >= 0
								|| !( attribute instanceof ToOneAttributeMapping toOne )
								|| toOne.getSideNature() != ForeignKeyDescriptor.Nature.KEY
								|| !toOne.isReferenceToPrimaryKey()
								|| toOne.getReferencedPropertyName() != null
								|| attribute.getGenerator() != null
								|| attribute.getJdbcTypeCount() != 1
								|| !plainSelectable( selectable, expectedMapping ) ) {
							return null;
						}
						matchingIndex = i;
					}
				}
			}
			if ( matchingIndex < 0 ) {
				return null;
			}
			final var attribute = attributes.get( matchingIndex );
			final Object value = bindPlan.writtenValue( matchingIndex, session );
			if ( value == null || value == LazyPropertyInitializer.UNFETCHED_PROPERTY ) {
				return null;
			}
			final List<ColumnValue> columns = new ArrayList<>( 1 );
			attribute.decompose( value, (index, jdbcValue, selectable) -> {
				if ( key.equals( ColumnKey.from( selectable ) ) && plainSelectable( selectable, expectedMapping ) ) {
					columns.add( new ColumnValue( jdbcValue, javaType( selectable ) ) );
				}
			}, session );
			if ( columns.size() != 1 || columns.get( 0 ).value() == null
					|| !addValues( columns, javaTypes, values ) ) {
				return null;
			}
		}
		return values;
	}

	/// Known, explicitly bound simple primary keys. Unknown or generated values retain the edge.
	public @Nullable Set<List<Object>> extractInsertedTargetValues(ForeignKey foreignKey, List<FlushOperation> operations) {
		final List<JavaType<Object>> javaTypes = insertJavaTypes( foreignKey );
		if ( javaTypes == null ) {
			return null;
		}
		final Set<List<Object>> values = new LinkedHashSet<>();
		final var target = foreignKey.targetColumns().getSelectable( 0 );
		final var expectedMapping = target.getJdbcMapping();
		for ( FlushOperation operation : operations ) {
			if ( !( operation.getBindPlan() instanceof EntityInsertBindPlan bindPlan )
					|| !bindPlan.getTableDescriptor().isIdentifierTable()
					|| bindPlan.getTableDescriptor().insertDetails().getCustomSql() != null
					|| !( bindPlan.getEntityPersister().getIdentifierMapping() instanceof BasicEntityIdentifierMapping idMapping )
					|| !ColumnKey.from( target ).equals( ColumnKey.from( idMapping ) )
					|| !plainSelectable( idMapping, expectedMapping ) ) {
				return null;
			}
			final var binding = operation.getJdbcOperation().findValueDescriptor(
					target.getSelectionExpression(), ParameterUsage.SET );
			final Object id = bindPlan.getEntityId();
			if ( binding == null || !sameStandardMapping( binding.getJdbcMapping(), expectedMapping )
					|| id == null || !javaTypes.get( 0 ).getJavaTypeClass().isInstance( id )
					|| !addValues( List.of( new ColumnValue( id, javaType( idMapping ) ) ), javaTypes, values ) ) {
				return null;
			}
		}
		return values;
	}

	private static @Nullable List<JavaType<Object>> insertJavaTypes(ForeignKey foreignKey) {
		if ( !foreignKey.isAssociation() || foreignKey.targetType() != ForeignKey.TargetType.PRIMARY_KEY
				|| foreignKey.keyColumns().getJdbcTypeCount() != 1 || foreignKey.targetColumns().getJdbcTypeCount() != 1 ) {
			return null;
		}
		final var key = foreignKey.keyColumns().getSelectable( 0 );
		final var target = foreignKey.targetColumns().getSelectable( 0 );
		return plainSelectable( key, key.getJdbcMapping() ) && plainSelectable( target, key.getJdbcMapping() )
				? javaTypes( foreignKey ) : null;
	}

	private static boolean plainSelectable(SelectableMapping selectable, JdbcMapping expected) {
		return !selectable.isFormula() && selectable.getValueTransformer() == null
				&& sameStandardMapping( selectable.getJdbcMapping(), expected );
	}

	/// Equality must be preserved by the actual JDBC binder, not merely by the Java class.
	/// Custom types, conversions, and representations with collation or rounding are unknown.
	private static boolean sameStandardMapping(JdbcMapping mapping, JdbcMapping expected) {
		if ( ( mapping.getClass() != BasicTypeImpl.class && mapping.getClass() != NamedBasicTypeImpl.class )
				|| mapping.getValueConverter() != null
				|| mapping.getJdbcJavaType() != expected.getJdbcJavaType()
				|| mapping.getJdbcType() != expected.getJdbcType() ) {
			return false;
		}
		final var javaType = mapping.getJdbcJavaType();
		final var jdbcType = mapping.getJdbcType();
		return ( javaType == UUIDJavaType.INSTANCE && ( jdbcType == UUIDJdbcType.INSTANCE || jdbcType == PostgreSQLJdbcTypes.uuid() ) )
				|| ( javaType == LongJavaType.INSTANCE && jdbcType == BigIntJdbcType.INSTANCE )
				|| ( javaType == IntegerJavaType.INSTANCE && jdbcType == IntegerJdbcType.INSTANCE )
				|| ( javaType == ShortJavaType.INSTANCE && jdbcType == SmallIntJdbcType.INSTANCE )
				|| ( javaType == ByteJavaType.INSTANCE && jdbcType == TinyIntJdbcType.INSTANCE );
	}

	/// The Java types of the key columns, or `null` when a target column has another one.
	@SuppressWarnings("unchecked")
	private static @Nullable List<JavaType<Object>> javaTypes(ForeignKey foreignKey) {
		final SelectableMappings keyColumns = foreignKey.keyColumns();
		final SelectableMappings targetColumns = foreignKey.targetColumns();
		if ( keyColumns.getJdbcTypeCount() != targetColumns.getJdbcTypeCount() ) {
			return null;
		}
		final List<JavaType<Object>> javaTypes = new ArrayList<>( keyColumns.getJdbcTypeCount() );
		for ( int i = 0; i < keyColumns.getJdbcTypeCount(); i++ ) {
			final JavaType<?> javaType = javaType( keyColumns.getSelectable( i ) );
			if ( javaType.getJavaTypeClass() != javaType( targetColumns.getSelectable( i ) ).getJavaTypeClass() ) {
				return null;
			}
			javaTypes.add( (JavaType<Object>) javaType );
		}
		return javaTypes;
	}

	private boolean addIdentifierValues(
			EntityDeleteBindPlan bindPlan,
			SelectableMappings columns,
			List<JavaType<Object>> javaTypes,
			Set<List<Object>> values) {
		final Object id = bindPlan.getEntityId();
		if ( id == null ) {
			return false;
		}
		// by column name: another entity mapping the table may order its identifier differently
		final Map<ColumnKey, ColumnValue> valuesByColumn = new HashMap<>();
		for ( EntityTableMapping tableMapping : bindPlan.getEntityPersister().getTableMappings() ) {
			tableMapping.getKeyMapping().breakDownKeyJdbcValues(
					id,
					(value, keyColumn) -> valuesByColumn.put(
							ColumnKey.from( keyColumn ),
							new ColumnValue( value, javaType( keyColumn ) )
					),
					session
			);
		}
		return addValues( columnValues( valuesByColumn, columns ), javaTypes, values );
	}

	private boolean addColumnValues(
			EntityDeleteBindPlan bindPlan,
			SelectableMappings columns,
			List<JavaType<Object>> javaTypes,
			Set<List<Object>> values) {
		// not the deleted state, which nulls the references to removed entities that the row still holds
		final Object[] loadedState = bindPlan.getLoadedSnapshot();
		if ( loadedState == null || bindPlan.getEntityId() == null || hidesAssociations( bindPlan ) ) {
			return false;
		}
		return addValues( columnValues( valuesByColumn( bindPlan, loadedState ), columns ), javaTypes, values );
	}

	/// The values of the columns in their order, or `null` when one is unknown or conflicting.
	private static @Nullable List<ColumnValue> columnValues(
			Map<ColumnKey, ColumnValue> valuesByColumn,
			SelectableMappings columns) {
		final List<ColumnValue> columnValues = new ArrayList<>( columns.getJdbcTypeCount() );
		for ( int i = 0; i < columns.getJdbcTypeCount(); i++ ) {
			final ColumnValue columnValue = valuesByColumn.get( ColumnKey.from( columns.getSelectable( i ) ) );
			if ( columnValue == null || columnValue == CONFLICTING ) {
				return null;
			}
			columnValues.add( columnValue );
		}
		return columnValues;
	}

	/// The values of the columns the row's identifier and attributes write. Columns whose value is unknown are
	/// left out, and columns written twice with values that differ map to [#CONFLICTING].
	private Map<ColumnKey, ColumnValue> valuesByColumn(EntityDeleteBindPlan bindPlan, Object[] state) {
		final EntityPersister persister = bindPlan.getEntityPersister();
		final Map<ColumnKey, ColumnValue> valuesByColumn = new HashMap<>();
		final JdbcValueConsumer collector = (valueIndex, value, selectable) -> valuesByColumn.merge(
				ColumnKey.from( selectable ),
				new ColumnValue( value, javaType( selectable ) ),
				(one, other) -> one != CONFLICTING && one.agreesWith( other ) ? one : CONFLICTING
		);
		// associations mapped by the identifier are not among the attribute mappings
		persister.getIdentifierMapping().breakDownJdbcValues( bindPlan.getEntityId(), collector, session );
		persister.forEachAttributeMapping( attributeMapping -> {
			final int position = attributeMapping.getStateArrayPosition();
			if ( writesColumns( attributeMapping ) && position >= 0 && position < state.length
					&& isKnown( attributeMapping, state[position] ) ) {
				attributeMapping.decompose( state[position], collector, session );
			}
		} );
		return valuesByColumn;
	}

	/// Whether a filter hid a to-one of the row while loading it, so that the snapshot holds null for it.
	private boolean hidesAssociations(EntityDeleteBindPlan bindPlan) {
		final EntityHolder holder = session.getPersistenceContextInternal().getEntityHolder(
				session.generateEntityKey( bindPlan.getEntityId(), bindPlan.getEntityPersister() )
		);
		return holder != null && FilteredAssociationState.hasFilteredAssociations( holder.getEntityEntry() );
	}

	private static boolean isKnown(AttributeMapping attributeMapping, @Nullable Object value) {
		// a collection's back reference writes the row but is never read from it
		return attributeMapping.getAttributeMetadata().isSelectable()
				&& value != LazyPropertyInitializer.UNFETCHED_PROPERTY
				&& !referencesUniqueKey( attributeMapping );
	}

	/// Whether the attribute is or embeds a to-one referencing a unique key, whose value is read from the
	/// referenced entity and may differ from the one in the row.
	private static boolean referencesUniqueKey(AttributeMapping attributeMapping) {
		if ( attributeMapping instanceof ToOneAttributeMapping toOne ) {
			return toOne.getReferencedPropertyName() != null;
		}
		if ( attributeMapping instanceof EmbeddableValuedModelPart embedded ) {
			final EmbeddableMappingType embeddable = embedded.getEmbeddableTypeDescriptor();
			for ( int i = 0; i < embeddable.getNumberOfAttributeMappings(); i++ ) {
				if ( referencesUniqueKey( embeddable.getAttributeMapping( i ) ) ) {
					return true;
				}
			}
		}
		return false;
	}

	static boolean writesColumns(AttributeMapping attributeMapping) {
		return !attributeMapping.isPluralAttributeMapping()
				&& !( attributeMapping instanceof ToOneAttributeMapping toOne
						&& toOne.getSideNature() == ForeignKeyDescriptor.Nature.TARGET );
	}

	private static boolean addValues(
			@Nullable List<ColumnValue> columnValues,
			List<JavaType<Object>> javaTypes,
			Set<List<Object>> values) {
		if ( columnValues == null || columnValues.size() != javaTypes.size() ) {
			return false;
		}
		for ( ColumnValue columnValue : columnValues ) {
			if ( columnValue.value() == null ) {
				// a row holding null references nothing
				return true;
			}
		}
		final List<Object> comparedValues = new ArrayList<>( columnValues.size() );
		for ( int i = 0; i < columnValues.size(); i++ ) {
			final ColumnValue columnValue = columnValues.get( i );
			final JavaType<Object> javaType = javaTypes.get( i );
			if ( columnValue.javaType().getJavaTypeClass() != javaType.getJavaTypeClass()
					|| columnValue.value().getClass().isArray() ) {
				// arrays don't hash by value
				return false;
			}
			comparedValues.add( new ComparedValue( columnValue.value(), javaType ) );
		}
		values.add( comparedValues );
		return true;
	}

	private static JavaType<?> javaType(SelectableMapping selectable) {
		return selectable.getJdbcMapping().getJdbcJavaType();
	}

	private record ColumnKey(String tableName, String columnName) {
		static ColumnKey from(SelectableMapping selectableMapping) {
			return new ColumnKey(
					normalizeTableExpression( selectableMapping.getContainingTableExpression() ),
					normalizeIdentifier( selectableMapping.getSelectableName() )
			);
		}
	}

	/// A JDBC value, with the Java type of the mapping which wrote it.
	private record ColumnValue(@Nullable Object value, JavaType<?> javaType) {
		@SuppressWarnings("unchecked")
		boolean agreesWith(ColumnValue other) {
			return javaType.getJavaTypeClass() == other.javaType.getJavaTypeClass()
					&& ( (JavaType<Object>) javaType ).areEqual( value, other.value );
		}
	}

	/// A JDBC value compared through the Java type of the foreign key's key column.
	private record ComparedValue(Object value, JavaType<Object> javaType) {
		@Override
		public boolean equals(Object other) {
			return other instanceof ComparedValue that && javaType.areEqual( value, that.value );
		}

		@Override
		public int hashCode() {
			return javaType.extractHashCode( value );
		}
	}
}
