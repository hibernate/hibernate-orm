package org.hibernate.metamodel.mapping.internal;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

import jakarta.annotation.Nonnull;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.annotations.NotFoundAction;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Constraint;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.Map;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.mapping.AssociationKey;
import org.hibernate.metamodel.mapping.BasicEntityIdentifierMapping;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.CompositeIdentifierMapping;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityAssociationMapping;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.VirtualModelPart;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.type.EntityType;

import jakarta.annotation.Nullable;

import static java.util.Objects.requireNonNullElse;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.createInverseModelPart;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getCollectionPropertyPath;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getPropertyOrder;
import static org.hibernate.sql.ast.spi.query.from.RestrictedTableReference.restrictionsOn;

/**
 * Entity-valued collection-part mapped through a join table.  Models both <ul>
 *     <li>{@link jakarta.persistence.ManyToMany} mappings</li>
 *     <li>{@link jakarta.persistence.OneToMany} with {@link jakarta.persistence.JoinTable} mappings</li>
 * </ul>
 *
 * ```
 * user( id, ... )
 * group( id, ... )
 * membership( user_fk, group_fk )
 *
 * `Group.membership`
 * 		table: membership
 * 		key: group_fk
 * 		element: user_fk
 * ```
 *
 * @author Steve Ebersole
 */
public class ManyToManyCollectionPart extends AbstractEntityCollectionPart
		implements EntityAssociationMapping, LazyTableGroup.ParentTableGroupUseChecker {
	@SuppressWarnings("NullAway.Init") // Assigned during mapping model initialization.
	private ForeignKeyDescriptor foreignKey;
	@SuppressWarnings("NullAway.Init") // Assigned during mapping model initialization.
	private ValuedModelPart fkTargetModelPart;
	private final boolean unique;

	public ManyToManyCollectionPart(
			Nature nature,
			Collection collectionBootDescriptor,
			CollectionPersister collectionDescriptor,
			EntityMappingType associatedEntityDescriptor,
			MappingModelCreationProcess creationProcess) {
		this( nature, collectionBootDescriptor, collectionDescriptor, associatedEntityDescriptor, NotFoundAction.EXCEPTION,  creationProcess );
	}

	public ManyToManyCollectionPart(
			Nature nature,
			Collection collectionBootDescriptor,
			CollectionPersister collectionDescriptor,
			EntityMappingType associatedEntityDescriptor,
			NotFoundAction notFoundAction,
			MappingModelCreationProcess creationProcess) {
		super( nature, collectionBootDescriptor, collectionDescriptor, associatedEntityDescriptor, notFoundAction, creationProcess );
		unique = nature == Nature.ELEMENT
				&& hasUniqueKey( collectionBootDescriptor.getElement(), collectionBootDescriptor.getCollectionTable() );
	}

	/// Whether a primary key or unique key of the collection table has no column
	/// which is not a column of the given element.
	private static boolean hasUniqueKey(Value element, Table collectionTable) {
		if ( element.hasFormula() ) {
			return false;
		}
		final var columns = element.getColumns();
		for ( var column : columns ) {
			if ( column.isUnique() ) {
				return true;
			}
		}
		final var primaryKey = collectionTable.getPrimaryKey();
		if ( primaryKey != null && isKeyOf( primaryKey, columns ) ) {
			return true;
		}
		for ( var uniqueKey : collectionTable.getUniqueKeys().values() ) {
			if ( isKeyOf( uniqueKey, columns ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean isKeyOf(Constraint key, List<Column> columns) {
		final var keyColumns = key.getColumns();
		return !keyColumns.isEmpty() && columns.containsAll( keyColumns );
	}

	@Override
	public Cardinality getCardinality() {
		return Cardinality.MANY_TO_MANY;
	}

	/// Whether an element belongs to at most one row of the collection table,
	/// since a primary key or unique key of the table has no column which is
	/// not a column of the element. A one-to-many association which is mapped
	/// to a join table has such a key, and so does a many-to-many association
	/// with a unique inverse join column. Then even a bag never holds the same
	/// element twice.
	public boolean isUnique() {
		return unique;
	}

	@Nonnull
	@Override
	public ModelPart getInclusionCheckPart() {
		return getForeignKeyDescriptor().getKeyPart();
	}

	@Override
	protected AssociationKey resolveFetchAssociationKey() {
		assert getForeignKeyDescriptor() != null;
		return getForeignKeyDescriptor().getAssociationKey();
	}

	@Nullable
	@Override
	public ModelPart findSubPart(@Nonnull String name, @Nullable EntityMappingType targetType) {
		// Prefer resolving the key part of the foreign key rather than the target part if possible
		// to allow deferring the initialization of the target table group, omitting it if possible.
		// This is not possible for one-to-many associations because we need to create the target table group eagerly,
		// to preserve the cardinality. Also, the OneToManyTableGroup has no reference to the parent table group
		if ( foreignKey != null && getTargetKeyPropertyNames().contains( name ) ) {
			final var keyPart = foreignKey.getKeyPart();
			return keyPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart
				&& keyPart instanceof VirtualModelPart
					? embeddableValuedModelPart.findSubPart( name, targetType )
					: keyPart;
		}
		else {
			return super.findSubPart( name, targetType );
		}
	}

	@Nonnull
	@Override
	public Set<String> getTargetKeyPropertyNames() {
		return targetKeyPropertyNames;
	}

	@Override
	public <X, Y> int breakDownJdbcValues(
			@Nullable Object domainValue,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValueBiConsumer<X, Y> valueConsumer, @Nullable SharedSessionContractImplementor session) {
		return fkTargetModelPart.breakDownJdbcValues( domainValue, offset, x, y, valueConsumer, session );
	}

	@Nonnull
	@Override
	public SelectableMapping getSelectable(int columnIndex) {
		return foreignKey.getKeyPart().getSelectable( columnIndex );
	}

	@Nonnull
	@Override
	public String getContainingTableExpression() {
		return fkTargetModelPart.getContainingTableExpression();
	}

	@Override
	public int forEachSelectable(int offset, @Nonnull SelectableConsumer consumer) {
		foreignKey.getKeyPart().forEachSelectable( offset, consumer );
		return getJdbcTypeCount();
	}

	@Override
	public void forEachInsertable(@Nonnull SelectableConsumer consumer) {
		forEachSelectable(
				(selectionIndex, selectableMapping) -> {
					if ( foreignKey.getKeyPart().getSelectable( selectionIndex ).isInsertable() ) {
						consumer.accept( selectionIndex, selectableMapping );
					}
				}
		);
	}

	@Override
	public void forEachUpdatable(@Nonnull SelectableConsumer consumer) {
		forEachSelectable(
				(selectionIndex, selectableMapping) -> {
					if ( foreignKey.getKeyPart().getSelectable( selectionIndex ).isUpdateable() ) {
						consumer.accept( selectionIndex, selectableMapping );
					}
				}
		);
	}

	@Override
	public <X, Y> int decompose(
			@Nullable Object domainValue,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValueBiConsumer<X, Y> valueConsumer,
			@Nullable SharedSessionContractImplementor session) {
		return foreignKey.getKeyPart().decompose(
				foreignKey.getAssociationKeyFromSide( domainValue, foreignKey.getTargetSide(), session ),
				offset,
				x,
				y,
				valueConsumer,
				session
		);
	}



	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Association / TableGroupJoinProducer

	@Nonnull
	@Override
	public ForeignKeyDescriptor getForeignKeyDescriptor() {
		return foreignKey;
	}

	@Nonnull
	@Override
	public ForeignKeyDescriptor.Nature getSideNature() {
		return ForeignKeyDescriptor.Nature.KEY;
	}

	@Override
	public SqlAstJoinType getDefaultSqlAstJoinType(TableGroup parentTableGroup) {
		return SqlAstJoinType.INNER;
	}

	@Override
	public boolean isSimpleJoinPredicate(Predicate predicate) {
		return getForeignKeyDescriptor().isSimpleJoinPredicate( predicate );
	}

	@Override
	public boolean isReferenceToPrimaryKey() {
		return getForeignKeyDescriptor().getTargetPart().isEntityIdentifierMapping();
	}

	@Override
	public boolean isFkOptimizationAllowed() {
		return true;
	}

	@Nonnull
	@Override
	public ModelPart getKeyTargetMatchPart() {
		return fkTargetModelPart instanceof ToOneAttributeMapping
				? foreignKey.getKeyPart()
				: fkTargetModelPart;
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
		return createTableGroupJoin(
				navigablePath,
				lhs,
				explicitSourceAlias,
				explicitSqlAliasBase,
				requestedJoinType,
				fetched,
				addsPredicate,
				false,
				creationState
		);
	}

	@Override
	TableGroupJoin createTableGroupJoin(
			NavigablePath navigablePath,
			TableGroup lhs,
			@Nullable String explicitSourceAlias,
			@Nullable SqlAliasBase explicitSqlAliasBase,
			@Nullable SqlAstJoinType requestedJoinType,
			boolean fetched,
			boolean addsPredicate,
			boolean canBeLateral,
			SqlAstCreationState creationState) {
		final var joinType = requireNonNullElse( requestedJoinType, SqlAstJoinType.INNER );
		final var lazyTableGroup = createRootTableGroupJoin(
				navigablePath,
				lhs,
				explicitSourceAlias,
				explicitSqlAliasBase,
				requestedJoinType,
				fetched,
				canBeLateral,
				null,
				creationState
		);

		final var join = new TableGroupJoin( navigablePath, joinType, lazyTableGroup );

		lazyTableGroup.setTableGroupInitializerCallback( partTableGroup -> {
			// `partTableGroup` is the association table group
			final var partTableReference = partTableGroup.getPrimaryTableReference();
			restrictionsOn( partTableReference, partTableGroup, join ).applyPredicate(
					foreignKey.generateJoinPredicate(
							partTableReference,
							lhs.resolveTableReference( foreignKey.getKeyTable() ),
							creationState
					)
			);
		} );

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
		return createRootTableGroupJoin(
				navigablePath,
				lhs,
				explicitSourceAlias,
				explicitSqlAliasBase,
				requestedJoinType,
				fetched,
				false,
				predicateConsumer,
				creationState
		);
	}

	private LazyTableGroup createRootTableGroupJoin(
			NavigablePath navigablePath,
			TableGroup lhs,
			@Nullable String explicitSourceAlias,
			@Nullable SqlAliasBase explicitSqlAliasBase,
			@Nullable SqlAstJoinType requestedJoinType,
			boolean fetched,
			boolean canBeLateral,
			@Nullable Consumer<Predicate> predicateConsumer,
			SqlAstCreationState creationState) {
		final var joinType = requireNonNullElse( requestedJoinType, SqlAstJoinType.INNER );
		final boolean canUseInnerJoin = joinType == SqlAstJoinType.INNER || lhs.canUseInnerJoins();
		final var sqlAliasBase = SqlAliasBase.from(
				explicitSqlAliasBase,
				explicitSourceAlias,
				this,
				creationState.getSqlAliasBaseGenerator()
		);

		// the element is built lazily, but in the context of the join, which may be current state
		final var influencers = creationState.getLoadQueryInfluencers();
		final Object changesetId = influencers.getTemporalIdentifier();
		final boolean historyTables = influencers.readsHistoryTables();
		final var lazyTableGroup = new LazyTableGroup(
				canUseInnerJoin,
				navigablePath,
				fetched,
				() -> influencers.withTemporalIdentifier( changesetId, historyTables,
						() -> createTableGroupInternal(
								canUseInnerJoin,
								navigablePath,
								fetched,
								null,
								sqlAliasBase,
								canBeLateral,
								creationState
						) ),
				this,
				this,
				explicitSourceAlias,
				sqlAliasBase,
				creationState.getCreationContext()
						// TODO: FIXME
						.getSessionFactory(),
				lhs
		);

		if ( predicateConsumer != null ) {
			final var keySideTableReference =
					lhs.resolveTableReference( navigablePath, foreignKey.getKeyTable() );
			lazyTableGroup.setTableGroupInitializerCallback(
					tableGroup -> predicateConsumer.accept(
							foreignKey.generateJoinPredicate(
									tableGroup.getPrimaryTableReference(),
									keySideTableReference,
									creationState
							)
					)
			);
		}

		return lazyTableGroup;
	}

	@Override
	public boolean canUseParentTableGroup(
			TableGroupProducer producer,
			NavigablePath navigablePath,
			ValuedModelPart valuedModelPart) {
		return foreignKey.isKeyPart( valuedModelPart );
	}

	@Override
	public boolean hasPartitionedSelectionMapping() {
		return foreignKey.hasPartitionedSelectionMapping();
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Initialization

	@Override
	public boolean finishInitialization(
			CollectionPersister collectionDescriptor,
			Collection bootCollectionDescriptor,
			String fkTargetModelPartName,
			MappingModelCreationProcess creationProcess) {
		if ( fkTargetModelPartName != null ) {
			// @OneToMany + @JoinTable w/ @JoinColumn( referencedColumnName="fkTargetModelPartName" )
			fkTargetModelPart =
					resolveNamedTargetPart( fkTargetModelPartName, getAssociatedEntityMappingType(), collectionDescriptor );
		}
		else if ( getNature() == Nature.INDEX ) {
			assert bootCollectionDescriptor.isIndexed();

			final var pluralAttribute = collectionDescriptor.getAttributeMapping();
			final String mapKeyPropertyName = ( (Map) bootCollectionDescriptor ).getMapKeyPropertyName();
			if ( isNotEmpty( mapKeyPropertyName ) ) {
				// @MapKey( name="fkTargetModelPartName" )
				final var elementDescriptor = (EntityCollectionPart) pluralAttribute.getElementDescriptor();
				final var entityMappingType = elementDescriptor.getEntityMappingType();
				fkTargetModelPart = resolveNamedTargetPart( mapKeyPropertyName, entityMappingType, collectionDescriptor );
			}
			else {
				fkTargetModelPart = getAssociatedEntityMappingType().getIdentifierMappingForJoin();
//				fkTargetModelPart = getAssociatedEntityMappingType().getIdentifierMapping();
			}
		}
		else if ( isNotEmpty( bootCollectionDescriptor.getMappedByProperty() ) ) {
			final var mappedByPart =
					resolveNamedTargetPart( bootCollectionDescriptor.getMappedByProperty(),
							getAssociatedEntityMappingType(), collectionDescriptor );
			if ( mappedByPart instanceof ToOneAttributeMapping
					|| mappedByPart instanceof DiscriminatedAssociationAttributeMapping ) {
				////////////////////////////////////////////////
				// E.g.
				//
				// @Entity
				// class Book {
				// 	...
				// 	@ManyToOne(fetch = FetchType.LAZY)
				// 	@JoinTable(name = "author_book",
				// 	            joinColumns = @JoinColumn(name = "book_id"),
				// 	            inverseJoinColumns = @JoinColumn(name="author_id",nullable = false))
				// 	private Author author;
				// }
				//
				// @Entity
				// class Author {
				// 	...
				// 	@OneToMany(mappedBy = "author")
				// 	private List<Book> books;
				// }

				// create the foreign-key from the join-table (author_book) to the part table (Book) :
				//		`author_book.book_id -> Book.id`

				final var elementDescriptor = (ManyToOne) bootCollectionDescriptor.getElement();
				assert elementDescriptor.isReferenceToPrimaryKey();

				final String collectionTableName = collectionDescriptor.getTableName();

				// this fk will refer to the associated entity's id.  if that id is not ready yet, delay this creation
				if ( getAssociatedEntityMappingType().getIdentifierMapping() == null ) {
					return false;
				}

				foreignKey = createJoinTablePartForeignKey(
						collectionTableName,
						elementDescriptor,
						getCollectionPropertyPath( collectionDescriptor ),
						creationProcess
				);
//				creationProcess.registerForeignKey( this, foreignKey );
			}
			else {
				final var manyToManyInverse = (PluralAttributeMapping) mappedByPart;
				if ( manyToManyInverse.getKeyDescriptor() == null ) {
					// the collection-key is not yet ready, we need to wait
					return false;
				}
				foreignKey = manyToManyInverse.getKeyDescriptor();
			}

			fkTargetModelPart = foreignKey.getTargetPart();
			return true;
		}
		else {
			// non-inverse @ManyToMany
			fkTargetModelPart = getAssociatedEntityMappingType().getIdentifierMappingForJoin();
//			fkTargetModelPart = getAssociatedEntityMappingType().getIdentifierMapping();
		}

		if ( getNature() == Nature.ELEMENT ) {
			final Value element = bootCollectionDescriptor.getElement();
			foreignKey = createForeignKeyDescriptor(
					element,
					(EntityType) collectionDescriptor.getElementType(),
					fkTargetModelPart,
					getCollectionPropertyPath( collectionDescriptor ),
					creationProcess
			);
		}
		else {
			assert bootCollectionDescriptor.isIndexed();
			final Value index = ( (IndexedCollection) bootCollectionDescriptor ).getIndex();
			foreignKey = createForeignKeyDescriptor(
					index,
					(EntityType) castNonNull( collectionDescriptor.getIndexType() ),
					fkTargetModelPart,
					null, // No @MapKeyFormula or @OrderFormula
					creationProcess
			);
		}

		return true;
	}

	private ForeignKeyDescriptor createJoinTablePartForeignKey(
			String collectionTableName,
			ManyToOne elementBootDescriptor,
			@Nullable String propertyPath,
			MappingModelCreationProcess creationProcess) {
		final var associatedEntityMapping = getAssociatedEntityMappingType();
		final var associatedIdMapping = associatedEntityMapping.getIdentifierMapping();
		assert associatedIdMapping != null;

		// NOTE : `elementBootDescriptor` describes the key side of the fk
		// NOTE : `associatedIdMapping` is the target side model-part

		// we have the fk target model-part and selectables via the associated entity's id mapping
		// and need to create the inverse (key) selectable-mappings and composite model-part

		if ( associatedIdMapping.getNature() == EntityIdentifierMapping.Nature.SIMPLE ) {
			final var targetModelPart = (BasicEntityIdentifierMapping) associatedIdMapping;

			assert elementBootDescriptor.getColumns().size() == 1;
			final Column keyColumn = elementBootDescriptor.getColumns().get( 0 );

			final var keySelectableMapping = SelectableMappingImpl.from(
					collectionTableName,
					keyColumn,
					propertyPath,
					null,
					targetModelPart.getJdbcMapping(),
					true,
					false,
					false,
					false,
					creationProcess.getCreationContext()
			);

			final var keyModelPart = BasicAttributeMapping.withSelectableMapping(
					associatedEntityMapping,
					targetModelPart,
					targetModelPart.getPropertyAccess(),
					true,
					false,
					keySelectableMapping
			);

			return new SimpleForeignKeyDescriptor(
					// the key
					keyModelPart,
					// the target
					targetModelPart,
					// refers to primary key
					true,
					!elementBootDescriptor.isNullable(),
					// do not swap the sides
					false
			);
		}
		else {
			final var targetModelPart = (CompositeIdentifierMapping) associatedIdMapping;

			final var keySelectableMappings = SelectableMappingsImpl.from(
					collectionTableName,
					elementBootDescriptor,
					getPropertyOrder( elementBootDescriptor, creationProcess ),
					propertyPath,
					null,
					elementBootDescriptor.getColumnInsertability(),
					elementBootDescriptor.getColumnUpdateability(),
					creationProcess.getCreationContext()
			);

			return new EmbeddedForeignKeyDescriptor(
					collectionTableName,
					keySelectableMappings,
					createInverseModelPart(
							targetModelPart,
							associatedEntityMapping,
							this,
							keySelectableMappings,
							creationProcess
					),
					targetModelPart.getContainingTableExpression(),
					targetModelPart.getPartMappingType(),
					targetModelPart,
					!elementBootDescriptor.isNullable(),
					creationProcess
			);
		}
	}

	static ValuedModelPart resolveNamedTargetPart(
			String targetPartName,
			EntityMappingType entityMappingType,
			CollectionPersister collectionDescriptor) {
		final var namedPart = entityMappingType.findByPath( targetPartName );
		if ( namedPart == null ) {
			// This is expected to happen when processing a
			// PostInitCallbackEntry because the callbacks
			// are not ordered. The exception is caught in
			// MappingModelCreationProcess.executePostInitCallbacks()
			// and the callback is re-queued.
			throw new IllegalStateException(
					String.format(
							Locale.ROOT,
							"Could not resolve path `%s` relative to `%s` for many-to-many foreign-key target mapping - `%s`",
							targetPartName,
							entityMappingType.getEntityName(),
							collectionDescriptor.getRole()
					)
			);
		}
		return (ValuedModelPart) namedPart;
	}

	private ForeignKeyDescriptor createForeignKeyDescriptor(
			Value fkBootDescriptorSource,
			EntityType entityType,
			ModelPart fkTargetModelPart,
			@Nullable String propertyPath,
			MappingModelCreationProcess creationProcess) {
		assert fkTargetModelPart != null;

		// If this is mapped by a to-one attribute, we can use the FK of that attribute
		if ( fkTargetModelPart instanceof ToOneAttributeMapping toOneAttributeMapping ) {
			if ( toOneAttributeMapping.getForeignKeyDescriptor() == null ) {
				throw new IllegalStateException( "Not yet ready: " + toOneAttributeMapping );
			}
			return determineForeignKey(
					toOneAttributeMapping.getForeignKeyDescriptor(),
					fkBootDescriptorSource,
					propertyPath,
					creationProcess
			);
		}

		if ( fkTargetModelPart instanceof ManyToManyCollectionPart targetModelPart ) {
			// can this ever be anything other than another (the inverse) many-to-many part?
			if ( targetModelPart.getForeignKeyDescriptor() == null ) {
				throw new IllegalStateException( "Not yet ready: " + targetModelPart );
			}
			return determineForeignKey(
					targetModelPart.getForeignKeyDescriptor(),
					fkBootDescriptorSource,
					propertyPath,
					creationProcess
			);
		}

		final String collectionTableName =
				( (CollectionMutationTarget) getCollectionDescriptor() )
						.getCollectionTableMapping().getTableName();

		final var basicFkTarget = fkTargetModelPart.asBasicValuedModelPart();
		if ( basicFkTarget != null ) {
			return createSimpleForeignKeyDescriptor(
					fkBootDescriptorSource,
					entityType,
					creationProcess,
					collectionTableName,
					basicFkTarget,
					propertyPath
			);
		}

		if ( fkTargetModelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			return MappingModelCreationHelper.buildEmbeddableForeignKeyDescriptor(
					propertyPath,
					embeddableValuedModelPart,
					fkBootDescriptorSource,
					findContainingEntityMapping(),
					getCollectionDescriptor().getAttributeMapping(),
					null,
					false,
					fkBootDescriptorSource.getColumnInsertability(),
					fkBootDescriptorSource.getColumnUpdateability(),
					creationProcess
			);
		}

		throw new UnsupportedOperationException(
				"Could not create many-to-many foreign-key : " + getNavigableRole().getFullPath()
		);
	}

	private ForeignKeyDescriptor determineForeignKey(
			ForeignKeyDescriptor foreignKeyDescriptor,
			Value fkBootDescriptorSource,
			@Nullable String propertyPath,
			MappingModelCreationProcess creationProcess) {
		final int selectableCount = foreignKeyDescriptor.getJdbcTypeCount();
		final var keyPart = foreignKeyDescriptor.getKeyPart();
		for ( int i = 0; i < selectableCount; i++ ) {
			final var selectable = keyPart.getSelectable( i );
			if ( selectable.isInsertable() != fkBootDescriptorSource.isColumnInsertable( i )
				|| selectable.isUpdateable() != fkBootDescriptorSource.isColumnUpdateable( i ) ) {
				final var attributeMapping = keyPart.asAttributeMapping();
				final var declaringType =
						attributeMapping == null ? null : attributeMapping.getDeclaringType();
				final var selectableMappings = SelectableMappingsImpl.from(
						keyPart.getContainingTableExpression(),
						fkBootDescriptorSource,
						getPropertyOrder( fkBootDescriptorSource, creationProcess ),
						propertyPath,
						null,
						fkBootDescriptorSource.getColumnInsertability(),
						fkBootDescriptorSource.getColumnUpdateability(),
						creationProcess.getCreationContext()
				);
				return foreignKeyDescriptor.withKeySelectionMapping(
						declaringType,
						this,
						selectableMappings::getSelectable,
						creationProcess
				);
			}
		}

		return foreignKeyDescriptor;
	}

	private SimpleForeignKeyDescriptor createSimpleForeignKeyDescriptor(
			Value fkBootDescriptorSource,
			EntityType entityType,
			MappingModelCreationProcess creationProcess,
			String fkKeyTableName,
			BasicValuedModelPart basicFkTargetPart,
			@Nullable String propertyPath) {
		final boolean columnInsertable;
		final boolean columnUpdateable;
		if ( getNature() == Nature.ELEMENT && !fkBootDescriptorSource.getSelectables().get( 0 ).isFormula() ) {
			// Replicate behavior of AbstractCollectionPersister#elementColumnIsSettable
			columnInsertable = true;
			columnUpdateable = true;
		}
		else {
			columnInsertable = fkBootDescriptorSource.isColumnInsertable( 0 );
			columnUpdateable = fkBootDescriptorSource.isColumnUpdateable( 0 );
		}
		final var fkValue = (SimpleValue) fkBootDescriptorSource;
		final var keySelectableMapping = SelectableMappingImpl.from(
				fkKeyTableName,
				fkBootDescriptorSource.getSelectables().get( 0 ),
				propertyPath,
				null,
				basicFkTargetPart.getJdbcMapping(),
				columnInsertable,
				columnUpdateable,
				fkValue.isPartitionKey(),
				false,
				creationProcess.getCreationContext()
		);

		// here we build a ModelPart that represents the many-to-many table key referring to the element table
		return new SimpleForeignKeyDescriptor(
				getAssociatedEntityMappingType(),
				keySelectableMapping,
				basicFkTargetPart,
				entityType.isReferenceToPrimaryKey(),
				fkValue.isConstrained()
		);
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping(final int index) {
		return getEntityMappingType().getJdbcMapping( index );
	}
}
