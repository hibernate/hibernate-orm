package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;

import java.util.function.Consumer;

import org.hibernate.annotations.NotFoundAction;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Map;
import org.hibernate.metamodel.mapping.AssociationKey;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.CollectionTableGroup;
import org.hibernate.sql.ast.spi.query.from.OneToManyTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoinProducer;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static java.util.Objects.requireNonNullElse;
import static org.hibernate.sql.ast.spi.query.from.RestrictedTableReference.restrictionsOn;


/**
 * order( id, ... )
 * item( id, order_fk, ... )
 *
 * `Order#items`
 * 		table : item
 * 		key : order_fk
 * 		element : id
 *
 * @author Steve Ebersole
 */
public class OneToManyCollectionPart extends AbstractEntityCollectionPart implements TableGroupJoinProducer {
	@Nullable private final String mapKeyPropertyName;
	@Nullable private AssociationKey fetchAssociationKey;

	public OneToManyCollectionPart(
			Nature nature,
			Collection bootCollectionDescriptor,
			CollectionPersister collectionDescriptor,
			EntityMappingType elementTypeDescriptor,
			MappingModelCreationProcess creationProcess) {
		this( nature, bootCollectionDescriptor, collectionDescriptor, elementTypeDescriptor, NotFoundAction.EXCEPTION, creationProcess );
	}

	public OneToManyCollectionPart(
			Nature nature,
			Collection bootCollectionDescriptor,
			CollectionPersister collectionDescriptor,
			EntityMappingType elementTypeDescriptor,
			NotFoundAction notFoundAction,
			MappingModelCreationProcess creationProcess) {
		super( nature, bootCollectionDescriptor, collectionDescriptor, elementTypeDescriptor, notFoundAction, creationProcess );
		mapKeyPropertyName =
				nature == Nature.INDEX && bootCollectionDescriptor instanceof Map map
						? map.getMapKeyPropertyName()
						: null;
	}

	/**
	 * For Hibernate Reactive
	 */
	protected OneToManyCollectionPart(OneToManyCollectionPart original) {
		super( original );
		this.mapKeyPropertyName = original.mapKeyPropertyName;
		this.fetchAssociationKey = original.fetchAssociationKey;
	}

	@Override
	public Cardinality getCardinality() {
		return Cardinality.ONE_TO_MANY;
	}

	@Override
	public <X, Y> int breakDownJdbcValues(
			@Nullable Object domainValue,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValueBiConsumer<X, Y> valueConsumer,
			@Nullable SharedSessionContractImplementor session) {
		return getAssociatedEntityMappingType().getIdentifierMapping().breakDownJdbcValues(
				disassemble( domainValue, session ),
				offset,
				x,
				y,
				valueConsumer,
				session
		);
	}

	private ForeignKeyDescriptor getKeyDescriptor() {
		return getCollectionDescriptor().getAttributeMapping().getKeyDescriptor();
	}

	@Nonnull
	@Override
	public String getContainingTableExpression() {
		return getKeyDescriptor().getContainingTableExpression();
	}

	@Nonnull
	@Override
	public SelectableMapping getSelectable(int columnIndex) {
		return getKeyDescriptor().getSelectable( columnIndex );
	}

	@Override
	public int forEachSelectable(int offset, @Nonnull SelectableConsumer consumer) {
		return getKeyDescriptor().getKeyPart().forEachSelectable( offset, consumer );
	}

	@Override
	protected AssociationKey resolveFetchAssociationKey() {
		return castNonNull( fetchAssociationKey );
	}

	@Override
	public boolean hasPartitionedSelectionMapping() {
		return false;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// TableGroupJoinProducer

	@Override
	public SqlAstJoinType getDefaultSqlAstJoinType(TableGroup parentTableGroup) {
		return SqlAstJoinType.INNER;
	}

	@Override
	public boolean isSimpleJoinPredicate(Predicate predicate) {
		return getKeyDescriptor().isSimpleJoinPredicate( predicate );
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
		if ( lhs instanceof CollectionTableGroup ) {
			final var sqlAliasBase = SqlAliasBase.from(
					explicitSqlAliasBase,
					explicitSourceAlias,
					this,
					creationState.getSqlAliasBaseGenerator()
			);
			final var entityTableGroup = createAssociatedTableGroup(
					lhs.canUseInnerJoins(),
					navigablePath,
					fetched,
					explicitSourceAlias,
					sqlAliasBase,
					canBeLateral,
					creationState
			);
			final var tableGroupJoin = new TableGroupJoin( navigablePath, joinType, entityTableGroup );
			final var entityTableReference = entityTableGroup.getPrimaryTableReference();
			final var restrictions = restrictionsOn( entityTableReference, entityTableGroup, tableGroupJoin );
			// Join on entity identifier: collection_table.child_id = entity.id
			getAssociatedEntityMappingType().getIdentifierMapping().forEachSelectable(
					(i, sel) -> restrictions.applyPredicate(
							new ComparisonPredicate(
									new ColumnReference( lhs.getPrimaryTableReference(), sel ),
									ComparisonOperator.EQUAL,
									new ColumnReference( entityTableReference, sel )
							)
					)
			);
			return withMapKeyJoin(
					tableGroupJoin,
					entityTableGroup,
					navigablePath,
					fetched,
					addsPredicate,
					creationState
			);
		}
		else if ( lhs instanceof OneToManyTableGroup otmTableGroup ) {
			final var elementTableGroup = otmTableGroup.getElementTableGroup();
			final var tableGroupJoin = new TableGroupJoin( navigablePath, joinType, elementTableGroup );
			return withMapKeyJoin( tableGroupJoin,
					elementTableGroup,
					navigablePath,
					fetched,
					addsPredicate,
					creationState
			);
		}
		else {
			throw new IllegalStateException(
					"Unexpected table group type for OneToManyCollectionPart: " + lhs.getClass().getName()
			);
		}
	}

	private TableGroupJoin withMapKeyJoin(
			TableGroupJoin tableGroupJoin,
			TableGroup elementTableGroup,
			NavigablePath navigablePath,
			boolean fetched,
			boolean addsPredicate,
			SqlAstCreationState creationState) {
		if ( mapKeyPropertyName != null ) {
			final var elementPart =
					(EntityCollectionPart)
							getCollectionDescriptor().getAttributeMapping()
									.getElementDescriptor();
			if ( elementPart.getAssociatedEntityMappingType().findAttributeMapping( mapKeyPropertyName )
					instanceof ToOneAttributeMapping toOne ) {
				final var mapKeyPropertyPath = navigablePath.append( mapKeyPropertyName );
				final var mapKeyJoin = toOne.createTableGroupJoin(
						mapKeyPropertyPath,
						elementTableGroup,
						null,
						null,
						null,
						fetched,
						addsPredicate,
						creationState
				);
				creationState.getFromClauseAccess()
						.registerTableGroup( mapKeyPropertyPath, mapKeyJoin.getJoinedGroup() );
				return mapKeyJoin;
			}
		}
		return tableGroupJoin;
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
		return createTableGroupInternal(
				true,
				navigablePath,
				fetched,
				explicitSourceAlias,
				creationState.getSqlAliasBaseGenerator().createSqlAliasBase( getSqlAliasStem() ),
				false,
				creationState
		);
	}

	public TableGroup createAssociatedTableGroup(
			boolean canUseInnerJoins,
			NavigablePath append,
			boolean fetched,
			@Nullable String sourceAlias,
			SqlAliasBase sqlAliasBase,
			boolean canBeLateral,
			SqlAstCreationState creationState) {
		return createTableGroupInternal(
				canUseInnerJoins,
				append,
				fetched,
				sourceAlias,
				sqlAliasBase,
				canBeLateral,
				creationState
		);
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Initialization

	@Override
	public boolean finishInitialization(
			CollectionPersister collectionDescriptor,
			Collection bootValueMapping,
			String fkTargetModelPartName,
			MappingModelCreationProcess creationProcess) {
		final var pluralAttribute = getCollectionDescriptor().getAttributeMapping();
		if ( pluralAttribute == null ) {
			return false;
		}
		else {
			final var foreignKey = pluralAttribute.getKeyDescriptor();
			if ( foreignKey == null ) {
				return false;
			}
			else {
				fetchAssociationKey = foreignKey.getAssociationKey();
				return true;
			}
		}
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping(final int index) {
		return getEntityMappingType().getJdbcMapping( index );
	}

}
