package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.lang.reflect.ParameterizedType;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import org.hibernate.MappingException;
import org.hibernate.SharedSessionContract;
import org.hibernate.dialect.aggregate.internal.AggregateColumnDescriptorAdapter;
import org.hibernate.dialect.aggregate.spi.AggregateCustomWriteRequest;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.Any;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantValue;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.EmbeddableDiscriminatorMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityDiscriminatorMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectableMappings;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.metamodel.spi.EmbeddableRepresentationStrategy;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.ParameterizedSqlExpression;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.embeddable.internal.EmbeddableResultImpl;
import org.hibernate.type.AnyType;
import org.hibernate.type.BasicType;
import org.hibernate.type.CollectionType;
import org.hibernate.type.CompositeType;
import org.hibernate.type.EntityType;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;
import org.hibernate.type.descriptor.java.ArrayJavaType;
import org.hibernate.type.descriptor.java.BasicPluralJavaType;
import org.hibernate.type.descriptor.java.ImmutableMutabilityPlan;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.StructuredJdbcType;
import org.hibernate.type.spi.CompositeTypeImplementor;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static java.lang.System.arraycopy;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.buildBasicAttributeMapping;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.buildEmbeddedAttributeMapping;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.buildPluralAttributeMapping;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.buildSingularAssociationAttributeMapping;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getTableIdentifierExpression;
import static org.hibernate.type.SqlTypes.ARRAY;
import static org.hibernate.type.SqlTypes.JSON;
import static org.hibernate.type.SqlTypes.JSON_ARRAY;
import static org.hibernate.type.SqlTypes.SQLXML;
import static org.hibernate.type.SqlTypes.STRUCT;
import static org.hibernate.type.SqlTypes.STRUCT_ARRAY;
import static org.hibernate.type.SqlTypes.STRUCT_TABLE;
import static org.hibernate.type.SqlTypes.XML_ARRAY;

/**
 * Describes a "normal" embeddable.
 *
 * @apiNote At the moment, this class is also used to describe some non-"normal" things:
 *          mainly composite foreign keys.
 */
public class EmbeddableMappingTypeImpl extends AbstractEmbeddableMapping implements SelectableMappings {
	public static EmbeddableMappingTypeImpl from(
			Component bootDescriptor,
			CompositeType compositeType,
			boolean[] insertability,
			boolean[] updateability,
			Function<EmbeddableMappingType, EmbeddableValuedModelPart> embeddedPartBuilder,
			MappingModelCreationProcess creationProcess) {
		return from(
				bootDescriptor,
				compositeType,
				null,
				null,
				null,
				null,
				0,
				insertability,
				updateability,
				embeddedPartBuilder,
				creationProcess
		);
	}

	public static EmbeddableMappingTypeImpl from(
			Component bootDescriptor,
			CompositeType compositeType,
			@Nullable String rootTableExpression,
			@Nullable String[] rootTableKeyColumnNames,
			@Nullable Property componentProperty,
			@Nullable DependantValue dependantValue,
			int dependantColumnIndex,
			boolean[] insertability,
			boolean[] updateability,
			Function<EmbeddableMappingType,EmbeddableValuedModelPart> embeddedPartBuilder,
			MappingModelCreationProcess creationProcess) {
		final RuntimeModelCreationContext creationContext = creationProcess.getCreationContext();

		final EmbeddableMappingTypeImpl mappingType = new EmbeddableMappingTypeImpl(
				bootDescriptor,
				componentProperty,
				embeddedPartBuilder,
				creationContext
		);

		if ( compositeType instanceof CompositeTypeImplementor compositeTypeImplementor ) {
			compositeTypeImplementor.injectMappingModelPart( mappingType.getEmbeddedValueMapping(), creationProcess );
		}

		creationProcess.registerInitializationCallback(
				"EmbeddableMappingType(" + castNonNull( mappingType.getNavigableRole() ).getFullPath() + ")#finishInitialization",
				() ->
						mappingType.finishInitialization(
								bootDescriptor,
								compositeType,
								rootTableExpression,
								rootTableKeyColumnNames,
								dependantValue,
								dependantColumnIndex,
								insertability,
								updateability,
								creationProcess
						)
		);

		return mappingType;
	}

	private final JavaType<?> embeddableJtd;
	private final EmbeddableRepresentationStrategy representationStrategy;

	private final EmbeddableValuedModelPart valueMapping;
	@Nullable private final EmbeddableDiscriminatorMapping discriminatorMapping;
	@Nullable private final Map<String, ConcreteEmbeddableTypeImpl> concreteEmbeddableBySubclass;
	@Nullable private final Map<Object, ConcreteEmbeddableTypeImpl> concreteEmbeddableByDiscriminator;

	@Nullable private final SelectableMapping aggregateMapping;
	private final @Nullable String aggregateWriteTemplate;
	private final boolean aggregateMappingRequiresColumnWriter;
	private final boolean preferSelectAggregateMapping;
	private final boolean preferBindAggregateMapping;

	private EmbeddableMappingTypeImpl(
			Component bootDescriptor,
			@Nullable Property componentProperty,
			Function<EmbeddableMappingType, EmbeddableValuedModelPart> embeddedPartBuilder,
			RuntimeModelCreationContext creationContext) {
		super( 5 );
		this.representationStrategy = creationContext
				.getRepresentationStrategySelector()
				.resolveStrategy( bootDescriptor, () -> this, creationContext );

		this.embeddableJtd = representationStrategy.getMappedJavaType();
		this.valueMapping = embeddedPartBuilder.apply( this );
		this.discriminatorMapping = generateDiscriminatorMapping( bootDescriptor, creationContext );
		if ( bootDescriptor.isPolymorphic() ) {
			this.concreteEmbeddableByDiscriminator = new HashMap<>();
			this.concreteEmbeddableBySubclass = new HashMap<>();

			int subclassId = 0;
			// Sort the entries by embeddable class name to have a somewhat stable subclass id
			final Set<Map.Entry<Object, String>> entries = new TreeSet<>( Map.Entry.comparingByValue() );
			entries.addAll( bootDescriptor.getDiscriminatorValues().entrySet() );
			for ( final var discriminatorEntry : entries ) {
				final var concreteEmbeddableType = new ConcreteEmbeddableTypeImpl(
						representationStrategy.getInstantiatorForDiscriminator( discriminatorEntry.getKey() ),
						discriminatorEntry.getKey(),
						subclassId++
				);
				concreteEmbeddableByDiscriminator.put( discriminatorEntry.getKey(), concreteEmbeddableType );
				concreteEmbeddableBySubclass.put( discriminatorEntry.getValue(), concreteEmbeddableType );
			}
			registerSubclassAliases( bootDescriptor );
		}
		else {
			this.concreteEmbeddableByDiscriminator = null;
			this.concreteEmbeddableBySubclass = null;
		}

		final var aggregateColumn = bootDescriptor.getAggregateColumn();
		if ( aggregateColumn != null ) {
			final var aggregateValue = aggregateColumn.getValue();
			final boolean insertable = aggregateValue.isColumnInsertable( 0 )
					&& ( componentProperty == null || componentProperty.isInsertable() );
			final boolean updatable = aggregateValue.isColumnUpdateable( 0 )
					&& ( componentProperty == null || componentProperty.isUpdatable() );
			this.aggregateMapping = SelectableMappingImpl.from(
					aggregateColumn.getValue().getColumnContainer().requireTable()
							.getQualifiedName( creationContext.getSqlStringGenerationContext() ),
					aggregateColumn,
					null,
					bootDescriptor.getParentAggregateColumn() != null
							? bootDescriptor.getParentAggregateColumn().getSelectablePath()
							: null,
					resolveJdbcMapping( bootDescriptor, creationContext ),
					insertable,
					updatable,
					false,
					false,
					creationContext
			);
			final int defaultSqlTypeCode =
					aggregateMapping.getJdbcMapping().getJdbcType().getDefaultSqlTypeCode();
			final var aggregateSupport = creationContext.getDialect().getAggregateSupport();
			final var descriptor = AggregateColumnDescriptorAdapter.aggregate(
					aggregateColumn,
					creationContext.getMetadata().getDatabase().getDefaultNamespace(),
					creationContext.getMetadata()
			);
			this.aggregateWriteTemplate = aggregateSupport.aggregateCustomWriteExpression(
					new AggregateCustomWriteRequest(
							descriptor,
							descriptor.components(),
							creationContext.getTypeConfiguration()
					)
			);
			final int sqlTypeCode =
					defaultSqlTypeCode == ARRAY
							? aggregateColumn.getTypeCode()
							: defaultSqlTypeCode;
			this.aggregateMappingRequiresColumnWriter = aggregateSupport
					.requiresAggregateCustomWriteExpressionRenderer( sqlTypeCode );
			this.preferSelectAggregateMapping = aggregateSupport.preferSelectAggregateMapping( sqlTypeCode );
			this.preferBindAggregateMapping = aggregateSupport.preferBindAggregateMapping( sqlTypeCode );
		}
		else {
			this.aggregateMapping = null;
			this.aggregateWriteTemplate = null;
			this.aggregateMappingRequiresColumnWriter = false;
			this.preferSelectAggregateMapping = false;
			this.preferBindAggregateMapping = false;
		}
	}

	private JdbcMapping resolveJdbcMapping(Component bootDescriptor, RuntimeModelCreationContext creationContext) {
		// The following is a bit "hacky" because ideally, this should happen in InferredBasicValueResolver#from,
		// but since we don't have access to the EmbeddableMappingType there yet, we do it here.
		// A possible alternative design would be to change AggregateJdbcType#resolveAggregateDescriptor
		// to accept a CompositeType instead of EmbeddableMappingType, and I even tried that,
		// but it doesn't work out unfortunately, because the type would have to be created too early,
		// when the values of the component properties aren't fully initialized yet.
		// Both designs would do this as part of the "finishInitialization" phase,
		// so there is IMO no real win to do it differently
		final var typeConfiguration = creationContext.getTypeConfiguration();
		final var basicTypeRegistry = typeConfiguration.getBasicTypeRegistry();
		final var aggregateColumn = bootDescriptor.getAggregateColumn();
		final var basicValue = (BasicValue) aggregateColumn.getValue();
		final var resolution = basicValue.getResolution();
		final int aggregateColumnSqlTypeCode = aggregateColumn.getTypeCode();
		final int aggregateSqlTypeCode;
		boolean isArray = false;
		String structTypeName = null;
		switch ( aggregateColumnSqlTypeCode ) {
			case STRUCT:
				aggregateSqlTypeCode = STRUCT;
				structTypeName = structTypeName( bootDescriptor, resolution );
				break;
			case ARRAY:
			case STRUCT_ARRAY:
			case STRUCT_TABLE:
				isArray = true;
				aggregateSqlTypeCode = STRUCT;
				structTypeName = structTypeName( bootDescriptor, resolution );
				break;
			case JSON_ARRAY:
				isArray = true;
				aggregateSqlTypeCode = JSON;
				break;
			case XML_ARRAY:
				isArray = true;
				aggregateSqlTypeCode = SQLXML;
				break;
			default:
				aggregateSqlTypeCode = aggregateColumnSqlTypeCode;
				break;
		}
		final var jdbcTypeRegistry = typeConfiguration.getJdbcTypeRegistry();
		final var aggregateJdbcType = jdbcTypeRegistry.resolveAggregateDescriptor(
				aggregateSqlTypeCode,
				structTypeName,
				this,
				creationContext
		);
		final var basicType = basicTypeRegistry.resolve( getMappedJavaType(), aggregateJdbcType );
		// Register the resolved type under its struct name and java class name
		final var structName = bootDescriptor.getStructName();
		if ( structName != null ) {
			basicTypeRegistry.register( basicType, structName.render() );
			basicTypeRegistry.register( basicType, getMappedJavaType().getJavaTypeClass().getName() );
		}
		final BasicType<?> resolvedJdbcMapping;
		if ( isArray ) {
			final var arrayConstructor = jdbcTypeRegistry.getConstructor( aggregateColumnSqlTypeCode );
			if ( arrayConstructor == null ) {
				throw new IllegalArgumentException( "No JdbcTypeConstructor registered for SqlTypes." + JdbcTypeNameMapper.getTypeName( aggregateColumnSqlTypeCode ) );
			}
			final var arrayJavaType = resolveAggregateArrayJavaType( basicValue, resolution, creationContext );
			if ( !( arrayJavaType instanceof BasicPluralJavaType<?> pluralJavaType ) ) {
				throw new MappingException(
						"Unable to determine aggregate array JavaType for " + aggregateColumn.getName()
								+ "; resolved JavaType was " + arrayJavaType
				);
			}
			//noinspection rawtypes,unchecked
			final BasicType<?> arrayType = ( (BasicPluralJavaType) pluralJavaType ).resolveType(
					typeConfiguration,
					creationContext.getDialect(),
					basicType,
					aggregateColumn,
					typeConfiguration.getCurrentBaseSqlTypeIndicators()
			);
			basicTypeRegistry.register( arrayType );
			resolvedJdbcMapping = arrayType;
		}
		else {
			resolvedJdbcMapping = basicType;
		}
		resolution.updateResolution( resolvedJdbcMapping );
		return resolvedJdbcMapping;
	}

	private static JavaType<?> resolveAggregateArrayJavaType(
			BasicValue basicValue,
			BasicValue.Resolution<?> resolution,
			RuntimeModelCreationContext creationContext) {
		final var typeConfiguration = creationContext.getTypeConfiguration();
		final var domainJavaType = resolution.getDomainJavaType();
		if ( domainJavaType instanceof BasicPluralJavaType<?> ) {
			return domainJavaType;
		}
		final var impliedJavaType = basicValue.impliedJavaType(
				typeConfiguration,
				creationContext.getClassLoaderService()
		);
		if ( impliedJavaType instanceof Class<?> javaClass && javaClass.isArray() ) {
			final var elementJavaType = typeConfiguration.getJavaTypeRegistry().getDescriptor( javaClass.getComponentType() );
			final var arrayJavaType = new ArrayJavaType<>( elementJavaType );
			typeConfiguration.getJavaTypeRegistry().addDescriptor( arrayJavaType );
			return arrayJavaType;
		}
		if ( impliedJavaType instanceof ParameterizedType parameterizedType
				&& parameterizedType.getRawType() instanceof Class<?> rawType
				&& Collection.class.isAssignableFrom( rawType ) ) {
			final var rawJavaType = typeConfiguration.getJavaTypeRegistry().findDescriptor( rawType );
			if ( rawJavaType != null ) {
				return rawJavaType.createJavaType( parameterizedType, typeConfiguration );
			}
		}
		return impliedJavaType == null ? domainJavaType : typeConfiguration.getJavaTypeRegistry().getDescriptor( impliedJavaType );
	}

	private static String structTypeName(Component bootDescriptor, BasicValue.Resolution<?> resolution) {
		final var structName = bootDescriptor.getStructName();
		if ( structName != null ) {
			return structName.render();
		}
		else {
			final var jdbcType = resolution.getJdbcType();
			if ( jdbcType instanceof StructuredJdbcType structuredJdbcType ) {
				return structuredJdbcType.getStructTypeName();
			}
			else if ( jdbcType instanceof ArrayJdbcType arrayJdbcType
					&& arrayJdbcType.getElementJdbcType() instanceof StructuredJdbcType structuredJdbcType ) {
				return structuredJdbcType.getStructTypeName();
			}
			else {
				return null;
			}
		}
	}

	public EmbeddableMappingTypeImpl(
			EmbeddedAttributeMapping valueMapping,
			TableGroupProducer declaringTableGroupProducer,
			SelectableMappings selectableMappings,
			EmbeddableMappingType inverseMappingType,
			MappingModelCreationProcess creationProcess) {
		super( 5 );

		this.embeddableJtd = inverseMappingType.getJavaType();
		this.representationStrategy = inverseMappingType.getRepresentationStrategy();
		this.valueMapping = valueMapping;
		this.discriminatorMapping = null;
		this.concreteEmbeddableBySubclass = null;
		this.concreteEmbeddableByDiscriminator = null;
		this.aggregateMapping = null;
		this.aggregateWriteTemplate = null;
		this.aggregateMappingRequiresColumnWriter = false;
		this.preferSelectAggregateMapping = false;
		this.preferBindAggregateMapping = false;
		this.selectableMappings = selectableMappings;
		creationProcess.registerInitializationCallback(
				"EmbeddableMappingType("
						+ castNonNull( inverseMappingType.getNavigableRole() ).getFullPath()
						+ ".{inverse})#finishInitialization",
				() -> inverseInitializeCallback(
						declaringTableGroupProducer,
						selectableMappings,
						inverseMappingType,
						creationProcess,
						this
				)
		);
	}

	@Nonnull
	public EmbeddableMappingType createInverseMappingType(
			@Nonnull EmbeddedAttributeMapping valueMapping,
			@Nonnull TableGroupProducer declaringTableGroupProducer,
			@Nonnull SelectableMappings selectableMappings,
			@Nonnull MappingModelCreationProcess creationProcess) {
		return new EmbeddableMappingTypeImpl(
				valueMapping,
				declaringTableGroupProducer,
				selectableMappings,
				this,
				creationProcess
		);
	}

	private boolean finishInitialization(
			Component bootDescriptor,
			CompositeType compositeType,
			@Nullable String rootTableExpression,
			@Nullable String[] rootTableKeyColumnNames,
			@Nullable DependantValue dependantValue,
			int dependantColumnIndex,
			boolean[] insertability,
			boolean[] updateability,
			MappingModelCreationProcess creationProcess) {
		bootDescriptor.requireShapeComplete();
// for some reason I cannot get this to work, though only a single test fails - `CompositeElementTest`
//		return finishInitialization(
//				getNavigableRole(),
//				bootDescriptor,
//				compositeType,
//				rootTableExpression,
//				rootTableKeyColumnNames,
//				this,
//				representationStrategy,
//				(name, type) -> {},
//				(column, jdbcEnvironment) -> getTableIdentifierExpression(
//						column.getValue().getColumnContainer().requireTable(),
//						jdbcEnvironment
//				),
//				this::addAttribute,
//				() -> {
//					// We need the attribute mapping types to finish initialization first before we can build the column mappings
//					creationProcess.registerInitializationCallback(
//							"EmbeddableMappingType(" + getEmbeddedValueMapping().getNavigableRole().getFullPath() + ")#initColumnMappings",
//							this::initColumnMappings
//					);
//				},
//				creationProcess
//		);
// todo (6.0) - get this ^^ to work, or drop the comment

		final var creationContext = creationProcess.getCreationContext();
		final var typeConfiguration = creationContext.getTypeConfiguration();
		final var dialect =
				creationContext.getJdbcServices()
						.getJdbcEnvironment().getDialect();

		final String baseTableExpression = valueMapping.getContainingTableExpression();
		final var subtypes = compositeType.getSubtypes();

		int attributeIndex = 0;
		int columnPosition = 0;

		final var attributeMappings = new ImmutableAttributeMappingList.Builder( bootDescriptor.getPropertySpan() );

		for ( final var bootPropertyDescriptor : bootDescriptor.getProperties() ) {
			final AttributeMapping attributeMapping;
			final var subtype = subtypes[attributeIndex];
			final var value = bootPropertyDescriptor.getValue();
			if ( subtype instanceof BasicType ) {
				final var basicValue = (BasicValue) value;
				final var selectable =
						dependantValue != null
								? dependantValue.getColumns().get( dependantColumnIndex + columnPosition )
								: basicValue.getColumn();
				final String containingTableExpression;
				final String columnExpression;
				if ( rootTableKeyColumnNames == null ) {
					columnExpression =
							selectable.isFormula()
									? selectable.getTemplate( dialect, typeConfiguration )
									: selectable.getText( dialect );
					if ( selectable instanceof Column column ) {
						containingTableExpression =
								getTableIdentifierExpression( column.getValue().getColumnContainer().requireTable(), creationProcess );
					}
					else {
						containingTableExpression = baseTableExpression;
					}
				}
				else {
					containingTableExpression = rootTableExpression;
					columnExpression = rootTableKeyColumnNames[columnPosition];
				}
				final var role =
						castNonNull( valueMapping.getNavigableRole() )
								.append( bootPropertyDescriptor.getName() );
				final SelectablePath selectablePath;
				final Long length;
				final Integer arrayLength;
				final Integer precision;
				final Integer scale;
				final Integer temporalPrecision;
				final boolean isLob;
				final boolean nullable;
				if ( selectable instanceof Column column ) {
					final var size = column.getColumnSize( creationContext.getDialect(), creationContext.getMetadata() );
					length = size.getLength();
					arrayLength = size.getArrayLength();
					precision = size.getPrecision();
					scale = size.getScale();
					temporalPrecision = column.getTemporalPrecision();
					isLob = column.isSqlTypeLob( creationContext.getMetadata() );
					nullable = bootPropertyDescriptor.isOptional() && column.isNullable() ;
					selectablePath = basicValue.createSelectablePath( column.getQuotedName( dialect ) );
					MappingModelCreationHelper.resolveAggregateColumnBasicType( creationProcess, role, column );
				}
				else {
					length = null;
					arrayLength = null;
					precision = null;
					scale = null;
					temporalPrecision = null;
					isLob = false;
					nullable = bootPropertyDescriptor.isOptional();
					selectablePath = new SelectablePath( determineEmbeddablePrefix() + bootPropertyDescriptor.getName() );
				}
				attributeMapping = buildBasicAttributeMapping(
						bootPropertyDescriptor.getName(),
						role,
						attributeIndex,
						attributeIndex,
						bootPropertyDescriptor,
						this,
						basicValue.getResolution().getLegacyResolvedBasicType(),
						castNonNull( containingTableExpression ),
						columnExpression,
						selectablePath,
						selectable.isFormula(),
						length,
						arrayLength,
						precision,
						scale,
						temporalPrecision,
						isLob,
						nullable,
						insertability[columnPosition],
						updateability[columnPosition],
						representationStrategy.resolvePropertyAccess( bootPropertyDescriptor ),
						creationContext.getSessionFactoryAccess().getSessionFactory()
				);

				columnPosition++;
			}
			else if ( subtype instanceof AnyType anyType ) {
				final var bootValueMapping = (Any) value;
				final var propertyAccess =
						representationStrategy.resolvePropertyAccess( bootPropertyDescriptor );
				final var attributeMetadataAccess = new SimpleAttributeMetadata(
						propertyAccess,
						getMutabilityPlan( updateability[columnPosition] ),
						bootValueMapping.isNullable(),
						insertability[columnPosition],
						updateability[columnPosition],
						bootPropertyDescriptor.isOptimisticLocked(),
						true,
						compositeType.getCascadeStyle( attributeIndex )
				);

				attributeMapping = new DiscriminatedAssociationAttributeMapping(
						castNonNull( valueMapping.getNavigableRole() )
								.append( bootPropertyDescriptor.getName() ),
						typeConfiguration.getJavaTypeRegistry()
								.resolveDescriptor( Object.class ),
						this,
						attributeIndex,
						attributeIndex,
						attributeMetadataAccess,
						bootPropertyDescriptor.isLazy() ? FetchTiming.DELAYED : FetchTiming.IMMEDIATE,
						propertyAccess,
						bootPropertyDescriptor,
						anyType,
						bootValueMapping,
						creationProcess
				);
			}
			else if ( subtype instanceof CompositeType subCompositeType ) {
				final int columnSpan = subCompositeType.getColumnSpan( creationContext.getMetadata() );
				final String subTableExpression;
				final String[] subRootTableKeyColumnNames;
				if ( rootTableKeyColumnNames == null ) {
					subTableExpression = baseTableExpression;
					subRootTableKeyColumnNames = null;
				}
				else {
					subTableExpression = rootTableExpression;
					subRootTableKeyColumnNames = new String[columnSpan];
					arraycopy( rootTableKeyColumnNames, columnPosition, subRootTableKeyColumnNames, 0, columnSpan );
				}

				attributeMapping = buildEmbeddedAttributeMapping(
						bootPropertyDescriptor.getName(),
						attributeIndex,
						attributeIndex,
						bootPropertyDescriptor,
						dependantValue,
						dependantColumnIndex + columnPosition,
						this,
						subCompositeType,
						castNonNull( subTableExpression ),
						subRootTableKeyColumnNames,
						representationStrategy.resolvePropertyAccess( bootPropertyDescriptor ),
						compositeType.getCascadeStyle( attributeIndex ),
						creationProcess
				);

				columnPosition += columnSpan;
			}
			else if ( subtype instanceof CollectionType ) {
				attributeMapping = buildPluralAttributeMapping(
						bootPropertyDescriptor.getName(),
						attributeIndex,
						attributeIndex,
						bootPropertyDescriptor,
						this,
						representationStrategy.resolvePropertyAccess( bootPropertyDescriptor ),
						compositeType.getCascadeStyle( attributeIndex),
						compositeType.getFetchStyle( attributeIndex ),
						creationProcess
				);
			}
			else if ( subtype instanceof EntityType subentityType ) {
				attributeMapping = buildSingularAssociationAttributeMapping(
						bootPropertyDescriptor.getName(),
						castNonNull( valueMapping.getNavigableRole() ).append( bootPropertyDescriptor.getName() ),
						attributeIndex,
						attributeIndex,
						bootPropertyDescriptor,
						this,
						creationProcess.getEntityPersister( bootDescriptor.getOwner().getEntityName() ),
						subentityType,
						representationStrategy.resolvePropertyAccess( bootPropertyDescriptor ),
						compositeType.getCascadeStyle( attributeIndex ),
						creationProcess
				);
				columnPosition += bootPropertyDescriptor.getColumnSpan();
			}
			else {
				throw new MappingException(
						String.format(
								Locale.ROOT,
								"Unable to determine attribute nature : %s#%s",
								bootDescriptor.getOwner().getEntityName(),
								bootPropertyDescriptor.getName()
						)
				);
			}

			if ( isPolymorphic() ) {
				final String declaringClass = bootDescriptor.getPropertyDeclaringClass( bootPropertyDescriptor );
				for ( var entry : castNonNull( concreteEmbeddableBySubclass ).entrySet() ) {
					if ( isDefinedInClassOrSuperclass( bootDescriptor, declaringClass, entry.getKey() ) ) {
						entry.getValue().declaredAttributes.set( attributeMapping.getStateArrayPosition() );
					}
				}
			}

			addAttribute( attributeMappings, attributeMapping );

			attributeIndex++;
		}

		this.attributeMappings = attributeMappings.build();

		// We need the attribute mapping types to finish initialization first before we can build the column mappings
		creationProcess.registerInitializationCallback(
				"EmbeddableMappingType(" + castNonNull( valueMapping.getNavigableRole() ).getFullPath() + ")#initColumnMappings",
				this::initColumnMappings
		);

		return true;
	}

	private boolean isDefinedInClassOrSuperclass(Component bootDescriptor, String declaringClass, String subclass) {
		while ( subclass != null ) {
			if ( declaringClass.equals( subclass ) ) {
				return true;
			}
			subclass = bootDescriptor.getSuperclass( subclass );
		}
		return false;
	}

	private void registerSubclassAliases(Component bootDescriptor) {
		final Map<String, String> subclassToSuperclass = bootDescriptor.getSubclassToSuperclass();
		if ( subclassToSuperclass == null ) {
			return;
		}
		for ( String subclass : subclassToSuperclass.keySet() ) {
			if ( concreteEmbeddableBySubclass.containsKey( subclass ) ) {
				continue;
			}
			final ConcreteEmbeddableTypeImpl concreteEmbeddableType = resolveConcreteSuperclass(
					subclass,
					subclassToSuperclass
			);
			if ( concreteEmbeddableType != null ) {
				concreteEmbeddableBySubclass.put( subclass, concreteEmbeddableType );
			}
		}
	}

	private ConcreteEmbeddableTypeImpl resolveConcreteSuperclass(
			String subclass,
			Map<String, String> subclassToSuperclass) {
		String superclass = subclassToSuperclass.get( subclass );
		while ( superclass != null ) {
			final ConcreteEmbeddableTypeImpl concreteEmbeddableType = concreteEmbeddableBySubclass.get( superclass );
			if ( concreteEmbeddableType != null ) {
				return concreteEmbeddableType;
			}
			superclass = subclassToSuperclass.get( superclass );
		}
		return null;
	}

	private static MutabilityPlan<?> getMutabilityPlan(boolean updatable) {
		if ( updatable ) {
			return new MutabilityPlan<>() {
				@Override
				public boolean isMutable() {
					return true;
				}

				@Nullable
	@Override
				public Object deepCopy(@Nullable Object value) {
					return value;
				}

				@Nonnull
	@Override
				public Serializable disassemble(@Nullable Object value, SharedSessionContract session) {
					throw new UnsupportedOperationException();
				}

				@Nonnull
	@Override
				public Object assemble(@Nullable Serializable cached, SharedSessionContract session) {
					throw new UnsupportedOperationException();
				}
			};
		}
		else {
			return ImmutableMutabilityPlan.instance();
		}
	}

	@Nullable
	private EmbeddableDiscriminatorMapping generateDiscriminatorMapping(
			Component bootDescriptor,
			RuntimeModelCreationContext creationContext) {
		final var discriminator = bootDescriptor.getDiscriminator();
		if ( discriminator == null ) {
			return null;
		}

		final var selectable = discriminator.getSelectables().get( 0 );
		final String discriminatorColumnExpression;
		final String name;
		final Long length;
		final Integer arrayLength;
		final Integer precision;
		final Integer scale;
		final boolean isFormula = discriminator.hasFormula();
		if ( isFormula ) {
			final var formula = (Formula) selectable;
			discriminatorColumnExpression = name = formula.getTemplate(
					creationContext.getDialect(),
					creationContext.getTypeConfiguration()
			);
			length = null;
			arrayLength = null;
			precision = null;
			scale = null;
		}
		else {
			final var column = discriminator.getColumns().get( 0 );
			assert column != null : "Embeddable discriminators require a column";
			final var size = column.getColumnSize( creationContext.getDialect(), creationContext.getMetadata() );
			discriminatorColumnExpression = column.getText( creationContext.getDialect() );
			name = column.getName();
			length = size.getLength();
			arrayLength = size.getArrayLength();
			precision = size.getPrecision();
			scale = size.getScale();
		}

		return new ExplicitColumnDiscriminatorMappingImpl(
				this,
				name,
				bootDescriptor.getColumnContainer().requireTable()
						.getQualifiedName( creationContext.getSqlStringGenerationContext() ),
				discriminatorColumnExpression,
				isFormula,
				!isFormula,
				!isFormula,
				selectable.getValueTransformer( creationContext.getSessionFactoryAccess().getSessionFactory() ),
				length,
				arrayLength,
				precision,
				scale,
				bootDescriptor.getDiscriminatorType()
		);
	}

	@Nonnull
	public EmbeddableValuedModelPart getEmbeddedValueMapping() {
		return valueMapping;
	}

	@Nullable
	@Override
	public EmbeddableDiscriminatorMapping getDiscriminatorMapping() {
		return discriminatorMapping;
	}

	@Nonnull
	@Override
	public JavaType<?> getMappedJavaType() {
		return embeddableJtd;
	}

	@Nonnull
	public EmbeddableRepresentationStrategy getRepresentationStrategy() {
		return representationStrategy;
	}

	@Nullable
	@Override
	public String getPartName() {
		return getEmbeddedValueMapping().getPartName();
	}

	@Nullable
	@Override
	public NavigableRole getNavigableRole() {
		return valueMapping.getNavigableRole();
	}

	@Nonnull
	@Override
	public <T> DomainResult<T> createDomainResult(
			@Nonnull NavigablePath navigablePath,
			@Nonnull TableGroup tableGroup,
			@Nullable String resultVariable,
			@Nonnull DomainResultCreationState creationState) {
		return new EmbeddableResultImpl<>(
				navigablePath,
				valueMapping,
				resultVariable,
				creationState
		);
	}

	private static final class ConcreteEmbeddableTypeImpl implements ConcreteEmbeddableType {
		private final EmbeddableInstantiator instantiator;
		private final Object discriminatorValue;
		private final int subclassId;
		private final BitSet declaredAttributes;

		public ConcreteEmbeddableTypeImpl(EmbeddableInstantiator instantiator, Object discriminatorValue, int subclassId) {
			this.instantiator = instantiator;
			this.discriminatorValue = discriminatorValue;
			this.subclassId = subclassId;
			this.declaredAttributes = new BitSet();
		}

		@Nonnull
		@Override
		public EmbeddableInstantiator getInstantiator() {
			return instantiator;
		}

		@Nullable
		@Override
		public Object getDiscriminatorValue() {
			return discriminatorValue;
		}

		@Override
		public int getSubclassId() {
			return subclassId;
		}

		@Override
		public boolean declaresAttribute(@Nonnull AttributeMapping attributeMapping) {
			return declaredAttributes.get( attributeMapping.getStateArrayPosition() );
		}

		@Override
		public boolean declaresAttribute(int attributeIndex) {
			return declaredAttributes.get( attributeIndex );
		}
	}

	@Nullable
	@Override
	public ConcreteEmbeddableType findSubtypeByDiscriminator(@Nonnull Object discriminatorValue) {
		return concreteEmbeddableByDiscriminator == null ? this : concreteEmbeddableByDiscriminator.get( discriminatorValue );
	}

	@Nullable
	@Override
	public ConcreteEmbeddableType findSubtypeBySubclass(@Nonnull String subclassName) {
		return concreteEmbeddableBySubclass == null ? this : concreteEmbeddableBySubclass.get( subclassName );
	}

	private ConcreteEmbeddableType findSubtypeByClass(Class<?> subclass) {
		if ( concreteEmbeddableBySubclass == null ) {
			return this;
		}
		for ( Class<?> candidate = subclass; candidate != null; candidate = candidate.getSuperclass() ) {
			final ConcreteEmbeddableTypeImpl concreteEmbeddableType =
					concreteEmbeddableBySubclass.get( candidate.getName() );
			if ( concreteEmbeddableType != null ) {
				return concreteEmbeddableType;
			}
		}
		return null;
	}

	@Override
	public Collection<ConcreteEmbeddableType> getConcreteEmbeddableTypes() {
		//noinspection unchecked
		return concreteEmbeddableBySubclass == null
				? Collections.singleton( this )
				: (Collection<ConcreteEmbeddableType>) (Collection<?>) concreteEmbeddableBySubclass.values();
	}

	@Override
	protected Object[] getAttributeValues(Object compositeInstance) {
		if ( !isPolymorphic() ) {
			return super.getAttributeValues( compositeInstance );
		}
		else {
			final int numberOfAttributes = getNumberOfAttributeMappings();
			final var results = new Object[numberOfAttributes + 1];
			final var concreteEmbeddableType = findSubtypeByClass( compositeInstance.getClass() );
			int i = 0;
			for ( ; i < numberOfAttributes; i++ ) {
				results[i] =
						castNonNull( concreteEmbeddableType ).declaresAttribute( i )
								? getValue( compositeInstance, i )
								: null;
			}
			results[i] = compositeInstance.getClass();
			return results;
		}
	}

	@Override
	protected void setAttributeValues(Object component, Object[] values) {
		if ( !isPolymorphic() ) {
			super.setAttributeValues( component, values );
		}
		else {
			final String compositeClassName = component.getClass().getName();
			final var concreteEmbeddableType = findSubtypeBySubclass( compositeClassName );
			for ( int i = 0; i < getNumberOfAttributeMappings(); i++ ) {
				final AttributeMapping attributeMapping = getAttributeMapping( i );
				if ( castNonNull( concreteEmbeddableType ).declaresAttribute( attributeMapping ) ) {
					setValue( component, i, values[i] );
				}
				else if ( values[i] != null ) {
					throw new IllegalArgumentException( String.format(
							"Unexpected non-null value for embeddable subtype '%s'",
							compositeClassName
					) );
				}
			}
		}
	}

	@Nullable
	@Override
	public ModelPart findSubPart(@Nonnull String name, @Nullable EntityMappingType treatTargetType) {
		return EntityDiscriminatorMapping.matchesRoleName( name )
				? discriminatorMapping
				: super.findSubPart( name, treatTargetType );

	}

	@Override
	public <X, Y> int breakDownJdbcValues(
			@Nullable Object domainValue,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValueBiConsumer<X, Y> valueConsumer,
			@Nullable SharedSessionContractImplementor session) {
		final int size = attributeMappings.size();
		int span = 0;
		if ( domainValue instanceof Object[] values ) {
			assert values.length == size + ( isPolymorphic() ? 1 : 0 );
			int i = 0;
			for ( ; i < size; i++ ) {
				final var attributeMapping = attributeMappings.get( i );
				if ( !attributeMapping.isPluralAttributeMapping() ) {
					final Object attributeValue = values[i];
					span += attributeMapping.breakDownJdbcValues(
							attributeValue,
							offset + span,
							x,
							y,
							valueConsumer,
							session
					);
				}
			}
			if ( isPolymorphic() ) {
				span += castNonNull( discriminatorMapping ).breakDownJdbcValues( values[i], offset + span, x, y, valueConsumer, session );
			}
		}
		else {
			final var concreteEmbeddableType =
					domainValue == null
							? null
							: findSubtypeByClass( domainValue.getClass() );
			for ( int i = 0; i < size; i++ ) {
				final var attributeMapping = attributeMappings.get( i );
				if ( !attributeMapping.isPluralAttributeMapping() ) {
					final Object attributeValue =
							domainValue == null || concreteEmbeddableType == null
								|| !castNonNull( concreteEmbeddableType ).declaresAttribute( attributeMapping )
									? null
									: getValue( domainValue, i );
					span += attributeMapping.breakDownJdbcValues(
							attributeValue,
							offset + span,
							x,
							y,
							valueConsumer,
							session
					);
				}
			}
			if ( isPolymorphic() ) {
				final Object d = concreteEmbeddableType == null ? null : concreteEmbeddableType.getDiscriminatorValue();
				span += castNonNull( discriminatorMapping ).breakDownJdbcValues( d, offset + span, x, y, valueConsumer, session );
			}
		}
		return span;
	}

	@Override
	public <X, Y> int forEachJdbcValue(
			@Nullable Object value,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValuesBiConsumer<X, Y> valuesConsumer,
			@Nullable SharedSessionContractImplementor session) {
		int span = 0;
		if ( value == null ) {
			for ( int i = 0; i < attributeMappings.size(); i++ ) {
				final var attributeMapping = attributeMappings.get( i );
				if ( !(attributeMapping instanceof PluralAttributeMapping) ) {
					span += attributeMapping.forEachJdbcValue( null, span + offset, x, y, valuesConsumer, session );
				}
			}
			if ( isPolymorphic() ) {
				span += castNonNull( discriminatorMapping ).forEachJdbcValue( null, offset + span, x, y, valuesConsumer, session );
			}
		}
		else {
			final var concreteEmbeddableType = findSubtypeByClass( value.getClass() );
			for ( int i = 0; i < attributeMappings.size(); i++ ) {
				final var attributeMapping = attributeMappings.get( i );
				if ( !(attributeMapping instanceof PluralAttributeMapping) ) {
					final Object attributeValue =
							value instanceof Object[] values ? values[i] : concreteEmbeddableType == null
								|| !castNonNull( concreteEmbeddableType ).declaresAttribute( attributeMapping )
									? null
									: getValue( value, i );
					span += attributeMapping.forEachJdbcValue( attributeValue, span + offset, x, y, valuesConsumer, session );
				}
			}
			if ( isPolymorphic() ) {
				final Object d = value instanceof Object[] values ? values[attributeMappings.size()]
						: concreteEmbeddableType == null ? null : concreteEmbeddableType.getDiscriminatorValue();
				span += castNonNull( discriminatorMapping ).forEachJdbcValue( d, offset + span, x, y, valuesConsumer, session );
			}
		}
		return span;
	}

	@Override
	public <X, Y> int decompose(
			@Nullable Object domainValue,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValueBiConsumer<X, Y> valueConsumer,
			@Nullable SharedSessionContractImplementor session) {
		if ( shouldBindAggregateMapping() ) {
			valueConsumer.consume( offset, x, y, domainValue, castNonNull( aggregateMapping ) );
			return 1;
		}
		final int size = attributeMappings.size();
		int span = 0;
		if ( domainValue instanceof Object[] values ) {
			assert values.length == size + ( isPolymorphic() ? 1 : 0 );
			int i = 0;
			for ( ; i < size; i++ ) {
				final var attributeMapping = attributeMappings.get( i );
				final Object attributeValue = values[ i ];
				span += attributeMapping.decompose( attributeValue, offset + span, x, y, valueConsumer, session );
			}
			if ( isPolymorphic() ) {
				span += castNonNull( discriminatorMapping ).decompose( values[i], offset + span, x, y, valueConsumer, session );
			}
		}
		else {
			final var concreteEmbeddableType =
					domainValue == null
							? null
							: findSubtypeByClass( domainValue.getClass() );
			for ( int i = 0; i < size; i++ ) {
				final var attributeMapping = attributeMappings.get( i );
				if ( !attributeMapping.isPluralAttributeMapping() ) {
					final Object attributeValue =
							domainValue == null || concreteEmbeddableType == null
								|| !castNonNull( concreteEmbeddableType ).declaresAttribute( attributeMapping )
									? null
									: castNonNull( attributeMapping.getPropertyAccess() ).getPropertyValueAccessor().get( domainValue );
					span += attributeMapping.decompose( attributeValue, offset + span, x, y, valueConsumer, session );
				}
			}
			if ( isPolymorphic() ) {
				final Object d = concreteEmbeddableType == null ? null : concreteEmbeddableType.getDiscriminatorValue();
				span += castNonNull( discriminatorMapping ).decompose( d, offset + span, x, y, valueConsumer, session );
			}
		}
		return span;
	}

	@Override
	public void forEachInsertable(int offset, @Nonnull SelectableConsumer consumer) {
		forEachMutationSelectable( this, offset, (index, selectable) -> {
			if ( selectable.isInsertable() && !selectable.isFormula() ) {
				consumer.accept( index, selectable );
			}
		} );
	}

	@Override
	public void forEachUpdatable(int offset, @Nonnull SelectableConsumer consumer) {
		forEachMutationSelectable( this, offset, (index, selectable) -> {
			if ( selectable.isUpdateable() && !selectable.isFormula() ) {
				consumer.accept( index, selectable );
			}
		} );
	}

	private static int forEachMutationSelectable(
			EmbeddableMappingType mappingType,
			int offset,
			SelectableConsumer consumer) {
		if ( mappingType.shouldMutateAggregateMapping() ) {
			consumer.accept( offset, castNonNull( mappingType.getAggregateMapping() ) );
			return 1;
		}
		int span = 0;
		for ( int i = 0; i < mappingType.getNumberOfAttributeMappings(); i++ ) {
			final var attributeMapping = mappingType.getAttributeMapping( i );
			if ( attributeMapping instanceof EmbeddableValuedModelPart embeddedAttribute ) {
				span += forEachMutationSelectable(
						embeddedAttribute.getEmbeddableTypeDescriptor(), offset + span, consumer );
			}
			else {
				span += attributeMapping.forEachSelectable( offset + span, consumer );
			}
		}
		final var discriminator = mappingType.getDiscriminatorMapping();
		if ( discriminator != null ) {
			span += discriminator.forEachSelectable( offset + span, consumer );
		}
		return span;
	}

	@Nullable
	@Override
	public EntityMappingType findContainingEntityMapping() {
		return valueMapping.findContainingEntityMapping();
	}


	@Nullable
	@Override
	public SelectableMapping getAggregateMapping() {
		return aggregateMapping;
	}

	@Override
	public boolean requiresAggregateColumnWriter() {
		return aggregateMappingRequiresColumnWriter;
	}

	@Override
	public boolean shouldSelectAggregateMapping() {
		return preferSelectAggregateMapping;
	}

	@Override
	public Expression createAggregateWriteExpression(List<? extends Expression> values) {
		return aggregateWriteTemplate == null
				? super.createAggregateWriteExpression( values )
				: new ParameterizedSqlExpression(
						aggregateWriteTemplate,
						values,
						castNonNull( aggregateMapping ).getJdbcMapping()
				);
	}

	@Override
	public boolean shouldBindAggregateMapping() {
		return preferBindAggregateMapping;
	}
}
