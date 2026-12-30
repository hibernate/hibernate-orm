package org.hibernate.temporal.bitemporal;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseGenerator;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.creation.SqlExpressionResolver;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;

import static org.hibernate.query.sqm.ComparisonOperator.GREATER_THAN;
import static org.hibernate.query.sqm.ComparisonOperator.LESS_THAN_OR_EQUAL;

/// The runtime mapping of a [bitemporal][Bitemporal] entity.
///
/// Delegates to the [TemporalMapping] of the system effectivity, and adds a
/// restriction to the rows effective in business time to every restriction
/// of an entity table group.
///
/// This is itself a `TemporalMapping`, since Hibernate recognizes that an
/// entity has hidden system effectivity columns only via
/// [EntityMappingType#getTemporalMapping()].
class BitemporalMapping implements TemporalMapping {
	private final TemporalMapping systemEffectivity;
	private final EntityPersister persister;
	private final String businessStart;
	private final String businessEnd;
	private BasicValuedModelPart startMapping;
	private BasicValuedModelPart endMapping;

	BitemporalMapping(
			TemporalMapping systemEffectivity,
			EntityPersister persister,
			String businessStart,
			String businessEnd,
			AuxiliaryMappingCreationContext creationContext) {
		this.systemEffectivity = systemEffectivity;
		this.persister = persister;
		this.businessStart = businessStart;
		this.businessEnd = businessEnd;
		// the attribute mappings do not exist yet when the auxiliary mapping is created
		creationContext.registerInitializationCallback(
				"Business effectivity of " + persister.getEntityName(),
				() -> {
					startMapping = businessEffectivityMapping( businessStart );
					endMapping = businessEffectivityMapping( businessEnd );
					return true;
				}
		);
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Business effectivity

	private BasicValuedModelPart businessEffectivityMapping(String fieldName) {
		return persister.findAttributeMapping( fieldName ).asBasicValuedModelPart();
	}

	private Predicate businessRestriction(TableReference tableReference) {
		return businessRestriction( tableReference, null );
	}

	/// A restriction to rows with `start <= :businessTime and (end is null or end > :businessTime)`.
	private Predicate businessRestriction(
			TableReference tableReference,
			SqlExpressionResolver expressionResolver) {
		final var start = resolveColumn( tableReference, expressionResolver, startMapping );
		final var end = resolveColumn( tableReference, expressionResolver, endMapping );

		final var endingPredicate = new Junction( Junction.Nature.DISJUNCTION );
		endingPredicate.add( new NullnessPredicate( end, false, endMapping.getJdbcMapping() ) );
		endingPredicate.add( new ComparisonPredicate( end, GREATER_THAN, new BusinessTimeParameter( endMapping ) ) );

		final var predicate = new Junction( Junction.Nature.CONJUNCTION );
		predicate.add( new ComparisonPredicate( start, LESS_THAN_OR_EQUAL, new BusinessTimeParameter( startMapping ) ) );
		predicate.add( endingPredicate );
		return predicate;
	}

	private static Expression resolveColumn(
			TableReference tableReference,
			SqlExpressionResolver expressionResolver,
			SelectableMapping selectableMapping) {
		return expressionResolver == null
				? new ColumnReference( tableReference, selectableMapping )
				: expressionResolver.resolveSqlExpression( tableReference, selectableMapping );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Restrictions of entity table groups: system and business effectivity

	@Override
	public void applyPredicate(
			@Nonnull EntityMappingType associatedEntityMappingType,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull LazyTableGroup lazyTableGroup,
			@Nonnull NavigablePath navigablePath,
			@Nonnull SqlAstCreationState creationState
	) {
		systemEffectivity.applyPredicate(
				associatedEntityMappingType,
				predicateConsumer,
				lazyTableGroup,
				navigablePath,
				creationState
		);
		final var tableReference = lazyTableGroup.resolveTableReference( navigablePath, getTableName() );
		predicateConsumer.accept( businessRestriction( tableReference, creationState.getSqlExpressionResolver() ) );
	}

	@Override
	public void applyPredicate(
			@Nonnull EntityMappingType associatedEntityDescriptor,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull TableGroup tableGroup,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers
	) {
		systemEffectivity.applyPredicate(
				associatedEntityDescriptor,
				predicateConsumer,
				tableGroup,
				sqlAliasBaseGenerator,
				influencers
		);
		predicateConsumer.accept( businessRestriction( tableGroup.resolveTableReference( getTableName() ) ) );
	}

	@Override
	public void applyPredicate(
			@Nonnull TableGroupJoin tableGroupJoin,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers loadQueryInfluencers
	) {
		systemEffectivity.applyPredicate( tableGroupJoin, sqlAliasBaseGenerator, loadQueryInfluencers );
		final var tableReference = tableGroupJoin.getJoinedGroup().resolveTableReference( getTableName() );
		tableGroupJoin.applyPredicate( businessRestriction( tableReference ) );
	}

	@Override
	public void applyPredicate(
			@Nonnull Supplier<Consumer<Predicate>> predicateCollector,
			@Nonnull SqlAstCreationState creationState,
			@Nonnull TableGroup tableGroup,
			@Nonnull NamedTableReference rootTableReference,
			@Nonnull EntityMappingType entityMappingType
	) {
		systemEffectivity.applyPredicate(
				predicateCollector,
				creationState,
				tableGroup,
				rootTableReference,
				entityMappingType
		);
		final var tableReference = tableGroup.resolveTableReference( getTableName() );
		predicateCollector.get()
				.accept( businessRestriction( tableReference, creationState.getSqlExpressionResolver() ) );
	}

	@Override
	public void applyAssociationRestrictions(
			@Nonnull EntityMappingType associatedEntityDescriptor,
			@Nonnull TableGroup tableGroup,
			@Nullable Expression ownerRevision,
			@Nonnull Consumer<Predicate> rowRestrictions,
			@Nonnull Consumer<Predicate> ownerRestrictions,
			@Nonnull SqlAliasBaseGenerator aliases,
			@Nonnull LoadQueryInfluencers influencers
	) {
		systemEffectivity.applyAssociationRestrictions(
				associatedEntityDescriptor,
				tableGroup,
				ownerRevision,
				rowRestrictions,
				ownerRestrictions,
				aliases,
				influencers
		);
		rowRestrictions.accept( businessRestriction( tableGroup.resolveTableReference( getTableName() ) ) );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Restrictions of collection table groups: system effectivity only

	@Override
	public void applyPredicate(
			@Nonnull PluralAttributeMapping associatedEntityDescriptor,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull TableGroup tableGroup,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers
	) {
		systemEffectivity.applyPredicate(
				associatedEntityDescriptor,
				predicateConsumer,
				tableGroup,
				sqlAliasBaseGenerator,
				influencers
		);
	}

	@Override
	public void applyAssociationRestrictions(
			@Nonnull PluralAttributeMapping collectionDescriptor,
			@Nonnull TableGroup tableGroup,
			@Nullable Expression ownerRevision,
			@Nonnull Consumer<Predicate> rowRestrictions,
			@Nonnull Consumer<Predicate> ownerRestrictions,
			@Nonnull SqlAliasBaseGenerator aliases,
			@Nonnull LoadQueryInfluencers influencers
	) {
		systemEffectivity.applyAssociationRestrictions(
				collectionDescriptor,
				tableGroup,
				ownerRevision,
				rowRestrictions,
				ownerRestrictions,
				aliases,
				influencers
		);
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Everything else is the system effectivity

	@Nullable
	@Override
	public TemporalMapping forInverseCollection(@Nonnull Property inverseProperty) {
		return systemEffectivity.forInverseCollection( inverseProperty );
	}

	@Nonnull
	@Override
	public TemporalMapping forSubclass(
			@Nonnull EntityPersister subclassPersister,
			@Nonnull PersistentClass subclass,
			@Nonnull AuxiliaryMappingCreationContext creationContext) {
		final var subclassSystemEffectivity =
				systemEffectivity.forSubclass( subclassPersister, subclass, creationContext );
		return subclassSystemEffectivity == systemEffectivity
				? this
				: new BitemporalMapping(
						(TemporalMapping) subclassSystemEffectivity,
						persister,
						businessStart,
						businessEnd,
						creationContext
				);
	}

	@Nonnull
	@Override
	public String getTableName() {
		return systemEffectivity.getTableName();
	}

	@Nonnull
	@Override
	public String resolveTableName(@Nonnull String originalTableName) {
		return systemEffectivity.resolveTableName( originalTableName );
	}

	@Override
	public void applyPredicate(
			@Nonnull TableReferenceJoin tableReferenceJoin,
			@Nonnull NamedTableReference primaryTableReference,
			@Nonnull String originalTableName,
			@Nonnull EntityMappingType entityMappingType,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers
	) {
		systemEffectivity.applyPredicate(
				tableReferenceJoin,
				primaryTableReference,
				originalTableName,
				entityMappingType,
				sqlAliasBaseGenerator,
				influencers
		);
	}

	@Nonnull
	@Override
	public List<String> getExtraSelectExpressions() {
		return systemEffectivity.getExtraSelectExpressions();
	}

	@Nonnull
	@Override
	public List<String> getCopiedColumns(@Nonnull String originalTableName) {
		return systemEffectivity.getCopiedColumns( originalTableName );
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping() {
		return systemEffectivity.getJdbcMapping();
	}

	@Override
	public boolean hasRowRestriction(@Nonnull LoadQueryInfluencers influencers) {
		return true;
	}

	@Override
	public boolean requiresOwnerPreservationOnCollectionFetch() {
		return systemEffectivity.requiresOwnerPreservationOnCollectionFetch();
	}

	@Override
	public boolean requiresTargetTableForKeyRead(@Nonnull LoadQueryInfluencers influencers) {
		// the target row might not be effective in business time
		return true;
	}

	@Override
	public boolean isAffectedByRowRestrictions(@Nonnull LoadQueryInfluencers influencers) {
		return systemEffectivity.isAffectedByRowRestrictions( influencers );
	}

	@Override
	public boolean useAuxiliaryTable(@Nonnull LoadQueryInfluencers influencers) {
		return systemEffectivity.useAuxiliaryTable( influencers );
	}

	@Override
	public boolean requiresSeparateMembershipTable(@Nonnull LoadQueryInfluencers influencers) {
		return systemEffectivity.requiresSeparateMembershipTable( influencers );
	}

	@Nullable
	@Override
	public SelectableMapping getVersionStart(
			@Nonnull String originalTableName,
			@Nonnull LoadQueryInfluencers influencers
	) {
		return systemEffectivity.getVersionStart( originalTableName, influencers );
	}

	@Override
	public boolean readsHistoryAtOwnerRevision(@Nonnull LoadQueryInfluencers influencers) {
		return systemEffectivity.readsHistoryAtOwnerRevision( influencers );
	}

	@Override
	public boolean isAffectedByInfluencers(@Nonnull LoadQueryInfluencers influencers) {
		return systemEffectivity.isAffectedByInfluencers( influencers );
	}

	@Nonnull
	@Override
	public SelectableMapping getStartingColumnMapping() {
		return systemEffectivity.getStartingColumnMapping();
	}

	@Nonnull
	@Override
	public SelectableMapping getEndingColumnMapping() {
		return systemEffectivity.getEndingColumnMapping();
	}

	@Nonnull
	@Override
	public ColumnValueBinding createStartingValueBinding(@Nonnull ColumnReference startingColumnReference) {
		return systemEffectivity.createStartingValueBinding( startingColumnReference );
	}

	@Nonnull
	@Override
	public ColumnValueBinding createEndingValueBinding(@Nonnull ColumnReference endingColumnReference) {
		return systemEffectivity.createEndingValueBinding( endingColumnReference );
	}

	@Nonnull
	@Override
	public ColumnValueBinding createNullEndingValueBinding(@Nonnull ColumnReference endingColumnReference) {
		return systemEffectivity.createNullEndingValueBinding( endingColumnReference );
	}
}
