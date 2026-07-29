package org.hibernate.metamodel.mapping.internal;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.SharedSessionContract;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.collection.internal.StandardArraySemantics;
import org.hibernate.collection.internal.StandardBagSemantics;
import org.hibernate.collection.internal.StandardIdentifierBagSemantics;
import org.hibernate.collection.internal.StandardListSemantics;
import org.hibernate.collection.spi.CollectionSemantics;
import org.hibernate.engine.FetchStyle;
import org.hibernate.engine.FetchTiming;
import org.hibernate.cascade.spi.CascadeStyle;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.AggregateColumn;
import org.hibernate.mapping.Any;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantValue;
import org.hibernate.mapping.ForeignKeyColumnMapping;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.Map;
import org.hibernate.mapping.OneToMany;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.SortableValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.AttributeMetadata;
import org.hibernate.metamodel.mapping.CollectionIdentifierDescriptor;
import org.hibernate.metamodel.mapping.CollectionMappingType;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.CompositeIdentifierMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.metamodel.mapping.MappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.metamodel.mapping.NonAggregatedIdentifierMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.PropertyBasedMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectableMappings;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.mapping.VirtualModelPart;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.metamodel.spi.SessionFactoryAccess;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.property.access.internal.ChainedPropertyAccessImpl;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;
import org.hibernate.sql.ast.spi.creation.SqlAliasStemHelper;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.creation.SqlExpressionResolver;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchOptions;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.type.AssociationType;
import org.hibernate.type.BasicType;
import org.hibernate.type.ComponentType;
import org.hibernate.type.CompositeType;
import org.hibernate.type.EntityType;
import org.hibernate.type.ForeignKeyDirection;
import org.hibernate.type.Type;
import org.hibernate.type.descriptor.java.ImmutableMutabilityPlan;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.internal.util.StringHelper.split;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationLogging.MAPPING_MODEL_CREATION_MESSAGE_LOGGER;
import static org.hibernate.metamodel.mapping.internal.FetchOptionsHelper.determineFetchTiming;
import static org.hibernate.sql.ast.spi.creation.SqlExpressionResolver.createColumnReferenceKey;

/**
 * @author Steve Ebersole
 */
public class MappingModelCreationHelper {
	/**
	 * A factory - disallow direct instantiation
	 */
	private MappingModelCreationHelper() {
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	public static EntityIdentifierMapping buildEncapsulatedCompositeIdentifierMapping(
			EntityPersister entityPersister,
			Property bootProperty,
			String attributeName,
			String rootTableName,
			String[] rootTableKeyColumnNames,
			CompositeType cidType,
			MappingModelCreationProcess creationProcess) {
		final var bootEntityDescriptor =
				creationProcess.getCreationContext().getBootModel()
						.getEntityBinding( entityPersister.getEntityName() );

		final var propertyAccess =
				entityPersister.getRepresentationStrategy()
						.resolvePropertyAccess( bootEntityDescriptor.getIdentifierProperty() );

		final var component = (Component) bootProperty.getValue();
		final var embeddableMappingType = EmbeddableMappingTypeImpl.from(
				component,
				cidType,
				rootTableName,
				rootTableKeyColumnNames,
				bootProperty,
				null,
				0,
				component.getColumnInsertability(),
				component.getColumnUpdateability(),
				embeddable -> new EmbeddedIdentifierMappingImpl(
						entityPersister,
						attributeName,
						embeddable,
						propertyAccess,
						rootTableName,
						creationProcess
				),
				creationProcess
		);

		return (EmbeddedIdentifierMappingImpl) embeddableMappingType.getEmbeddedValueMapping();
	}

	public static CompositeIdentifierMapping buildNonEncapsulatedCompositeIdentifierMapping(
			EntityPersister entityPersister,
			String rootTableName,
			String[] rootTableKeyColumnNames,
			PersistentClass bootEntityDescriptor,
			MappingModelCreationProcess creationProcess) {
		return new NonAggregatedIdentifierMappingImpl(
				entityPersister,
				bootEntityDescriptor.getRootClass(),
				rootTableName,
				rootTableKeyColumnNames,
				creationProcess
		);
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Non-identifier attributes

	@SuppressWarnings("rawtypes")
	public static BasicAttributeMapping buildBasicAttributeMapping(
			String attrName,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			ManagedMappingType declaringType,
			BasicType attrType,
			String tableExpression,
			String attrColumnName,
			SelectablePath selectablePath,
			boolean isAttrFormula,
			@Nullable Long length,
			@Nullable Integer arrayLength,
			@Nullable Integer precision,
			@Nullable Integer scale,
			@Nullable Integer temporalPrecision,
			boolean isLob,
			boolean nullable,
			boolean insertable,
			boolean updateable,
			PropertyAccess propertyAccess,
			SessionFactoryImplementor factory
	) {
		final var value = (SimpleValue) bootProperty.getValue();
		final var resolution = resolveBasicValue( value );
		final var attributeMetadata =
				new SimpleAttributeMetadata( propertyAccess, resolution.getMutabilityPlan(), bootProperty, value );

		final FetchTiming fetchTiming;
		final FetchStyle fetchStyle;
		final boolean partitioned;
		boolean lazy = bootProperty.isLazy();
		if ( declaringType instanceof EmbeddableMappingType embeddableMappingType ) {
			if ( lazy) {
				MAPPING_MODEL_CREATION_MESSAGE_LOGGER.debugf(
						"Attribute was declared LAZY, but is part of embeddable '%s#%s', LAZY ignored",
						castNonNull( declaringType.getNavigableRole() ).getFullPath(),
						bootProperty.getName()
				);
			}
			fetchTiming = FetchTiming.IMMEDIATE;
			fetchStyle = FetchStyle.JOIN;
			partitioned = value.isPartitionKey()
					&& !embeddableMappingType.getEmbeddedValueMapping().isVirtual();
		}
		else {
			fetchTiming = lazy ? FetchTiming.DELAYED : FetchTiming.IMMEDIATE;
			fetchStyle = lazy ? FetchStyle.SELECT : FetchStyle.JOIN;
			partitioned = value.isPartitionKey();
		}

		var transformer = value.getSelectables().get( 0 ).getValueTransformer( factory );
		if ( transformer != null && declaringType instanceof EmbeddableMappingType embeddable
				&& embeddable.getEmbeddedValueMapping() instanceof EntityIdentifierMapping ) {
			// A composite identifier has the same stored-key semantics as a basic identifier.
			transformer = SqlColumnTransformer.forIdentifier( transformer );
		}
		return new BasicAttributeMapping(
				attrName,
				navigableRole,
				stateArrayPosition,
				fetchableIndex,
				attributeMetadata,
				fetchTiming,
				fetchStyle,
				tableExpression,
				attrColumnName,
				selectablePath,
				isAttrFormula,
				transformer,
				length,
				arrayLength,
				precision,
				scale,
				temporalPrecision,
				isLob,
				nullable,
				insertable,
				updateable,
				partitioned,
				attrType,
				declaringType,
				propertyAccess
		);
	}

	private static BasicValue.Resolution<?> resolveBasicValue(SimpleValue value) {
		if ( value instanceof BasicValue basicValue ) {
			return basicValue.requireResolution();
		}
		if ( value instanceof DependantValue dependantValue ) {
			return dependantValue.resolve();
		}
		throw new MappingException( "Expected a basic value, but found " + value );
	}

	public static EmbeddedAttributeMapping buildEmbeddedAttributeMapping(
			String attrName,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			ManagedMappingType declaringType,
			CompositeType attrType,
			String tableExpression,
			@Nullable String[] rootTableKeyColumnNames,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			MappingModelCreationProcess creationProcess) {
		return buildEmbeddedAttributeMapping(
				attrName,
				stateArrayPosition,
				fetchableIndex,
				bootProperty,
				null,
				0,
				declaringType,
				attrType,
				tableExpression,
				rootTableKeyColumnNames,
				propertyAccess,
				cascadeStyle,
				creationProcess
		);
	}

	public static EmbeddedAttributeMapping buildEmbeddedAttributeMapping(
			String attrName,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			@Nullable DependantValue dependantValue,
			int dependantColumnIndex,
			ManagedMappingType declaringType,
			CompositeType attrType,
			String tableExpression,
			@Nullable String[] rootTableKeyColumnNames,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			MappingModelCreationProcess creationProcess) {
		final var attributeMetadataAccess = getAttributeMetadata(
				bootProperty,
				attrType,
				propertyAccess,
				cascadeStyle,
				creationProcess
		);

		final var component = component( bootProperty, dependantValue );
		final var propertyAccessorService = creationProcess.getCreationContext().getServiceRegistry()
				.requireService( PropertyAccessorService.class );
		final var embeddableMappingType = EmbeddableMappingTypeImpl.from(
				component,
				attrType,
				tableExpression,
				rootTableKeyColumnNames,
				bootProperty,
				dependantValue,
				dependantColumnIndex,
				component.getColumnInsertability(),
				component.getColumnUpdateability(),
				attributeMappingType -> {
					if ( component.isEmbedded() ) {
						return new VirtualEmbeddedAttributeMapping(
								propertyAccessorService,
								attrName,
								castNonNull( declaringType.getNavigableRole() ).append( attrName ),
								stateArrayPosition,
								fetchableIndex,
								tableExpression,
								attributeMetadataAccess,
								component.getParentProperty(),
								FetchTiming.IMMEDIATE,
								FetchStyle.JOIN,
								attributeMappingType,
								declaringType,
								propertyAccess
						);
					}
					else {
						return new EmbeddedAttributeMapping(
								propertyAccessorService,
								attrName,
								castNonNull( declaringType.getNavigableRole() ).append( attrName ),
								stateArrayPosition,
								fetchableIndex,
								tableExpression,
								attributeMetadataAccess,
								component.getParentProperty(),
								FetchTiming.IMMEDIATE,
								FetchStyle.JOIN,
								attributeMappingType,
								declaringType,
								propertyAccess
						);
					}
				},
				creationProcess
		);

		return (EmbeddedAttributeMapping) embeddableMappingType.getEmbeddedValueMapping();
	}

	private static Component component(Property bootProperty, @Nullable DependantValue dependantValue) {
		final var value = bootProperty.getValue();
		if ( value instanceof DependantValue && dependantValue != null ) {
			return (Component) dependantValue.getWrappedValue();
		}
		else if ( value instanceof Component compositeValue ) {
			return compositeValue;
		}
		else {
			throw new AssertionFailure( "Not a composite value" );
		}
	}

	protected static AttributeMetadata getAttributeMetadata(
			Property bootProperty,
			Type attrType,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			MappingModelCreationProcess creationProcess) {
		return new SimpleAttributeMetadata(
				propertyAccess,
				getMutabilityPlan( bootProperty, attrType, creationProcess ),
				bootProperty.getValue().isNullable(),
				bootProperty.isInsertable(),
				bootProperty.isUpdatable(),
				bootProperty.isOptimisticLocked(),
				bootProperty.isSelectable(),
				cascadeStyle
		);
	}

	private static MutabilityPlan<?> getMutabilityPlan(
			Property bootProperty,
			Type attrType,
			MappingModelCreationProcess creationProcess) {
		if ( bootProperty.isUpdatable() ) {
			return new MutabilityPlan<>() {
				final SessionFactoryAccess sessionFactoryAccess =
						creationProcess.getCreationContext().getSessionFactoryAccess();

				@Override
				public boolean isMutable() {
					return true;
				}

				@Nullable
				@Override
				public Object deepCopy(Object value) {
					return value == null
							? null
							: attrType.deepCopy( value, sessionFactoryAccess.getSessionFactory() );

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

	public static AttributeMetadata getAttributeMetadata(PropertyAccess propertyAccess) {
		return new SimpleAttributeMetadata( propertyAccess, ImmutableMutabilityPlan.instance(), false, true, false, false, true );
	}

	public static PluralAttributeMapping buildPluralAttributeMapping(
			String attrName,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			ManagedMappingType declaringType,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			FetchStyle mappingFetchStyle,
			MappingModelCreationProcess creationProcess) {
		return buildPluralAttributeMapping(
				attrName,
				stateArrayPosition,
				fetchableIndex,
				bootProperty,
				declaringType,
				propertyAccess,
				cascadeStyle,
				mappingFetchStyle,
				creationProcess,
				Function.identity()
		);
	}

	/**
	 * For Hibernate Reactive
	 */
	public static PluralAttributeMapping buildPluralAttributeMapping(
			String attrName,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			ManagedMappingType declaringType,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			FetchStyle mappingFetchStyle,
			MappingModelCreationProcess creationProcess,
			Function<PluralAttributeMappingImpl, PluralAttributeMappingImpl> mappingConverter) {

		final var bootValueMapping = (Collection) bootProperty.getValue();

		final var creationContext = creationProcess.getCreationContext();
		final var domainModel = creationContext.getDomainModel();

		final var collectionDescriptor = domainModel.findCollectionDescriptor( bootValueMapping.getRole() );
		assert collectionDescriptor != null;

		final String tableExpression = collectionDescriptor.getTableName();

		final String sqlAliasStem = SqlAliasStemHelper.INSTANCE.generateStemFromAttributeName( bootProperty.getName() );

		final var jtdRegistry = creationContext.getJavaTypeRegistry();

		final var elementDescriptor = interpretElement(
				bootValueMapping,
				tableExpression,
				collectionDescriptor,
				sqlAliasStem,
				creationProcess
		);

		final CollectionPart indexDescriptor;
		CollectionIdentifierDescriptor identifierDescriptor = null;

		final var collectionSemantics = collectionDescriptor.getCollectionSemantics();
		final CollectionMappingType<?> collectionMappingType;
		switch ( collectionSemantics.getCollectionClassification() ) {
			case ARRAY: {
				collectionMappingType = new CollectionMappingTypeImpl<>(
						jtdRegistry.getDescriptor( Object[].class ),
						StandardArraySemantics.INSTANCE
				);
				indexDescriptor = collectionPart(
						creationProcess,
						(IndexedCollection) bootValueMapping,
						creationContext,
						collectionDescriptor,
						tableExpression
				);
				break;
			}
			case BAG: {
				collectionMappingType = new CollectionMappingTypeImpl<>(
						jtdRegistry.getDescriptor( java.util.Collection.class ),
						StandardBagSemantics.INSTANCE
				);
				indexDescriptor = null;
				break;
			}
			case ID_BAG: {
				collectionMappingType = new CollectionMappingTypeImpl<>(
						jtdRegistry.getDescriptor( java.util.Collection.class ),
						StandardIdentifierBagSemantics.INSTANCE
				);
				indexDescriptor = null;
				final String identifierColumnName = castNonNull( collectionDescriptor.getIdentifierColumnName() );
				assert identifierColumnName != null;
				identifierDescriptor = new CollectionIdentifierDescriptorImpl(
						collectionDescriptor,
						tableExpression,
						identifierColumnName,
						(BasicType<?>) castNonNull( collectionDescriptor.getIdentifierType() )
				);
				break;
			}
			case LIST: {
				indexDescriptor = collectionPart(
						creationProcess,
						(IndexedCollection) bootValueMapping,
						creationContext,
						collectionDescriptor,
						tableExpression
				);
				collectionMappingType = new CollectionMappingTypeImpl<>(
						jtdRegistry.getDescriptor( List.class ),
						StandardListSemantics.INSTANCE
				);
				break;
			}
			case MAP:
			case ORDERED_MAP:
			case SORTED_MAP: {
				final var mapJavaType =
						collectionSemantics.getCollectionClassification() == CollectionClassification.SORTED_MAP
								? SortedMap.class
								: java.util.Map.class;
				collectionMappingType = new CollectionMappingTypeImpl<>(
						jtdRegistry.getDescriptor( mapJavaType ),
						collectionSemantics
				);
				final String mapKeyTableExpression =
						bootValueMapping instanceof Map map && map.getMapKeyPropertyName() != null
								? getTableIdentifierExpression( map.getIndex().getTable(), creationProcess )
								: tableExpression;
				indexDescriptor = interpretMapKey(
						bootValueMapping,
						collectionDescriptor,
						mapKeyTableExpression,
						sqlAliasStem,
						creationProcess
				);
				break;
			}
			case SET:
			case ORDERED_SET:
			case SORTED_SET: {
				final var setJavaType =
						collectionSemantics.getCollectionClassification() == CollectionClassification.SORTED_MAP
								? SortedSet.class
								: java.util.Set.class;
				collectionMappingType = new CollectionMappingTypeImpl<>(
						jtdRegistry.getDescriptor( setJavaType ),
						collectionSemantics
				);

				indexDescriptor = null;
				break;
			}
			default: {
				throw new MappingException(
						"Unexpected CollectionClassification : " + collectionSemantics.getCollectionClassification()
				);
			}
		}

		final var attributeMetadata = new SimpleAttributeMetadata(
				propertyAccess,
				ImmutableMutabilityPlan.instance(),
				bootProperty.isOptional(),
				bootProperty.isInsertable(),
				bootProperty.isUpdatable(),
				bootProperty.isOptimisticLocked(),
				bootProperty.isSelectable(),
				cascadeStyle
		);

		final var collectionType = collectionDescriptor.getCollectionType();

		final var fetchStyle = FetchOptionsHelper.determineFetchStyleByMetadata(
				mappingFetchStyle,
				collectionType,
				creationProcess
		);

		final var fetchTiming = determineFetchTiming(
				fetchStyle,
				collectionType,
				collectionDescriptor.isLazy(),
				collectionDescriptor.getRole(),
				creationProcess
		);

		final var pluralAttributeMapping = mappingConverter.apply( new PluralAttributeMappingImpl(
				attrName,
				bootValueMapping,
				propertyAccess,
				attributeMetadata,
				collectionMappingType,
				stateArrayPosition,
				fetchableIndex,
				elementDescriptor,
				indexDescriptor,
				identifierDescriptor,
				fetchTiming,
				fetchStyle,
				cascadeStyle,
				declaringType,
				collectionDescriptor,
				creationProcess
		) );

		creationProcess.registerInitializationCallback(
				"PluralAttributeMapping(" + bootValueMapping.getRole() + ")#finishInitialization",
				() -> {
					pluralAttributeMapping.finishInitialization(
							bootProperty,
							bootValueMapping,
							creationProcess
					);
					return true;
				}
		);

		creationProcess.registerInitializationCallback(
				"PluralAttributeMapping(" + bootValueMapping.getRole() + ") - key descriptor",
				() -> {
					interpretPluralAttributeMappingKeyDescriptor(
							pluralAttributeMapping,
							bootValueMapping,
							collectionDescriptor,
							declaringType,
							creationProcess
					);
					return true;
				}
		);

		return pluralAttributeMapping;
	}

	@Nonnull
	private static CollectionPart collectionPart(
			MappingModelCreationProcess creationProcess,
			IndexedCollection bootValueMapping,
			RuntimeModelCreationContext creationContext,
			CollectionPersister collectionDescriptor,
			String tableExpression) {
		final var index = (BasicValue) bootValueMapping.getIndex();
		final var selectableMapping = SelectableMappingImpl.from(
				tableExpression,
				index.getSelectables().get( 0 ),
				null, // No support for @OrderFormula
				null,
				creationContext.getTypeConfiguration()
						.getBasicTypeForJavaType( Integer.class ),
				index.isColumnInsertable( 0 ),
				index.isColumnUpdateable( 0 ),
				false,
				false,
				creationProcess.getCreationContext()
		);
		return new BasicValuedCollectionPart(
				collectionDescriptor,
				CollectionPart.Nature.INDEX,
				selectableMapping
		);
	}

	private static void interpretPluralAttributeMappingKeyDescriptor(
			PluralAttributeMappingImpl attributeMapping,
			Collection bootValueMapping,
			CollectionPersister collectionDescriptor,
			ManagedMappingType declaringType,
			MappingModelCreationProcess creationProcess) {
		final String mappedByProperty = collectionDescriptor.getMappedByProperty();
		final ModelPart attributeMappingSubPart;
		if ( mappedByProperty == null || mappedByProperty.isEmpty() ) {
			attributeMappingSubPart = null;
		}
		else {
			final var partMappingType =
					(ModelPartContainer)
							attributeMapping.getElementDescriptor().getPartMappingType();
			attributeMappingSubPart =
					partMappingType.findSubPart( mappedByProperty, null );
		}

		if ( attributeMappingSubPart instanceof ToOneAttributeMapping referencedAttributeMapping ) {
			setReferencedAttributeForeignKeyDescriptor(
					attributeMapping,
					referencedAttributeMapping,
					castNonNull( referencedAttributeMapping.findContainingEntityMapping() ).getEntityPersister(),
					castNonNull( mappedByProperty ),
					creationProcess
			);
			return;
		}

		final var bootValueMappingKey = bootValueMapping.getKey();
		final var keyType = bootValueMappingKey.getType();
		final String lhsPropertyName = collectionDescriptor.getCollectionType().getLHSPropertyName();
		final boolean isReferenceToPrimaryKey = lhsPropertyName == null;
		final String collectionTableName = collectionDescriptor.getTableName();

		final var keyDeclaringType =
				collectionDescriptor.getElementType() instanceof EntityType
						? collectionDescriptor.getElementPersister()
						// This is not "really correct" but it is as good as it gets.
						// The key declaring type serves as declaring type for the inverse model part of a FK.
						// Most of the time, there is a proper managed type, but not for basic collections.
						// Since the declaring type is needed for certain operations, we use the one from the target side of the FK
						: declaringType;

		final var fkTargetPart =
				isReferenceToPrimaryKey
						? collectionDescriptor.getOwnerEntityPersister().getIdentifierMappingForJoin()
						: castNonNull( declaringType.findContainingEntityMapping() ).findSubPart( lhsPropertyName );

		if ( keyType instanceof BasicType ) {
			assert bootValueMappingKey.getColumnSpan() == 1;

			final var simpleFkTargetPart = castNonNull( castNonNull( fkTargetPart ).asBasicValuedModelPart() );

			final String keyTableExpression = collectionTableName;//getTableIdentifierExpression( bootValueMappingKey.getTable(), creationProcess );
			final var keySelectableMapping = SelectableMappingImpl.from(
					keyTableExpression,
					bootValueMappingKey.getSelectables().get( 0 ),
					getPropertyPath( attributeMapping.getNavigableRole() )
							+ "." + CollectionPart.Nature.INDEX.getName(),
					null,
					(JdbcMapping) keyType,
					bootValueMappingKey.isColumnInsertable( 0 ),
					bootValueMappingKey.isColumnUpdateable( 0 ),
					false,
					false,
					creationProcess.getCreationContext()
			);

			final var keyDescriptor = new SimpleForeignKeyDescriptor(
					keyDeclaringType,
					keySelectableMapping,
					simpleFkTargetPart,
					isReferenceToPrimaryKey,
					( (SimpleValue) bootValueMappingKey ).isConstrained()
			);
			attributeMapping.setForeignKeyDescriptor( keyDescriptor );
//			creationProcess.registerForeignKey( collectionDescriptor.getAttributeMapping(), keyDescriptor );
		}
		else if ( fkTargetPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			final var keyDescriptor = buildEmbeddableForeignKeyDescriptor(
					getPropertyPath( attributeMapping.getNavigableRole() ),
					embeddableValuedModelPart,
					bootValueMapping,
					keyDeclaringType,
					collectionDescriptor.getAttributeMapping(),
					collectionTableName,
					false,
					bootValueMappingKey.getColumnInsertability(),
					bootValueMappingKey.getColumnUpdateability(),
					creationProcess
			);

			attributeMapping.setForeignKeyDescriptor( keyDescriptor );
//			creationProcess.registerForeignKey( collectionDescriptor.getAttributeMapping(), keyDescriptor );
		}
		else {
			throw new UnsupportedOperationException(
					"Support for " + castNonNull( fkTargetPart ).getClass() + " foreign keys not yet implemented: " + bootValueMapping.getRole()
			);
		}
	}

	static String getCollectionPropertyPath(CollectionPersister collectionPersister) {
		return collectionPersister.getNavigableRole().getFullPath()
				.substring( collectionPersister.getOwnerEntityPersister().getNavigableRole().getFullPath().length() + 1 );
	}

	static String getPropertyPath(NavigableRole navigableRole) {
		final StringBuilder propertyPath = new StringBuilder();
		while (navigableRole.getParent() != null) {
			if ( !propertyPath.isEmpty() ) {
				propertyPath.insert( 0, "." );
			}
			propertyPath.insert( 0, navigableRole.getLocalName() );
			navigableRole = navigableRole.getParent();
		}
		return propertyPath.toString();
	}

	/**
	 * Tries to {@link ToOneAttributeMapping#setForeignKeyDescriptor}
	 * to the given attribute {@code attributeMapping}.
	 *
	 * @param attributeMapping The attribute for which we try to set the foreign key
	 * @param bootProperty The property
	 * @param bootValueMapping The value mapping
	 * @param inversePropertyAccess Access to the inverse property
	 * @param creationProcess Current creation process
	 * @return true if the foreign key is actually set
	 */
	public static boolean interpretToOneKeyDescriptor(
			ToOneAttributeMapping attributeMapping,
			Property bootProperty,
			ToOne bootValueMapping,
			@Nullable PropertyAccess inversePropertyAccess,
			MappingModelCreationProcess creationProcess) {
		if ( attributeMapping.getForeignKeyDescriptor() != null ) {
			// already built/known
			return true;
		}

		final String tableName = getTableIdentifierExpression( bootValueMapping.getTable(), creationProcess );

		attributeMapping.setIdentifyingColumnsTableExpression( tableName );

		final var referencedEntityDescriptor =
				creationProcess.getEntityPersister( bootValueMapping.getReferencedEntityName() );

		String referencedPropertyName;
		boolean swapDirection = false;
		if ( bootValueMapping instanceof OneToOne oneToOne ) {
			referencedPropertyName = oneToOne.getMappedByProperty();
			swapDirection = referencedPropertyName != null && oneToOne.getForeignKeyType() == ForeignKeyDirection.TO_PARENT;
			if ( referencedPropertyName == null ) {
				referencedPropertyName = oneToOne.getReferencedPropertyName();
			}
		}
		else {
			referencedPropertyName = null;
		}

		if ( referencedPropertyName != null  ) {
			if ( referencedPropertyName.indexOf( '.' ) > 0 ) {
				return interpretNestedToOneKeyDescriptor(
						referencedEntityDescriptor,
						referencedPropertyName,
						attributeMapping,
						creationProcess
				);
			}

			final var modelPart = referencedEntityDescriptor.findByPath( referencedPropertyName );
			if ( modelPart == null ) {
				throw new IllegalArgumentException( "Unable to find attribute " + bootProperty.getPersistentClass()
						.getEntityName() + " -> " + bootProperty.getName() );
			}
			else if ( modelPart instanceof ToOneAttributeMapping toOneAttributeMapping ) {
				setReferencedAttributeForeignKeyDescriptor(
						attributeMapping,
						toOneAttributeMapping,
						referencedEntityDescriptor,
						referencedPropertyName,
						creationProcess
				);
			}
			else if ( modelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
				final var embeddedForeignKeyDescriptor = buildEmbeddableForeignKeyDescriptor(
						getPropertyPath( attributeMapping.getNavigableRole() ),
						embeddableValuedModelPart,
						bootValueMapping,
						attributeMapping.getDeclaringType(),
						castNonNull( attributeMapping.findContainingEntityMapping() ),
						null,
						true,
						bootValueMapping.getColumnInsertability(),
						bootValueMapping.getColumnUpdateability(),
						creationProcess
				);
				attributeMapping.setForeignKeyDescriptor( embeddedForeignKeyDescriptor );
				attributeMapping.setupCircularFetchModelPart( creationProcess );
			}
			else {
				throw new UnsupportedOperationException(
						"Support for foreign-keys based on `" + modelPart + "` not yet implemented: " +
								bootProperty.getPersistentClass().getEntityName() + " -> " + bootProperty.getName()
				);
			}
			return true;
		}

		final var fkTarget =
				bootValueMapping.isReferenceToPrimaryKey()
						? referencedEntityDescriptor.getIdentifierMappingForJoin()
						: referencedEntityDescriptor.findByPath( bootValueMapping.getReferencedPropertyName() );

		final var simpleFkTarget = castNonNull( fkTarget ).asBasicValuedModelPart();
		if ( simpleFkTarget != null ) {
			final var columnIterator = bootValueMapping.getSelectables().iterator();
			final var table = bootValueMapping.getTable();
			final String tableExpression = getTableIdentifierExpression( table, creationProcess );
			final PropertyAccess declaringKeyPropertyAccess = getDeclaringKeyPropertyAccess(
					attributeMapping,
					bootValueMapping,
					inversePropertyAccess,
					(PropertyBasedMapping) simpleFkTarget
			);
			final var parentSelectablePath = getSelectablePath( attributeMapping.getDeclaringType() );
			final SelectableMapping keySelectableMapping;
			int i = 0;
			final Value value = bootProperty.getValue();
			if ( columnIterator.hasNext() ) {
				final Selectable selectable = columnIterator.next();
				keySelectableMapping = SelectableMappingImpl.from(
						tableExpression,
						selectable,
						selectable.isFormula()
								? getPropertyPath( attributeMapping.getNavigableRole() )
								: null,
						parentSelectablePath,
						simpleFkTarget.getJdbcMapping(),
						value.isColumnInsertable( i ),
						value.isColumnUpdateable( i ),
						value.isPartitionKey(),
						false,
						creationProcess.getCreationContext()
				);
				i++;
			}
			else {
				// case of ToOne with @PrimaryKeyJoinColumn
				keySelectableMapping = SelectableMappingImpl.from(
						tableExpression,
						table.getPrimaryKey().getColumn( 0 ),
						null, // Primary key selectable must always be a column
						parentSelectablePath,
						simpleFkTarget.getJdbcMapping(),
						value.isColumnInsertable( 0 ),
						value.isColumnUpdateable( 0 ),
						value.isPartitionKey(),
						false,
						creationProcess.getCreationContext()
				);
			}

			final var foreignKeyDescriptor = new SimpleForeignKeyDescriptor(
					attributeMapping.getDeclaringType(),
					keySelectableMapping,
					declaringKeyPropertyAccess,
					simpleFkTarget,
					bootValueMapping.isReferenceToPrimaryKey(),
					bootValueMapping.isConstrained(),
					swapDirection
			);
			attributeMapping.setForeignKeyDescriptor(
					foreignKeyDescriptor,
					swapDirection ? ForeignKeyDescriptor.Nature.TARGET : ForeignKeyDescriptor.Nature.KEY
			);
			attributeMapping.setupCircularFetchModelPart( creationProcess );
//			creationProcess.registerForeignKey( attributeMapping, foreignKeyDescriptor );
		}
		else if ( fkTarget instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			final var value = bootProperty.getValue();
			final var embeddedForeignKeyDescriptor = buildEmbeddableForeignKeyDescriptor(
					getPropertyPath( attributeMapping.getNavigableRole() ),
					embeddableValuedModelPart,
					bootValueMapping,
					attributeMapping.getDeclaringType(),
					castNonNull( attributeMapping.findContainingEntityMapping() ),
					null,
					swapDirection,
					value.getColumnInsertability(),
					value.getColumnUpdateability(),
					creationProcess
			);
			attributeMapping.setForeignKeyDescriptor(
					embeddedForeignKeyDescriptor,
					swapDirection ? ForeignKeyDescriptor.Nature.TARGET : ForeignKeyDescriptor.Nature.KEY
			);
			attributeMapping.setupCircularFetchModelPart( creationProcess );
//			creationProcess.registerForeignKey( attributeMapping, embeddedForeignKeyDescriptor );
		}
		else {
			throw new UnsupportedOperationException(
					"Support for " + castNonNull( fkTarget ).getClass() + " foreign-keys not yet implemented: " +
							bootProperty.getPersistentClass().getEntityName() + " -> " + bootProperty.getName()
			);
		}

		return true;
	}

	private static PropertyAccess getDeclaringKeyPropertyAccess(
			ToOneAttributeMapping attributeMapping,
			ToOne bootValueMapping,
			@Nullable PropertyAccess inversePropertyAccess,
			PropertyBasedMapping simpleFkTarget) {
		if ( inversePropertyAccess == null ) {
			if ( bootValueMapping instanceof OneToOne ) {
				final var identifierMapping = castNonNull( attributeMapping.findContainingEntityMapping() ).getIdentifierMapping();
				// Check if the identifier is a single-column or "aggregated" composite identifier,
				// otherwise it is a "non-aggregated" composite identifier
				if ( identifierMapping instanceof PropertyBasedMapping propertyIdentifierMapping ) {
					return castNonNull( propertyIdentifierMapping.getPropertyAccess() );
				}
			}
			return new ChainedPropertyAccessImpl(
					castNonNull( attributeMapping.getPropertyAccess() ),
					castNonNull( simpleFkTarget.getPropertyAccess() )
			);
		}
		else {
			return new ChainedPropertyAccessImpl(
					inversePropertyAccess,
					castNonNull( simpleFkTarget.getPropertyAccess() )
			);
		}
	}

	/**
	 * Tries to {@link ToOneAttributeMapping#setForeignKeyDescriptor}
	 * to the given attribute {@code attributeMapping},
	 * using the same value from the inverse property defined by the {@code mapped-by}.
	 *
	 * @param referencedEntityDescriptor The entity which contains the inverse property
	 * @param referencedPropertyName The inverse property name path
	 * @param attributeMapping The attribute for which we try to set the foreign key
	 * @param creationProcess The creation process
	 * @return true if the foreign key is actually set
	 */
	private static boolean interpretNestedToOneKeyDescriptor(
			EntityPersister referencedEntityDescriptor,
			String referencedPropertyName,
			ToOneAttributeMapping attributeMapping,
			MappingModelCreationProcess creationProcess) {
		final String[] propertyPath = split( ".", referencedPropertyName );
		EmbeddableValuedModelPart lastEmbeddableModelPart = null;

		for ( int i = 0; i < propertyPath.length; i++ ) {
			final String path = propertyPath[i];
			final var modelPart = i == 0
					? referencedEntityDescriptor.findSubPart( path )
					: castNonNull( lastEmbeddableModelPart ).findSubPart( path, null );

			if ( modelPart == null ) {
				return false;
			}
			else if ( modelPart instanceof ToOneAttributeMapping referencedAttributeMapping ) {
				final var foreignKeyDescriptor = referencedAttributeMapping.getForeignKeyDescriptor();
				if ( foreignKeyDescriptor == null ) {
					return false;
				}
				else {
					attributeMapping.setForeignKeyDescriptor( foreignKeyDescriptor );
					attributeMapping.setupCircularFetchModelPart( creationProcess );
					return true;
				}
			}
			else if ( modelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
				lastEmbeddableModelPart = embeddableValuedModelPart;
			}
			else {
				return false;
			}
		}

		return false;
	}

	public static EmbeddedForeignKeyDescriptor buildEmbeddableForeignKeyDescriptor(
			@Nullable String propertyPath,
			EmbeddableValuedModelPart embeddableValuedModelPart,
			Value bootValueMapping,
			@Nullable ManagedMappingType keyDeclaringType,
			TableGroupProducer keyDeclaringTableGroupProducer,
			@Nullable String keyTableExpression,
			boolean inverse,
			boolean[] insertable,
			boolean[] updateable,
			MappingModelCreationProcess creationProcess) {
		final var parentSelectablePath = getSelectablePath( keyDeclaringType );
		final boolean hasConstraint;
		final SelectableMappings keySelectableMappings;
		if ( bootValueMapping instanceof Collection collectionBootValueMapping ) {
			final var key = (SimpleValue) collectionBootValueMapping.getKey();
			hasConstraint = key.isConstrained();
			keyTableExpression = keyTableExpression != null
					? keyTableExpression
					: getTableIdentifierExpression( collectionBootValueMapping.getCollectionTable(), creationProcess );
			keySelectableMappings = SelectableMappingsImpl.from(
					keyTableExpression,
					collectionBootValueMapping.getKey(),
					getPropertyOrder( bootValueMapping, creationProcess ),
					propertyPath,
					parentSelectablePath,
					insertable,
					updateable,
					creationProcess.getCreationContext()
			);
		}
		else {
			hasConstraint =
					bootValueMapping instanceof OneToMany
							// We assume there is a constraint if the mapping is not nullable
							? !bootValueMapping.isNullable()
							: ((SimpleValue) bootValueMapping).isConstrained();
			keyTableExpression =
					keyTableExpression != null
							? keyTableExpression
							: getTableIdentifierExpression( bootValueMapping.getTable(), creationProcess );
			keySelectableMappings = SelectableMappingsImpl.from(
					keyTableExpression,
					bootValueMapping,
					getPropertyOrder( bootValueMapping, creationProcess ),
					propertyPath,
					parentSelectablePath,
					insertable,
					updateable,
					creationProcess.getCreationContext()
			);
		}
		if ( inverse ) {
			return new EmbeddedForeignKeyDescriptor(
					embeddableValuedModelPart,
					createInverseModelPart(
							embeddableValuedModelPart,
							keyDeclaringType,
							keyDeclaringTableGroupProducer,
							keySelectableMappings,
							creationProcess
					),
					embeddableValuedModelPart.getContainingTableExpression(),
					embeddableValuedModelPart.getEmbeddableTypeDescriptor(),
					keyTableExpression,
					keySelectableMappings,
					hasConstraint,
					creationProcess
			);
		}
		else {
			return new EmbeddedForeignKeyDescriptor(
					createInverseModelPart(
							embeddableValuedModelPart,
							keyDeclaringType,
							keyDeclaringTableGroupProducer,
							keySelectableMappings,
							creationProcess
					),
					embeddableValuedModelPart,
					keyTableExpression,
					keySelectableMappings,
					embeddableValuedModelPart.getContainingTableExpression(),
					embeddableValuedModelPart.getEmbeddableTypeDescriptor(),
					hasConstraint,
					creationProcess
			);
		}
	}

	public static @Nullable SelectablePath getSelectablePath(@Nullable ManagedMappingType type) {
		return type instanceof EmbeddableMappingType embeddableType && embeddableType.getAggregateMapping() != null
				? embeddableType.getAggregateMapping().getSelectablePath() : null;
	}

	public static int[] getPropertyOrder(Value bootValueMapping, MappingModelCreationProcess creationProcess) {
		final var creationContext = creationProcess.getCreationContext();
		final ComponentType componentType;
		final boolean sorted;
		final Value selectableSource;
		final Component referencedComponent;
		if ( bootValueMapping instanceof Collection collectionBootValueMapping ) {
			selectableSource = collectionBootValueMapping.getKey();
			componentType = (ComponentType) selectableSource.getType();
			sorted = selectableSource instanceof SortableValue key && key.isSorted();
			referencedComponent = selectableSource instanceof DependantValue dependantValue
					&& dependantValue.getWrappedValue() instanceof Component component
							? component
							: null;
		}
		else {
			selectableSource = bootValueMapping;
			final var entityType = (EntityType) bootValueMapping.getType();
			final Type identifierOrUniqueKeyType =
					entityType.getIdentifierOrUniqueKeyType( creationContext.getMetadata() );
			if ( identifierOrUniqueKeyType instanceof ComponentType composite ) {
				componentType = composite;
				if ( bootValueMapping instanceof ToOne toOne ) {
					sorted = toOne.isSorted();
				}
				else {
					// Assume one-to-many is sorted, because it always uses the primary key value
					sorted = true;
				}
				referencedComponent = resolveReferencedComponent( bootValueMapping, creationProcess );
			}
			else {
				// This happens when we have a one-to-many with a mapped-by associations that has a basic FK
				return new int[] { 0 };
			}
		}
		if ( selectableSource instanceof ToOne toOne && referencedComponent != null ) {
			final int[] selectableOrder = resolveForeignKeyColumnMappingOrder(
					toOne,
					referencedComponent,
					componentType.getColumnSpan( creationContext.getBootModel() ),
					creationContext.getBootModel().getDatabase()
			);
			if ( selectableOrder != null ) {
				return selectableOrder;
			}
		}
		final int[] selectableOrder = resolveSelectableOrder(
				selectableSource,
				referencedComponent,
				componentType,
				creationProcess,
				selectableSource instanceof DependantValue
		);
		if ( selectableOrder != null ) {
			return selectableOrder;
		}
		// Consider the reordering if available
		if ( !sorted && componentType.getOriginalPropertyOrder() != null ) {
			return componentType.getOriginalPropertyOrder();
		}
		// A value that came from the annotation model is already sorted appropriately
		// so we use an "identity mapping"
		else {
			final int columnSpan = componentType.getColumnSpan( creationContext.getBootModel() );
			final int[] propertyReordering = new int[columnSpan];
			for ( int i = 0; i < columnSpan; i++ ) {
				propertyReordering[i] = i;
			}
			return propertyReordering;
		}
	}

	private static int[] resolveForeignKeyColumnMappingOrder(
			ToOne toOne,
			Component referencedComponent,
			int columnSpan,
			Database database) {
		final var columnMappings = toOne.getForeignKeyColumnMappings();
		if ( columnMappings == null || columnMappings.mappings().size() != columnSpan ) {
			return null;
		}
		final List<Selectable> targetSelectables = new ArrayList<>( columnSpan );
		collectComponentSelectables( referencedComponent, targetSelectables );
		if ( targetSelectables.size() != columnSpan ) {
			return null;
		}
		final int[] selectableOrder = new int[columnSpan];
		for ( int i = 0; i < columnMappings.mappings().size(); i++ ) {
			final ForeignKeyColumnMapping columnMapping = columnMappings.mappings().get( i );
			if ( columnMapping.referencedColumn() == null ) {
				return null;
			}
			final int selectableIndex = resolveReferencedSelectableIndex(
					columnMapping.referencedColumn(),
					targetSelectables,
					database
			);
			if ( selectableIndex < 0 ) {
				return null;
			}
			selectableOrder[i] = selectableIndex;
		}
		return selectableOrder;
	}

	private static Component resolveReferencedComponent(
			Value bootValueMapping,
			MappingModelCreationProcess creationProcess) {
		final var entityType = (EntityType) bootValueMapping.getType();
		final var entityBinding = creationProcess.getCreationContext()
				.getBootModel()
				.getEntityBinding( entityType.getAssociatedEntityName() );
		if ( entityBinding == null ) {
			return null;
		}
		final Value referencedValue = bootValueMapping instanceof ToOne toOne
				&& toOne.getReferencedPropertyName() != null
						? entityBinding.getRecursiveProperty( toOne.getReferencedPropertyName() ).getValue()
						: entityBinding.getIdentifier();
		return referencedValue instanceof Component component ? component : null;
	}

	private static int[] resolveSelectableOrder(
			Value selectableSource,
			Component referencedComponent,
			ComponentType componentType,
			MappingModelCreationProcess creationProcess,
			boolean allowColumnTypeIndexMatch) {
		if ( referencedComponent == null ) {
			return null;
		}
		final int columnSpan = componentType.getColumnSpan( creationProcess.getCreationContext().getBootModel() );
		final var sourceSelectables = selectableSource.getVirtualSelectables();
		if ( sourceSelectables.size() != columnSpan ) {
			return null;
		}
		final int[] selectableOrder = new int[columnSpan];
		final boolean[] used = new boolean[columnSpan];
		final List<Selectable> targetSelectables = new ArrayList<>( columnSpan );
		collectComponentSelectables( referencedComponent, targetSelectables );
		if ( targetSelectables.size() != columnSpan ) {
			return null;
		}
		final Database database = creationProcess.getCreationContext().getBootModel().getDatabase();
		int matchedSelectableCount = 0;
		for ( int i = 0; i < sourceSelectables.size(); i++ ) {
			final int selectableIndex = resolveSelectableIndex(
					sourceSelectables.get( i ),
					targetSelectables,
					used,
					database,
					allowColumnTypeIndexMatch
			);
			if ( selectableIndex < 0 ) {
				if ( ( selectableSource instanceof ToOne toOne
						&& ( toOne.getReferencedPropertyName() != null || toOne.hasFormula() ) )
						|| selectableSource instanceof DependantValue dependantValue && dependantValue.hasFormula() ) {
					return identitySelectableOrder( columnSpan );
				}
				if ( matchedSelectableCount == 0 && noRemainingSelectableMatches(
						sourceSelectables,
						i + 1,
						targetSelectables,
						used,
						database,
						allowColumnTypeIndexMatch
				) ) {
					return null;
				}
				else {
					throw new MappingException(
							"Unable to match foreign-key selectable `" + sourceSelectables.get( i ).getText()
									+ "` to target component `" + referencedComponent.getComponentClassName() + "`"
					);
				}
			}
			selectableOrder[i] = selectableIndex;
			used[selectableIndex] = true;
			matchedSelectableCount++;
		}
		return selectableOrder;
	}

	private static int[] identitySelectableOrder(int columnSpan) {
		final int[] selectableOrder = new int[columnSpan];
		for ( int i = 0; i < columnSpan; i++ ) {
			selectableOrder[i] = i;
		}
		return selectableOrder;
	}

	private static boolean noRemainingSelectableMatches(
			List<Selectable> sourceSelectables,
			int start,
			List<Selectable> targetSelectables,
			boolean[] used,
			Database database,
			boolean allowColumnTypeIndexMatch) {
		for ( int i = start; i < sourceSelectables.size(); i++ ) {
			if ( resolveSelectableIndex(
					sourceSelectables.get( i ),
					targetSelectables,
					used,
					database,
					allowColumnTypeIndexMatch
			) >= 0 ) {
				return false;
			}
		}
		return true;
	}

	private static void collectComponentSelectables(Component component, List<Selectable> selectables) {
		component.requireShapeComplete();
		for ( Property property : component.getProperties() ) {
			if ( property.getValue() instanceof Component nestedComponent ) {
				collectComponentSelectables( nestedComponent, selectables );
			}
			else {
				selectables.addAll( property.getSelectables() );
			}
		}
	}

	private static int resolveSelectableIndex(
			Selectable sourceSelectable,
			List<Selectable> targetSelectables,
			boolean[] used,
			Database database,
			boolean allowColumnTypeIndexMatch) {
		if ( sourceSelectable instanceof Column sourceColumn ) {
			for ( int i = 0; i < targetSelectables.size(); i++ ) {
				if ( !used[i]
						&& targetSelectables.get( i ) instanceof Column targetColumn
						&& sourceColumn.getNameIdentifier( database ).matches( targetColumn.getNameIdentifier( database ) ) ) {
					return i;
				}
			}
		}
		else {
			for ( int i = 0; i < targetSelectables.size(); i++ ) {
				if ( !used[i] && sourceSelectable.equals( targetSelectables.get( i ) ) ) {
					return i;
				}
			}
		}
		if ( allowColumnTypeIndexMatch && sourceSelectable instanceof Column sourceColumn ) {
			final int typeIndex = sourceColumn.getTypeIndex();
			if ( typeIndex >= 0 && typeIndex < targetSelectables.size() && !used[typeIndex] ) {
				return typeIndex;
			}
		}
		return -1;
	}

	private static int resolveReferencedSelectableIndex(
			Column referencedColumn,
			List<Selectable> targetSelectables,
			Database database) {
		for ( int i = 0; i < targetSelectables.size(); i++ ) {
			if ( targetSelectables.get( i ) instanceof Column targetColumn
					&& referencedColumn.getNameIdentifier( database )
							.matches( targetColumn.getNameIdentifier( database ) ) ) {
				return i;
			}
		}
		return -1;
	}

	private static void setReferencedAttributeForeignKeyDescriptor(
			AbstractAttributeMapping attributeMapping,
			ToOneAttributeMapping referencedAttributeMapping,
			EntityPersister referencedEntityDescriptor,
			String referencedPropertyName,
			MappingModelCreationProcess creationProcess) {
		var foreignKeyDescriptor =
				foreignKeyDescriptor(
						referencedAttributeMapping,
						referencedEntityDescriptor,
						referencedPropertyName,
						creationProcess
				);

		final var declaringEntityMapping = castNonNull( attributeMapping.findContainingEntityMapping() );
		final var targetPart = foreignKeyDescriptor.getTargetPart();
		final var targetEntityMapping = targetPart.findContainingEntityMapping();
		if ( referencedAttributeMapping.getSideNature() == ForeignKeyDescriptor.Nature.KEY
				&& targetPart instanceof EntityIdentifierMapping
				&& targetPart != declaringEntityMapping.getIdentifierMapping()
				&& targetEntityMapping != null
				&& targetEntityMapping.getRootEntityDescriptor() == declaringEntityMapping.getRootEntityDescriptor() ) {
			// If the many-to-one refers to the super type, but the one-to-many is defined in a subtype,
			// it would be wasteful to reuse the FK descriptor of the many-to-one,
			// because that refers to the PK column in the root table.
			// Joining such an association then requires that we join the root table.
			// A reversed descriptor's target contains the association selectables, not the
			// referenced entity's primary key, even for an association within the same hierarchy.
			foreignKeyDescriptor = foreignKeyDescriptor.withTargetPart( declaringEntityMapping.getIdentifierMapping() );
		}
		if ( attributeMapping instanceof ToOneAttributeMapping toOneAttributeMapping ) {
			toOneAttributeMapping.setForeignKeyDescriptor(
					foreignKeyDescriptor,
					referencedAttributeMapping.getSideNature().inverse()
			);
		}
		else {
			attributeMapping.setForeignKeyDescriptor( foreignKeyDescriptor );
		}
	}

	private static ForeignKeyDescriptor foreignKeyDescriptor(
			ToOneAttributeMapping referencedAttributeMapping,
			EntityPersister referencedEntityDescriptor,
			String referencedPropertyName,
			MappingModelCreationProcess creationProcess) {
		final var foreignKeyDescriptor = referencedAttributeMapping.getForeignKeyDescriptor();
		if ( foreignKeyDescriptor == null ) {
			final var entityBinding =
					creationProcess.getCreationContext().getBootModel()
							.getEntityBinding( referencedEntityDescriptor.getEntityName() );
			final var property = entityBinding.getRecursiveProperty( referencedPropertyName );
			interpretToOneKeyDescriptor(
					referencedAttributeMapping,
					property,
					(ToOne) property.getValue(),
					referencedAttributeMapping.getPropertyAccess(),
					creationProcess
			);
			return referencedAttributeMapping.getForeignKeyDescriptor();
		}
		else {
			return foreignKeyDescriptor;
		}
	}

	public static String getTableIdentifierExpression(Table table, AuxiliaryMappingCreationContext creationProcess) {
		return table.getSubselect() != null
				? "( " + table.getSubselect() + " )"
				: creationProcess.getCreationContext().getSqlStringGenerationContext()
						.format( table.getQualifiedTableName() );
	}

	public static String getTableIdentifierExpression(Table table, SessionFactoryImplementor sessionFactory) {
		return getTableIdentifierExpression( table, sessionFactory.getSqlStringGenerationContext() );
	}

	public static String getTableIdentifierExpression(
			Table table,
			SqlStringGenerationContext sqlStringGenerationContext) {
		return table.getSubselect() != null
				? "( " + table.getSubselect() + " )"
				: sqlStringGenerationContext.format( table.getQualifiedTableName() );
	}

	private static CollectionPart interpretMapKey(
			Collection bootValueMapping,
			CollectionPersister collectionDescriptor,
			String tableExpression,
			String sqlAliasStem,
			MappingModelCreationProcess creationProcess) {
		assert bootValueMapping instanceof IndexedCollection;
		final var indexedCollection = (IndexedCollection) bootValueMapping;
		final var bootMapKeyDescriptor = indexedCollection.getIndex();

		if ( bootMapKeyDescriptor instanceof BasicValue basicValue ) {
			final boolean insertable;
			final boolean updatable;
			if ( indexedCollection instanceof org.hibernate.mapping.Map map
					&& map.getMapKeyPropertyName() != null ) {
				// Replicate behavior of AbstractCollectionPersister#indexColumnIsSettable
				insertable = false;
				updatable = false;
			}
			else {
				insertable = updatable =
						basicValue.isColumnInsertable( 0 )
						|| basicValue.isColumnUpdateable( 0 );
			}
			final var selectableMapping = SelectableMappingImpl.from(
					tableExpression,
					basicValue.getSelectables().get( 0 ),
					// This may be a formula, mapped using @MapKeyFormula,
					// <map-key-formula>, or hbm.xml
					getCollectionPropertyPath( collectionDescriptor )
							+ "." + CollectionPart.Nature.INDEX.getName(),
					null,
					basicValue.requireResolution().getJdbcMapping(),
					insertable,
					updatable,
					false,
					false,
					creationProcess.getCreationContext()
			);
			return new BasicValuedCollectionPart(
					collectionDescriptor,
					CollectionPart.Nature.INDEX,
					selectableMapping
			);
		}

		if ( bootMapKeyDescriptor instanceof Component component ) {
			final var compositeType = component.getType();
			final var mappingType = EmbeddableMappingTypeImpl.from(
					component,
					compositeType,
					component.getColumnInsertability(),
					component.getColumnUpdateability(),
					inflightDescriptor -> new EmbeddedCollectionPart(
							creationProcess.getCreationContext().getServiceRegistry().requireService( PropertyAccessorService.class ),
							collectionDescriptor,
							CollectionPart.Nature.INDEX,
							inflightDescriptor,
							// parent-injection
							component.getParentProperty(),
							tableExpression,
							sqlAliasStem
					),
					creationProcess
			);
			return (CollectionPart) mappingType.getEmbeddedValueMapping();
		}

		if ( bootMapKeyDescriptor instanceof OneToMany || bootMapKeyDescriptor instanceof ToOne ) {
			final var indexEntityType = (EntityType) castNonNull( collectionDescriptor.getIndexType() );
			final var associatedEntity =
					creationProcess.getEntityPersister( indexEntityType.getAssociatedEntityName() );

			final EntityCollectionPart indexDescriptor;
			if ( bootMapKeyDescriptor instanceof OneToMany ) {
				indexDescriptor = new OneToManyCollectionPart(
						CollectionPart.Nature.INDEX,
						bootValueMapping,
						collectionDescriptor,
						associatedEntity,
						creationProcess
				);
			}
			else {
				indexDescriptor = new ManyToManyCollectionPart(
						CollectionPart.Nature.INDEX,
						bootValueMapping,
						collectionDescriptor,
						associatedEntity,
						creationProcess
				);
			}

			creationProcess.registerInitializationCallback(
					"PluralAttributeMapping( " + bootValueMapping.getRole() + ") - index descriptor",
					() -> indexDescriptor.finishInitialization(
							collectionDescriptor,
							bootValueMapping,
							indexEntityType.getRHSUniqueKeyPropertyName(),
							creationProcess
					)
			);

			return indexDescriptor;
		}

		throw new UnsupportedOperationException(
				"Support for plural attributes with index type [" + bootMapKeyDescriptor + "] not yet implemented"
		);
	}

	private static CollectionPart interpretElement(
			Collection bootDescriptor,
			String tableExpression,
			CollectionPersister collectionDescriptor,
			String sqlAliasStem,
			MappingModelCreationProcess creationProcess) {
		final Value element = bootDescriptor.getElement();

		if ( element instanceof BasicValue basicElement ) {
			final var selectableMapping = SelectableMappingImpl.from(
					tableExpression,
					basicElement.getSelectables().get( 0 ),
					basicElement.getSelectables().get( 0 ).isFormula()
							? getCollectionPropertyPath( collectionDescriptor )
							: null,
					null,
					basicElement.resolve().getJdbcMapping(),
					basicElement.isColumnInsertable( 0 ),
					basicElement.isColumnUpdateable( 0 ),
					basicElement.isPartitionKey(),
					true, // element collection does not support null elements
					creationProcess.getCreationContext()
			);
			return new BasicValuedCollectionPart(
					collectionDescriptor,
					CollectionPart.Nature.ELEMENT,
					selectableMapping
			);
		}

		if ( element instanceof Component component ) {
			final var compositeType = (CompositeType) collectionDescriptor.getElementType();
			final var mappingType = EmbeddableMappingTypeImpl.from(
					component,
					compositeType,
					component.getColumnInsertability(),
					component.getColumnUpdateability(),
					embeddableMappingType -> new EmbeddedCollectionPart(
							creationProcess.getCreationContext().getServiceRegistry().requireService( PropertyAccessorService.class ),
							collectionDescriptor,
							CollectionPart.Nature.ELEMENT,
							embeddableMappingType,
							// parent-injection
							component.getParentProperty(),
							tableExpression,
							sqlAliasStem
					),
					creationProcess
			);
			return (CollectionPart) mappingType.getEmbeddedValueMapping();
		}

		if ( element instanceof Any anyBootMapping ) {
			return new DiscriminatedCollectionPart(
					CollectionPart.Nature.ELEMENT,
					collectionDescriptor,
					creationProcess.getCreationContext().getTypeConfiguration()
							.getJavaTypeRegistry().resolveDescriptor( Object.class ),
					anyBootMapping,
					anyBootMapping.getType(),
					creationProcess
			);
		}

		if ( element instanceof OneToMany || element instanceof ToOne ) {
			final var elementEntityType = (EntityType) collectionDescriptor.getElementType();
			final var associatedEntity =
					creationProcess.getEntityPersister( elementEntityType.getAssociatedEntityName() );

			final EntityCollectionPart elementDescriptor;
			if ( element instanceof OneToMany oneToMany ) {
				elementDescriptor = new OneToManyCollectionPart(
						CollectionPart.Nature.ELEMENT,
						bootDescriptor,
						collectionDescriptor,
						associatedEntity,
						oneToMany.getNotFoundAction(),
						creationProcess
				);
			}
			else if ( element instanceof ManyToOne manyToOne ) {
				elementDescriptor = new ManyToManyCollectionPart(
						CollectionPart.Nature.ELEMENT,
						bootDescriptor,
						collectionDescriptor,
						associatedEntity,
						manyToOne.getNotFoundAction(),
						creationProcess
				);
			}
			else {
				throw new AssertionFailure( "Unexpected association type" );
			}

			creationProcess.registerInitializationCallback(
					"PluralAttributeMapping( " + elementDescriptor.getNavigableRole() + ") - element descriptor",
					() -> elementDescriptor.finishInitialization(
							collectionDescriptor,
							bootDescriptor,
							elementEntityType.getRHSUniqueKeyPropertyName(),
							creationProcess
					)
			);

			return elementDescriptor;
		}

		throw new UnsupportedOperationException(
				"Unexpected plural-attribute element type : " + element.getClass().getName()
		);
	}

	public static EmbeddedAttributeMapping createInverseModelPart(
			EmbeddableValuedModelPart modelPart,
			@Nullable ManagedMappingType keyDeclaringType,
			TableGroupProducer declaringTableGroupProducer,
			SelectableMappings selectableMappings,
			MappingModelCreationProcess creationProcess) {
		final var embeddableTypeDescriptor = modelPart.getEmbeddableTypeDescriptor();
		if ( modelPart instanceof NonAggregatedIdentifierMapping nonAggregatedIdentifierMapping ) {
			return new InverseNonAggregatedIdentifierMapping(
					keyDeclaringType,
					declaringTableGroupProducer,
					selectableMappings,
					nonAggregatedIdentifierMapping,
					embeddableTypeDescriptor,
					creationProcess
			);
		}
		else if ( modelPart instanceof VirtualModelPart ) {
			return new VirtualEmbeddedAttributeMapping(
					keyDeclaringType,
					declaringTableGroupProducer,
					selectableMappings,
					modelPart,
					embeddableTypeDescriptor,
					creationProcess
			);
		}
		else {
			return new EmbeddedAttributeMapping(
					keyDeclaringType,
					declaringTableGroupProducer,
					selectableMappings,
					modelPart,
					embeddableTypeDescriptor,
					creationProcess
			);
		}
	}

	public static Expression buildColumnReferenceExpression(
			@Nullable TableGroup tableGroup,
			ModelPart modelPart,
			@Nullable SqlExpressionResolver sqlExpressionResolver,
			SessionFactoryImplementor sessionFactory) {
		final int jdbcTypeCount = modelPart.getJdbcTypeCount();
		if ( modelPart instanceof EmbeddableValuedModelPart ) {
			final List<ColumnReference> columnReferences = new ArrayList<>( jdbcTypeCount );
			modelPart.forEachSelectable(
					(columnIndex, selection) -> {
						final String qualifier = tableGroup == null
								? selection.getContainingTableExpression()
								: tableGroup.resolveTableReference( selection.getContainingTableExpression() )
										.getIdentificationVariable();
						final ColumnReference colRef;
						if ( sqlExpressionResolver == null ) {
							colRef = new ColumnReference( qualifier, selection );
						}
						else {
							colRef = (ColumnReference) sqlExpressionResolver.resolveSqlExpression(
									createColumnReferenceKey( qualifier, selection ),
									sqlAstProcessingState -> new ColumnReference( qualifier, selection )
							);
						}
						columnReferences.add( colRef );
					}
			);
			return new SqlTuple( columnReferences, modelPart );
		}
		else {
			final var basicPart = castNonNull( modelPart.asBasicValuedModelPart() );
			final String qualifier =
					tableGroup == null
							? basicPart.getContainingTableExpression()
							: tableGroup.resolveTableReference( basicPart.getContainingTableExpression() )
									.getIdentificationVariable();
			if ( sqlExpressionResolver == null ) {
				return new ColumnReference( qualifier, basicPart );
			}
			else {
				return sqlExpressionResolver.resolveSqlExpression(
						createColumnReferenceKey( qualifier, basicPart ),
						sqlAstProcessingState -> new ColumnReference( qualifier, basicPart )
				);
			}
		}
	}

	@Nullable
	public static BasicType<?> resolveAggregateColumnBasicType(
			MappingModelCreationProcess creationProcess,
			NavigableRole navigableRole,
			Column column) {
		if ( column instanceof AggregateColumn aggregateColumn ) {
			final var component = aggregateColumn.getComponent();
			final var embeddableRole = navigableRole.append( CollectionPart.Nature.ELEMENT.getName() );
			final var mappingType = EmbeddableMappingTypeImpl.from(
					component,
					component.getType(),
					component.getColumnInsertability(),
					component.getColumnUpdateability(),
					inflightDescriptor -> new EmbeddableValuedModelPart() {
						@Nonnull
						@Override
						public EmbeddableMappingType getEmbeddableTypeDescriptor() {
							return inflightDescriptor;
						}

						@Nonnull
						@Override
						public SqlTuple toSqlExpression(
								@Nonnull TableGroup tableGroup,
								@Nonnull Clause clause,
								@Nonnull SqmToSqlAstConverter walker,
								@Nonnull SqlAstCreationState sqlAstCreationState) {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support toSqlExpression" );
						}

						@Nonnull
						@Override
						public String getContainingTableExpression() {
							return "";
						}

						@Override
						public SqlAstJoinType getDefaultSqlAstJoinType(TableGroup parentTableGroup) {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support getDefaultSqlAstJoinType" );
						}

						@Override
						public boolean isSimpleJoinPredicate(Predicate predicate) {
							return predicate == null;
						}

						@Override
						public TableGroupJoin createTableGroupJoin(
								NavigablePath navigablePath,
								TableGroup lhs,
								@Nullable String explicitSourceAlias,
								@Nullable SqlAliasBase explicitSqlAliasBase,
								@Nullable SqlAstJoinType sqlAstJoinType,
								boolean fetched,
								boolean addsPredicate,
								SqlAstCreationState creationState) {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support createTableGroupJoin" );
						}

						@Override
						public TableGroup createRootTableGroupJoin(
								NavigablePath navigablePath,
								TableGroup lhs,
								@Nullable String explicitSourceAlias,
								@Nullable SqlAliasBase explicitSqlAliasBase,
								@Nullable SqlAstJoinType sqlAstJoinType,
								boolean fetched,
								@Nullable Consumer<Predicate> predicateConsumer,
								SqlAstCreationState creationState) {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support createRootTableGroupJoin" );
						}

						@Override
						public String getSqlAliasStem() {
							return "";
						}

						@Override
						public String getFetchableName() {
							return CollectionPart.Nature.ELEMENT.getName();
						}

						@Override
						public int getFetchableKey() {
							return 0;
						}

						@Override
						public FetchOptions getMappedFetchOptions() {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support getMappedFetchOptions" );
						}

						@Nullable
						@Override
						public Fetch generateFetch(
								FetchParent fetchParent,
								NavigablePath fetchablePath,
								FetchTiming fetchTiming,
								boolean selected,
								String resultVariable,
								DomainResultCreationState creationState) {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support generateFetch" );
						}

						@Nonnull
						@Override
						public NavigableRole getNavigableRole() {
							return embeddableRole;
						}

						@Nonnull
						@Override
						public String getPartName() {
							return CollectionPart.Nature.ELEMENT.getName();
						}

						@Nonnull
						@Override
						public MappingType getPartMappingType() {
							return inflightDescriptor;
						}

						@Nonnull
						@Override
						public <T> DomainResult<T> createDomainResult(
								@Nonnull NavigablePath navigablePath,
								@Nonnull TableGroup tableGroup,
								@Nullable String resultVariable,
								@Nonnull DomainResultCreationState creationState) {
							throw new UnsupportedOperationException( "Aggregate type resolution does not support createDomainResult" );
						}

						@Override
						public void applySqlSelections(
								@Nonnull NavigablePath navigablePath,
								@Nonnull TableGroup tableGroup,
								@Nonnull DomainResultCreationState creationState) {

						}

						@Override
						public void applySqlSelections(
								@Nonnull NavigablePath navigablePath,
								@Nonnull TableGroup tableGroup,
								@Nonnull DomainResultCreationState creationState,
								@Nonnull BiConsumer<SqlSelection, JdbcMapping> selectionConsumer) {

						}

						@Nullable
						@Override
						public EntityMappingType findContainingEntityMapping() {
							return null;
						}
					},
					creationProcess
			);
			return (BasicType<?>) castNonNull( mappingType.getAggregateMapping() ).getJdbcMapping();
		}
		return null;
	}

	private static class CollectionMappingTypeImpl<T> implements CollectionMappingType<T> {
		private final JavaType<T> collectionJtd;
		private final CollectionSemantics<T,?> semantics;

		public CollectionMappingTypeImpl(
				JavaType<T> collectionJtd,
				CollectionSemantics<T,?> semantics) {
			this.collectionJtd = collectionJtd;
			this.semantics = semantics;
		}

		@Nonnull
		@Override
		public CollectionSemantics<T,?> getCollectionSemantics() {
			return semantics;
		}

		@Nonnull
		@Override
		public JavaType<T> getMappedJavaType() {
			return collectionJtd;
		}
	}

	/**
	 * For Hibernate Reactive
	 */
	public static ToOneAttributeMapping buildSingularAssociationAttributeMapping(
			String attrName,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			ManagedMappingType declaringType,
			EntityPersister declaringEntityPersister,
			EntityType attrType,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			MappingModelCreationProcess creationProcess) {
		return buildSingularAssociationAttributeMapping(
				attrName,
				navigableRole,
				stateArrayPosition,
				fetchableIndex,
				bootProperty,
				declaringType,
				declaringEntityPersister,
				attrType,
				propertyAccess,
				cascadeStyle,
				creationProcess,
				Function.identity()
		);
	}

	public static ToOneAttributeMapping buildSingularAssociationAttributeMapping(
			String attrName,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			Property bootProperty,
			ManagedMappingType declaringType,
			EntityPersister declaringEntityPersister,
			EntityType attrType,
			PropertyAccess propertyAccess,
			CascadeStyle cascadeStyle,
			MappingModelCreationProcess creationProcess,
			Function<ToOneAttributeMapping, ToOneAttributeMapping> mappingConverter) {
		if ( bootProperty.getValue() instanceof ToOne value ) {
			final var entityPersister = creationProcess.getEntityPersister( value.getReferencedEntityName() );
			final var attributeMetadata = getAttributeMetadata(
					bootProperty,
					attrType,
					propertyAccess,
					cascadeStyle,
					creationProcess
			);

			final var type = (AssociationType) bootProperty.getType();
			final var fetchStyle =
					FetchOptionsHelper.determineFetchStyleByMetadata(
							bootProperty.getValue().getFetchStyle(),
							type,
							creationProcess
					);

			final var fetchTiming =
					fetchTiming( bootProperty, declaringType, value, entityPersister, fetchStyle, type, creationProcess );

			final var attributeMapping = mappingConverter.apply( new ToOneAttributeMapping(
					attrName,
					navigableRole,
					stateArrayPosition,
					fetchableIndex,
					value,
					attributeMetadata,
					fetchTiming,
					fetchStyle,
					entityPersister,
					declaringType,
					declaringEntityPersister,
					creationProcess.getCreationContext(),
					propertyAccess
			) );

			creationProcess.registerForeignKeyPostInitCallbacks(
					"To-one key - " + navigableRole,
					() -> MappingModelCreationHelper.interpretToOneKeyDescriptor(
							attributeMapping,
							bootProperty,
							(ToOne) bootProperty.getValue(),
							null,
							creationProcess
					)
			);
			return attributeMapping;
		}
		else {
			throw new UnsupportedOperationException( "AnyType support has not yet been implemented" );
		}
	}

	private static FetchTiming fetchTiming(
			Property bootProperty,
			ManagedMappingType declaringType,
			ToOne value,
			EntityPersister entityPersister,
			FetchStyle fetchStyle,
			AssociationType type,
			FetchOptionsHelper.AssociationPersisterResolver persisterResolver) {
		final String role = declaringType.getNavigableRole().toString() + "." + bootProperty.getName();
		final boolean lazy = value.isLazy();
		if ( lazy && entityPersister.getBytecodeEnhancementMetadata().isEnhancedForLazyLoading() ) {
			if ( value.isUnwrapProxy() ) {
				return determineFetchTiming( fetchStyle, type, lazy, role, persisterResolver );
			}
			else if ( value instanceof ManyToOne manyToOne && value.isNullable() && manyToOne.isIgnoreNotFound() ) {
				return FetchTiming.IMMEDIATE;
			}
			else {
				return determineFetchTiming( fetchStyle, type, lazy, role, persisterResolver );
			}
		}
		else if ( !lazy
				|| value instanceof OneToOne && value.isNullable()
				|| value instanceof ManyToOne manyToOne && value.isNullable() && manyToOne.isIgnoreNotFound() ) {
			if ( lazy ) {
				if ( MAPPING_MODEL_CREATION_MESSAGE_LOGGER.isTraceEnabled() ) {
					MAPPING_MODEL_CREATION_MESSAGE_LOGGER.tracef(
							"Forcing FetchTiming.IMMEDIATE for to-one association: %s.%s",
							declaringType.getNavigableRole(),
							bootProperty.getName()
					);
				}
			}
			return FetchTiming.IMMEDIATE;
		}
		else {
			return determineFetchTiming( fetchStyle, type, lazy, role, persisterResolver );
		}
	}
}
