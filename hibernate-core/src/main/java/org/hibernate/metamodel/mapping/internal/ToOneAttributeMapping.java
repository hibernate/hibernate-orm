package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;

import jakarta.annotation.Nullable;
import org.hibernate.AssertionFailure;
import org.hibernate.Hibernate;
import org.hibernate.MappingException;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.internal.FilteredAssociationState;
import org.hibernate.sql.results.graph.entity.internal.RestrictedForeignKeyResult;
import org.hibernate.temporal.TemporalTableStrategy;
import org.hibernate.engine.FetchStyle;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.spi.IndexedConsumer;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.internal.util.collections.ArrayHelper;
import org.hibernate.loader.ast.internal.ToOneVisibilityLoader;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.metamodel.UnsupportedMappingException;
import org.hibernate.metamodel.mapping.AssociationKey;
import org.hibernate.metamodel.mapping.AttributeMetadata;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.CompositeIdentifierMapping;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityAssociationMapping;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.metamodel.mapping.MappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.mapping.SingleAttributeIdentifierMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.VirtualModelPart;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.persister.collection.AbstractCollectionPersister;
import org.hibernate.persister.entity.EntityNameUse;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.JoinedSubclassEntityPersister;
import org.hibernate.persister.entity.SingleTableEntityPersister;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.spi.EntityIdentifierNavigablePath;
import org.hibernate.metamodel.mapping.internal.CurrentState.TargetRead;
import org.hibernate.spi.NavigablePath;
import org.hibernate.spi.TreatedNavigablePath;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.creation.FromClauseAccess;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;
import org.hibernate.sql.ast.spi.creation.SqlAliasStemHelper;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.creation.SqlAstQueryNodeProcessingState;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.query.from.CorrelatedTableGroup;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.MappedByTableGroup;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoinProducer;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateCollector;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchOptions;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.embeddable.EmbeddableResultGraphNode;
import org.hibernate.sql.results.graph.embeddable.EmbeddableValuedFetchable;
import org.hibernate.sql.results.graph.entity.EntityFetch;
import org.hibernate.sql.results.graph.entity.EntityValuedFetchable;
import org.hibernate.sql.results.graph.entity.internal.EntityDelayedFetchImpl;
import org.hibernate.sql.results.graph.entity.internal.EntityFetchJoinedImpl;
import org.hibernate.sql.results.graph.entity.internal.EntityFetchSelectImpl;
import org.hibernate.sql.results.internal.NullValueAssembler;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.sql.results.internal.domain.CircularBiDirectionalFetchImpl;
import org.hibernate.sql.results.internal.domain.CircularFetchImpl;
import org.hibernate.type.ComponentType;
import org.hibernate.type.EmbeddedComponentType;
import org.hibernate.type.EntityType;
import org.hibernate.type.Type;
import org.hibernate.type.descriptor.java.JavaType;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.hibernate.metamodel.mapping.internal.CurrentState.hasHistory;
import static org.hibernate.metamodel.mapping.internal.CurrentState.ownerRevision;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.createInverseModelPart;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getTableIdentifierExpression;
import static org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping.Cardinality.LOGICAL_ONE_TO_ONE;
import static org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping.Cardinality.MANY_TO_ONE;
import static org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping.Cardinality.ONE_TO_ONE;

/**
 * @author Steve Ebersole
 */
public class ToOneAttributeMapping
		extends AbstractSingularAttributeMapping
		implements EntityValuedFetchable, EntityAssociationMapping, TableGroupJoinProducer,
		LazyTableGroup.ParentTableGroupUseChecker {

	public enum Cardinality {
		ONE_TO_ONE,
		MANY_TO_ONE,
		LOGICAL_ONE_TO_ONE
	}

	private final NavigableRole navigableRole;

	private final String sqlAliasStem;
	// The nullability of the actual FK column
	private final boolean isNullable;
	private final boolean isLazy;
	/*
	The nullability of the table on which the FK column is located
	Note that this can be null although the FK column is not nullable e.g. in the case of a join table

	@Entity
	public class Entity1 {
		@OneToOne
		@JoinTable(name = "key_table")
		Entity2 association;
	}

	Here the join to "key_table" is nullable, but the FK column is not null.
	Choosing an inner join for the association would be wrong though, because of the nullability of the key table,
	hence this flag is also controlling the default join type.
	 */
	private final boolean isKeyTableNullable;
	private final boolean isInternalLoadNullable;
	@Nullable private final NotFoundAction notFoundAction;
	private final boolean unwrapProxy;
	private final boolean isOptional;
	private final EntityMappingType entityMappingType;
	private final ToOneRestrictions restrictions;
	private volatile @Nullable ToOneVisibilityLoader visibilityLoader;

	@Nullable private final String referencedPropertyName;
	private final String targetKeyPropertyName;
	private final Set<String> targetKeyPropertyNames;

	private final Cardinality cardinality;
	private final boolean hasJoinTable;
	/*
	Capture the other side's name of a possibly bidirectional association to allow resolving circular fetches.
	It may be null if the referenced property is a non-entity.
	 */
	@Nullable private final SelectablePath bidirectionalAttributePath;
	private final TableGroupProducer declaringTableGroupProducer;

	@SuppressWarnings("NullAway.Init") // Assigned during mapping model initialization.
	private ForeignKeyDescriptor foreignKeyDescriptor;
	@SuppressWarnings("NullAway.Init") // Assigned during mapping model initialization.
	private ForeignKeyDescriptor.Nature sideNature;
	@SuppressWarnings("NullAway.Init") // Assigned during mapping model initialization.
	private String identifyingColumnsTableExpression;
	private boolean canUseParentTableGroup;
	private @Nullable EmbeddableValuedModelPart circularFetchModelPart;

	private final TemporalTableStrategy temporalTableStrategy;
	/**
	 * For Hibernate Reactive
	 */
	protected ToOneAttributeMapping(ToOneAttributeMapping original) {
		super( original );
		navigableRole = original.navigableRole;
		isInternalLoadNullable = original.isInternalLoadNullable;
		notFoundAction = original.notFoundAction;
		unwrapProxy = original.unwrapProxy;
		isOptional = original.isOptional;
		entityMappingType = original.entityMappingType;
		restrictions = original.restrictions;
		referencedPropertyName = original.referencedPropertyName;
		targetKeyPropertyName = original.targetKeyPropertyName;
		cardinality = original.cardinality;
		hasJoinTable = original.hasJoinTable;
		bidirectionalAttributePath = original.bidirectionalAttributePath;
		declaringTableGroupProducer = original.declaringTableGroupProducer;
		isKeyTableNullable = original.isKeyTableNullable;
		sqlAliasStem = original.sqlAliasStem;
		targetKeyPropertyNames = original.targetKeyPropertyNames;
		isNullable = original.isNullable;
		isLazy = original.isLazy;
		foreignKeyDescriptor = original.foreignKeyDescriptor;
		sideNature = original.sideNature;
		identifyingColumnsTableExpression = original.identifyingColumnsTableExpression;
		canUseParentTableGroup = original.canUseParentTableGroup;
		temporalTableStrategy = original.temporalTableStrategy;
	}

	public ToOneAttributeMapping(
			String name,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			ToOne bootValue,
			AttributeMetadata attributeMetadata,
			FetchOptions mappedFetchOptions,
			EntityMappingType entityMappingType,
			ManagedMappingType declaringType,
			EntityPersister declaringEntityPersister,
			PropertyAccess propertyAccess) {
		this(
				name,
				navigableRole,
				stateArrayPosition,
				fetchableIndex,
				bootValue,
				attributeMetadata,
				mappedFetchOptions.getTiming(),
				mappedFetchOptions.getStyle(),
				entityMappingType,
				declaringType,
				declaringEntityPersister,
				propertyAccess
		);
	}

	public ToOneAttributeMapping(
			String name,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			ToOne bootValue,
			AttributeMetadata attributeMetadata,
			FetchTiming mappedFetchTiming,
			FetchStyle mappedFetchStyle,
			EntityMappingType entityMappingType,
			ManagedMappingType declaringType,
			EntityPersister declaringEntityPersister,
			PropertyAccess propertyAccess) {
		super(
				name,
				stateArrayPosition,
				fetchableIndex,
				attributeMetadata,
				adjustFetchTiming( mappedFetchTiming, bootValue ),
				mappedFetchStyle,
				declaringType,
				propertyAccess
		);


		temporalTableStrategy =
				declaringEntityPersister.getFactory()
						.getSessionFactoryOptions().getTemporalTableStrategy();

		if ( entityMappingType.getRepresentationStrategy().getMode() == RepresentationMode.POJO ) {
			// validate the type.
			var declaredType = propertyAccess.getGetter().getReturnTypeClass();
			if ( !Object.class.equals( declaredType ) ) {
				final var targetType = entityMappingType.getMappedJavaType().getJavaTypeClass();
				if ( !declaredType.isAssignableFrom( targetType ) ) {
					throw new MappingException(
							String.format(
									Locale.ROOT,
									"To-one mapping [%s.%s] was mapped with targetEntity=`%s`, but the attribute is declared as `%s`",
									castNonNull( declaringType.getNavigableRole() ).getFullPath(),
									name,
									targetType.getName(),
									declaredType.getName()
							)
					);
				}
			}
		}

		sqlAliasStem = SqlAliasStemHelper.INSTANCE.generateStemFromAttributeName( name );
		isNullable = bootValue.isNullable();
		isLazy = navigableRole.getParent().getParent() == null
					&& declaringEntityPersister.getBytecodeEnhancementMetadata()
							.getLazyAttributesMetadata()
							.isLazyAttribute( name );
		referencedPropertyName = bootValue.getReferencedPropertyName();
		unwrapProxy = bootValue.isUnwrapProxy();
		this.entityMappingType = entityMappingType;
		restrictions = ToOneRestrictions.create( bootValue, entityMappingType );

		this.navigableRole = navigableRole;
		declaringTableGroupProducer = resolveDeclaringTableGroupProducer(
				declaringEntityPersister,
				navigableRole
		);
		if ( bootValue instanceof ManyToOne manyToOne ) {
			notFoundAction = manyToOne.getNotFoundAction();
			cardinality =
					manyToOne.isLogicalOneToOne()
							? LOGICAL_ONE_TO_ONE
							: MANY_TO_ONE;
			final var entityBinding =
					manyToOne.getMetadata()
							.getEntityBinding( manyToOne.getReferencedEntityName() );
			if ( referencedPropertyName == null ) {
				SelectablePath bidirectionalAttributeName = null;
				final String propertyName = bootValue.getPropertyName();
				final String propertyPath = propertyName == null ? name : propertyName;
				if ( cardinality == LOGICAL_ONE_TO_ONE ) {
					boolean hasJoinTable = false;
					// Handle join table cases
					for ( var join : entityBinding.getJoinClosure() ) {
						if ( join.getPersistentClass().getEntityName().equals( entityBinding.getEntityName() )
								&& join.getPropertySpan() == 1
								&& join.getTable() == manyToOne.getTable()
								&& equal( join.getKey(), manyToOne ) ) {
							bidirectionalAttributeName = SelectablePath.parse(
									join.getProperties().get(0).getName()
							);
							hasJoinTable = true;
							break;
						}
					}
					// Simple one-to-one mapped by cases
					if ( bidirectionalAttributeName == null ) {
						bidirectionalAttributeName = findBidirectionalOneToOneAttributeName(
								propertyPath,
								declaringType,
								null,
								entityBinding.getPropertyClosure()
						);
					}
					this.hasJoinTable = hasJoinTable;
				}
				else {
					this.hasJoinTable = false;
					bidirectionalAttributeName =
							findBidirectionalOneToManyAttributeName(
									propertyPath,
									declaringType,
									null,
									entityBinding.getPropertyClosure()
							);
				}
				bidirectionalAttributePath = bidirectionalAttributeName;
			}
			else {
				// Only set the bidirectional attribute name if the referenced property can actually be circular i.e. an entity type
				final var property = entityBinding.getProperty( referencedPropertyName );
				hasJoinTable =
						cardinality == LOGICAL_ONE_TO_ONE
								&& property != null
								&& property.getValue() instanceof ManyToOne manyToOneValue
								&& manyToOneValue.isLogicalOneToOne();
				bidirectionalAttributePath =
						property != null && property.getValue().getType() instanceof EntityType
								? SelectablePath.parse( referencedPropertyName )
								: null;
			}
			if ( bootValue.isNullable() ) {
				isKeyTableNullable = true;
			}
			else {
				final String targetTableName =
						getTableIdentifierExpression( manyToOne.getTable(),
								declaringEntityPersister.getFactory() );
				if ( CollectionPart.Nature.fromNameExact( navigableRole.getParent().getLocalName() ) != null ) {
					// * the to-one's parent is directly a collection element or index
					// * therefore, its parent-parent should be the collection itself
					final String path =
							navigableRole.getParent().getParent().getFullPath()
									.substring( declaringEntityPersister.getNavigableRole().getFullPath().length() + 1 );
					final var pluralAttribute = (PluralAttributeMapping) declaringEntityPersister.findByPath( path );
					assert pluralAttribute != null;

					final var persister =
							(AbstractCollectionPersister)
									castNonNull( pluralAttribute ).getCollectionDescriptor();
					isKeyTableNullable = !persister.getTableName().equals( targetTableName );
				}
				else {
					final int tableIndex = ArrayHelper.indexOf(
							declaringEntityPersister.getTableNames(),
							targetTableName
					);
					isKeyTableNullable = declaringEntityPersister.isNullableTable( tableIndex );
				}
			}
			isOptional = manyToOne.isIgnoreNotFound();
			isInternalLoadNullable = ( isNullable && bootValue.isForeignKeyEnabled() ) || hasNotFoundAction();
		}
		else {
			assert bootValue instanceof OneToOne;
			cardinality = ONE_TO_ONE;
			hasJoinTable = false;

			/*
				The otherSidePropertyName value is used to determine bidirectionality based on the navigablePath string

				e.g.

				class Card{
					@OneToMany( mappedBy = "card")
					Set<CardField> fields;
				}

				class CardField{
					@ManyToOne(optional = false)
					Card card;

					@ManyToOne(optional = false)
					Card card1;
				}

				NavigablePath(CardField.card.fields)  fields is consideredBidirectional
				NavigablePath(CardField.card1.fields) fields is NOT bidirectional

				e.g. Embeddable case

				class Card{
					@OneToMany( mappedBy = "primaryKey.card")
					Set<CardField> fields;
				}

				class CardField{
					@EmbeddedId
					PrimaryKey primaryKey;
				}

				@Embeddable
				class PrimaryKey implements Serializable {
					@ManyToOne(optional = false)
					Card card;
				}

				in such case the mappedBy is "primaryKey.card"
				the navigable path is NavigablePath(Card.fields.{element}.{id}.card) and it does not contain the "primaryKey" part,
				so in order to recognize the bidirectionality the "primaryKey." is removed from the otherSidePropertyName value.
			 */
			final var oneToOne = (OneToOne) bootValue;
			final String mappedByProperty = oneToOne.getMappedByProperty();
			bidirectionalAttributePath =
					mappedByProperty == null
							? SelectablePath.parse( referencedPropertyName )
							: SelectablePath.parse( mappedByProperty );
			notFoundAction = null;
			isKeyTableNullable = isNullable();
			isOptional = !bootValue.isConstrained();
			isInternalLoadNullable = isNullable();
		}

		if ( entityMappingType.getSoftDeleteMapping() != null
				// cannot be lazy
				&& getTiming() == FetchTiming.DELAYED ) {
			throw new UnsupportedMappingException( String.format(
					Locale.ROOT,
					"To-one attribute (%s.%s) cannot be mapped as LAZY as its associated entity is defined with @SoftDelete",
					declaringType.getPartName(),
					getAttributeName()
			) );
		}

		if ( referencedPropertyName == null ) {
			final Set<String> targetKeyPropertyNames = new HashSet<>( 2 );
			targetKeyPropertyNames.add( EntityIdentifierMapping.ID_ROLE_NAME );
			final var entityBinding =
					bootValue.getBuildingContext().getMetadataCollector()
							.getEntityBinding( entityMappingType.getEntityName() );
			final var identifierMapper = entityBinding.getIdentifierMapper();
			final var propertyType =
					identifierMapper == null
							? entityBinding.getIdentifier().getType()
							: identifierMapper.getType();
			if ( entityBinding.getIdentifierProperty() == null ) {
				if ( propertyType instanceof ComponentType compositeType
						&& compositeType.isEmbedded()
						&& compositeType.getPropertyNames().length == 1 ) {
					targetKeyPropertyName = compositeType.getPropertyNames()[0];
					addPrefixedPropertyPaths(
							targetKeyPropertyNames,
							targetKeyPropertyName,
							compositeType.getSubtypes()[0],
							declaringEntityPersister.getFactory()
					);
					addPrefixedPropertyNames(
							targetKeyPropertyNames,
							EntityIdentifierMapping.ID_ROLE_NAME,
							propertyType,
							declaringEntityPersister.getFactory()
					);
				}
				else {
					targetKeyPropertyName = EntityIdentifierMapping.ID_ROLE_NAME;
					addPrefixedPropertyPaths(
							targetKeyPropertyNames,
							null,
							propertyType,
							declaringEntityPersister.getFactory()
					);
				}
			}
			else {
				targetKeyPropertyName = entityBinding.getIdentifierProperty().getName();
				addPrefixedPropertyPaths(
						targetKeyPropertyNames,
						targetKeyPropertyName,
						propertyType,
						declaringEntityPersister.getFactory()
				);
			}
			this.targetKeyPropertyNames = targetKeyPropertyNames;
		}
		else {
			final var entityBinding =
					bootValue.getBuildingContext().getMetadataCollector()
							.getEntityBinding( entityMappingType.getEntityName() );
			final var propertyType =
					entityBinding.getRecursiveProperty( referencedPropertyName )
							.getType();
			if ( bootValue.isReferenceToPrimaryKey() ) {
				this.targetKeyPropertyName = referencedPropertyName;
				final Set<String> targetKeyPropertyNames = new HashSet<>( 3 );
				addPrefixedPropertyNames(
						targetKeyPropertyNames,
						targetKeyPropertyName,
						propertyType,
						declaringEntityPersister.getFactory()
				);
				addPrefixedPropertyNames(
						targetKeyPropertyNames,
						null,
						bootValue.getType(),
						declaringEntityPersister.getFactory()
				);
				this.targetKeyPropertyNames = targetKeyPropertyNames;
			}
			else {
				if ( propertyType instanceof ComponentType compositeType
						&& compositeType.isEmbedded()
						&& compositeType.getPropertyNames().length == 1 ) {
					final Set<String> targetKeyPropertyNames = new HashSet<>( 2 );
					this.targetKeyPropertyName = compositeType.getPropertyNames()[0];
					addPrefixedPropertyPaths(
							targetKeyPropertyNames,
							targetKeyPropertyName,
							compositeType.getSubtypes()[0],
							declaringEntityPersister.getFactory()
					);
					addPrefixedPropertyNames(
							targetKeyPropertyNames,
							EntityIdentifierMapping.ID_ROLE_NAME,
							propertyType,
							declaringEntityPersister.getFactory()
					);
					this.targetKeyPropertyNames = targetKeyPropertyNames;
				}
				else {
					final Set<String> targetKeyPropertyNames = new HashSet<>( 2 );
					this.targetKeyPropertyName = referencedPropertyName;
					final String mapsIdAttributeName =
							findMapsIdPropertyName( entityMappingType, referencedPropertyName );
					// If there is a "virtual property" for a non-PK join mapping,
					// we try to see if the columns match the primary key columns
					// and if so, we add the primary key property name as target
					// key property
					if ( mapsIdAttributeName != null ) {
						addPrefixedPropertyPaths(
								targetKeyPropertyNames,
								mapsIdAttributeName,
								entityMappingType.getEntityPersister().getIdentifierType(),
								declaringEntityPersister.getFactory()
						);
					}
					addPrefixedPropertyNames(
							targetKeyPropertyNames,
							targetKeyPropertyName,
							propertyType,
							declaringEntityPersister.getFactory()
					);
					addPrefixedPropertyNames(
							targetKeyPropertyNames,
							ForeignKeyDescriptor.PART_NAME,
							propertyType,
							declaringEntityPersister.getFactory()
					);
					this.targetKeyPropertyNames = targetKeyPropertyNames;
				}
			}
		}
	}

	@Nullable
	private static SelectablePath findBidirectionalOneToManyAttributeName(
			String propertyPath,
			ManagedMappingType declaringType,
			@Nullable SelectablePath parentSelectablePath,
			java.util.Collection<Property> properties) {
		for ( var property : properties ) {
			final var value = property.getValue();
			if ( value instanceof Component component ) {
				final var bidirectionalAttributeName =
						findBidirectionalOneToManyAttributeName(
								propertyPath,
								declaringType,
								parentSelectablePath == null
										? SelectablePath.parse( property.getName() )
										: parentSelectablePath.append( property.getName() ),
								component.getProperties()
						);
				if ( bidirectionalAttributeName != null ) {
					return bidirectionalAttributeName;
				}
			}
			if ( value instanceof Collection collection ) {
				if ( propertyPath.equals( collection.getMappedByProperty() )
						&& collection.getElement().getType().getName()
								.equals( declaringType.getJavaType().getTypeName() ) ) {
					return parentSelectablePath == null
							? SelectablePath.parse( property.getName() )
							: parentSelectablePath.append( property.getName() );
				}
			}
		}
		return null;
	}

	@Nullable
	private SelectablePath findBidirectionalOneToOneAttributeName(
			String propertyPath,
			ManagedMappingType declaringType,
			@Nullable SelectablePath parentSelectablePath,
			java.util.Collection<Property> properties) {
		for ( var property : properties ) {
			final var value = property.getValue();
			if ( value instanceof Component component ) {
				final var bidirectionalAttributeName =
						findBidirectionalOneToOneAttributeName(
								propertyPath,
								declaringType,
								parentSelectablePath == null
										? SelectablePath.parse( property.getName() )
										: parentSelectablePath.append( property.getName() ),
								component.getProperties()
						);
				if ( bidirectionalAttributeName != null ) {
					return bidirectionalAttributeName;
				}
			}
			else if ( value instanceof OneToOne oneToOne ) {
				if ( castNonNull( declaringTableGroupProducer.getNavigableRole() ).getLocalName()
								.equals( oneToOne.getReferencedEntityName() )
						&& propertyPath.equals( oneToOne.getMappedByProperty() )
						&& oneToOne.getReferencedEntityName()
								.equals( declaringType.getJavaType().getTypeName() ) ) {
					return parentSelectablePath == null
							? SelectablePath.parse( property.getName() )
							: parentSelectablePath.append( property.getName() );
				}
			}
		}
		return null;
	}

	private static FetchTiming adjustFetchTiming(
			FetchTiming mappedFetchTiming,
			ToOne bootValue) {
		return bootValue instanceof ManyToOne manyToOne
			&& manyToOne.getNotFoundAction() != null
				? FetchTiming.IMMEDIATE
				: mappedFetchTiming;
	}

	private static TableGroupProducer resolveDeclaringTableGroupProducer(
			EntityPersister declaringEntityPersister, NavigableRole navigableRole) {
		// Also handle cases where a collection contains an embeddable,
		// that contains an association
		NavigableRole parentRole = navigableRole.getParent();
		String collectionRole = null;
		do {
			final var nature = CollectionPart.Nature.fromNameExact( parentRole.getLocalName() );
			if ( nature != null ) {
				collectionRole = parentRole.getParent().getFullPath();
				break;
			}
			parentRole = parentRole.getParent();
		} while (parentRole != null);

		if ( collectionRole != null ) {
			// This is a collection part i.e. to-many association
			return declaringEntityPersister.getFactory().getMappingMetamodel()
					.findCollectionDescriptor( collectionRole )
					.getAttributeMapping();
		}
		// This is a simple to-one association
		return declaringEntityPersister;
	}

	private ToOneAttributeMapping(
			ToOneAttributeMapping original,
			ManagedMappingType declaringType,
			TableGroupProducer declaringTableGroupProducer) {
		super(
				original.getAttributeName(),
				original.getStateArrayPosition(),
				original.getFetchableKey(),
				original.getAttributeMetadata(),
				original,
				declaringType,
				original.getPropertyAccess()
		);
		this.navigableRole = original.navigableRole;
		this.sqlAliasStem = original.sqlAliasStem;
		this.isNullable = original.isNullable;
		this.isLazy = original.isLazy;
		this.isKeyTableNullable = original.isKeyTableNullable;
		this.isOptional = original.isOptional;
		this.notFoundAction = original.notFoundAction;
		this.unwrapProxy = original.unwrapProxy;
		this.entityMappingType = original.entityMappingType;
		restrictions = original.restrictions;
		this.referencedPropertyName = original.referencedPropertyName;
		this.targetKeyPropertyName = original.targetKeyPropertyName;
		this.targetKeyPropertyNames = original.targetKeyPropertyNames;
		this.cardinality = original.cardinality;
		this.hasJoinTable = original.hasJoinTable;
		this.bidirectionalAttributePath = original.bidirectionalAttributePath;
		this.declaringTableGroupProducer = declaringTableGroupProducer;
		this.isInternalLoadNullable = original.isInternalLoadNullable;
		this.temporalTableStrategy = original.temporalTableStrategy;
	}

	private static boolean equal(Value lhsValue, Value rhsValue) {
		final var lhsColumns = lhsValue.getSelectables();
		final var rhsColumns = rhsValue.getSelectables();
		if ( lhsColumns.size() != rhsColumns.size() ) {
			return false;
		}
		else {
			for ( int i=0; i<lhsColumns.size(); i++ ) {
				final var lhs = lhsColumns.get( i );
				final var rhs = rhsColumns.get( i );
				if ( !lhs.getText().equals( rhs.getText() ) ) {
					return false;
				}
			}
			return true;
		}
	}

	@Nullable
	static String findMapsIdPropertyName(EntityMappingType entityMappingType, String referencedPropertyName) {
		final var persister = entityMappingType.getEntityPersister();
		return Arrays.equals( persister.getIdentifierColumnNames(),
					persister.getPropertyColumnNames( referencedPropertyName ) )
				? persister.getIdentifierPropertyName()
				: null;
	}

	public static void addPrefixedPropertyPaths(
			Set<String> targetKeyPropertyNames,
			@Nullable String prefix,
			Type type,
			SessionFactoryImplementor factory) {
		addPrefixedPropertyNames(
				targetKeyPropertyNames,
				prefix,
				type,
				factory
		);
		addPrefixedPropertyNames(
				targetKeyPropertyNames,
				ForeignKeyDescriptor.PART_NAME,
				type,
				factory
		);
		addPrefixedPropertyNames(
				targetKeyPropertyNames,
				EntityIdentifierMapping.ID_ROLE_NAME,
				type,
				factory
		);
	}

	public static void addPrefixedPropertyNames(
			Set<String> targetKeyPropertyNames,
			@Nullable String prefix,
			Type type,
			SessionFactoryImplementor factory) {
		if ( prefix != null ) {
			targetKeyPropertyNames.add( prefix );
		}
		if ( type instanceof ComponentType componentType ) {
			final var propertyNames = componentType.getPropertyNames();
			final var componentTypeSubtypes = componentType.getSubtypes();
			for ( int i = 0, propertyNamesLength = propertyNames.length; i < propertyNamesLength; i++ ) {
				final String newPrefix = prefix == null ? propertyNames[i] : prefix + "." + propertyNames[i];
				addPrefixedPropertyNames( targetKeyPropertyNames, newPrefix, componentTypeSubtypes[i], factory );
			}
		}
		else if ( type instanceof EntityType entityType ) {
			final var identifierOrUniqueKeyType =
					entityType.getIdentifierOrUniqueKeyType( factory.getRuntimeMetamodels() );
			final String propertyName = propertyName( factory, entityType, identifierOrUniqueKeyType );
			final String newPrefix;
			final String newPkPrefix;
			final String newFkPrefix;
			if ( prefix == null ) {
				newPrefix = propertyName;
				newPkPrefix = EntityIdentifierMapping.ID_ROLE_NAME;
				newFkPrefix = ForeignKeyDescriptor.PART_NAME;
			}
			else if ( propertyName == null ) {
				newPrefix = prefix;
				newPkPrefix = prefix + "." + EntityIdentifierMapping.ID_ROLE_NAME;
				newFkPrefix = prefix + "." + ForeignKeyDescriptor.PART_NAME;
			}
			else {
				newPrefix = prefix + "." + propertyName;
				newPkPrefix = prefix + "." + EntityIdentifierMapping.ID_ROLE_NAME;
				newFkPrefix = prefix + "." + ForeignKeyDescriptor.PART_NAME;
			}
			addPrefixedPropertyNames( targetKeyPropertyNames, newPrefix, identifierOrUniqueKeyType, factory );
			addPrefixedPropertyNames( targetKeyPropertyNames, newPkPrefix, identifierOrUniqueKeyType, factory );
			addPrefixedPropertyNames( targetKeyPropertyNames, newFkPrefix, identifierOrUniqueKeyType, factory );
			if ( identifierOrUniqueKeyType instanceof EmbeddedComponentType ) {
				final String newEmbeddedPkPrefix;
				final String newEmbeddedFkPrefix;
				if ( prefix == null ) {
					newEmbeddedPkPrefix = EntityIdentifierMapping.ID_ROLE_NAME;
					newEmbeddedFkPrefix = ForeignKeyDescriptor.PART_NAME;
				}
				else {
					newEmbeddedPkPrefix = prefix + "." + EntityIdentifierMapping.ID_ROLE_NAME;
					newEmbeddedFkPrefix = prefix + "." + ForeignKeyDescriptor.PART_NAME;
				}
				addPrefixedPropertyNames( targetKeyPropertyNames, newEmbeddedPkPrefix, identifierOrUniqueKeyType, factory );
				addPrefixedPropertyNames( targetKeyPropertyNames, newEmbeddedFkPrefix, identifierOrUniqueKeyType, factory );
			}
		}
	}

	private static @Nullable String propertyName(SessionFactoryImplementor factory, EntityType entityType, Type identifierOrUniqueKeyType) {
		if ( entityType.isReferenceToPrimaryKey() ) {
			return entityType.getAssociatedEntityPersister( factory ).getIdentifierPropertyName();
		}
		else if ( identifierOrUniqueKeyType instanceof EmbeddedComponentType ) {
			return null;
		}
		else {
			return entityType.getRHSUniqueKeyPropertyName();
		}
	}

	public ToOneAttributeMapping copy(ManagedMappingType declaringType, TableGroupProducer declaringTableGroupProducer) {
		return new ToOneAttributeMapping( this, declaringType, declaringTableGroupProducer );
	}

	@Override
	public void setForeignKeyDescriptor(ForeignKeyDescriptor foreignKeyDescriptor) {
		final ForeignKeyDescriptor.Nature sideNature;
		if ( cardinality == ONE_TO_ONE && bidirectionalAttributePath != null ) {
			// Normally the mappedBy/inverse side of a bidirectional one-to-one is the TARGET side.
			// But when the key and target tables of the descriptor are genuinely distinct (as opposed
			// to a self-referencing one-to-one, where both sides share the same table and a table-name
			// comparison can't disambiguate them) and this attribute's own table is actually the key
			// table (e.g. a reversed-direction/TO_PARENT formula-based one-to-one), this side really is
			// the KEY side, and forcing TARGET here would have it resolve the wrong table at runtime.
			final boolean distinctKeyAndTargetTables =
					!foreignKeyDescriptor.getKeyTable().equals( foreignKeyDescriptor.getTargetTable() );
			final boolean ownTableIsKeyTable = foreignKeyDescriptor.getAssociationKey().table()
					.equals( identifyingColumnsTableExpression );
			sideNature = distinctKeyAndTargetTables && ownTableIsKeyTable
					? ForeignKeyDescriptor.Nature.KEY
					: ForeignKeyDescriptor.Nature.TARGET;
		}
		else {
			sideNature = foreignKeyDescriptor.getAssociationKey().table()
				.equals( identifyingColumnsTableExpression )
					? ForeignKeyDescriptor.Nature.KEY
					: ForeignKeyDescriptor.Nature.TARGET;
		}

		setForeignKeyDescriptor( foreignKeyDescriptor, sideNature );
	}

	/**
	 * Uses the descriptor's known orientation, even when both sides share a table.
	 */
	void setForeignKeyDescriptor(
			ForeignKeyDescriptor foreignKeyDescriptor,
			ForeignKeyDescriptor.Nature sideNature) {
		assert identifyingColumnsTableExpression != null;
		this.foreignKeyDescriptor = foreignKeyDescriptor;
		this.sideNature = sideNature;

		// We can only use the parent table group if
		// 		* the FK is located there
		// 		* the association does not force a join (`@NotFound`, nullable 1-1, ...)
		// Otherwise we need to join to the associated entity table(s)
		final boolean forceJoin = hasNotFoundAction()
				|| entityMappingType.getSoftDeleteMapping() != null
				|| hasWhereRestrictions()
				|| cardinality == ONE_TO_ONE && isNullable();
		canUseParentTableGroup = ! forceJoin
				&& sideNature == ForeignKeyDescriptor.Nature.KEY
				&& declaringTableGroupProducer.containsTableReference( identifyingColumnsTableExpression );
	}

	public void setupCircularFetchModelPart(MappingModelCreationProcess creationProcess) {
		if ( sideNature == ForeignKeyDescriptor.Nature.TARGET
				&& getAssociatedEntityMappingType().getIdentifierMapping()
						instanceof CompositeIdentifierMapping identifierMapping
				&& foreignKeyDescriptor.getKeyPart() != identifierMapping ) {
			// Setup a special embeddable model part for fetching the key object for a circular fetch.
			// This is needed if the association entity nests the "inverse" toOne association in the embedded id,
			// because then, the key part of the foreign key is just a simple value instead of the expected embedded id
			// when doing delayed creation/querying of target entities. See HHH-19687 for details
			circularFetchModelPart = createInverseModelPart(
					identifierMapping,
					getDeclaringType(),
					this,
					foreignKeyDescriptor.getTargetPart(),
					creationProcess
			);
		}
		else {
			circularFetchModelPart = null;
		}
	}

	public String getIdentifyingColumnsTableExpression() {
		return identifyingColumnsTableExpression;
	}

	public void setIdentifyingColumnsTableExpression(String tableExpression) {
		identifyingColumnsTableExpression = tableExpression;
	}

	@Nonnull
	@Override
	public ForeignKeyDescriptor getForeignKeyDescriptor() {
		return this.foreignKeyDescriptor;
	}

	@Nonnull
	@Override
	public ForeignKeyDescriptor.Nature getSideNature() {
		checkIsReady();
		return sideNature;
	}

	@Override
	public boolean isReferenceToPrimaryKey() {
		checkIsReady();
		return foreignKeyDescriptor.getSide( sideNature.inverse() ).getModelPart().isEntityIdentifierMapping();
	}

	@Override
	public boolean isFkOptimizationAllowed() {
		return canUseParentTableGroup;
	}

	@Override
	public boolean hasPartitionedSelectionMapping() {
		return foreignKeyDescriptor.hasPartitionedSelectionMapping();
	}

	@Nullable
	public String getReferencedPropertyName() {
		return referencedPropertyName;
	}

	public String getTargetKeyPropertyName() {
		return targetKeyPropertyName;
	}

	@Nonnull
	@Override
	public Set<String> getTargetKeyPropertyNames() {
		return targetKeyPropertyNames;
	}

	public Cardinality getCardinality() {
		return cardinality;
	}

	@Nullable
	public SelectablePath getBidirectionalAttributePath() {
		return bidirectionalAttributePath;
	}

	public boolean hasJoinTable() {
		return hasJoinTable;
	}

	@Nonnull
	@Override
	public EntityMappingType getMappedType() {
		return getEntityMappingType();
	}

	@Nonnull
	@Override
	public EntityMappingType getEntityMappingType() {
		return entityMappingType;
	}

	@Nonnull
	@Override
	public NavigableRole getNavigableRole() {
		return navigableRole;
	}

	@Nonnull
	@Override
	public String getAttributeName() {
		return castNonNull( super.getAttributeName() );
	}

	@Nonnull
	@Override
	public String getPartName() {
		return getAttributeName();
	}

	@Nonnull
	@Override
	public String getFetchableName() {
		return getAttributeName();
	}

	@Nullable
	@Override
	public ModelPart findSubPart(@Nonnull String name) {
		return findSubPart( name, null );
	}

	@Nullable
	@Override
	public ModelPart findSubPart(@Nonnull String name, @Nullable EntityMappingType targetType) {
		checkIsReady();
		// Prefer resolving the key part of the foreign key rather than the target part if possible
		// This way, we don't have to register table groups the target entity type
		if ( canUseParentTableGroup ) {
			final var foreignKeySubPart = findForeignKeySubPart( name, targetType );
			if ( foreignKeySubPart != null ) {
				return foreignKeySubPart;
			}
		}
		return EntityValuedFetchable.super.findSubPart( name, targetType );
	}

	/// The part of the foreign key which holds the given property of the key
	/// referenced by this association, or null if it is not such a property.
	public @Nullable ModelPart findForeignKeySubPart(@Nonnull String name, @Nullable EntityMappingType targetType) {
		checkIsReady();
		if ( targetKeyPropertyNames.contains( name ) ) {
			final var fkPart =
					sideNature == ForeignKeyDescriptor.Nature.KEY
							? foreignKeyDescriptor.getKeyPart()
							: foreignKeyDescriptor.getTargetPart();
			if ( fkPart instanceof EmbeddableValuedModelPart modelPart
					&& fkPart instanceof VirtualModelPart
					&& !EntityIdentifierMapping.ID_ROLE_NAME.equals( name )
					&& !ForeignKeyDescriptor.PART_NAME.equals( name )
					&& !ForeignKeyDescriptor.TARGET_PART_NAME.equals( name )
					&& !name.equals( fkPart.getPartName() ) ) {
				return modelPart.findSubPart( name, targetType );
			}
			return fkPart;
		}
		return null;
	}

	@Nullable
	@Override
	public Fetch resolveCircularFetch(
			NavigablePath fetchablePath,
			FetchParent fetchParent,
			FetchTiming fetchTiming,
			DomainResultCreationState creationState) {
		final var associationKey = foreignKeyDescriptor.getAssociationKey();
		final boolean associationKeyVisited = creationState.isAssociationKeyVisited( associationKey );
		if ( associationKeyVisited || bidirectionalAttributePath != null ) {
			if ( !associationKeyVisited && creationState.isRegisteringVisitedAssociationKeys() ) {
				// If the current association key hasn't been visited yet and we are registering keys,
				// then there can't be a circular fetch
				return null;
			}
			final var fetchParentNavigablePath = fetchParent.getNavigablePath();
			var parentNavigablePath = castNonNull( fetchablePath.getParent() );
			assert parentNavigablePath.equals( fetchParentNavigablePath )
				|| fetchParentNavigablePath instanceof TreatedNavigablePath
						&& parentNavigablePath.equals( fetchParentNavigablePath.getRealParent() );
			if ( fetchParentNavigablePath instanceof TreatedNavigablePath
					&& parentNavigablePath.equals( fetchParentNavigablePath.getRealParent() ) ) {
				// Children of treated paths report the untreated path as their parent.
				// For circular-fetch resolution we need the actual treated fetch-parent path,
				// otherwise bidirectional checks compare against the wrong navigable path.
				parentNavigablePath = fetchParentNavigablePath;
			}
			// The parent navigable path is {fk} if we are creating the domain result for the foreign key for a circular fetch
			// In the following example, we create a circular fetch for the composite `Card.field.{id}.card.field`
			// While creating the domain result for the foreign key of `Card#field`, we run into this condition
			// We know that `Card#field` will be delayed because `EmbeddableForeignKeyResultImpl` enforces that
			// so we can safely return null to avoid a stack overflow
			/*
				@Entity
				public class Card {
					@Id
					private String id;
					@ManyToOne
					private CardField field;
				}
				@Entity
				public class CardField {
					@EmbeddedId
					private PrimaryKey primaryKey;
				}
				@Embeddable
				public class PrimaryKey {
					@ManyToOne(optional = false)
					private Card card;
					@ManyToOne(optional = false)
					private Key key;
				}
			 */
			final String localName = parentNavigablePath.getLocalName();
			if ( localName.equals( ForeignKeyDescriptor.PART_NAME )
				|| localName.equals( ForeignKeyDescriptor.TARGET_PART_NAME ) ) {
				// todo (6.0): maybe it's better to have a flag in creation state that marks if we are building a circular fetch domain result already to skip this?
				return null;
			}

			final var sqlAstCreationState = creationState.getSqlAstCreationState();
			if ( restrictions.hasSqlRestriction()
					|| restrictions.isAffectedByFilters( sqlAstCreationState.getLoadQueryInfluencers() )
					|| sqlAstCreationState.isProcedureOrNativeQuery() && restrictions.hasFilters() ) {
				// An entity loaded through another path has not satisfied this association's predicate.
				// Resolve its visibility before reusing the instance, retaining the physical key as usual.
				return generateNonJoinedFetch( fetchParent, fetchablePath, fetchTiming,
						sqlAstCreationState.getFromClauseAccess().getTableGroup( fetchParentNavigablePath ),
						getSide( creationState ), creationState );
			}

			ModelPart parentModelPart = creationState.resolveModelPart( parentNavigablePath );
			if ( parentModelPart instanceof EmbeddedIdentifierMappingImpl ) {
				while ( parentNavigablePath instanceof EntityIdentifierNavigablePath ) {
					parentNavigablePath = castNonNull( parentNavigablePath.getParent() );
					assert parentNavigablePath != null;
					parentModelPart = creationState.resolveModelPart( parentNavigablePath );
				}
			}
			while ( parentModelPart instanceof EmbeddableValuedFetchable ) {
				parentNavigablePath = castNonNull( parentNavigablePath.getParent() );
				assert parentNavigablePath != null;
				parentModelPart = creationState.resolveModelPart( parentNavigablePath );
			}

			if ( isBidirectionalAttributeName( parentNavigablePath, parentModelPart, fetchablePath, creationState ) ) {
				return createCircularBiDirectionalFetch(
						fetchablePath,
						fetchParent,
						parentNavigablePath,
						fetchTiming,
						creationState
				);
			}

			/*
						class Child {
							@OneToOne
							private Mother mother;
						}

						class Mother {
							@OneToOne
							private Child stepMother;
						}

				We have a circularity but it is not bidirectional
			 */
			return new CircularFetchImpl(
					this,
					fetchTiming,
					fetchablePath,
					fetchParent,
					isSelectByUniqueKey( sideNature ),
					parentNavigablePath,
					determineCircularKeyResult( fetchParent, fetchablePath, creationState ),
					creationState
			);
		}
		return null;
	}

	private boolean isUniqueKeyInIdentifier(FetchParent parent) {
		if ( !isReferenceToPrimaryKey() ) {
			while ( parent instanceof Fetch fetch && fetch.getFetchedMapping() instanceof EmbeddableValuedFetchable ) {
				if ( parent.getNavigablePath() instanceof EntityIdentifierNavigablePath ) {
					return true;
				}
				parent = fetch.getFetchParent();
			}
		}
		return false;
	}

	private DomainResult<?> determineCircularKeyResult(
			FetchParent fetchParent,
			NavigablePath fetchablePath,
			DomainResultCreationState creationState) {
		final var fromClauseAccess = creationState.getSqlAstCreationState().getFromClauseAccess();
		final var parentTableGroup = fromClauseAccess.getTableGroup( fetchParent.getNavigablePath() );
		assert !creationState.isResolvingCircularFetch();
		try {
			creationState.setResolvingCircularFetch( true );
			if ( isInverseFormulaReference() ) {
				return createInverseFormulaKeyResult( fetchablePath, parentTableGroup, creationState );
			}
			else if ( circularFetchModelPart != null ) {
				return circularFetchModelPart.createDomainResult(
						fetchablePath,
						createTableGroupForDelayedFetch( fetchablePath,
								parentTableGroup, null, creationState ),
						null,
						creationState
				);
			}
			else if ( sideNature == ForeignKeyDescriptor.Nature.KEY ) {
				return foreignKeyDescriptor.createKeyDomainResult(
						fetchablePath,
						createTableGroupForDelayedFetch( fetchablePath,
								parentTableGroup, null, creationState ),
						fetchParent,
						creationState
				);
			}
			else {
				return foreignKeyDescriptor.createTargetDomainResult(
						fetchablePath,
						parentTableGroup,
						fetchParent,
						creationState
				);
			}
		}
		finally {
			creationState.setResolvingCircularFetch( false );
		}
	}

	protected boolean isBidirectionalAttributeName(
			@Nullable NavigablePath parentNavigablePath,
			ModelPart parentModelPart,
			@Nullable NavigablePath fetchablePath,
			DomainResultCreationState creationState) {

		if ( parentNavigablePath == null || fetchablePath == null ) {
			return false;
		}
		if ( bidirectionalAttributePath == null ) {
			/*
				check if mappedBy is on the other side of the association
			 */

			/*
				class Child {
					@OneToOne(mappedBy = "biologicalChild")
					private Mother mother;
				}

				class Mother {
					@OneToOne
					private Child biologicalChild;
				}

				fetchablePath = "Child.mother.biologicalChild"
				otherSideAssociationModelPart = ToOneAttributeMapping("Child.mother")
				otherSideMappedBy = "biologicalChild"

			 */
			if ( parentModelPart instanceof ToOneAttributeMapping toOneAttributeMapping ) {
				if ( toOneAttributeMapping.bidirectionalAttributePath != null ) {
					return toOneAttributeMapping.isBidirectionalAttributeName(
							fetchablePath,
							this,
							parentNavigablePath,
							creationState
					);
				}
			}
			else if ( parentModelPart instanceof PluralAttributeMapping pluralAttributeMapping ) {
				// The parent must be non-null. If it is null, the root is a CollectionResult
				return parentNavigablePath.getParent() != null
					&& pluralAttributeMapping.isBidirectionalAttributeName( fetchablePath, this );
			}
			else if ( parentModelPart instanceof EntityCollectionPart ) {
				NavigablePath parentOfParent = parentNavigablePath.getParent();
				if ( parentOfParent instanceof EntityIdentifierNavigablePath ) {
					parentOfParent = parentOfParent.getParent();
				}
				// The parent must be non-null. If it is null, the root is a CollectionResult
				return parentOfParent != null && parentOfParent.getParent() != null
					&& ( (PluralAttributeMapping) creationState.resolveModelPart( parentOfParent ) )
							.isBidirectionalAttributeName( fetchablePath, this );
			}
			return false;
		}
		else if ( isParentEmbeddedCollectionPart( creationState, parentNavigablePath.getParent() ) ) {
			/*
				class EntityA{
					@OneToOne(mappedBy = "identicallyNamedAssociation", fetch = FetchType.EAGER)
					private EntityB b;
				}

				class EntityB {
					@OneToOne
					private EntityA identicallyNamedAssociation;

					private EmbeddableB embeddable;
				}

				@Embeddable
				class EmbeddableB {
					>>>>>>>> this association is not bidirectional <<<<<<<<
					@OneToOne
					private EntityA identicallyNamedAssociation;
				}

			 */
			return false;
		}
		else if ( cardinality == MANY_TO_ONE ) {
			/*
				class Child {
					@OneToOne(mappedBy = "biologicalChild")
					private Mother mother;
				}

				class Mother {
					@OneToOne
					private Child biologicalChild;
				}

				fetchablePath= Mother.biologicalChild.mother
				this.mappedBy = "biologicalChild"
				parent.getFullPath() = "Mother.biologicalChild"
			 */
				final var grandparentNavigablePath = parentNavigablePath.getParent();
			if ( parentNavigablePath.getLocalName().equals( CollectionPart.Nature.ELEMENT.getName() )
					&& grandparentNavigablePath != null
					&& grandparentNavigablePath.isSuffix( bidirectionalAttributePath ) ) {
				final var parentPath = grandparentNavigablePath.getParent();
				// This can be null for a collection loader
				if ( parentPath == null ) {
					return grandparentNavigablePath.getFullPath()
							.equals( castNonNull( castNonNull( entityMappingType.findByPath( bidirectionalAttributePath ) )
									.getNavigableRole() ).getFullPath() );
				}
				else {
					// If the parent is null, this is a simple collection fetch of a root, in which case the types must match
					if ( parentPath.getParent() == null ) {
						final String entityName = entityMappingType.getPartName();
						final String fullPath = parentPath.getFullPath();
						return fullPath.startsWith( entityName )
							&& ( fullPath.length() == entityName.length()
								// Ignore a possible alias
								|| fullPath.charAt( entityName.length() ) == '(');
					}
					// If we have a parent, we ensure that the parent is the same as the attribute name
					else {
						return parentPath.getLocalName().equals( navigableRole.getLocalName() );
					}
				}
			}
			return false;
		}

		NavigablePath navigablePath = parentNavigablePath.trimSuffix( bidirectionalAttributePath );
		if ( navigablePath != null ) {
			final String localName = navigablePath.getLocalName();
			if ( localName.equals( EntityIdentifierMapping.ID_ROLE_NAME )
					|| localName.equals( ForeignKeyDescriptor.PART_NAME )
					|| localName.equals( ForeignKeyDescriptor.TARGET_PART_NAME ) ) {
				navigablePath = navigablePath.getParent();
			}
			return creationState.resolveModelPart( navigablePath ).getPartMappingType() == entityMappingType;
		}
		return false;
	}

	private boolean isParentEmbeddedCollectionPart(DomainResultCreationState creationState, @Nullable NavigablePath parentNavigablePath) {
		while ( parentNavigablePath != null ) {
			final var parentModelPart = creationState.resolveModelPart( parentNavigablePath );
			if ( parentModelPart instanceof EmbeddedCollectionPart ) {
				return true;
			}
			else if ( parentModelPart instanceof EmbeddableValuedModelPart ) {
				parentNavigablePath = parentNavigablePath.getParent();
			}
			else {
				return false;
			}
		}
		return false;
	}

	private Fetch createCircularBiDirectionalFetch(
			NavigablePath fetchablePath,
			FetchParent fetchParent,
			@Nullable NavigablePath parentNavigablePath,
			FetchTiming fetchTiming,
			DomainResultCreationState creationState) {
		final NavigablePath referencedNavigablePath;
		final boolean hasBidirectionalFetchParent;
		FetchParent realFetchParent = fetchParent;
		// Traverse up the embeddable fetches
		while ( realFetchParent.getNavigablePath() != parentNavigablePath ) {
			realFetchParent = ( (Fetch) realFetchParent ).getFetchParent();
		}
		if ( parentNavigablePath.getParent() == null ) {
			referencedNavigablePath = parentNavigablePath;
			hasBidirectionalFetchParent = true;
		}
		else if ( CollectionPart.Nature.fromNameExact( parentNavigablePath.getLocalName() ) != null ) {
			referencedNavigablePath = getReferencedNavigablePath( creationState, parentNavigablePath.getParent() );
			hasBidirectionalFetchParent = fetchParent instanceof Fetch fetch && fetch.getFetchParent() instanceof Fetch;
		}
		else {
			referencedNavigablePath = getReferencedNavigablePath( creationState, parentNavigablePath );
			hasBidirectionalFetchParent = fetchParent instanceof Fetch;
		}
		// The referencedNavigablePath can be null if this is a collection initialization
		if ( referencedNavigablePath != null ) {
			// If this is the key side, we must ensure that the key is not null, so we create a domain result for it
			// In the CircularBiDirectionalFetchImpl we return null if the key is null instead of the bidirectional value
			final DomainResult<?> keyDomainResult;
			// Avoid an extra join for a nullable key table unless the row key
			// is needed to match a composite identifier in the persistence context.
			if ( sideNature == ForeignKeyDescriptor.Nature.KEY
					&& ( !isKeyTableNullable || isUniqueKeyInIdentifier( fetchParent ) ) ) {
				keyDomainResult = foreignKeyDescriptor.createKeyDomainResult(
						fetchablePath,
						createTableGroupForDelayedFetch(
								fetchablePath,
								creationState.getSqlAstCreationState()
										.getFromClauseAccess()
										.findTableGroup( realFetchParent.getNavigablePath() ),
								null,
								creationState
						),
						fetchParent,
						creationState
				);
			}
			else {
				keyDomainResult = null;
			}

			if ( hasBidirectionalFetchParent ) {
				return new CircularBiDirectionalFetchImpl(
						FetchTiming.IMMEDIATE,
						fetchablePath,
						fetchParent,
						this,
						referencedNavigablePath,
						keyDomainResult
				);
			}
			else {
				// A query like `select ch from Phone p join p.callHistory ch` returns collection element domain results
				// but detects that Call#phone is bidirectional in the query.
				// The problem with a bidirectional fetch though is that we can't find an initializer
				// because there is none, as we don't fetch the data of the parent node.
				// To avoid creating another join, we create a special join fetch that uses the existing joined data
				final var fromClauseAccess = creationState.getSqlAstCreationState().getFromClauseAccess();
				final var tableGroup = fromClauseAccess.getTableGroup( referencedNavigablePath );
				fromClauseAccess.registerTableGroup( fetchablePath, tableGroup );
				// Register a PROJECTION usage as we're effectively selecting the bidirectional association
				creationState.getSqlAstCreationState().registerEntityNameUsage(
						tableGroup,
						EntityNameUse.PROJECTION,
						entityMappingType.getEntityName()
				);
				return buildEntityFetchJoined(
						fetchParent,
						this,
						tableGroup,
						keyDomainResult,
						false,
						fetchablePath,
						creationState
				);
			}
		}
		else {
			// We get here is this is a lazy collection initialization for which we know the owner is in the PC
			// So we create a delayed fetch, as we are sure to find the entity in the PC
			final var fromClauseAccess = creationState.getSqlAstCreationState().getFromClauseAccess();
			final var parentTableGroup = fromClauseAccess.getTableGroup( parentNavigablePath );
			final DomainResult<?> domainResult;
			if ( sideNature == ForeignKeyDescriptor.Nature.KEY ) {
				domainResult = foreignKeyDescriptor.createKeyDomainResult(
						fetchablePath,
						createTableGroupForDelayedFetch( fetchablePath, parentTableGroup, null, creationState ),
						fetchParent,
						creationState
				);
			}
			else {
				domainResult = foreignKeyDescriptor.createTargetDomainResult(
						fetchablePath,
						parentTableGroup,
						fetchParent,
						creationState
				);
			}
			if ( fetchTiming == FetchTiming.IMMEDIATE ) {
				return buildEntityFetchSelect(
						fetchParent,
						this,
						fetchablePath,
						domainResult,
						isSelectByUniqueKey( sideNature ),
						false,
						creationState
				);
			}

			if ( entityMappingType.isConcreteProxy()
					&& sideNature == ForeignKeyDescriptor.Nature.TARGET ) {
				createTableGroupForDelayedFetch( fetchablePath, parentTableGroup, null, creationState );
			}

			return buildEntityDelayedFetch(
					fetchParent,
					this,
					fetchablePath,
					domainResult,
					isSelectByUniqueKey( sideNature ),
					creationState
			);
		}
	}

	/**
	 * For Hibernate Reactive
	 */
	protected EntityFetch buildEntityDelayedFetch(
			FetchParent fetchParent,
			ToOneAttributeMapping fetchedAttribute,
			NavigablePath navigablePath,
			DomainResult<?> keyResult,
			boolean selectByUniqueKey,
			DomainResultCreationState creationState) {
		return new EntityDelayedFetchImpl(
				fetchParent,
				fetchedAttribute,
				navigablePath,
				keyResult,
				selectByUniqueKey,
				creationState
		);
	}

	/**
	 * For Hibernate Reactive
	 */
	protected EntityFetch buildEntityFetchSelect(
			FetchParent fetchParent,
			ToOneAttributeMapping fetchedAttribute,
			NavigablePath navigablePath,
			DomainResult<?> keyResult,
			boolean selectByUniqueKey,
			boolean isAffectedByFilter,
			@SuppressWarnings("unused") DomainResultCreationState creationState) {
		return new EntityFetchSelectImpl(
				fetchParent,
				fetchedAttribute,
				navigablePath,
				keyResult,
				selectByUniqueKey,
				isAffectedByFilter,
				creationState
		);
	}

	/**
	 * For Hibernate Reactive
	 */
	protected EntityFetch buildEntityFetchJoined(
			FetchParent fetchParent,
			ToOneAttributeMapping toOneMapping,
			TableGroup tableGroup,
			@Nullable DomainResult<?> keyResult,
			boolean isAffectedByFilter,
			NavigablePath navigablePath,
			DomainResultCreationState creationState) {
		return new EntityFetchJoinedImpl(
				fetchParent,
				toOneMapping,
				tableGroup,
				keyResult,
				isAffectedByFilter,
				navigablePath,
				creationState
		);
	}

	@Nullable
	private NavigablePath getReferencedNavigablePath(
			DomainResultCreationState creationState,
			NavigablePath parentNavigablePath) {
		NavigablePath referencedNavigablePath = parentNavigablePath.getParent();
		MappingType partMappingType =
				creationState.resolveModelPart( referencedNavigablePath )
						.getPartMappingType();

		/*
				class LineItem {
					@ManyToOne
					Order order;
				}

				class Order {
					@OneToOne(mappedBy = "order")
					Payment payment;

					@OneToOne
					LineItem sampleLineItem;
				}

				class Payment {
					@OneToOne
					Order order;
				}

				When we have `Payment -> order -> LIneItem -> Order -> payment`
				we need to navigate back till we find the root Payment and use ir as `referencedNavigablePath` (partMappingType == entityMappingType)

				In case of polymorphism

				class Level1 {
					@OneToOne(mappedBy = "level1Parent")
					DerivedLevel2 level2Child;
				}

				class Level2 {
					@OneToOne(mappedBy = "level2Parent")
					Level3 level3Child;
				}

				class DerivedLevel2 extends Level2 {
					@OneToOne
					Level1 level1Parent;
				}

				class Level3 {
					@OneToOne
					Level2 level2Parent;
				}

				We have Level1->leve2Child->level3Child->level2Parent

				where leve2Child is of type DerivedLevel2 while level2Parent of type Level2

				for this reason we need the check entityMappingType.isSubclassEntityName( partMappingType.getMappedJavaType().getTypeName() )
				to be sure that the referencedNavigablePath corresponds to leve2Child

		 */
		while ( !( partMappingType instanceof EntityMappingType entityMapping )
				|| ( partMappingType != entityMappingType
					&& !entityMappingType.getEntityPersister()
							.isSubclassEntityName( partMappingType.getMappedJavaType().getTypeName() )
					&& !entityMapping.getEntityPersister()
							.isSubclassEntityName( entityMappingType.getEntityName() ) ) ) {
			if ( referencedNavigablePath == null ) {
				return null;
			}
			referencedNavigablePath = referencedNavigablePath.getParent();
			if ( referencedNavigablePath == null ) {
				return null;
			}
			partMappingType =
					creationState.resolveModelPart( referencedNavigablePath )
							.getPartMappingType();
		}
		return referencedNavigablePath;
	}

	@Override
	public EntityFetch generateFetch(
			FetchParent fetchParent,
			NavigablePath fetchablePath,
			FetchTiming fetchTiming,
			boolean selected,
			String resultVariable,
			DomainResultCreationState creationState) {

		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		final var fromClauseAccess = sqlAstCreationState.getFromClauseAccess();

		final var fetchParentNavigablePath = fetchParent.getNavigablePath();
		final var parentTableGroup = fromClauseAccess.getTableGroup( fetchParentNavigablePath );

		final var parentNavigablePath = castNonNull( fetchablePath.getParent() );
		assert parentNavigablePath.equals( fetchParentNavigablePath )
			// An explicit embeddable join may have an alias absent from the fetch parent's path.
			|| fetchParent instanceof EmbeddableResultGraphNode
					&& parentNavigablePath.pathsMatch( fetchParentNavigablePath )
			|| fetchParentNavigablePath instanceof TreatedNavigablePath
					&& parentNavigablePath.equals( fetchParentNavigablePath.getRealParent() );

		/*
		In case of selected we are going to add a fetch for the `fetchablePath` only if there is not already a `TableGroupJoin`.

		e.g. given :
			public static class EntityA {
				...

			@ManyToOne(fetch = FetchType.EAGER)
			private EntityB entityB;
			}

			@Entity(name = "EntityB")
			public static class EntityB {
				...

				private String name;
			}

		and the HQL query :

		`Select a From EntityA a Left Join a.entityB b Where ( b.name IS NOT NULL )`

		having the left join we don't want to add an extra implicit join that will be translated into an SQL inner join (see HHH-15342)
		*/

		final var side = getSide( creationState );
		if ( fetchTiming == FetchTiming.IMMEDIATE && selected
			|| !creationState.getSqlAstCreationState().isProcedureOrNativeQuery()
					&& needsJoinFetch( side ) ) {
			final var tableGroup = determineTableGroupForFetch(
					fetchablePath,
					fetchParent,
					parentTableGroup,
					resultVariable,
					fromClauseAccess,
					creationState
			);

			return withRegisteredAssociationKeys(
					() -> {
						// Retain the physical key when a restriction excludes the target.
						// The persistence context uses it to distinguish a filtered null from an absent reference.
						final boolean affectedByEnabledFilters = isAffectedByRestrictions( creationState );
						DomainResult<?> keyResult = null;
						if ( sideNature == ForeignKeyDescriptor.Nature.KEY ) {
							// If the key side is non-nullable we also need to add the keyResult
							// to be able to manually check invalid foreign key references
							if ( hasNotFoundAction() || !isInternalLoadNullable || affectedByEnabledFilters
									|| isUniqueKeyInIdentifier( fetchParent ) ) {
								keyResult = foreignKeyDescriptor.createKeyDomainResult(
										fetchablePath,
										tableGroup,
										fetchParent,
										creationState
								);
							}
						}
						else if ( hasNotFoundAction()
								|| getAssociatedEntityMappingType().getSoftDeleteMapping() != null ) {
							// For the target side only add keyResult when a not-found action is present
							keyResult = foreignKeyDescriptor.createTargetDomainResult(
									fetchablePath,
									parentTableGroup,
									fetchParent,
									creationState
							);
						}

						return buildEntityFetchJoined(
								fetchParent,
								this,
								tableGroup,
								keyResult,
								affectedByEnabledFilters,
								fetchablePath,
								creationState
						);
					},
					creationState
			);
		}

		/*
			1. No JoinTable
				Model:
					EntityA{
						@ManyToOne
						EntityB b
					}

					EntityB{
						@ManyToOne
						EntityA a
					}

				Relational:
					ENTITY_A( id )
					ENTITY_B( id, entity_a_id)

				1.1 EntityA -> EntityB : as keyResult we need ENTITY_B.id
				1.2 EntityB -> EntityA : as keyResult we need ENTITY_B.entity_a_id (FK referring column)

			2. JoinTable

		 */

		return generateNonJoinedFetch( fetchParent, fetchablePath, fetchTiming, parentTableGroup, side, creationState );
	}

	private EntityFetch generateNonJoinedFetch(
			FetchParent fetchParent,
			NavigablePath fetchablePath,
			FetchTiming fetchTiming,
			TableGroup parentTableGroup,
			ForeignKeyDescriptor.Nature side,
			DomainResultCreationState creationState) {
		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		DomainResult<?> keyResult =
				getKeyResult( fetchParent, fetchablePath, creationState, side, parentTableGroup );
		if ( isAffectedByRestrictions( creationState )
				&& !sqlAstCreationState.isProcedureOrNativeQuery() ) {
			final var tableGroup = createTableGroupForDelayedFetch(
					fetchablePath, parentTableGroup, null, creationState );
			final var targetResult = entityMappingType.getIdentifierMapping().createDomainResult(
					fetchablePath, tableGroup, null, creationState );
			keyResult = new RestrictedForeignKeyResult<>( keyResult, targetResult );
		}
		final boolean selectByUniqueKey = isSelectByUniqueKey( side );

		if ( needsImmediateFetch( fetchTiming )
				|| sqlAstCreationState.isProcedureOrNativeQuery() && isAffectedByRestrictions( creationState ) ) {
			return buildEntityFetchSelect(
					fetchParent,
					this,
					fetchablePath,
					keyResult,
					selectByUniqueKey,
					isAffectedByRestrictions( creationState ),
					creationState
			);
		}

		if ( entityMappingType.isConcreteProxy() && sideNature == ForeignKeyDescriptor.Nature.TARGET ) {
			createTableGroupForDelayedFetch( fetchablePath, parentTableGroup, null, creationState );
		}

		return buildEntityDelayedFetch(
				fetchParent,
				this,
				fetchablePath,
				keyResult,
				selectByUniqueKey,
				creationState
		);
	}

	private DomainResult<?> getKeyResult(
			FetchParent fetchParent,
			NavigablePath fetchablePath,
			DomainResultCreationState creationState,
			ForeignKeyDescriptor.Nature side,
			TableGroup parentTableGroup) {
		if ( isInverseFormulaReference() ) {
			return createInverseFormulaKeyResult( fetchablePath, parentTableGroup, creationState );
		}
		else if ( side == ForeignKeyDescriptor.Nature.KEY ) {
			final var tableGroup =
					sideNature == ForeignKeyDescriptor.Nature.KEY
							? createTableGroupForDelayedFetch( fetchablePath, parentTableGroup, null, creationState )
							: parentTableGroup;
			return foreignKeyDescriptor.createKeyDomainResult(
					fetchablePath,
					tableGroup,
					fetchParent,
					creationState
			);
		}
		else {
			final var tableGroup =
					sideNature == ForeignKeyDescriptor.Nature.TARGET
							? parentTableGroup
							: createTableGroupForDelayedFetch( fetchablePath, parentTableGroup, null, creationState );
			return foreignKeyDescriptor.createTargetDomainResult(
					fetchablePath,
					tableGroup,
					fetchParent,
					creationState
			);
		}
	}

	private boolean isInverseFormulaReference() {
		if ( cardinality == ONE_TO_ONE && bidirectionalAttributePath != null
				&& sideNature == ForeignKeyDescriptor.Nature.KEY ) {
			final var targetPart = foreignKeyDescriptor.getTargetPart();
			for ( int i = 0; i < targetPart.getJdbcTypeCount(); i++ ) {
				if ( targetPart.getSelectable( i ).isFormula() ) {
					return true;
				}
			}
		}
		return false;
	}

	private DomainResult<?> createInverseFormulaKeyResult(
			NavigablePath fetchablePath,
			TableGroup parentTableGroup,
			DomainResultCreationState creationState) {
		// The reversed descriptor's key is the owner's identifier, which does not prove
		// that an inverse target exists. Read the associated entity's identifier after joining.
		var tableGroup = createTableGroupForDelayedFetch( fetchablePath, parentTableGroup, null, creationState );
		if ( tableGroup instanceof LazyTableGroup lazyTableGroup ) {
			tableGroup = lazyTableGroup.getTableGroup();
		}
		return entityMappingType.getIdentifierMapping().createDomainResult(
				fetchablePath.append( EntityIdentifierMapping.ID_ROLE_NAME ), tableGroup, null, creationState );
	}

	private ForeignKeyDescriptor.Nature getSide(DomainResultCreationState creationState) {
		final var resolvingKeySideOfForeignKey = creationState.getCurrentlyResolvingForeignKeyPart();
		if ( resolvingKeySideOfForeignKey == ForeignKeyDescriptor.Nature.KEY
				&& sideNature == ForeignKeyDescriptor.Nature.TARGET ) {
			// If we are currently resolving the key part of a foreign key we do not want to add joins.
			// So if the lhs of this association is the target of the FK, we have to use the KEY part to avoid a join
			return ForeignKeyDescriptor.Nature.KEY;
		}
		else {
			return sideNature;
		}
	}

	private boolean needsJoinFetch(ForeignKeyDescriptor.Nature side) {
		if ( side == ForeignKeyDescriptor.Nature.TARGET ) {
			// With composite identifier if the target model part doesn't correspond
			// to the identifier of the target entity mapping, we must eagerly fetch
			// with a join (subselect would still cause problems).
			final var identifier = entityMappingType.getIdentifierMapping();
			if ( identifier instanceof BasicEntityIdentifierMappingImpl ) {
				return false;
			}
			else {
				final var targetPart = foreignKeyDescriptor.getTargetPart();
				if ( identifier != targetPart ) {
					// If the identifier and the target part of the same class,
					// we can preserve laziness as deferred loading will still work
					return identifier.getExpressibleJavaType().getJavaTypeClass()
						!= targetPart.getExpressibleJavaType().getJavaTypeClass();
				}
			}
		}

		return false;
	}

	private boolean isAffectedByRestrictions(DomainResultCreationState creationState) {
		final LoadQueryInfluencers loadQueryInfluencers = creationState.getSqlAstCreationState()
				.getLoadQueryInfluencers();
		return isAffectedByRestrictions( loadQueryInfluencers )
				|| creationState.getSqlAstCreationState().isProcedureOrNativeQuery()
						&& hasFilterForLoadByKey();
	}

	public boolean hasWhereRestrictions() {
		return restrictions.hasSqlRestriction() || entityMappingType.hasWhereRestrictions();
	}

	public boolean hasFilterForLoadByKey() {
		return restrictions.hasFilters() || entityMappingType.getEntityPersister().hasFilterForLoadByKey();
	}

	public boolean hasAssociationSqlRestriction() {
		return restrictions.hasSqlRestriction();
	}

	public String[] getAssociationFilterNames() {
		return restrictions.getFilterNames();
	}

	public boolean isAffectedByAssociationFilters(LoadQueryInfluencers influencers) {
		return restrictions.isAffectedByFilters( influencers );
	}

	public boolean isAffectedByEnabledFilters(LoadQueryInfluencers influencers) {
		return restrictions.isAffectedByFilters( influencers )
				|| entityMappingType.isAffectedByEnabledFilters( influencers, true );
	}

	public boolean isAffectedByRestrictions(LoadQueryInfluencers influencers) {
		return hasWhereRestrictions() || isAffectedByEnabledFilters( influencers );
	}

	public boolean isAssociationKeyVisible(
			Object identifier, JdbcValuesSourceProcessingState processingState) {
		final var session = processingState.getSession();
		if ( !restrictions.hasSqlRestriction() && !restrictions.isAffectedByFilters( session.getLoadQueryInfluencers() ) ) {
			return true;
		}
		return getVisibilityLoader().isVisible( identifier, processingState );
	}

	/** Loads the target with the given unique key which satisfies the association restrictions, if any. */
	public @Nullable Object loadAssociationTarget(
			Object uniqueKey, JdbcValuesSourceProcessingState processingState) {
		return getVisibilityLoader().loadByUniqueKey( uniqueKey, processingState );
	}

	private ToOneVisibilityLoader getVisibilityLoader() {
		var loader = visibilityLoader;
		if ( loader == null ) {
			visibilityLoader = loader = new ToOneVisibilityLoader( this );
		}
		return loader;
	}

	public void applyAssociationRestrictions(
			Consumer<Predicate> consumer,
			TableGroup tableGroup, SqlAstCreationState creationState) {
		restrictions.apply( consumer, entityMappingType, tableGroup, creationState );
	}

	private boolean needsImmediateFetch(FetchTiming fetchTiming) {
		if ( fetchTiming == FetchTiming.IMMEDIATE ) {
			return true;
		}
		else if ( !entityMappingType.isConcreteProxy() ) {
			// Consider all associations annotated with @NotFound as EAGER
			// and LAZY one-to-one that are not instrumented and not optional.
			// When resolving the concrete entity type we can preserve laziness
			// and handle not found actions based on the discriminator value
			return hasNotFoundAction()
				|| entityMappingType.getSoftDeleteMapping() != null
				|| ( !entityMappingType.getEntityPersister().isInstrumented()
						&& cardinality == ONE_TO_ONE && isOptional );
		}
		else {
			return false;
		}
	}

	private TableGroup determineTableGroupForFetch(
			NavigablePath fetchablePath,
			FetchParent fetchParent,
			TableGroup parentTableGroup,
			String resultVariable,
			FromClauseAccess fromClauseAccess,
			DomainResultCreationState creationState) {
		final var parentEntityType = fetchParent.getReferencedMappingType();
		final var joinType =
				parentEntityType instanceof JoinedSubclassEntityPersister joinedSubclassEntityPersister
					&& joinedSubclassEntityPersister.findDeclaredAttributeMapping( getPartName() ) == null
						? getJoinTypeForFetch( fetchablePath, parentTableGroup )
						: null;
		final var existingTableGroup = fromClauseAccess.findTableGroupForGetOrCreate( fetchablePath );
		if ( existingTableGroup != null && existingTableGroup.getModelPart() == this ) {
			return existingTableGroup;
		}
		else {
			// Try to reuse an existing join if possible,
			// and note that we prefer reusing an inner over a left join,
			// because a left join might stay uninitialized if unused
			TableGroup leftJoined = null;
			for ( var tableGroupJoin : parentTableGroup.getTableGroupJoins() ) {
				if ( tableGroupJoin.getJoinedGroup().getModelPart() == this ) {
					switch ( tableGroupJoin.getJoinType() ) {
						case INNER:
							// If this is an inner joins, it's fine if the paths match
							// Since this inner join would filter the parent row anyway,
							// it makes no sense to add another left join for this association
							if ( tableGroupJoin.getNavigablePath().pathsMatch( fetchablePath ) ) {
								return tableGroupJoin.getJoinedGroup();
							}
							break;
						case LEFT:
							// For an existing left join on the other hand which is row preserving,
							// it is important to check if the predicate has user defined bits in it
							// and only if it doesn't, we can reuse the join
							if ( tableGroupJoin.getNavigablePath().pathsMatch( fetchablePath )
									&& isDefaultJoinPredicate( tableGroupJoin.getPredicate() ) ) {
								leftJoined = tableGroupJoin.getJoinedGroup();
							}
					}
				}
			}

			if ( leftJoined != null ) {
				return leftJoined;
			}

			final var tableGroupJoin = createTableGroupJoin(
					fetchablePath,
					parentTableGroup,
					resultVariable,
					null,
					joinType,
					true,
					false,
					creationState.getSqlAstCreationState()
			);
			parentTableGroup.addTableGroupJoin( tableGroupJoin );
			final var joinedGroup = tableGroupJoin.getJoinedGroup();
			fromClauseAccess.registerTableGroup( fetchablePath, joinedGroup );
			return joinedGroup;
		}
	}

	private TableGroup createTableGroupForDelayedFetch(
			NavigablePath fetchablePath,
			TableGroup parentTableGroup,
			@Nullable String resultVariable,
			DomainResultCreationState creationState) {
		// Check if we can reuse a table group join of the parent
		final var compatibleTableGroup = parentTableGroup.findCompatibleJoinedGroup(
				this,
				SqlAstJoinType.LEFT
		);
		if ( compatibleTableGroup != null ) {
			creationState.getSqlAstCreationState().getFromClauseAccess().registerTableGroup(
					fetchablePath,
					compatibleTableGroup
			);
			return compatibleTableGroup;
		}
		// We have to create the table group that points to the target so that table reference resolving works
		final var tableGroupJoin = createTableGroupJoin(
				fetchablePath,
				parentTableGroup,
				resultVariable,
				null,
				SqlAstJoinType.LEFT,
				false,
				false,
				creationState.getSqlAstCreationState()
		);
		parentTableGroup.addTableGroupJoin( tableGroupJoin );
		creationState.getSqlAstCreationState().getFromClauseAccess()
				.registerTableGroup( fetchablePath, tableGroupJoin.getJoinedGroup() );
		return tableGroupJoin.getJoinedGroup();
	}

	private boolean isSelectByUniqueKey(ForeignKeyDescriptor.Nature side) {
		if ( referencedPropertyName == null ) {
			return false;
		}
		final var identifierMapping = entityMappingType.getIdentifierMapping();
		if ( side == ForeignKeyDescriptor.Nature.KEY ) {
			// case 1.2
			return !castNonNull( foreignKeyDescriptor.getNavigableRole() )
					.equals( identifierMapping.getNavigableRole() );
		}
		else {
			// case 1.1
			// Make sure the entity identifier is not a target key property,
			// i.e. this really is a unique key mapping
			return bidirectionalAttributePath != null
				&& !( identifierMapping instanceof SingleAttributeIdentifierMapping
						&& targetKeyPropertyNames.contains( identifierMapping.getAttributeName() ) );
		}
	}

	@Override
	public <T> DomainResult<T> createSnapshotDomainResult(
			NavigablePath navigablePath,
			TableGroup parentTableGroup,
			String resultVariable,
			DomainResultCreationState creationState) {
		// it's a Snapshot then we just need the value of the FK when it belongs to the parentTableGroup
		if ( sideNature == ForeignKeyDescriptor.Nature.KEY ) {
			return foreignKeyDescriptor.getKeyPart().createDomainResult(
					navigablePath,
					parentTableGroup,
					resultVariable,
					creationState
			);
		}
		else {
			final var javaType = foreignKeyDescriptor.getKeyPart().getJavaType();
			@SuppressWarnings("unchecked")
			// Not safe, but that's the fault of the method signature
			final var castJavaType = (JavaType<T>) javaType;
			return new NullDomainResult<>( castJavaType );
		}
	}

	public static class NullDomainResult<J> implements DomainResult<J> {
		private final DomainResultAssembler<J> resultAssembler;
		private final JavaType<J> resultJavaType;

		public NullDomainResult(JavaType<J> javaType) {
			resultAssembler = new NullValueAssembler<>( javaType );
			this.resultJavaType = javaType;
		}

		@Nullable
		@Override
		public String getResultVariable() {
			return null;
		}

		@Override
		public DomainResultAssembler<J> createResultAssembler(
				InitializerParent<?> parent,
				AssemblerCreationState creationState) {
			return resultAssembler;
		}

		@Override
		public JavaType<?> getResultJavaType() {
			return resultJavaType;
		}

		@Override
		public void collectValueIndexesToCache(BitSet valueIndexes) {
			// No-op
		}
	}

	private EntityFetch withRegisteredAssociationKeys(
			Supplier<EntityFetch> fetchCreator,
			DomainResultCreationState creationState) {
		final boolean added =
				creationState.registerVisitedAssociationKey(
						foreignKeyDescriptor.getAssociationKey() );
		AssociationKey additionalAssociationKey = null;
		if ( cardinality == LOGICAL_ONE_TO_ONE && bidirectionalAttributePath != null ) {
			// Add the inverse association key side as well to be able to resolve to a CircularFetch
			if ( entityMappingType.findByPath( bidirectionalAttributePath )
					instanceof ToOneAttributeMapping bidirectionalAttribute ) {
				assert bidirectionalAttribute.getPartMappingType() == declaringTableGroupProducer;
				final var secondKey = bidirectionalAttribute.getForeignKeyDescriptor().getAssociationKey();
				if ( creationState.registerVisitedAssociationKey( secondKey ) ) {
					additionalAssociationKey = secondKey;
				}
			}
		}

		try {
			return fetchCreator.get();
		}
		finally {
			if ( added ) {
				creationState.removeVisitedAssociationKey(
						foreignKeyDescriptor.getAssociationKey() );
			}
			if ( additionalAssociationKey != null ) {
				creationState.removeVisitedAssociationKey( additionalAssociationKey );
			}
		}
	}

	@Override
	public SqlAstJoinType getDefaultSqlAstJoinType(TableGroup parentTableGroup) {
		if ( isKeyTableNullable || isNullable || hasWhereRestrictions() || hasFilterForLoadByKey() ) {
			return SqlAstJoinType.LEFT;
		}
		else if ( parentTableGroup.getModelPart() instanceof CollectionPart ) {
			return SqlAstJoinType.LEFT;
		}
		else {
			if ( parentTableGroup.canUseInnerJoins() ) {
				final var attributeDeclaringType = declaringTableGroupProducer.getJavaType().getJavaTypeClass();
				final var parentTableGroupType = parentTableGroup.getModelPart().getJavaType().getJavaTypeClass();
				// This attribute mapping must be declared on the parent table group type or one of its super types
				// If not, this is a fetch for a subtype of the parent table group, which might be left joined
				if ( attributeDeclaringType.isAssignableFrom( parentTableGroupType ) ) {
					return SqlAstJoinType.INNER;
				}
			}
			return SqlAstJoinType.LEFT;
		}
	}

	@Override
	public boolean isSimpleJoinPredicate(Predicate predicate) {
		// Since the table group is lazy, the initial predicate is null,
		// but if we get null here, we can safely assume this will be a simple join predicate
		return predicate == null
			|| foreignKeyDescriptor.isSimpleJoinPredicate( predicate );
	}

	@Override
	public boolean isDefaultJoinPredicate(Predicate predicate) {
		return predicate instanceof InverseJoinPredicate || isSimpleJoinPredicate( predicate );
	}

	// Keep the inverse key and auxiliary restrictions together. Adding an ON
	// condition or a filter makes the whole predicate a conjunction instead.
	private static final class InverseJoinPredicate extends GroupedPredicate {
		private InverseJoinPredicate(Predicate predicate) {
			super( predicate );
		}
	}

	@Override
	public boolean containsTableReference(String tableExpression) {
		return getEntityMappingType().containsTableReference( tableExpression );
	}

	@Override
	public int getNumberOfFetchables() {
		return getEntityMappingType().getNumberOfFetchables();
	}

	@Override
	public Fetchable getFetchable(int position) {
		return getEntityMappingType().getFetchable( position );
	}

	@Override
	public TableGroupJoin createTableGroupJoin(
			NavigablePath navigablePath,
			TableGroup lhs,
			@Nullable String explicitSourceAlias,
			@Nullable SqlAliasBase explicitSqlAliasBase,
			@Nullable SqlAstJoinType requestedJoinType,
			boolean fetched,
			boolean addsPredicate,
			SqlAstCreationState creationState) {
		// Make sure the lhs is never a plural table group directly, but always a table group for a part
		// This is vital for the map key property check that comes next
		assert !( lhs instanceof PluralTableGroup );

		final var fromClauseAccess = creationState.getFromClauseAccess();
		final var joinType = determineSqlJoinType( lhs, requestedJoinType, fetched );
		boolean forceJoinInitialization = false;

		// If a parent is a collection part, there is no custom predicate and the join is INNER or LEFT
		// we check if this attribute is the map key property to reuse the existing index table group
		if ( !addsPredicate
				&& ( joinType == SqlAstJoinType.INNER || joinType == SqlAstJoinType.LEFT ) ) {
			TableGroup parentTableGroup = lhs;
			ModelPartContainer parentContainer = lhs.getModelPart();
			StringBuilder embeddablePathSb = null;
			// Traverse up embeddable table groups until we find a table group for a collection part
			while ( !( parentContainer instanceof CollectionPart ) ) {
				if ( parentContainer instanceof EmbeddableValuedModelPart ) {
					if ( embeddablePathSb == null ) {
						embeddablePathSb = new StringBuilder();
					}
					embeddablePathSb.insert( 0, parentContainer.getPartName() + "." );
					final var parentNavigablePath = parentTableGroup.getNavigablePath();
					final var tableGroup = fromClauseAccess.findTableGroup( parentNavigablePath.getParent() );
					if ( tableGroup == null ) {
						assert parentNavigablePath.getLocalName().equals( ForeignKeyDescriptor.PART_NAME )
							|| parentNavigablePath.getLocalName().equals( ForeignKeyDescriptor.TARGET_PART_NAME );
						// Might happen that we don't register a table group for the collection role if this is a
						// foreign key part and the collection is delayed. We can just break out in this case though,
						// since these checks here are only for reusing a map key property, which we won't have
						break;
					}
					parentTableGroup = tableGroup;
					parentContainer = tableGroup.getModelPart();
				}
				else {
					break;
				}
			}

			if ( CollectionPart.Nature.ELEMENT.getName().equals( parentTableGroup.getNavigablePath().getLocalName() ) ) {
				final var parentParentPath =
						parentTableGroup.getNavigablePath().getParent();
				final var pluralTableGroup =
						(PluralTableGroup)
								fromClauseAccess.findTableGroup( parentParentPath );
				if ( pluralTableGroup != null ) {
					final String indexPropertyName =
							castNonNull( pluralTableGroup.getModelPart().getIndexMetadata() )
									.getIndexPropertyName();
					final String pathName =
							embeddablePathSb != null
									? embeddablePathSb.append( getAttributeName() ).toString()
									: getAttributeName();
					if ( pathName.equals( indexPropertyName ) ) {
						forceJoinInitialization = requestedJoinType == SqlAstJoinType.INNER
								&& !tryUpgradeMapKeyJoin( pluralTableGroup, creationState );
						if ( !forceJoinInitialization ) {
							final var indexTableGroup = pluralTableGroup.getIndexTableGroup();
							// If this is the map key property, we can reuse the index table group
							if ( requestedJoinType == SqlAstJoinType.INNER && hasNotFoundAction() ) {
								// A non-null foreign key does not guarantee a target row with @NotFound.
								indexTableGroup.getPrimaryTableReference();
							}
							initializeIfNeeded( lhs, requestedJoinType, indexTableGroup );
							return new TableGroupJoin(
									navigablePath,
									joinType,
									new MappedByTableGroup(
											navigablePath,
											this,
											indexTableGroup,
											fetched,
											pluralTableGroup,
											this
									)
							);
						}
					}
				}
			}
		}

		final var join = new ToOneJoin( navigablePath, lhs, creationState )
				.createJoin( explicitSourceAlias, explicitSqlAliasBase, requestedJoinType, fetched );
		if ( forceJoinInitialization ) {
			join.getJoinedGroup().getPrimaryTableReference();
		}
		return join;
	}

	@Override
	public LazyTableGroup createRootTableGroupJoin(
			NavigablePath navigablePath,
			TableGroup lhs,
			@Nullable String explicitSourceAlias,
			@Nullable SqlAliasBase explicitSqlAliasBase,
			@Nullable SqlAstJoinType requestedJoinType,
			boolean fetched,
			@Nullable Consumer<Predicate> predicateConsumer,
			SqlAstCreationState creationState) {
		return new ToOneJoin( navigablePath, lhs, creationState )
				.createTableGroup(
						explicitSourceAlias,
						explicitSqlAliasBase,
						requestedJoinType,
						fetched,
						predicateConsumer
				);
	}

	/**
	 * Look up an inverse key held in the target's join table.
	 * A missing link must yield a null key without filtering the source row.
	 */
	public @Nullable TableGroupJoin createInverseKeyLookup(
			NavigablePath path,
			TableGroup lhs,
			SqlAstCreationState creationState
	) {
		if ( !hasJoinTable || bidirectionalAttributePath == null ) {
			return null;
		}
		final var join = new ToOneJoin( path, lhs, creationState );
		if ( join.inverseKey == null ) {
			return null;
		}
		// fk() reads the link even when a filter or SQL restriction hides the target.
		final var predicate = new PredicateCollector();
		final var target = join.createTableGroup( null, null, SqlAstJoinType.LEFT, false, predicate );
		return new TableGroupJoin( path, SqlAstJoinType.LEFT, target, predicate.getPredicate() );
	}

	private final class ToOneJoin {
		private final NavigablePath navigablePath;
		private final TableGroup lhs;
		private final SqlAstCreationState creationState;
		private final TargetRead targetRead;
		private final @Nullable ForeignKeyDescriptor inverseKey;

		private ToOneJoin(NavigablePath navigablePath, TableGroup lhs, SqlAstCreationState creationState) {
			this.navigablePath = navigablePath;
			this.lhs = lhs;
			this.creationState = creationState;
			targetRead = targetRead( lhs, navigablePath, creationState );
			inverseKey = resolveInverseJoinKey();
		}

		private @Nullable ForeignKeyDescriptor resolveInverseJoinKey() {
			if ( !hasJoinTable || bidirectionalAttributePath == null || targetRead == TargetRead.CURRENT ) {
				return null;
			}
			final var entity = findContainingEntityMapping();
			if ( entity == null ) {
				return null;
			}
			final var auxiliary = entity.getAuxiliaryMapping();
			return auxiliary == null ? null : auxiliary.getInverseJoinKey(
					entity,
					identifyingColumnsTableExpression,
					entityMappingType,
					bidirectionalAttributePath,
					creationState.getLoadQueryInfluencers()
			);
		}

		private TableGroupJoin createJoin(
				@Nullable String explicitSourceAlias,
				@Nullable SqlAliasBase explicitSqlAliasBase,
				@Nullable SqlAstJoinType requestedJoinType,
				boolean fetched
		) {
			final var lazyTableGroup = createTableGroup(
					explicitSourceAlias,
					explicitSqlAliasBase,
					requestedJoinType,
					fetched,
					null
			);
			final var join = new TableGroupJoin(
					navigablePath,
					requestedJoinType != null ? requestedJoinType
							: lazyTableGroup.canUseInnerJoins() ? SqlAstJoinType.INNER : SqlAstJoinType.LEFT,
					lazyTableGroup
			);
			final var lhsTableReference = lhs.resolveTableReference(
					navigablePath,
					ToOneAttributeMapping.this,
					lhsTable()
			);

			lazyTableGroup.setTableGroupInitializerCallback(
					tableGroup -> {
						final var key = createJoinPredicate( lhsTableReference, lazyTableGroup );
						if ( inverseKey == null ) {
							join.applyPredicate( key );
						}
						else {
							final var predicate = new PredicateCollector( key );
							applyAuxiliaryPredicate( lazyTableGroup, predicate );
							join.applyPredicate( new InverseJoinPredicate( predicate.getPredicate() ) );
						}

						// Note specifically we only apply `@Filter` restrictions that are applyToLoadByKey = true
						// to make the behavior consistent with lazy loading of an association
						final var associatedEntityMappingType = getAssociatedEntityMappingType();
						if ( associatedEntityMappingType.getEntityPersister().hasFilterForLoadByKey() ) {
							associatedEntityMappingType.applyBaseRestrictions(
									join::applyPredicate,
									lazyTableGroup,
									true,
									creationState.getLoadQueryInfluencers().getEnabledFilters(),
									true,
									null,
									creationState
							);
						}
						associatedEntityMappingType.applyWhereRestrictions(
								join::applyPredicate,
								lazyTableGroup,
								true,
								creationState
						);
						applyAssociationRestrictions( join::applyPredicate, lazyTableGroup, creationState );
						if ( associatedEntityMappingType.getSuperMappingType() != null
								&& !creationState.supportsEntityNameUsage() ) {
							associatedEntityMappingType.applyDiscriminator( null, null, tableGroup, creationState );
						}

						if ( inverseKey == null ) {
							applyAuxiliaryPredicate( lazyTableGroup, join::applyPredicate );
						}
					}
			);
			return join;
		}

		private LazyTableGroup createTableGroup(
				@Nullable String explicitSourceAlias,
				@Nullable SqlAliasBase explicitSqlAliasBase,
				@Nullable SqlAstJoinType requestedJoinType,
				boolean fetched,
				@Nullable Consumer<Predicate> predicateConsumer
		) {
			final var sqlAliasBase = SqlAliasBase.from(
					explicitSqlAliasBase,
					explicitSourceAlias,
					ToOneAttributeMapping.this,
					creationState.getSqlAliasBaseGenerator()
			);

			final boolean canUseInnerJoin;
			final var currentlyProcessingJoinType =
					creationState instanceof SqmToSqlAstConverter sqmToSqlAstConverter
							? sqmToSqlAstConverter.getCurrentlyProcessingJoinType()
							: null;
			if ( currentlyProcessingJoinType != null && currentlyProcessingJoinType != SqlAstJoinType.INNER ) {
				// Don't change the join type though, as that has implications for eager initialization of a LazyTableGroup
				canUseInnerJoin = false;
			}
			else {
				canUseInnerJoin = determineSqlJoinType( lhs, requestedJoinType, fetched ) == SqlAstJoinType.INNER;
			}

			// An explicit correlation is a local root. Its paths must resolve
			// against the target mapping, even for an aggregate of its id.
			final boolean correlated = requestedJoinType != null && isCorrelated();
			final var lazyTableGroup = new LazyTableGroup(
					canUseInnerJoin,
					navigablePath,
					fetched,
					() -> createTableGroupInternal(
							canUseInnerJoin,
							navigablePath,
							fetched,
							null,
							sqlAliasBase,
							targetRead,
							creationState
					),
					// The inverse key belongs to the target's join table. Keep the
					// association mapping for fetches but never read the parent's key.
					inverseKey == null ? ToOneAttributeMapping.this : (producer, path, part) -> false,
					correlated ? entityMappingType : ToOneAttributeMapping.this,
					explicitSourceAlias,
					sqlAliasBase,
					creationState.getCreationContext()
							.getSessionFactory(),
					lhs
			);

			if ( predicateConsumer != null ) {
				final var lhsTableReference = lhs.resolveTableReference( navigablePath, ToOneAttributeMapping.this, lhsTable() );
				lazyTableGroup.setTableGroupInitializerCallback(
						tableGroup -> predicateConsumer.accept( createJoinPredicate( lhsTableReference, tableGroup ) )
				);

				if ( fetched || inverseKey != null ) {
					applyAuxiliaryPredicate( lazyTableGroup, predicateConsumer );
				}
			}

			if ( correlated || inverseKey != null ) {
				// Force initialization of the underlying table group join to retain cardinality
				lazyTableGroup.getPrimaryTableReference();
			}
			else {
				initializeIfNeeded( lhs, requestedJoinType, lazyTableGroup );
			}

			return lazyTableGroup;
		}

		private boolean isCorrelated() {
			var parent = lhs;
			while ( parent.getModelPart() instanceof EmbeddableValuedModelPart ) {
				final var path = parent.getNavigablePath();
				parent = creationState.getFromClauseAccess().findTableGroup( path.getParent() );
				if ( parent == null ) {
					// A delayed collection's foreign key need not have a registered parent.
					assert path.getLocalName().equals( ForeignKeyDescriptor.PART_NAME )
						|| path.getLocalName().equals( ForeignKeyDescriptor.TARGET_PART_NAME );
					return false;
				}
			}
			return parent instanceof CorrelatedTableGroup;
		}

		private String lhsTable() {
			return inverseKey == null ? identifyingColumnsTableExpression : inverseKey.getTargetTable();
		}

		private Predicate createJoinPredicate(TableReference source, TableGroup target) {
			final var descriptor = inverseKey == null ? foreignKeyDescriptor : inverseKey;
			final boolean keyOnTarget = inverseKey != null || sideNature == ForeignKeyDescriptor.Nature.TARGET;
			final String table = keyOnTarget ? descriptor.getKeyTable() : descriptor.getTargetTable();
			final var rhs = target.resolveTableReference( table );
			registerJoinedTableEntityNameUsage( target, table, creationState );
			if ( inverseKey != null ) {
				final var owner = CurrentState.associationOwner( lhs, creationState );
				if ( owner != null ) {
					registerJoinedTableEntityNameUsage( owner, inverseKey.getTargetTable(), creationState );
				}
			}
			return keyOnTarget
					? descriptor.generateJoinPredicate( source, rhs, creationState )
					: descriptor.generateJoinPredicate( rhs, source, creationState );
		}

		private void applyAuxiliaryPredicate(LazyTableGroup target, Consumer<Predicate> consumer) {
			final var auxiliaryMapping = getAssociatedEntityMappingType().getAuxiliaryMapping();
			if ( auxiliaryMapping != null ) {
				targetRead.read( creationState.getLoadQueryInfluencers(), () -> auxiliaryMapping.applyPredicate(
						getAssociatedEntityMappingType(),
						consumer,
						target,
						navigablePath,
						creationState
				) );
			}
		}
	}

	private static boolean tryUpgradeMapKeyJoin(
			PluralTableGroup pluralTableGroup,
			SqlAstCreationState creationState
	) {
		if ( !( creationState.getCurrentProcessingState() instanceof SqlAstQueryNodeProcessingState processingState ) ) {
			return false;
		}
		for ( var root : processingState.getFromClause().getRoots() ) {
			if ( hasRightOrFullJoin( root ) ) {
				continue;
			}
			final var indexJoin = findNonNestedJoin( root, pluralTableGroup.getIndexTableGroup() );
			if ( indexJoin != null ) {
				final var elementTableGroup = pluralTableGroup.getElementTableGroup();
				final var elementJoins = elementTableGroup.getTableGroupJoins();
				if ( !elementJoins.contains( indexJoin ) ) {
					pluralTableGroup.removeTableGroupJoin( indexJoin );
					if ( elementJoins.isEmpty() ) {
						elementTableGroup.addTableGroupJoin( indexJoin );
					}
					else {
						elementTableGroup.prependTableGroupJoin(
								elementJoins.get( 0 ).getNavigablePath(),
								indexJoin
						);
					}
				}
				indexJoin.setJoinType( SqlAstJoinType.INNER );
				return true;
			}
		}
		return false;
	}

	private static @Nullable TableGroupJoin findNonNestedJoin(TableGroup tableGroup, TableGroup joinedGroup) {
		for ( var join : tableGroup.getTableGroupJoins() ) {
			if ( join.getJoinedGroup() == joinedGroup ) {
				return join;
			}
			final var matchingJoin = findNonNestedJoin( join.getJoinedGroup(), joinedGroup );
			if ( matchingJoin != null ) {
				return matchingJoin;
			}
		}
		return null;
	}

	private static boolean hasRightOrFullJoin(TableGroup tableGroup) {
		for ( var join : tableGroup.getTableGroupJoins() ) {
			if ( join.getJoinType() == SqlAstJoinType.RIGHT
					|| join.getJoinType() == SqlAstJoinType.FULL
					|| hasRightOrFullJoin( join.getJoinedGroup() ) ) {
				return true;
			}
		}
		for ( var join : tableGroup.getNestedTableGroupJoins() ) {
			if ( hasRightOrFullJoin( join.getJoinedGroup() ) ) {
				return true;
			}
		}
		return false;
	}

	/**
	 * How the tables of the target of this association, held by the given owner, are read.
	 */
	private TargetRead targetRead(TableGroup lhs, NavigablePath navigablePath, SqlAstCreationState creationState) {
		final var target = getAssociatedEntityMappingType();
		final var auxiliary = target.getAuxiliaryMapping();
		return TargetRead.of(
				hasHistory( target ),
				lhs,
				auxiliary != null && ownerRevision( auxiliary, navigablePath, creationState ) != null,
				creationState
		);
	}

	/**
	 * The foreign key of an association may target a column of a superclass table of a
	 * {@linkplain jakarta.persistence.InheritanceType#JOINED joined} hierarchy, in which case the join
	 * predicate qualifies that column with the superclass table. That table is reached through a table
	 * reference join, which subclass pruning would otherwise remove, leaving the predicate with an
	 * undeclared alias. Register an {@link EntityNameUse#EXPRESSION} for the entity mapping that table so
	 * the join is retained.
	 * <p>
	 * Nothing is registered when the predicate refers to the associated entity's own table: that is the
	 * table group's primary table reference, which is never pruned. Registering a use for it would be
	 * pointless and harmful, since it would suppress narrowing to a concrete subtype.
	 */
	private static void registerJoinedTableEntityNameUsage(
			TableGroup tableGroup,
			String tableExpression,
			SqlAstCreationState creationState) {
		if ( !( tableGroup.getModelPart() instanceof EntityValuedModelPart entityPart ) ) {
			return;
		}
		final var associatedEntityMappingType = entityPart.getEntityMappingType();
		if ( tableExpression.equals( associatedEntityMappingType.getEntityPersister().getTableName() ) ) {
			return;
		}
		var superMappingType = associatedEntityMappingType.getSuperMappingType();
		while ( superMappingType != null ) {
			if ( tableExpression.equals( superMappingType.getEntityPersister().getTableName() ) ) {
				creationState.registerEntityNameUsage(
						tableGroup,
						EntityNameUse.EXPRESSION,
						superMappingType.getEntityName()
				);
				return;
			}
			superMappingType = superMappingType.getSuperMappingType();
		}
	}

	@Override
	public SqlAstJoinType determineSqlJoinType(TableGroup lhs, @Nullable SqlAstJoinType requestedJoinType, boolean fetched) {
		if ( requestedJoinType != null ) {
			return requestedJoinType;
		}
		if ( fetched ) {
			return getDefaultSqlAstJoinType( lhs );
		}
		else {
			return SqlAstJoinType.INNER;
		}
	}

	@Override
	public boolean canUseParentTableGroup(
			TableGroupProducer producer,
			NavigablePath navigablePath,
			ValuedModelPart valuedModelPart) {
		return producer == this
			&& sideNature == ForeignKeyDescriptor.Nature.KEY
			&& !isInverseFormulaReference()
			&& foreignKeyDescriptor.isKeyPart( valuedModelPart );
	}

	private void initializeIfNeeded(TableGroup lhs, @Nullable SqlAstJoinType sqlAstJoinType, TableGroup tableGroup) {
		if ( sqlAstJoinType == SqlAstJoinType.INNER
				&& ( isKeyTableNullable || isNullable || !lhs.canUseInnerJoins() ) ) {
			if ( hasJoinTable ) {
				// Set the join type of the table reference join to INNER to retain cardinality expectation
				final var lhsTableReference =
						lhs.resolveTableReference( tableGroup.getNavigablePath(),
								this, identifyingColumnsTableExpression );
				final var tableReferenceJoins = lhs.getTableReferenceJoins();
				for ( int i = 0; i < tableReferenceJoins.size(); i++ ) {
					final var tableReferenceJoin = tableReferenceJoins.get( i );
					if ( tableReferenceJoin.getJoinedTableReference() == lhsTableReference ) {
						if ( tableReferenceJoin.getJoinType() != SqlAstJoinType.INNER ) {
							tableReferenceJoins.set( i, new TableReferenceJoin( true,
									tableReferenceJoin.getJoinedTableReference(), tableReferenceJoin.getPredicate() ) );
						}
						return;
					}
				}
				throw new AssertionFailure( "Couldn't find table reference join for join table: " + lhsTableReference );
			}
			else {
				// Force initialization of the underlying table group join to retain cardinality
				tableGroup.getPrimaryTableReference();
			}
		}
	}

	@Nullable
	private SqlAstJoinType getJoinTypeForFetch(NavigablePath navigablePath, TableGroup tableGroup) {
		for ( var tableGroupJoin : tableGroup.getTableGroupJoins() ) {
			if ( tableGroupJoin.getNavigablePath().equals( navigablePath ) ) {
				return tableGroupJoin.getJoinType();
			}
		}
		return null;
	}

	public TableGroup createTableGroupInternal(
			boolean canUseInnerJoins,
			NavigablePath navigablePath,
			boolean fetched,
			@Nullable String sourceAlias,
			final SqlAliasBase sqlAliasBase,
			SqlAstCreationState creationState) {
		return createTableGroupInternal( canUseInnerJoins, navigablePath, fetched, sourceAlias,
				sqlAliasBase, TargetRead.QUERY, creationState );
	}

	private TableGroup createTableGroupInternal(
			boolean canUseInnerJoins,
			NavigablePath navigablePath,
			boolean fetched,
			@Nullable String sourceAlias,
			final SqlAliasBase sqlAliasBase,
			TargetRead targetRead,
			SqlAstCreationState creationState) {
		final var entityMappingType = getEntityMappingType();
		final var influencers = creationState.getLoadQueryInfluencers();
		final var primaryTableReference = targetRead.read( influencers,
				() -> entityMappingType.createPrimaryTableReference( sqlAliasBase, creationState ) );

		final var tableGroup = new StandardTableGroup(
				canUseInnerJoins,
				navigablePath,
				this,
				fetched,
				sourceAlias,
				primaryTableReference,
				true,
				sqlAliasBase,
				entityMappingType.getRootEntityDescriptor()::containsTableReference,
				(tableExpression, tg) -> targetRead.read( influencers,
						() -> entityMappingType.createTableReferenceJoin( tableExpression, sqlAliasBase,
								primaryTableReference, creationState ) ),
				creationState.getCreationContext().getSessionFactory()
		);
		if ( entityMappingType.getEntityPersister() instanceof SingleTableEntityPersister persister
				&& persister.hasDuplicateTables() ) {
			tableGroup.setIndexedTableReferenceJoinResolver(
					(path, tableExpression) -> persister.resolveTableReferenceJoinIndex( navigablePath, path, tableExpression ),
					i -> targetRead.read( influencers,
							() -> persister.createTableReferenceJoin( i, sqlAliasBase, primaryTableReference, creationState ) )
			);
		}
		return tableGroup;
	}

	@Override
	public String getSqlAliasStem() {
		return sqlAliasStem;
	}

	public boolean isNullable() {
		return isNullable;
	}

	public boolean isLazy() {
		return isLazy;
	}

	@Override
	public boolean isOptional(){
		return isOptional;
	}

	public boolean isInternalLoadNullable() {
		return isInternalLoadNullable;
	}

	@Nullable
	public NotFoundAction getNotFoundAction() {
		return notFoundAction;
	}

	public boolean isIgnoreNotFound(){
		return notFoundAction == NotFoundAction.IGNORE;
	}

	public boolean hasNotFoundAction() {
		return notFoundAction != null;
	}

	@Override
	public boolean isUnwrapProxy() {
		return unwrapProxy;
	}

	@Nonnull
	@Override
	public EntityMappingType getAssociatedEntityMappingType() {
		return getEntityMappingType();
	}

	@Nonnull
	@Override
	public ModelPart getKeyTargetMatchPart() {
		checkIsReady();
		return foreignKeyDescriptor.getPart( sideNature );
	}

	@Override
	public String toString() {
		return "ToOneAttributeMapping(" + navigableRole + ")@" + System.identityHashCode( this );
	}

	@Override
	public <X, Y> int breakDownJdbcValues(
			@Nullable Object domainValue,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValueBiConsumer<X, Y> valueConsumer,
			@Nullable SharedSessionContractImplementor session) {
		if ( cardinality == ONE_TO_ONE && sideNature == ForeignKeyDescriptor.Nature.TARGET ) {
			return 0;
		}

		final Object value = extractValue( domainValue, session );
		return foreignKeyDescriptor.breakDownJdbcValues( value, offset, x, y, valueConsumer, session );
	}

	@Nullable
	protected Object extractValue(@Nullable Object domainValue, @Nullable SharedSessionContractImplementor session) {
		if ( domainValue == null ) {
			return null;
		}
		if ( domainValue instanceof FilteredAssociationState.Key key ) {
			return key.value();
		}

		if ( referencedPropertyName != null ) {
			domainValue = lazyInitialize( domainValue );
			assert getAssociatedEntityMappingType().getRepresentationStrategy()
					.getInstantiator().isInstance( domainValue );
			return extractAttributePathValue( domainValue, getAssociatedEntityMappingType(), referencedPropertyName );
		}

		return foreignKeyDescriptor.getAssociationKeyFromSide( domainValue, sideNature.inverse(), session );
	}

	/**
	 * For Hibernate Reactive, because it doesn't support lazy initialization, it will override this method and skip it
	 * when possible.
	 */
	protected Object lazyInitialize(Object domainValue) {
		final Object entity = Hibernate.unproxy( domainValue );
		Hibernate.initializeProperty( entity, StringHelper.root( referencedPropertyName ) );
		return entity;
	}

	@Nullable
	protected static Object extractAttributePathValue(Object domainValue, EntityMappingType entityType, String attributePath) {
		if ( ! attributePath.contains( "." ) ) {
			return castNonNull( entityType.findAttributeMapping( attributePath ) ).getValue( domainValue );
		}

		Object value = domainValue;
		ManagedMappingType managedType = entityType;
		final var pathParts = StringHelper.split( ".", attributePath );
		for ( int i = 0; i < pathParts.length; i++ ) {
			assert managedType != null;

			final String pathPart = pathParts[ i ];
			final var attributeMapping = castNonNull( castNonNull( managedType ).findAttributeMapping( pathPart ) );
			if ( value == null ) {
				return null;
			}
			value = attributeMapping.getValue( value );
			managedType =
					attributeMapping.getMappedType() instanceof ManagedMappingType managedMappingType
							? managedMappingType
							: null;
		}

		return value;
	}

	@Override
	public int forEachSelectable(int offset, @Nonnull SelectableConsumer consumer) {
		checkIsReady();
		return sideNature == ForeignKeyDescriptor.Nature.KEY
				? foreignKeyDescriptor.visitKeySelectables( offset, consumer )
				: 0;
	}

	@Override
	public void applySqlSelections(
			@Nonnull NavigablePath navigablePath,
			@Nonnull TableGroup tableGroup,
			@Nonnull DomainResultCreationState creationState) {
		if ( sideNature == ForeignKeyDescriptor.Nature.KEY ) {
			foreignKeyDescriptor.getKeyPart().applySqlSelections( navigablePath, tableGroup, creationState );
		}
	}

	@Override
	public void applySqlSelections(
			@Nonnull NavigablePath navigablePath,
			@Nonnull TableGroup tableGroup,
			@Nonnull DomainResultCreationState creationState,
			@Nonnull BiConsumer<SqlSelection, JdbcMapping> selectionConsumer) {
		if ( sideNature == ForeignKeyDescriptor.Nature.KEY ) {
			foreignKeyDescriptor.getKeyPart().applySqlSelections(
					navigablePath,
					tableGroup,
					creationState,
					selectionConsumer
			);
		}
	}

	@Nonnull
	@Override
	public String getContainingTableExpression() {
		checkIsReady();
		return sideNature == ForeignKeyDescriptor.Nature.KEY
				? foreignKeyDescriptor.getKeyTable()
				: foreignKeyDescriptor.getTargetTable();
	}

	@Override
	public int getJdbcTypeCount() {
		checkIsReady();
		return sideNature == ForeignKeyDescriptor.Nature.KEY
				? foreignKeyDescriptor.getJdbcTypeCount()
				: 0;
	}

	private void checkIsReady() {
		if ( sideNature == null ) {
			// This is expected to happen when processing a
			// PostInitCallbackEntry because the callbacks
			// are not ordered. The exception is caught in
			// MappingModelCreationProcess.executePostInitCallbacks()
			// and the callback is re-queued.
			throw new IllegalStateException( "Not yet ready" );
		}
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping(final int index) {
		return foreignKeyDescriptor.getJdbcMapping( index );
	}

	@Nonnull
	@Override
	public SelectableMapping getSelectable(int columnIndex) {
		if ( sideNature != ForeignKeyDescriptor.Nature.KEY ) {
			throw new IndexOutOfBoundsException( columnIndex );
		}
		return foreignKeyDescriptor.getSelectable( columnIndex );
	}

	@Override
	public int forEachJdbcType(int offset, @Nonnull IndexedConsumer<JdbcMapping> action) {
		return foreignKeyDescriptor.forEachJdbcType( offset, action );
	}

	@Nullable
	@Override
	public Object disassemble(@Nullable Object value, @Nullable SharedSessionContractImplementor session) {
		return foreignKeyDescriptor.disassemble(
				value instanceof FilteredAssociationState.Key key
						? key.value()
						: foreignKeyDescriptor.getAssociationKeyFromSide( value, sideNature.inverse(), session ),
				session
		);
	}

	@Override
	public void addToCacheKey(@Nonnull MutableCacheKeyBuilder cacheKey, @Nullable Object value, @Nullable SharedSessionContractImplementor session) {
		final Object cacheValue =
				value != null && foreignKeyDescriptor.getJavaType().getJavaTypeClass() == value.getClass()
						? value
						: value instanceof FilteredAssociationState.Key key
						? key.value()
						: foreignKeyDescriptor.getAssociationKeyFromSide( value, sideNature.inverse(), session );
		// the value may come from a database snapshot, in this case it corresponds to the value of the key and can be
		// added to the cache key
		foreignKeyDescriptor.addToCacheKey( cacheKey, cacheValue, session );
	}

	@Override
	public <X, Y> int forEachDisassembledJdbcValue(
			@Nullable Object value,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValuesBiConsumer<X, Y> valuesConsumer,
			@Nullable SharedSessionContractImplementor session) {
		return foreignKeyDescriptor.forEachDisassembledJdbcValue( value, offset, x, y, valuesConsumer, session );
	}

	// A secondary select may bind a composite id before the joined
	// target has been hydrated. Use the same key as for identifier equality.
	public @Nullable Object getAssociationKeyForBinding(
			@Nullable Object value,
			@Nullable SharedSessionContractImplementor session
	) {
		if ( referencedPropertyName != null && sideNature == ForeignKeyDescriptor.Nature.KEY
				&& session != null && session.getPersistenceContextInternal().hasLoadContext() ) {
			final var loads = session.getPersistenceContextInternal().getLoadContexts();
			final var key = loads.getIdentifierForeignKey( referencedPropertyName, value );
			if ( key != null ) {
				return key;
			}
		}
		return foreignKeyDescriptor.getAssociationKeyFromSide( value, sideNature.inverse(), session );
	}

	@Override
	public <X, Y> int forEachJdbcValue(
			@Nullable Object value,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValuesBiConsumer<X, Y> consumer,
			@Nullable SharedSessionContractImplementor session) {
		return foreignKeyDescriptor.forEachDisassembledJdbcValue(
				foreignKeyDescriptor.disassemble(
						value instanceof FilteredAssociationState.Key key
						? key.value()
						: getAssociationKeyForBinding( value, session ),
						session
				),
				offset,
				x,
				y,
				consumer,
				session
		);
	}
}
