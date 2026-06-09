package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.hibernate.AssertionFailure;
import org.hibernate.engine.FetchStyle;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.util.IndexedConsumer;
import org.hibernate.metamodel.mapping.AttributeMetadata;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.MappingType;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.metamodel.mapping.PropertyBasedMapping;
import org.hibernate.metamodel.mapping.SelectableMappings;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.StandardVirtualTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchOptions;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.graph.embeddable.internal.AggregateArrayFetchImpl;
import org.hibernate.sql.results.graph.embeddable.EmbeddableValuedFetchable;
import org.hibernate.sql.results.graph.embeddable.internal.AggregateEmbeddableFetchImpl;
import org.hibernate.sql.results.graph.embeddable.internal.AggregateEmbeddableResultImpl;
import org.hibernate.sql.results.graph.embeddable.internal.EmbeddableFetchImpl;
import org.hibernate.sql.results.graph.embeddable.internal.EmbeddableResultImpl;
import org.hibernate.sql.results.graph.embeddable.internal.EmbeddableSnapshotResult;

import org.hibernate.type.descriptor.java.BasicPluralJavaType;
import org.hibernate.type.descriptor.java.JavaType;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static java.util.Objects.requireNonNullElse;
import static org.hibernate.internal.util.collections.CollectionHelper.arrayList;
import static org.hibernate.metamodel.mapping.internal.ParentPropertyAccessHelper.parentPropertyAccess;


/**
 * @author Steve Ebersole
 */
public class EmbeddedAttributeMapping
		extends AbstractSingularAttributeMapping
		implements EmbeddableValuedFetchable, Fetchable {
	private final NavigableRole navigableRole;

	private final String tableExpression;
	private final EmbeddableMappingType embeddableMappingType;
	@Nullable private final PropertyAccess parentInjectionAttributePropertyAccess;
	private final boolean selectable;

	public EmbeddedAttributeMapping(
			PropertyAccessorService propertyAccessorService,
			String name,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			String tableExpression,
			AttributeMetadata attributeMetadata,
			String parentInjectionAttributeName,
			FetchTiming mappedFetchTiming,
			FetchStyle mappedFetchStyle,
			EmbeddableMappingType embeddableMappingType,
			@Nullable ManagedMappingType declaringType,
			@Nullable PropertyAccess propertyAccess) {
		this(
			name,
			navigableRole,
			stateArrayPosition,
			fetchableIndex,
			tableExpression,
			attributeMetadata,
			parentPropertyAccess( propertyAccessorService, parentInjectionAttributeName, embeddableMappingType ),
			mappedFetchTiming,
			mappedFetchStyle,
			embeddableMappingType,
			declaringType,
			propertyAccess
		);
	}

	public EmbeddedAttributeMapping(
			String name,
			NavigableRole navigableRole,
			int stateArrayPosition,
			int fetchableIndex,
			String tableExpression,
			AttributeMetadata attributeMetadata,
			@Nullable PropertyAccess parentInjectionAttributePropertyAccess,
			FetchTiming mappedFetchTiming,
			FetchStyle mappedFetchStyle,
			EmbeddableMappingType embeddableMappingType,
			@Nullable ManagedMappingType declaringType,
			@Nullable PropertyAccess propertyAccess) {
		super(
				name,
				stateArrayPosition,
				fetchableIndex,
				attributeMetadata,
				mappedFetchTiming,
				mappedFetchStyle,
				declaringType,
				propertyAccess
		);
		this.navigableRole = navigableRole;

		this.parentInjectionAttributePropertyAccess = parentInjectionAttributePropertyAccess;
		this.tableExpression = tableExpression;

		this.embeddableMappingType = embeddableMappingType;

		selectable =
				!NavigablePath.IDENTIFIER_MAPPER_PROPERTY.equals( getAttributeName() )
					&& attributeMetadata.isSelectable();
	}

	// Constructor is only used for creating the inverse attribute mapping
	EmbeddedAttributeMapping(
			@Nullable ManagedMappingType keyDeclaringType,
			TableGroupProducer declaringTableGroupProducer,
			SelectableMappings selectableMappings,
			EmbeddableValuedModelPart inverseModelPart,
			EmbeddableMappingType embeddableTypeDescriptor,
			MappingModelCreationProcess creationProcess) {
		super(
				inverseModelPart.getFetchableName(),
				inverseModelPart.asAttributeMapping() != null
						? inverseModelPart.asAttributeMapping().getStateArrayPosition()
						: -1,
				inverseModelPart.getFetchableKey(),
				inverseModelPart.asAttributeMapping() != null
						? inverseModelPart.asAttributeMapping().getAttributeMetadata()
						: null,
				inverseModelPart.getMappedFetchOptions(),
				keyDeclaringType,
				inverseModelPart instanceof PropertyBasedMapping propertyBasedMapping
						? propertyBasedMapping.getPropertyAccess()
						: null
		);

		navigableRole =
				castNonNull( inverseModelPart.getNavigableRole() ).getParent()
						.append( inverseModelPart.getFetchableName() );

		tableExpression = selectableMappings.getSelectable( 0 ).getContainingTableExpression();
		embeddableMappingType = embeddableTypeDescriptor.createInverseMappingType(
				this,
				declaringTableGroupProducer,
				selectableMappings,
				creationProcess
		);
		parentInjectionAttributePropertyAccess = null;

		if ( NavigablePath.IDENTIFIER_MAPPER_PROPERTY.equals( getAttributeName() ) ) {
			selectable = false;
		}
		else {
			final var attributeMapping = inverseModelPart.asAttributeMapping();
			selectable = attributeMapping == null || attributeMapping.isSelectable();
		}
	}

	@Nonnull
	@Override
	public EmbeddableMappingType getMappedType() {
		return getEmbeddableTypeDescriptor();
	}

	@Nonnull
	@Override
	public EmbeddableMappingType getEmbeddableTypeDescriptor() {
		return embeddableMappingType;
	}

	@Nonnull
	@Override
	public String getContainingTableExpression() {
		return tableExpression;
	}

	@Nullable
	@Override
	public PropertyAccess getParentInjectionAttributePropertyAccess() {
		return parentInjectionAttributePropertyAccess;
	}

	@Nonnull
	@Override
	public <T> DomainResult<T> createDomainResult(
			NavigablePath navigablePath,
			TableGroup tableGroup,
			String resultVariable,
			DomainResultCreationState creationState) {
		if ( isAggregateArrayMapping() ) {
			final var sqlSelection = resolveAggregateArraySqlSelection( navigablePath, tableGroup, null, creationState );
			return new BasicResult<>(
					sqlSelection.getValuesArrayPosition(),
					resultVariable,
					embeddableMappingType.getAggregateMapping().getJdbcMapping(),
					navigablePath,
					false,
					!sqlSelection.isVirtual()
			);
		}
		if ( embeddableMappingType.shouldSelectAggregateMapping() ) {
			return new AggregateEmbeddableResultImpl<>(
					navigablePath,
					this,
					resultVariable,
					creationState
			);
		}
		return new EmbeddableResultImpl<>(
				navigablePath,
				this,
				resultVariable,
				creationState
		);
	}

	@Override
	public <T> DomainResult<T> createSnapshotDomainResult(
			NavigablePath navigablePath,
			TableGroup parentTableGroup,
			String resultVariable,
			DomainResultCreationState creationState) {
		if ( embeddableMappingType.shouldSelectAggregateMapping() ) {
			return createDomainResult( navigablePath, parentTableGroup, resultVariable, creationState );
		}
		// Register the table group of the embeddable, like EmbeddableResultImpl does, since
		// nested results, such as the key of an association to an entity with an embedded id
		// or a nested polymorphic embeddable, look it up by its navigable path
		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		final var tableGroup = sqlAstCreationState.getFromClauseAccess().resolveTableGroup(
				navigablePath,
				np -> {
					final var tableGroupJoin = createTableGroupJoin(
							np,
							parentTableGroup,
							resultVariable,
							null,
							SqlAstJoinType.INNER,
							true,
							false,
							sqlAstCreationState
					);
					parentTableGroup.addTableGroupJoin( tableGroupJoin );
					return tableGroupJoin.getJoinedGroup();
				}
		);
		final List<DomainResult<?>> attributeResults =
				new ArrayList<>( embeddableMappingType.getNumberOfAttributeMappings() );
		embeddableMappingType.forEachAttributeMapping( attributeMapping -> attributeResults.add(
				attributeMapping.createSnapshotDomainResult(
						navigablePath.append( attributeMapping.getAttributeName() ),
						tableGroup,
						null,
						creationState
				)
		) );
		final var discriminatorMapping = embeddableMappingType.getDiscriminatorMapping();
		final DomainResult<Class<?>> discriminatorResult = discriminatorMapping == null ? null
				: discriminatorMapping.createDomainResult(
						navigablePath.append( discriminatorMapping.getPartName() ),
						tableGroup,
						null,
						creationState
				);
		//noinspection unchecked
		return (DomainResult<T>) new EmbeddableSnapshotResult( attributeResults, discriminatorResult, embeddableMappingType );
	}

	@Override
	public void applySqlSelections(
			NavigablePath navigablePath,
			TableGroup tableGroup,
			DomainResultCreationState creationState) {
		if ( isAggregateArrayMapping() ) {
			resolveAggregateArraySqlSelection( navigablePath, tableGroup, null, creationState );
			return;
		}
		embeddableMappingType.applySqlSelections( navigablePath, tableGroup, creationState );
	}

	@Override
	public void applySqlSelections(
			NavigablePath navigablePath,
			TableGroup tableGroup,
			DomainResultCreationState creationState,
			BiConsumer<SqlSelection, JdbcMapping> selectionConsumer) {
		if ( isAggregateArrayMapping() ) {
			selectionConsumer.accept(
					resolveAggregateArraySqlSelection( navigablePath, tableGroup, null, creationState ),
					embeddableMappingType.getAggregateMapping().getJdbcMapping()
			);
			return;
		}
		embeddableMappingType.applySqlSelections( navigablePath, tableGroup, creationState, selectionConsumer );
	}

	@Nonnull
	@Override
	public NavigableRole getNavigableRole() {
		return navigableRole;
	}

	@Override
	public Fetch generateFetch(
			FetchParent fetchParent,
			NavigablePath fetchablePath,
			FetchTiming fetchTiming,
			boolean selected,
			String resultVariable,
			DomainResultCreationState creationState) {
		if ( isAggregateArrayMapping() ) {
			final var sqlAstCreationState = creationState.getSqlAstCreationState();
			final var tableGroup =
					sqlAstCreationState.getFromClauseAccess()
							.getTableGroup( fetchParent.getNavigablePath() );
			assert tableGroup != null;
			final var sqlSelection = resolveAggregateArraySqlSelection(
					fetchablePath,
					tableGroup,
					fetchParent,
					creationState
			);
			return new AggregateArrayFetchImpl(
					sqlSelection.getValuesArrayPosition(),
					fetchParent,
					fetchablePath,
					this,
					embeddableMappingType.getAggregateMapping().getJdbcMapping(),
					fetchTiming,
					!sqlSelection.isVirtual()
			);
		}
		if ( embeddableMappingType.shouldSelectAggregateMapping() ) {
			return new AggregateEmbeddableFetchImpl(
					fetchablePath,
					this,
					fetchParent,
					fetchTiming,
					selected,
					creationState
			);
		}
		return new EmbeddableFetchImpl(
				fetchablePath,
				this,
				fetchParent,
				fetchTiming,
				selected,
				creationState
		);
	}

	private boolean isAggregateArrayMapping() {
		final var aggregateMapping = embeddableMappingType.getAggregateMapping();
		return aggregateMapping != null
				&& aggregateMapping.getJdbcMapping().getJdbcJavaType() instanceof BasicPluralJavaType<?>;
	}

	private SqlSelection resolveAggregateArraySqlSelection(
			NavigablePath navigablePath,
			TableGroup tableGroup,
			FetchParent fetchParent,
			DomainResultCreationState creationState) {
		final var aggregateMapping = embeddableMappingType.getAggregateMapping();
		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		final var expressionResolver = sqlAstCreationState.getSqlExpressionResolver();
		final var tableReference = tableGroup.resolveTableReference(
				navigablePath,
				aggregateMapping.getContainingTableExpression()
		);
		return expressionResolver.resolveSqlSelection(
				expressionResolver.resolveSqlExpression( tableReference, aggregateMapping ),
				aggregateMapping.getJdbcMapping().getJdbcJavaType(),
				fetchParent,
				sqlAstCreationState.getCreationContext().getTypeConfiguration()
		);
	}

	@Override
	public SqlTuple toSqlExpression(
			@Nonnull TableGroup tableGroup,
			@Nonnull Clause clause,
			@Nonnull SqmToSqlAstConverter walker,
			@Nonnull SqlAstCreationState sqlAstCreationState) {
		if ( embeddableMappingType.getAggregateMapping() != null ) {
			final var selection = embeddableMappingType.getAggregateMapping();
			final var navigablePath = tableGroup.getNavigablePath().append( getNavigableRole().getNavigableName() );
			final var tableReference = tableGroup.resolveTableReference( navigablePath, getContainingTableExpression() );
			return new SqlTuple(
					Collections.singletonList(
							sqlAstCreationState.getSqlExpressionResolver().resolveSqlExpression(
									tableReference,
									selection
							)
					),
					this
			);
		}
		final List<ColumnReference> columnReferences = arrayList( embeddableMappingType.getJdbcTypeCount() );
		final var navigablePath = tableGroup.getNavigablePath().append( getNavigableRole().getNavigableName() );
		final var defaultTableReference = tableGroup.resolveTableReference( navigablePath, this, getContainingTableExpression() );
		getEmbeddableTypeDescriptor().forEachSelectable(
				(columnIndex, selection) -> {
					final var tableReference =
							getContainingTableExpression().equals( selection.getContainingTableExpression() )
									? defaultTableReference
									: tableGroup.resolveTableReference( navigablePath, this, selection.getContainingTableExpression() );
					final var columnReference =
							sqlAstCreationState.getSqlExpressionResolver()
									.resolveSqlExpression( tableReference, selection );

					columnReferences.add( columnReference.getColumnReference() );
				}
		);

		return new SqlTuple( columnReferences, this );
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
		final var joinType = requireNonNullElse( requestedJoinType, SqlAstJoinType.INNER );
		final var tableGroup = createRootTableGroupJoin(
				navigablePath,
				lhs,
				explicitSourceAlias,
				explicitSqlAliasBase,
				requestedJoinType,
				fetched,
				null,
				creationState
		);

		return new TableGroupJoin( navigablePath, joinType, tableGroup );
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
		return new StandardVirtualTableGroup( navigablePath, this, lhs, fetched );
	}

	@Override
	public String getSqlAliasStem() {
		return castNonNull( getAttributeName() );
	}

	@Override
	public String toString() {
		return "EmbeddedAttributeMapping(" + navigableRole + ")@" + System.identityHashCode( this );
	}

	@Nonnull
	@Override
	public EmbeddedAttributeMapping asEmbeddedAttributeMapping() {
		return this;
	}

	@Override
	public boolean isEmbeddedAttributeMapping() {
		return true;
	}

	@Override
	public BasicValuedModelPart asBasicValuedModelPart() {
		return isAggregateArrayMapping() ? new AggregateArrayBasicValuedModelPart() : null;
	}

	private class AggregateArrayBasicValuedModelPart implements BasicValuedModelPart {
		private SelectableMapping aggregateMapping() {
			return embeddableMappingType.getAggregateMapping();
		}

		@Override
		public JdbcMapping getJdbcMapping() {
			return aggregateMapping().getJdbcMapping();
		}

		@Override
		public int forEachJdbcType(int offset, IndexedConsumer<JdbcMapping> action) {
			action.accept( offset, getJdbcMapping() );
			return 1;
		}

		@Override
		public MappingType getMappedType() {
			return getJdbcMapping();
		}

		@Override
		public NavigableRole getNavigableRole() {
			return EmbeddedAttributeMapping.this.getNavigableRole();
		}

		@Override
		public String getPartName() {
			return EmbeddedAttributeMapping.this.getPartName();
		}

		@Override
		public JavaType<?> getJavaType() {
			return getJdbcMapping().getJavaTypeDescriptor();
		}

		@Override
		public boolean hasPartitionedSelectionMapping() {
			return aggregateMapping().isPartitioned();
		}

		@Override
		public <T> DomainResult<T> createDomainResult(
				NavigablePath navigablePath,
				TableGroup tableGroup,
				String resultVariable,
				DomainResultCreationState creationState) {
			return EmbeddedAttributeMapping.this.createDomainResult( navigablePath, tableGroup, resultVariable, creationState );
		}

		@Override
		public void applySqlSelections(
				NavigablePath navigablePath,
				TableGroup tableGroup,
				DomainResultCreationState creationState) {
			EmbeddedAttributeMapping.this.applySqlSelections( navigablePath, tableGroup, creationState );
		}

		@Override
		public void applySqlSelections(
				NavigablePath navigablePath,
				TableGroup tableGroup,
				DomainResultCreationState creationState,
				BiConsumer<SqlSelection, JdbcMapping> selectionConsumer) {
			EmbeddedAttributeMapping.this.applySqlSelections( navigablePath, tableGroup, creationState, selectionConsumer );
		}

		@Override
		public <X, Y> int breakDownJdbcValues(
				Object domainValue,
				int offset,
				X x,
				Y y,
				JdbcValueBiConsumer<X, Y> valueConsumer,
				SharedSessionContractImplementor session) {
			valueConsumer.consume( offset, x, y, getJdbcMapping().convertToRelationalValue( domainValue ), this );
			return 1;
		}

		@Override
		public <X, Y> int forEachDisassembledJdbcValue(
				Object value,
				int offset,
				X x,
				Y y,
				JdbcValuesBiConsumer<X, Y> valuesConsumer,
				SharedSessionContractImplementor session) {
			valuesConsumer.consume( offset, x, y, value, getJdbcMapping() );
			return 1;
		}

		@Override
		public <X, Y> int decompose(
				Object domainValue,
				int offset,
				X x,
				Y y,
				JdbcValueBiConsumer<X, Y> valueConsumer,
				SharedSessionContractImplementor session) {
			return breakDownJdbcValues( domainValue, offset, x, y, valueConsumer, session );
		}

		@Override
		public EntityMappingType findContainingEntityMapping() {
			return EmbeddedAttributeMapping.this.findContainingEntityMapping();
		}

		@Override
		public String getFetchableName() {
			return EmbeddedAttributeMapping.this.getFetchableName();
		}

		@Override
		public int getFetchableKey() {
			return EmbeddedAttributeMapping.this.getFetchableKey();
		}

		@Override
		public FetchOptions getMappedFetchOptions() {
			return EmbeddedAttributeMapping.this.getMappedFetchOptions();
		}

		@Override
		public Fetch generateFetch(
				FetchParent fetchParent,
				NavigablePath fetchablePath,
				FetchTiming fetchTiming,
				boolean selected,
				String resultVariable,
				DomainResultCreationState creationState) {
			return EmbeddedAttributeMapping.this.generateFetch(
					fetchParent,
					fetchablePath,
					fetchTiming,
					selected,
					resultVariable,
					creationState
			);
		}

		@Override
		public String getContainingTableExpression() {
			return aggregateMapping().getContainingTableExpression();
		}

		@Override
		public String getSelectionExpression() {
			return aggregateMapping().getSelectionExpression();
		}

		@Override
		public String getSelectableName() {
			return aggregateMapping().getSelectableName();
		}

		@Override
		public SelectablePath getSelectablePath() {
			return aggregateMapping().getSelectablePath();
		}

		@Override
		public String getCustomReadExpression() {
			return aggregateMapping().getCustomReadExpression();
		}

		@Override
		public String getCustomWriteExpression() {
			return aggregateMapping().getCustomWriteExpression();
		}

		@Override
		public boolean isFormula() {
			return aggregateMapping().isFormula();
		}

		@Override
		public boolean isNullable() {
			return aggregateMapping().isNullable();
		}

		@Override
		public boolean isInsertable() {
			return aggregateMapping().isInsertable();
		}

		@Override
		public boolean isUpdateable() {
			return aggregateMapping().isUpdateable();
		}

		@Override
		public boolean isPartitioned() {
			return aggregateMapping().isPartitioned();
		}

		@Override
		public Long getLength() {
			return aggregateMapping().getLength();
		}

		@Override
		public Integer getArrayLength() {
			return aggregateMapping().getArrayLength();
		}

		@Override
		public Integer getPrecision() {
			return aggregateMapping().getPrecision();
		}

		@Override
		public Integer getScale() {
			return aggregateMapping().getScale();
		}

		@Override
		public Integer getTemporalPrecision() {
			return aggregateMapping().getTemporalPrecision();
		}
	}

	@Override
	public boolean isSelectable() {
		return selectable;
	}

	@Override
	public boolean containsTableReference(String tableExpression) {
		return tableGroupProducer( castNonNull( getDeclaringType() ) )
				.containsTableReference( tableExpression );
	}

	private static TableGroupProducer tableGroupProducer(ManagedMappingType declaringType) {
		if ( declaringType instanceof TableGroupProducer tableGroupProducer ) {
			return tableGroupProducer;
		}
		else if ( declaringType instanceof EmbeddableMappingType embeddableMappingType ) {
			return embeddableMappingType.getEmbeddedValueMapping();
		}
		else {
			throw new AssertionFailure( "Unexpected declaring type" );
		}
	}

	@Override
	public int compare(@Nullable Object value1, @Nullable Object value2) {
		return embeddableMappingType.compare( value1, value2 );
	}
}
