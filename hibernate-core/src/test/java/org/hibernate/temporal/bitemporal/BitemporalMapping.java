package org.hibernate.temporal.bitemporal;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;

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
			EntityMappingType associatedEntityMappingType,
			Consumer<Predicate> predicateConsumer,
			LazyTableGroup lazyTableGroup,
			NavigablePath navigablePath,
			SqlAstCreationState creationState) {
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
			EntityMappingType associatedEntityDescriptor,
			Consumer<Predicate> predicateConsumer,
			TableGroup tableGroup,
			SqlAliasBaseGenerator sqlAliasBaseGenerator,
			LoadQueryInfluencers influencers) {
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
			TableGroupJoin tableGroupJoin,
			SqlAliasBaseGenerator sqlAliasBaseGenerator,
			LoadQueryInfluencers loadQueryInfluencers) {
		systemEffectivity.applyPredicate( tableGroupJoin, sqlAliasBaseGenerator, loadQueryInfluencers );
		final var tableReference = tableGroupJoin.getJoinedGroup().resolveTableReference( getTableName() );
		tableGroupJoin.applyPredicate( businessRestriction( tableReference ) );
	}

	@Override
	public void applyPredicate(
			Supplier<Consumer<Predicate>> predicateCollector,
			SqlAstCreationState creationState,
			TableGroup tableGroup,
			NamedTableReference rootTableReference,
			EntityMappingType entityMappingType) {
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
			EntityMappingType associatedEntityDescriptor,
			TableGroup tableGroup,
			Expression ownerRevision,
			Consumer<Predicate> rowRestrictions,
			Consumer<Predicate> ownerRestrictions,
			SqlAliasBaseGenerator aliases,
			LoadQueryInfluencers influencers) {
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
			PluralAttributeMapping associatedEntityDescriptor,
			Consumer<Predicate> predicateConsumer,
			TableGroup tableGroup,
			SqlAliasBaseGenerator sqlAliasBaseGenerator,
			LoadQueryInfluencers influencers) {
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
			PluralAttributeMapping collectionDescriptor,
			TableGroup tableGroup,
			Expression ownerRevision,
			Consumer<Predicate> rowRestrictions,
			Consumer<Predicate> ownerRestrictions,
			SqlAliasBaseGenerator aliases,
			LoadQueryInfluencers influencers) {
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

	@Override
	public TemporalMapping forInverseCollection(Property inverseProperty) {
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

	@Override
	public String getTableName() {
		return systemEffectivity.getTableName();
	}

	@Override
	public String resolveTableName(String originalTableName) {
		return systemEffectivity.resolveTableName( originalTableName );
	}

	@Override
	public void applyPredicate(
			TableReferenceJoin tableReferenceJoin,
			NamedTableReference primaryTableReference,
			String originalTableName,
			EntityMappingType entityMappingType,
			SqlAliasBaseGenerator sqlAliasBaseGenerator,
			LoadQueryInfluencers influencers) {
		systemEffectivity.applyPredicate(
				tableReferenceJoin,
				primaryTableReference,
				originalTableName,
				entityMappingType,
				sqlAliasBaseGenerator,
				influencers
		);
	}

	@Override
	public List<String> getExtraSelectExpressions() {
		return systemEffectivity.getExtraSelectExpressions();
	}

	@Override
	public List<String> getCopiedColumns(String originalTableName) {
		return systemEffectivity.getCopiedColumns( originalTableName );
	}

	@Override
	public JdbcMapping getJdbcMapping() {
		return systemEffectivity.getJdbcMapping();
	}

	@Override
	public boolean hasRowRestriction(LoadQueryInfluencers influencers) {
		return true;
	}

	@Override
	public boolean requiresOwnerPreservationOnCollectionFetch() {
		return systemEffectivity.requiresOwnerPreservationOnCollectionFetch();
	}

	@Override
	public boolean requiresTargetTableForKeyRead(LoadQueryInfluencers influencers) {
		// the target row might not be effective in business time
		return true;
	}

	@Override
	public boolean isAffectedByRowRestrictions(LoadQueryInfluencers influencers) {
		return systemEffectivity.isAffectedByRowRestrictions( influencers );
	}

	@Override
	public boolean useAuxiliaryTable(LoadQueryInfluencers influencers) {
		return systemEffectivity.useAuxiliaryTable( influencers );
	}

	@Override
	public boolean requiresSeparateMembershipTable(LoadQueryInfluencers influencers) {
		return systemEffectivity.requiresSeparateMembershipTable( influencers );
	}

	@Override
	public SelectableMapping getVersionStart(String originalTableName, LoadQueryInfluencers influencers) {
		return systemEffectivity.getVersionStart( originalTableName, influencers );
	}

	@Override
	public boolean readsHistoryAtOwnerRevision(LoadQueryInfluencers influencers) {
		return systemEffectivity.readsHistoryAtOwnerRevision( influencers );
	}

	@Override
	public boolean isAffectedByInfluencers(LoadQueryInfluencers influencers) {
		return systemEffectivity.isAffectedByInfluencers( influencers );
	}

	@Override
	public SelectableMapping getStartingColumnMapping() {
		return systemEffectivity.getStartingColumnMapping();
	}

	@Override
	public SelectableMapping getEndingColumnMapping() {
		return systemEffectivity.getEndingColumnMapping();
	}

	@Override
	public ColumnValueBinding createStartingValueBinding(ColumnReference startingColumnReference) {
		return systemEffectivity.createStartingValueBinding( startingColumnReference );
	}

	@Override
	public ColumnValueBinding createEndingValueBinding(ColumnReference endingColumnReference) {
		return systemEffectivity.createEndingValueBinding( endingColumnReference );
	}

	@Override
	public ColumnValueBinding createNullEndingValueBinding(ColumnReference endingColumnReference) {
		return systemEffectivity.createNullEndingValueBinding( endingColumnReference );
	}
}
