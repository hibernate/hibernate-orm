package org.hibernate.mapping;

import java.io.Serializable;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;
import java.util.Collections;
import java.util.IdentityHashMap;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.AssertionFailure;
import org.hibernate.Incubating;
import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.aggregate.internal.AggregateCastTypeSizingSupport;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.loader.internal.AliasConstantsHelper;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.relational.naming.internal.PhysicalNameSnapshot;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformerFactory;
import org.hibernate.sql.Template;
import org.hibernate.tool.schema.extract.spi.ColumnTypeInformation;
import org.hibernate.type.BasicType;
import org.hibernate.type.ComponentType;
import org.hibernate.type.EntityType;
import org.hibernate.type.Type;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.MappingContext;
import org.hibernate.type.spi.TypeConfiguration;

import static java.lang.Math.ceil;
import static java.lang.Math.log;
import static java.util.Collections.unmodifiableList;
import static org.hibernate.internal.util.StringHelper.isEmpty;
import static org.hibernate.internal.util.StringHelper.lastIndexOfLetter;
import static org.hibernate.internal.util.StringHelper.nullIfEmpty;
import static org.hibernate.internal.util.StringHelper.safeInterning;
import static org.hibernate.type.descriptor.java.JavaTypeHelper.isTemporal;

/**
 * A mapping model object representing a {@linkplain jakarta.persistence.Column column}
 * of a relational database {@linkplain Table table}.
 *
 * @author Gavin King
 */
public sealed class Column
		implements Selectable, Serializable, Cloneable, ColumnTypeInformation
		permits AggregateColumn {

	private static final double LOG_BASE2OF10 = log( 10 ) / log( 2 );

	private Long length;
	private Integer precision;
	private Integer scale;
	private Integer temporalPrecision;
	private Integer arrayLength;
	private Value value;
	private int typeIndex;
	private transient PhysicalName physicalName;
	private PhysicalNameSnapshot physicalNameSnapshot;
	private transient java.util.List<ColumnContainer> containers;
	private boolean nullable = true;
	private boolean unique;
	private String uniqueKeyName;
	private String sqlTypeName;
	private Integer sqlTypeCode;
	private Boolean sqlTypeLob;
	int uniqueInteger;
	private boolean identity;
	private String comment;
	private String defaultValue;
	private String generatedAs;
	private String assignmentExpression;
	private String customWrite;
	private String customRead;
	private transient ColumnValueTransformerFactory valueTransformerFactory;
	private boolean declaredValueTransformation;
	private Column indexColumn;
	private Size columnSize;
	private String collation;
	private java.util.List<CheckConstraint> checkConstraints = new ArrayList<>();
	private String options;

	public Column(PhysicalName physicalName) {
		replacePhysicalName( physicalName );
	}

	public PhysicalName getPhysicalName() {
		if ( physicalName == null ) {
			throw new IllegalStateException( "Column physical names require attached system services" );
		}
		return physicalName;
	}

	void registerContainer(ColumnContainer container) {
		if ( containers == null ) {
			containers = new java.util.ArrayList<>();
		}
		if ( containers.stream().noneMatch( existing -> existing == container ) ) {
			containers.add( container );
		}
	}

	void validateRename(PhysicalName replacement) {
		if ( containers != null ) {
			containers.forEach( container -> container.validateRename( this, replacement ) );
		}
	}

	void replacePhysicalName(PhysicalName name) {
		physicalName = java.util.Objects.requireNonNull( name );
		physicalNameSnapshot = PhysicalNameSnapshot.from( name );
		if ( containers != null ) {
			containers.forEach( ColumnContainer::invalidateColumnIndex );
		}
	}

	@Internal
	public void reattachPhysicalName(PhysicalName.Factory factory) {
		physicalName = physicalNameSnapshot.restore( factory );
	}

	public Long getLength() {
		return length;
	}

	public void setLength(Long length) {
		this.length = length;
	}

	public void setLength(Integer length) {
		this.length = length.longValue();
	}

	public Integer getArrayLength() {
		return arrayLength;
	}

	public void setArrayLength(Integer arrayLength) {
		this.arrayLength = arrayLength;
	}

	public Value getValue() {
		return value;
	}

	public void setValue(Value value) {
		this.value = value;
	}

	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	public JdbcMapping getType(MappingContext mappingContext) {
		return getValue().getSelectableType( mappingContext, getTypeIndex() );
	}

	public String getName() {
		return getPhysicalName().getText();
	}

	public boolean isIdentity() {
		return identity;
	}

	public void setIdentity(boolean identity) {
		this.identity = identity;
	}


	/**
	 * @return the quoted name as it would occur in the mapping file
	 */
	public String getQuotedName() {
		return safeInterning( getPhysicalName().toString() );
	}

	/**
	 * @return the quoted name using the quoting syntax of the given dialect
	 */
	public String getQuotedName(Dialect dialect) {
		return safeInterning( dialect.getIdentifierSupport().render( getPhysicalName() ) );
	}

	@Override
	public String getAlias(Dialect dialect) {
		final String suffix = AliasConstantsHelper.get( uniqueInteger );
		return qualifyAlias( dialect, suffix, aliasRoot() );
	}

	private @Nonnull String aliasRoot() {
		final int lastLetter = lastIndexOfLetter( getName() );
		if ( lastLetter == -1 ) {
			return "column";
		}
		else {
			final String lowerCaseName = getName().toLowerCase( Locale.ROOT );
			return lowerCaseName.length() > lastLetter + 1
					? lowerCaseName.substring( 0, lastLetter + 1 )
					: lowerCaseName;
		}
	}

	private @Nonnull String qualifyAlias(Dialect dialect, String suffix, String alias) {
		final int suffixLength = suffix.length();
		final int maxAliasLength = dialect.getIdentifierSupport().getMaxAliasLength();
		final int freeLength = maxAliasLength - suffixLength;
		final boolean useRawName =
				getName().length() <= freeLength
				&& !isQuoted()
				&& !getName().equalsIgnoreCase( dialect.getRowIdSupport().resolveExpression( null ) );
		if ( !useRawName ) {
			if ( suffixLength >= maxAliasLength ) {
				throw new MappingException(
						String.format(
								"Unique suffix [%s] length must be less than maximum [%d]",
								suffix, maxAliasLength
						)
				);
			}
			if ( alias.length() > freeLength ) {
				return alias.substring( 0, freeLength ) + suffix;
			}
		}
		return alias + suffix;
	}

	/**
	 * Generate a column alias that is unique across multiple tables
	 */
	@Override
	public String getAlias(Dialect dialect, Table table) {
		return safeInterning(
				getAlias( dialect )
						+ AliasConstantsHelper.get( table.getUniqueInteger() )
		);
	}

	public boolean isNullable() {
		return nullable;
	}

	public void setNullable(boolean nullable) {
		this.nullable = nullable;
	}

	public int getTypeIndex() {
		return typeIndex;
	}

	public void setTypeIndex(int typeIndex) {
		this.typeIndex = typeIndex;
	}

	public boolean isUnique() {
		return unique;
	}

	@Override
	public int hashCode() {
		return getPhysicalName().hashCode();
	}

	@Override
	public boolean equals(Object object) {
		return object instanceof Column column && equals( column );
	}

	public boolean equals(Column column) {
		return this == column || column != null && getPhysicalName().equals( column.getPhysicalName() );
	}

	public int getSqlTypeCode(MappingContext mapping) throws MappingException {
		if ( sqlTypeCode == null ) {
			sqlTypeCode = getSqlTypeCode( mapping, getValue().getType() );
		}
		return sqlTypeCode;
	}

	private int getSqlTypeCode(MappingContext mapping, Type type) {
		return ( (BasicType<?>) getUnderlyingType( mapping, type, typeIndex ) )
				.getJdbcType()
				.getDefaultSqlTypeCode();
	}

	private String getSqlTypeName(TypeConfiguration typeConfiguration, Dialect dialect, MappingContext mapping) {
		if ( sqlTypeName == null ) {
			final var ddlTypeRegistry = typeConfiguration.getDdlTypeRegistry();
			final var type = (BasicType<?>) getUnderlyingType( mapping, getValue().getType(), typeIndex );
			final var jdbcType = type.getJdbcType();
			final var descriptor = ddlTypeRegistry.getDescriptor( jdbcType.getDdlTypeCode() );
			if ( descriptor == null ) {
				throw new MappingException(
						String.format(
								Locale.ROOT,
								"Unable to determine SQL type name for column '%s' of column container '%s' because there is no type mapping for org.hibernate.type.SqlTypes code: %s (%s)",
								getName(),
								getValue().getColumnContainer(),
								jdbcType.getDefaultSqlTypeCode(),
								JdbcTypeNameMapper.getTypeName( jdbcType.getDefaultSqlTypeCode() )
						)
				);
			}
			try {
				final var size = getColumnSize( dialect, mapping );
				sqlTypeName = descriptor.getTypeName( size, type, ddlTypeRegistry );
				sqlTypeLob = descriptor.isLob( size );
				// TODO: this is rubbish (could not find another way)
				if ( dialect.getAggregateSupport() instanceof AggregateCastTypeSizingSupport sizingSupport
						&& sizingSupport.useLengthsInCasts() ) {
					length = size.getLength();
				}
			}
			catch ( Exception cause ) {
				throw new MappingException(
						String.format(
								Locale.ROOT,
								"Unable to determine SQL type name for column '%s' of column container '%s': %s",
								getName(),
								getValue().getColumnContainer(),
								cause.getMessage()
						),
						cause
				);
			}
		}
		return sqlTypeName;
	}

	private static Type getUnderlyingType(MappingContext mappingContext, Type type, int typeIndex) {
		if ( type instanceof ComponentType componentType ) {
			int cols = 0;
			for ( var subtype : componentType.getSubtypes() ) {
				final int columnSpan = subtype.getColumnSpan( mappingContext );
				if ( cols+columnSpan > typeIndex ) {
					return getUnderlyingType( mappingContext, subtype, typeIndex-cols );
				}
				cols += columnSpan;
			}
			throw new IndexOutOfBoundsException();
		}
		else if ( type instanceof EntityType entityType ) {
			final var idType = entityType.getIdentifierOrUniqueKeyType( mappingContext );
			return getUnderlyingType( mappingContext, idType, typeIndex );
		}
		else {
			return type;
		}
	}

	/**
	 * Returns {@linkplain org.hibernate.type.SqlTypes SQL type code}
	 * for this column, or {@code null} if the type code is unknown.
	 * <p>
	 * Use {@link #getSqlTypeCode(MappingContext)} to retrieve the type code
	 * using {@link Value} associated with the column.
	 *
	 * @return the type code, if it is set, otherwise null.
	 */
	public Integer getSqlTypeCode() {
		return sqlTypeCode;
	}

	public void setSqlTypeCode(Integer typeCode) {
		if ( sqlTypeCode != null && !Objects.equals( sqlTypeCode, typeCode ) ) {
			throw new AssertionFailure( "conflicting type codes" );
		}
		sqlTypeCode = typeCode;
	}

	public String getSqlType(Metadata mapping) {
		final var database = mapping.getDatabase();
		return getSqlTypeName( database.getTypeConfiguration(), database.getDialect(), mapping );
	}

	@Override
	public @Nullable String getTypeName() {
		return sqlTypeName;
	}

	@Override
	public @Nonnull Boolean getNullable() {
		return nullable;
	}

	@Override
	public int getTypeCode() {
		return sqlTypeCode == null ? Types.OTHER : sqlTypeCode;
	}

	@Override
	public int getColumnSize() {
		if ( length == null ) {
			return precision == null ? 0 : precision;
		}
		else {
			return length.intValue();
		}
	}

	@Override
	public int getDecimalDigits() {
		return scale == null ? 0 : scale;
	}

	public Size getColumnSize(Dialect dialect, MappingContext mappingContext) {
		if ( columnSize == null ) {
			columnSize = calculateColumnSize( dialect, mappingContext );
		}
		return columnSize;
	}

	public Size getColumnSizeForType(Dialect dialect, Type type) {
		if ( columnSize == null ) {
			columnSize = calculateColumnSize( dialect, null, type );
		}
		return columnSize;
	}

	Size calculateColumnSize(Dialect dialect, MappingContext mappingContext) {
		return calculateColumnSize( dialect, mappingContext, getValue().getType() );
	}

	Size calculateColumnSize(Dialect dialect, MappingContext mappingContext, Type type) {
		var lengthToUse = getLength();
		var precisionToUse = getPrecision();
		var scaleToUse = getScale();
		if ( type instanceof EntityType ) {
			type = getTypeForEntityValue( mappingContext, type, getTypeIndex() );
		}
		if ( type instanceof ComponentType componentType ) {
			type = getTypeForComponentValue( mappingContext, componentType, getTypeIndex() );
		}
		if ( type instanceof BasicType<?> basicType ) {
			if ( isTemporal( basicType.getExpressibleJavaType() ) ) {
				precisionToUse = getTemporalPrecision();
				lengthToUse = null;
				scaleToUse = null;
			}
			else if ( basicType.getJdbcType().isFloat() && precisionToUse != null ) {
				// if the user explicitly specifies the precision, we need to convert it:
				// convert from base 10 (as specified in @Column) to base 2 (as specified by SQL)
				// using the magic of high school math: log_2(10^n) = n*log_2(10) = n*ln(10)/ln(2)
				precisionToUse = (int) ceil( precisionToUse * LOG_BASE2OF10 );
			}
		}
		if ( type == null ) {
			throw new AssertionFailure( "no typing information available to determine column size" );
		}
		final var jdbcMapping = (JdbcMapping) type;
		final Size size = dialect.getSizeStrategy().resolveSize(
				jdbcMapping.getJdbcType(),
				jdbcMapping.getJdbcJavaType(),
				precisionToUse,
				scaleToUse,
				lengthToUse
		);
		size.setArrayLength( arrayLength );
		return size;
	}

	private Type getTypeForComponentValue(MappingContext mappingContext, ComponentType type, int typeIndex) {
		final var subtypes = type.getSubtypes();
		int typeStartIndex = 0;
		for ( var subtype : subtypes ) {
			final int columnSpan = subtype.getColumnSpan( mappingContext );
			if ( typeStartIndex + columnSpan > typeIndex ) {
				final int subtypeIndex = typeIndex - typeStartIndex;
				if ( subtype instanceof EntityType ) {
					return getTypeForEntityValue( mappingContext, subtype, subtypeIndex );
				}
				else if ( subtype instanceof ComponentType componentType ) {
					return getTypeForComponentValue( mappingContext, componentType, subtypeIndex );
				}
				else if ( subtypeIndex == 0 ) {
					return subtype;
				}
				else {
					break;
				}
			}
			typeStartIndex += columnSpan;
		}

		throw new MappingException(
				String.format(
						Locale.ROOT,
						"Unable to resolve Hibernate type for column '%s' of column container '%s'",
						getName(),
						getValue().getColumnContainer()
				)
		);
	}

	private Type getTypeForEntityValue(MappingContext mappingContext, Type type, int typeIndex) {
		int index = 0;
		if ( type instanceof EntityType entityType ) {
			return getTypeForEntityValue(
					mappingContext,
					entityType.getIdentifierOrUniqueKeyType( mappingContext ),
					typeIndex
			);
		}
		else if ( type instanceof ComponentType componentType ) {
			for ( var subtype : componentType.getSubtypes() ) {
				final var result =
						getTypeForEntityValue(
								mappingContext,
								subtype,
								typeIndex - index
						);
				if ( result != null ) {
					return result;
				}
				index += subtype.getColumnSpan( mappingContext );
			}
			return null;
		}
		else if ( typeIndex == 0 ) {
			return type;
		}
		else  {
			return null;
		}
	}

	public String getSqlType() {
		return sqlTypeName;
	}

	public void setSqlType(String typeName) {
		if ( sqlTypeName != null && !Objects.equals( sqlTypeName, typeName ) ) {
			throw new AssertionFailure( "conflicting type names" );
		}
		sqlTypeName = typeName;
	}

	public boolean isSqlTypeLob() {
		return sqlTypeLob != null && sqlTypeLob;
	}

	public boolean isSqlTypeLob(Metadata mapping) {
		final var database = mapping.getDatabase();
		final var ddlTypeRegistry = database.getTypeConfiguration().getDdlTypeRegistry();
		final var dialect = database.getDialect();
		if ( sqlTypeLob == null ) {
			try {
				final int typeCode = getSqlTypeCode( mapping );
				final var ddlType = ddlTypeRegistry.getDescriptor( typeCode );
				sqlTypeLob =
						ddlType == null
								? JdbcType.isLob( typeCode )
								: ddlType.isLob( getColumnSize( dialect, mapping ) );
			}
			catch ( MappingException cause ) {
				throw cause;
			}
			catch ( Exception cause ) {
				throw new MappingException(
						String.format(
								Locale.ROOT,
								"Unable to determine SQL type name for column '%s' of column container '%s'",
								getName(),
								getValue().getColumnContainer()
						),
						cause
				);
			}
		}
		return sqlTypeLob;
	}

	public void setUnique(boolean unique) {
		this.unique = unique;
	}

	public String getUniqueKeyName() {
		return uniqueKeyName;
	}

	public void setUniqueKeyName(String keyName) {
		uniqueKeyName = keyName;
	}

	public boolean isQuoted() {
		return getPhysicalName().isQuoted();
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + '(' + getName() + ')';
	}

	public void addCheckConstraint(CheckConstraint checkConstraint) {
		if ( !checkConstraints.contains( checkConstraint) ) {
			checkConstraints.add( checkConstraint );
		}
	}

	public java.util.List<CheckConstraint> getCheckConstraints() {
		return unmodifiableList( checkConstraints );
	}

	public boolean hasCheckConstraint() {
		return !checkConstraints.isEmpty();
	}

	@Override
	public String getTemplate(Dialect dialect, TypeConfiguration typeConfiguration) {
		return safeInterning(
				hasCustomRead()
					? Template.renderTransformerReadFragment( customRead, dialect, getQuotedName( dialect ) )
					: Template.TEMPLATE + '.' + getQuotedName( dialect )
		);
	}

	public boolean hasCustomRead() {
		return customRead != null;
	}

	@Override
	public boolean isFormula() {
		return false;
	}

	@Override
	public String getText(Dialect dialect) {
		return assignmentExpression != null ? assignmentExpression : getQuotedName( dialect );
	}

	@Override
	public String getText() {
		return assignmentExpression != null ? assignmentExpression : getName();
	}

	@Override
	public String getCustomReadExpression() {
		return customRead;
	}

	@Override
	public String getCustomWriteExpression() {
		return customWrite;
	}

	public Integer getPrecision() {
		return precision;
	}

	public void setPrecision(Integer precision) {
		this.precision = precision;
	}

	public Integer getScale() {
		return scale;
	}

	public void setScale(Integer scale) {
		this.scale = scale;
	}

	public Integer getTemporalPrecision() {
		return temporalPrecision;
	}

	public void setTemporalPrecision(Integer temporalPrecision) {
		this.temporalPrecision = temporalPrecision;
	}

	public String getComment() {
		return comment;
	}

	public void setComment(String comment) {
		this.comment = comment;
	}

	public String getCollation() {
		return collation;
	}

	public void setCollation(String collation) {
		this.collation = collation;
	}

	public String getDefaultValue() {
		return defaultValue;
	}

	public void setDefaultValue(String defaultValue) {
		this.defaultValue = defaultValue;
	}

	public String getGeneratedAs() {
		return generatedAs;
	}

	public void setGeneratedAs(String generatedAs) {
		this.generatedAs = generatedAs;
	}

	public String getAssignmentExpression() {
		return assignmentExpression;
	}

	public void setAssignmentExpression(String assignmentExpression) {
		this.assignmentExpression = assignmentExpression;
	}

	public String getCustomWrite() {
		return customWrite;
	}

	public void setCustomWrite(String customWrite) {
		this.customWrite = safeInterning( customWrite );
	}

	public String getCustomRead() {
		return customRead;
	}

	/// The factory for the transformation applied when this column is read or written.
	///
	/// @since 8.1
	@Override
	@Incubating(since = "8.1")
	public @Nullable ColumnValueTransformerFactory getValueTransformerFactory() {
		if ( valueTransformerFactory == null && ( hasCustomRead() || customWrite != null ) ) {
			return this::sqlTransformer;
		}
		return valueTransformerFactory;
	}

	private ColumnValueTransformer sqlTransformer(SessionFactoryImplementor factory) {
		// A dialect may have already qualified the read expression with the table placeholder.
		if ( hasCustomRead() && customRead.contains( Template.TEMPLATE ) ) {
			return new SqlColumnTransformer( customRead, customWrite );
		}
		final var dialect = factory.getJdbcServices().getDialect();
		return new SqlColumnTransformer(
				getQuotedName( dialect ),
				hasCustomRead() ? getTemplate( dialect, factory.getTypeConfiguration() ) : null,
				getCustomWrite()
		);
	}

	/// Supply a transformer shared by all session factories built from this mapping.
	///
	/// @see #setValueTransformerFactory
	/// @since 8.1
	@Incubating(since = "8.1")
	public void setValueTransformer(@Nullable ColumnValueTransformer transformer) {
		setValueTransformerFactory( transformer == null ? null : new SharedTransformerFactory( transformer ) );
	}

	/// Explicit factory state, excluding the implicit SQL-template factory.
	@Internal
	public ColumnValueTransformerFactory getDeclaredValueTransformerFactory() {
		return valueTransformerFactory;
	}

	@Internal
	public boolean hasDeclaredValueTransformation() {
		return declaredValueTransformation;
	}

	/// Retains an explicitly supplied transformer for declarative archive validation.
	@Internal
	public record SharedTransformerFactory(ColumnValueTransformer transformer) implements ColumnValueTransformerFactory {
		@Override
		public ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory) {
			return transformer;
		}
	}

	/// Delegates stored-key semantics to the canonical referenced identifier column.
	@Internal
	public record IdentifierTransformerFactory(Column target) implements ColumnValueTransformerFactory {
		public IdentifierTransformerFactory {
			Objects.requireNonNull( target );
		}

		@Override
		public ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory) {
			final var visited = Collections.newSetFromMap( new IdentityHashMap<Column, Boolean>() );
			var column = target;
			while ( column.getDeclaredValueTransformerFactory() instanceof IdentifierTransformerFactory identifier ) {
				if ( !visited.add( column ) ) {
					throw new MappingException( "Cyclic identifier transformation for column '" + target.getName() + "'" );
				}
				column = identifier.target();
			}
			final var transformer = column.getValueTransformer( factory );
			if ( transformer == null ) {
				throw new MappingException( "Referenced identifier transformation is missing for column '" + target.getName() + "'" );
			}
			return SqlColumnTransformer.forIdentifier( transformer );
		}
	}

	/// Supply a factory that resolves the transformer for each session factory.
	///
	/// @see #setValueTransformer
	/// @since 8.1
	@Incubating(since = "8.1")
	public void setValueTransformerFactory(@Nullable ColumnValueTransformerFactory valueTransformerFactory) {
		this.valueTransformerFactory = valueTransformerFactory;
		declaredValueTransformation = valueTransformerFactory != null;
	}

	/// The column of the same table holding an
	/// [index][ColumnValueTransformer.Equality] of the values of this column
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	public @Nullable Column getIndexColumn() {
		return indexColumn;
	}

	/// @since 8.1
	@Incubating(since = "8.1")
	public void setIndexColumn(Column indexColumn) {
		this.indexColumn = indexColumn;
	}

	public void setResolvedCustomRead(String customRead) {
		assert customRead == null || ! isEmpty( customRead.trim() );
		this.customRead = safeInterning( customRead );
	}

	public void setCustomRead(String customRead) {
		this.customRead = safeInterning( nullIfEmpty( customRead ) );
	}


	public String getOptions() {
		return options;
	}

	public void setOptions(String options) {
		this.options = options;
	}

	@Internal
	public void copy(Column source) {
		nullable = source.nullable;
		length = source.length;
		precision = source.precision;
		scale = source.scale;
		temporalPrecision = source.temporalPrecision;
		arrayLength = source.arrayLength;
		comment = source.comment;
		collation = source.collation;
		defaultValue = source.defaultValue;
		generatedAs = source.generatedAs;
		assignmentExpression = source.assignmentExpression;
		customRead = source.customRead;
		customWrite = source.customWrite;
		valueTransformerFactory = source.valueTransformerFactory;
		declaredValueTransformation = source.declaredValueTransformation;
		options = source.options;

		if ( source.getSqlType() != null ) {
			setSqlType( source.getSqlType() );
		}
		if ( source.getSqlTypeCode() != null ) {
			setSqlTypeCode( source.getSqlTypeCode() );
		}
		for ( var checkConstraint : source.getCheckConstraints() ) {
			addCheckConstraint( checkConstraint );
		}
	}

	/**
	 * Shallow copy, the value is not copied
	 */
	@Override
	public Column clone() {
		final Column copy = new Column( getPhysicalName() );
		copy.length = length;
		copy.precision = precision;
		copy.scale = scale;
		copy.arrayLength = arrayLength;
		copy.value = value;
		copy.typeIndex = typeIndex;
		copy.nullable = nullable;
		copy.unique = unique;
		copy.uniqueKeyName = uniqueKeyName;
		copy.sqlTypeName = sqlTypeName;
		copy.sqlTypeCode = sqlTypeCode;
		copy.uniqueInteger = uniqueInteger; //usually useless
		copy.checkConstraints = checkConstraints;
		copy.comment = comment;
		copy.defaultValue = defaultValue;
		copy.generatedAs = generatedAs;
		copy.assignmentExpression = assignmentExpression;
		copy.customRead = customRead;
		copy.customWrite = customWrite;
		copy.valueTransformerFactory = valueTransformerFactory;
		copy.declaredValueTransformation = declaredValueTransformation;
//		copy.specializedTypeDeclaration = specializedTypeDeclaration;
		copy.columnSize = columnSize;
		copy.options = options;
		return copy;
	}
}
