package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.audit.AuditStrategy;
import org.hibernate.audit.ModificationType;
import org.hibernate.audit.internal.AuditEntityLoaderImpl;
import org.hibernate.audit.spi.AuditEntityLoader;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.query.sqm.function.AbstractSqmSelfRenderingFunctionDescriptor;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseGenerator;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.expression.AggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Every;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.TemporalJdbcParameter;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.metamodel.mapping.internal.CurrentState.ownerRevision;
import static java.util.Collections.singletonList;
import static org.hibernate.audit.AuditStrategy.VALIDITY;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.JOIN_PREDICATE_CORRELATION;
import static org.hibernate.query.sqm.ComparisonOperator.EQUAL;
import static org.hibernate.query.sqm.ComparisonOperator.GREATER_THAN;
import static org.hibernate.query.sqm.ComparisonOperator.LESS_THAN;
import static org.hibernate.query.sqm.ComparisonOperator.LESS_THAN_OR_EQUAL;
import static org.hibernate.query.sqm.ComparisonOperator.NOT_DISTINCT_FROM;
import static org.hibernate.query.sqm.ComparisonOperator.NOT_EQUAL;


/**
 * Audit mapping implementation.
 *
 * @author Gavin King
 * @since 7.4
 */
public class AuditMappingImpl implements AuditMapping {
	private static final String SUBQUERY_ALIAS_STEM = "audit";
	public static final String MAX = "max";

	/**
	 * Per-table audit info.
	 */
	public record TableAuditInfo(
			String auditTableName,
			SelectableMapping changesetIdMapping,
			@Nullable SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetMapping,
			List<String> copiedColumns,
			@Nullable InverseTableInfo inverseTableInfo
	) {
		public TableAuditInfo(String auditTableName, SelectableMapping changesetIdMapping,
				@Nullable SelectableMapping modificationTypeMapping, @Nullable SelectableMapping invalidatingChangesetMapping) {
			this( auditTableName, changesetIdMapping, modificationTypeMapping, invalidatingChangesetMapping, List.of(), null );
		}

		public TableAuditInfo withInverseTableInfo(InverseTableInfo inverseTableInfo) {
			return new TableAuditInfo( auditTableName, changesetIdMapping, modificationTypeMapping,
					invalidatingChangesetMapping, copiedColumns, inverseTableInfo );
		}
	}

	/**
	 * Info about the join table of a one-to-one association, when it is joined by the
	 * unowned side. Its audit rows are written by the changesets which modify the owning
	 * side, and not by those which modify this entity.
	 *
	 * @param owner the audit rows of the owning side, or {@code null} if either side excludes
	 *              the association from auditing, in which case the current rows are read
	 * @param owned whether the owning side belongs to the same hierarchy, so that this
	 *              info applies only to entities on the unowned side
	 */
	public record InverseTableInfo(@Nullable OwnerAuditInfo owner, boolean owned) {
	}

	/**
	 * The audit rows of the owning side of an association with a join table.
	 *
	 * @param joinTableKey the columns of the join table which refer to the owning side
	 * @param key the corresponding key columns of the audit table
	 */
	public record OwnerAuditInfo(
			String auditTableName,
			List<SelectableMapping> joinTableKey,
			List<SelectableMapping> key,
			SelectableMapping changesetIdMapping,
			SelectableMapping modificationTypeMapping
	) {
	}

	private final Map<String, TableAuditInfo> tableAuditInfoMap;
	private final Set<NavigableRole> excludedAttributes;
	private final List<String> membershipColumns;

	private final JdbcMapping jdbcMapping;
	private final BasicType<?> changesetIdBasicType;
	private final FunctionRenderer maxFunctionDescriptor;
	private final AuditStrategy auditStrategy;

	@Nullable private final EntityMappingType entityMappingType;
	@Nullable private final PluralAttributeMapping collectionMapping;
	/** Whether the collection table is the join table of a to-one association of the element. */
	private final boolean mappedByToOne;
	private final SessionFactoryImplementor sessionFactory;
	@Nullable private AuditEntityLoader entityLoader;

	/**
	 * The audit mapping of an entity.
	 */
	public AuditMappingImpl(
			Map<String, TableAuditInfo> tableAuditInfoMap,
			EntityMappingType entityMappingType,
			AuxiliaryMappingCreationContext creationProcess) {
		this( tableAuditInfoMap, entityMappingType, null, List.of(), creationProcess );
	}

	/**
	 * The audit mapping of a collection, which is also the audit mapping of the
	 * inverse side of a many-to-many association.
	 */
	public AuditMappingImpl(
			Map<String, TableAuditInfo> tableAuditInfoMap,
			PluralAttributeMapping collectionMapping,
			List<String> membershipColumns,
			AuxiliaryMappingCreationContext creationProcess
	) {
		this( tableAuditInfoMap, null, collectionMapping, membershipColumns, creationProcess );
	}

	private AuditMappingImpl(
			Map<String, TableAuditInfo> tableAuditInfoMap,
			@Nullable EntityMappingType entityMappingType,
			@Nullable PluralAttributeMapping collectionMapping,
			List<String> membershipColumns,
			AuxiliaryMappingCreationContext creationProcess
	) {
		this.tableAuditInfoMap = Map.copyOf( tableAuditInfoMap );
		this.membershipColumns = List.copyOf( membershipColumns );
		this.excludedAttributes = excludedAttributes( entityMappingType, creationProcess );
		this.entityMappingType = entityMappingType;
		this.collectionMapping = collectionMapping;
		this.mappedByToOne = false;

		final var creationContext = creationProcess.getCreationContext();
		this.sessionFactory = creationContext.getSessionFactory();
		this.auditStrategy = sessionFactory.getSessionFactoryOptions().getAuditStrategy();

		// Historical predicates must use the same mapping as the audit columns,
		// rather than resolving an application-wide default again from the Java type.
		jdbcMapping = tableAuditInfoMap.values().iterator().next().changesetIdMapping().getJdbcMapping();
		changesetIdBasicType = (BasicType<?>) jdbcMapping;

		maxFunctionDescriptor = resolveMaxFunction( sessionFactory );
	}

	/**
	 * The audit mapping of a collection mapped by a to-one association which has a join
	 * table, given the audit mapping of the entity which declares the association.
	 */
	private AuditMappingImpl(AuditMappingImpl elementMapping, PluralAttributeMapping collectionMapping) {
		this.tableAuditInfoMap = elementMapping.tableAuditInfoMap;
		this.excludedAttributes = Set.of();
		this.membershipColumns = List.of();
		this.entityMappingType = null;
		this.collectionMapping = collectionMapping;
		this.mappedByToOne = true;
		this.sessionFactory = elementMapping.sessionFactory;
		this.auditStrategy = elementMapping.auditStrategy;
		this.jdbcMapping = elementMapping.jdbcMapping;
		this.changesetIdBasicType = elementMapping.changesetIdBasicType;
		this.maxFunctionDescriptor = elementMapping.maxFunctionDescriptor;
	}

	@Nullable
	@Override
	public AuditMapping forInverseJoinTable(
			@Nonnull Property inverseProperty,
			@Nonnull Collection inverseCollection,
			@Nonnull PluralAttributeMapping inverseAttribute) {
		final var info = tableAuditInfoMap.get( inverseAttribute.getCollectionDescriptor().getTableName() );
		if ( info == null || inverseProperty.isAuditedExcluded() ) {
			return null;
		}
		final var dialect = sessionFactory.getJdbcServices().getDialect();
		for ( var column : inverseCollection.getKey().getColumns() ) {
			if ( !info.copiedColumns().contains( column.getQuotedName( dialect ) ) ) {
				// the to-one association is excluded from auditing
				return null;
			}
		}
		return new AuditMappingImpl( this, inverseAttribute );
	}

	@Nullable
	@Override
	public AuditMapping forInverseCollection(@Nonnull Property inverseProperty) {
		return inverseProperty.isAuditedExcluded() ? null : this;
	}

	private static Set<NavigableRole> excludedAttributes(
			@Nullable EntityMappingType entity,
			AuxiliaryMappingCreationContext context
	) {
		final var excluded = new HashSet<NavigableRole>();
		if ( entity != null ) {
			final var root = context.getCreationContext().getMetadata()
					.getEntityBinding( entity.getEntityName() ).getRootClass();
			for ( var type : root.getSubclassClosure() ) {
				final var role = new NavigableRole( type.getEntityName() );
				for ( var property : type.getProperties() ) {
					collectExcludedAttributes( property, role, excluded );
				}
			}
		}
		return Set.copyOf( excluded );
	}

	private static void collectExcludedAttributes(
			Property property,
			NavigableRole parent,
			Set<NavigableRole> excluded
	) {
		final var role = parent.append( property.getName() );
		if ( property.isAuditedExcluded() ) {
			excluded.add( role );
		}
		else if ( property.getValue() instanceof Component component
				&& component.getAggregateColumn() == null ) {
			// Only entity attributes are traversed. Identifiers, collection elements,
			// map keys, and aggregate values are recorded in full.
			for ( var member : component.getProperties() ) {
				collectExcludedAttributes( member, role, excluded );
			}
		}
	}

	@Override
	public boolean isAttributeIncluded(AttributeMapping attribute) {
		for ( var role = attribute.getNavigableRole(); role != null; role = role.getParent() ) {
			if ( excludedAttributes.contains( role ) ) {
				return false;
			}
		}
		return true;
	}

	@Override
	public List<String> getMembershipColumns() {
		return membershipColumns;
	}

	private TableAuditInfo resolveInfo(String originalTableName) {
		final var info = tableAuditInfoMap.get( originalTableName );
		if ( info == null ) {
			throw new IllegalArgumentException(
					"No audit table info for table '" + originalTableName
							+ "' (known tables: " + tableAuditInfoMap.keySet() + ")" );
		}
		return info;
	}

	@Nonnull
	@Override
	public List<String> getCopiedColumns(@Nonnull String originalTableName) {
		return resolveInfo( originalTableName ).copiedColumns();
	}

	@Nonnull
	@Override
	public AuditEntityLoader getEntityLoader() {
		if ( entityLoader == null ) {
			if ( entityMappingType == null ) {
				throw new IllegalStateException( "getEntityLoader() is not available for collection audit mappings" );
			}
			entityLoader = new AuditEntityLoaderImpl( entityMappingType, sessionFactory );
		}
		return entityLoader;
	}

	@Nonnull
	@Override
	public String getTableName() {
		throw new UnsupportedOperationException(
				"Invalid call to getTableName() for multi-table aware AuditMapping implementation"
		);
	}

	@Nonnull
	@Override
	public String resolveTableName(@Nonnull String originalTableName) {
		return resolveInfo( originalTableName ).auditTableName;
	}

	@Nonnull
	@Override
	public SelectableMapping getChangesetIdMapping(@Nonnull String originalTableName) {
		return resolveInfo( originalTableName ).changesetIdMapping;
	}

	@Nullable
	@Override
	public SelectableMapping getModificationTypeMapping(@Nonnull String originalTableName) {
		return resolveInfo( originalTableName ).modificationTypeMapping;
	}

	@Nullable
	@Override
	public SelectableMapping getInvalidatingChangesetIdMapping(@Nonnull String originalTableName) {
		return resolveInfo( originalTableName ).invalidatingChangesetMapping;
	}

	@Nonnull
	@Override
	public List<String> getExtraSelectExpressions() {
		final var anyInfo = tableAuditInfoMap.values().iterator().next();
		final var exprs = new ArrayList<>( List.of(
				anyInfo.changesetIdMapping.getSelectionExpression(),
				castNonNull( anyInfo.modificationTypeMapping ).getSelectionExpression()
		) );
		if ( anyInfo.invalidatingChangesetMapping != null ) {
			exprs.add( anyInfo.invalidatingChangesetMapping.getSelectionExpression() );
		}
		return exprs;
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	/**
	 * The changeset the session reads at.
	 */
	private static Expression resolveDefaultUpperBound(TableAuditInfo info) {
		return new TemporalJdbcParameter( info.changesetIdMapping );
	}

	@Nonnull
	@Override
	public Predicate createRestriction(
			@Nonnull TableGroupProducer tableGroupProducer,
			@Nonnull TableReference tableReference,
			@Nonnull List<SelectableMapping> keySelectables,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull String originalTableName,
			@Nonnull Expression upperBound,
			boolean includeDeletions) {
		return createRestriction(
				tableGroupProducer,
				tableReference,
				keySelectables,
				sqlAliasBaseGenerator,
				resolveInfo( originalTableName ),
				upperBound,
				includeDeletions
		);
	}

	/**
	 * Build the temporal restriction predicate.
	 * <p>
	 * For the default strategy, choose the latest revision at or before the
	 * upper bound, then exclude deleted rows.
	 * <p>
	 * For the validity strategy:
	 * {@code REV <= upperBound AND (REVEND > upperBound OR REVEND IS NULL) AND REVTYPE <> 2}
	 *
	 * @param includeDeletions if {@code true}, omit the {@code REVTYPE <> DEL} filter
	 */
	private Predicate createRestriction(
			TableGroupProducer tableGroupProducer,
			TableReference tableReference,
			List<SelectableMapping> keySelectables,
			SqlAliasBaseGenerator sqlAliasBaseGenerator,
			TableAuditInfo info,
			Expression upperBound,
			boolean includeDeletions) {
		final var revision = usesValidityStrategy( info )
				? createValidityRestriction( tableReference, info, upperBound )
				: createMaxRevisionRestriction( tableGroupProducer, tableReference, keySelectables, sqlAliasBaseGenerator, info, upperBound );
		return includeDeletions || info.modificationTypeMapping == null ? revision
				: Predicate.combinePredicates( revision, excludeDeletions( tableReference, info.modificationTypeMapping ) );
	}

	private Predicate createMaxRevisionRestriction(
			TableGroupProducer tableGroupProducer, TableReference tableReference, List<SelectableMapping> keySelectables,
			SqlAliasBaseGenerator sqlAliasBaseGenerator, TableAuditInfo info, Expression upperBound) {
		final var subQuerySpec = new QuerySpec( false, 1 );
		final String stem = tableGroupProducer.getSqlAliasStem();
		final String aliasStem = stem == null ? SUBQUERY_ALIAS_STEM : stem;
		final var subTableReference = new NamedTableReference(
				info.auditTableName,
				sqlAliasBaseGenerator.createSqlAliasBase( aliasStem ).generateNewAlias()
		);
		final var subTableGroup = new StandardTableGroup(
				true,
				new NavigablePath( stem == null ? "audit-subquery" : stem + "#audit" ),
				tableGroupProducer,
				subTableReference.getIdentificationVariable(),
				subTableReference,
				null,
				null
		);
		subQuerySpec.getFromClause().addRoot( subTableGroup );

		final var changesetId = new ColumnReference( subTableReference, info.changesetIdMapping );

		// Consider revisions of the same row.
		final var subPredicate = new Junction( Junction.Nature.CONJUNCTION );
		// The middle audit table of a one-to-many includes the owner key in
		// its primary key, even when the foreign key on the child is nullable.
		final boolean nullableKey = collectionMapping != null && !collectionMapping.getCollectionDescriptor().isOneToMany();
		for ( var selectableMapping : keySelectables ) {
			subPredicate.add( new ComparisonPredicate(
					new ColumnReference( subTableReference, selectableMapping ),
					nullableKey && selectableMapping.isNullable() ? NOT_DISTINCT_FROM : EQUAL,
					new ColumnReference( tableReference, selectableMapping )
			) );
		}
		final var revision = new ColumnReference( tableReference, info.changesetIdMapping );
		if ( upperBound instanceof ColumnReference ) {
			// Keep the latest row as of the owner's revision. A scalar max
			// comparison is not portable in a correlated outer join.
			subPredicate.add( new ComparisonPredicate( changesetId, GREATER_THAN, revision ) );
			subQuerySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( changesetId ) );
			final Predicate noLaterRevision;
			final var dialect = sessionFactory.getJdbcServices().getDialect();
			if ( dialect.getSubquerySupport().supports( JOIN_PREDICATE_CORRELATION ) ) {
				subPredicate.add( new ComparisonPredicate( changesetId, LESS_THAN_OR_EQUAL, upperBound ) );
				subQuerySpec.applyPredicate( subPredicate );
				noLaterRevision = new ExistsPredicate( subQuerySpec, true, null );
			}
			else {
				// Keep the outer column outside the subquery. The bound
				// must precede every later revision of the same row.
				subQuerySpec.applyPredicate( subPredicate );
				final var laterRevisions = new Every( new SelectStatement( subQuerySpec ), null );
				noLaterRevision = new ComparisonPredicate( upperBound, LESS_THAN, laterRevisions );
			}
			return Predicate.combinePredicates(
					new ComparisonPredicate( revision, LESS_THAN_OR_EQUAL, upperBound ),
					noLaterRevision
			);
		}
		subPredicate.add( new ComparisonPredicate( changesetId, LESS_THAN_OR_EQUAL, upperBound ) );
		subQuerySpec.applyPredicate( subPredicate );
		subQuerySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( buildMaxExpression( changesetId ) ) );
		return new ComparisonPredicate( revision, EQUAL, new SelectStatement( subQuerySpec ) );
	}

	private boolean usesValidityStrategy(TableAuditInfo info) {
		return auditStrategy == VALIDITY && info.invalidatingChangesetMapping != null;
	}

	/**
	 * Build the validity strategy restriction:
	 * {@code REV <= upperBound AND (REVEND > upperBound OR REVEND IS NULL)}
	 */
	private static Predicate createValidityRestriction(TableReference tableReference, TableAuditInfo info, Expression upperBound) {
		final var predicate = new Junction( Junction.Nature.CONJUNCTION );

		// REV <= upperBound
		predicate.add( new ComparisonPredicate(
				new ColumnReference( tableReference, info.changesetIdMapping ),
				LESS_THAN_OR_EQUAL,
				upperBound
		) );

		// (REVEND > upperBound OR REVEND IS NULL)
		final var revEndRef = new ColumnReference( tableReference, info.invalidatingChangesetMapping );
		final var revEndDisjunction = new Junction( Junction.Nature.DISJUNCTION );
		revEndDisjunction.add( new ComparisonPredicate( revEndRef, GREATER_THAN, upperBound ) );
		revEndDisjunction.add( new NullnessPredicate( revEndRef ) );
		predicate.add( revEndDisjunction );

		return predicate;
	}

	private static Predicate excludeDeletions(TableReference tableReference, SelectableMapping modificationType) {
		return new ComparisonPredicate(
				new ColumnReference( tableReference, modificationType ),
				NOT_EQUAL,
				new JdbcLiteral<>( ModificationType.DEL, modificationType.getJdbcMapping() )
		);
	}

	/**
	 * A deleted owner snapshot contains its collection state at deletion. A collection
	 * DEL row at an earlier revision must still be excluded, as must removals from a
	 * surviving owner at the current revision.
	 */
	private Predicate collectionDeletionRestriction(
			PluralAttributeMapping collectionDescriptor, TableReference collectionReference,
			TableAuditInfo info, @Nullable Expression ownerRevision, SqlAliasBaseGenerator aliases) {
		final var ordinaryRows = excludeDeletions( collectionReference, info.modificationTypeMapping );
		final var owner = collectionDescriptor.getCollectionDescriptor().getOwnerEntityPersister()
				.getRootEntityDescriptor();
		final var auditMapping = owner.getAuditMapping();
		final var key = collectionDescriptor.getKeyDescriptor();
		final String ownerTable = owner.getIdentifierTableDetails().getTableName();
		// Only correlate a foreign key to the owner's audited primary-key columns.
		// Property-ref and tenant-partitioned mappings need their own correlation.
		if ( auditMapping == null || owner.getTenantIdMapping() != null
				|| !key.getTargetTable().equals( ownerTable )
				|| !key.getKeyTable().equals( collectionDescriptor.getCollectionDescriptor().getTableName() ) ) {
			return ordinaryRows;
		}
		final var ownerType = auditMapping.getModificationTypeMapping( ownerTable );
		if ( ownerType == null ) {
			return ordinaryRows;
		}
		final var ownerKeys = collectEntityKeySelectables( owner );
		final var targetColumns = new ArrayList<SelectableMapping>();
		final var keyColumns = new ArrayList<SelectableMapping>();
		key.visitTargetSelectables( (index, selectable) -> targetColumns.add( selectable ) );
		key.visitKeySelectables( (index, selectable) -> keyColumns.add( selectable ) );
		if ( ownerKeys.isEmpty() || ownerKeys.size() != targetColumns.size()
				|| keyColumns.size() != targetColumns.size() ) {
			return ordinaryRows;
		}
		for ( int i = 0; i < ownerKeys.size(); i++ ) {
			final var target = targetColumns.get( i );
			if ( target.isFormula() || keyColumns.get( i ).isFormula()
					|| !target.getSelectionExpression().equals( ownerKeys.get( i ).getSelectionExpression() ) ) {
				return ordinaryRows;
			}
		}
		final var ownerRef = new NamedTableReference(
				auditMapping.resolveTableName( ownerTable ),
				aliases.createSqlAliasBase( SUBQUERY_ALIAS_STEM ).generateNewAlias()
		);
		final var query = new QuerySpec( false, 1 );
		query.getFromClause().addRoot( new StandardTableGroup(
				true, new NavigablePath( "deleted-owner" ), owner,
				ownerRef.getIdentificationVariable(), ownerRef, null, null
		) );
		final var revision = new ColumnReference( ownerRef, auditMapping.getChangesetIdMapping( ownerTable ) );
		query.getSelectClause().addSqlSelection( new SqlSelectionImpl( revision ) );
		for ( int i = 0; i < ownerKeys.size(); i++ ) {
			query.applyPredicate( new ComparisonPredicate(
					new ColumnReference( ownerRef, targetColumns.get( i ) ),
					EQUAL,
					new ColumnReference( collectionReference, keyColumns.get( i ) )
			) );
		}
		if ( ownerRevision != null ) {
			query.applyPredicate( new ComparisonPredicate( revision, EQUAL, ownerRevision ) );
		}
		query.applyPredicate( new ComparisonPredicate( revision, EQUAL,
				new ColumnReference( collectionReference, info.changesetIdMapping ) ) );
		query.applyPredicate( new ComparisonPredicate( new ColumnReference( ownerRef, ownerType ), EQUAL,
				new JdbcLiteral<>( ModificationType.DEL, ownerType.getJdbcMapping() ) ) );
		final var restriction = new Junction( Junction.Nature.DISJUNCTION );
		restriction.add( ordinaryRows );
		restriction.add( new ExistsPredicate( query, false, null ) );
		return restriction;
	}

	private AggregateFunctionExpression buildMaxExpression(ColumnReference expression) {
		return new SelfRenderingAggregateFunctionSqlAstExpression<>(
				MAX,
				maxFunctionDescriptor,
				singletonList( expression ),
				null,
				changesetIdBasicType,
				changesetIdBasicType
		);
	}

	private static FunctionRenderer resolveMaxFunction(SessionFactoryImplementor sessionFactory) {
		final var functionDescriptor =
				sessionFactory.getQueryEngine().getSqmFunctionRegistry()
						.findFunctionDescriptor( MAX );
		if ( functionDescriptor instanceof AbstractSqmSelfRenderingFunctionDescriptor selfRendering ) {
			return selfRendering;
		}
		throw new IllegalStateException( "Function 'max' is not a self rendering function" );
	}

	private static List<SelectableMapping> collectEntityKeySelectables(EntityMappingType entityDescriptor) {
		final var columns = new ArrayList<SelectableMapping>();
		entityDescriptor.getIdentifierMapping().forEachColumn( (index, column) -> columns.add( column ) );
		return columns;
	}

	private List<SelectableMapping> collectCollectionRowKeySelectables() {
		// Resolve the initialized owning role through the persister, since it may be wrapped during model creation.
		final var attribute = castNonNull( collectionMapping ).getCollectionDescriptor().getAttributeMapping();
		final var columns = new ArrayList<SelectableMapping>();
		final SelectableConsumer collect = (index, column) -> columns.add( column );
		final var element = attribute.getElementDescriptor();
		if ( mappedByToOne ) {
			// An element has one row in the join table, even if it changes owners.
			element.forEachSelectable( collect );
		}
		else if ( attribute.getIdentifierDescriptor() != null ) {
			attribute.getIdentifierDescriptor().forEachColumn( collect );
		}
		else {
			attribute.getKeyDescriptor().getKeyPart().forEachColumn( collect );
			final var index = attribute.getIndexDescriptor();
			// A @MapKey property belongs to the element, so the element identifies the row.
			if ( index != null && attribute.getIndexMetadata().getIndexPropertyName() == null ) {
				index.forEachColumn( collect );
			}
			else if ( element instanceof OneToManyCollectionPart oneToMany ) {
				oneToMany.getAssociatedEntityMappingType().getIdentifierMapping().forEachColumn( collect );
			}
			else {
				element.forEachColumn( collect );
			}
		}
		return columns;
	}

	@Override
	public void applyPredicate(
			@Nonnull EntityMappingType associatedEntityMappingType,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull LazyTableGroup lazyTableGroup,
			@Nonnull NavigablePath navigablePath,
			@Nonnull SqlAstCreationState creationState) {
		applyAssociationRestrictions( associatedEntityMappingType, lazyTableGroup,
				ownerRevision( navigablePath, creationState ), predicateConsumer, predicateConsumer,
				creationState.getSqlAliasBaseGenerator(), creationState.getLoadQueryInfluencers() );
	}

	@Override
	public void applyAssociationRestrictions(
			@Nonnull EntityMappingType associatedEntityDescriptor, @Nonnull TableGroup tableGroup,
			@Nullable Expression ownerRevision,
			@Nonnull Consumer<Predicate> rowRestrictions, @Nonnull Consumer<Predicate> ownerRestrictions,
			@Nonnull SqlAliasBaseGenerator aliases, @Nonnull LoadQueryInfluencers influencers) {
		if ( ownerRevision == null ) {
			applyPredicate( associatedEntityDescriptor, rowRestrictions, tableGroup, aliases, influencers );
		}
		else {
			applyAtRevision( associatedEntityDescriptor, associatedEntityDescriptor.getEntityPersister().getTableName(),
					collectEntityKeySelectables( associatedEntityDescriptor ), tableGroup, ownerRevision,
					rowRestrictions, ownerRestrictions, aliases );
		}
	}

	@Override
	public void applyAssociationRestrictions(
			@Nonnull PluralAttributeMapping collectionDescriptor, @Nonnull TableGroup tableGroup,
			@Nullable Expression ownerRevision,
			@Nonnull Consumer<Predicate> rowRestrictions, @Nonnull Consumer<Predicate> ownerRestrictions,
			@Nonnull SqlAliasBaseGenerator aliases, @Nonnull LoadQueryInfluencers influencers) {
		if ( ownerRevision == null ) {
			applyPredicate( collectionDescriptor, rowRestrictions, tableGroup, aliases, influencers );
		}
		else {
			final var info = resolveInfo( collectionDescriptor.getCollectionDescriptor().getTableName() );
			final var reference = tableGroup.resolveTableReference( info.auditTableName );
			ownerRestrictions.accept( createRestriction( collectionDescriptor, reference,
					collectCollectionRowKeySelectables(), aliases, info, ownerRevision, true ) );
			if ( info.modificationTypeMapping != null ) {
				// A preserved collection operand must exclude ordinary deleted rows
				// even when there is no matching owner row. Do not reference the owner
				// revision inside that operand.
				if ( rowRestrictions != ownerRestrictions ) {
					rowRestrictions.accept( collectionDeletionRestriction( collectionDescriptor, reference,
							info, null, aliases ) );
				}
				// This restriction depends on the outer owner revision.
				ownerRestrictions.accept( collectionDeletionRestriction( collectionDescriptor, reference,
						info, ownerRevision, aliases ) );
			}
		}
	}

	/**
	 * Restricts audited rows to their state as of the given revision of their owner. The
	 * bound on the revision refers to the owner. The check for a deleted row refers only
	 * to the audited row.
	 */
	private void applyAtRevision(
			TableGroupProducer tableGroupProducer, String table, List<SelectableMapping> keys,
			TableGroup tableGroup, Expression revision,
			Consumer<Predicate> rowRestrictions, Consumer<Predicate> ownerRestrictions,
			SqlAliasBaseGenerator aliases) {
		final var info = resolveInfo( table );
		final var reference = tableGroup.resolveTableReference( info.auditTableName );
		ownerRestrictions.accept( createRestriction( tableGroupProducer, reference, keys, aliases, info, revision, true ) );

		// In a joined hierarchy the root table records deletions. Its row is
		// joined by both identifier and revision to the selected subclass row.
		if ( info.modificationTypeMapping != null ) {
			rowRestrictions.accept( excludeDeletions( reference, info.modificationTypeMapping ) );
		}
		else if ( tableGroupProducer instanceof EntityMappingType entity ) {
			final var rootTable = entity.getEntityPersister().getRootTableName();
			final var modificationType = getModificationTypeMapping( rootTable );
			if ( modificationType != null ) {
				rowRestrictions.accept( excludeDeletions( tableGroup.resolveTableReference( rootTable ), modificationType ) );
			}
		}
	}

	private Predicate createEntityRestriction(
			EntityMappingType entity,
			TableGroup tableGroup,
			TableReference primaryTable,
			SqlAliasBaseGenerator aliases
	) {
		var persister = entity.getEntityPersister();
		var info = resolveInfo( persister.getTableName() );
		if ( info.modificationTypeMapping == null ) {
			// The join to the root of a joined hierarchy excludes deletions.
			// With a forced discriminator the root is itself the primary table,
			// so apply its revision and deletion restrictions directly.
			final var rootTable = persister.getRootTableName();
			if ( tableGroup.resolveTableReference( rootTable ) == primaryTable ) {
				persister = entity.getRootEntityDescriptor().getEntityPersister();
				info = resolveInfo( rootTable );
			}
		}
		return createRestriction(
				persister,
				primaryTable,
				collectEntityKeySelectables( persister ),
				aliases,
				info,
				resolveDefaultUpperBound( info ),
				false
		);
	}

	@Override
	public void applyPredicate(
			@Nonnull EntityMappingType associatedEntityDescriptor,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull TableGroup tableGroup,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers) {
		if ( hasTemporalPredicate( influencers ) ) {
			predicateConsumer.accept( createEntityRestriction(
					associatedEntityDescriptor,
					tableGroup,
					tableGroup.getPrimaryTableReference(),
					sqlAliasBaseGenerator
			) );
		}
	}

	@Override
	public void applyPredicate(
			@Nonnull PluralAttributeMapping collectionDescriptor,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull TableGroup tableGroup,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers) {
		if ( hasTemporalPredicate( influencers ) ) {
			final var info = resolveInfo( collectionDescriptor.getCollectionDescriptor().getTableName() );
			final var reference = tableGroup.resolveTableReference( info.auditTableName );
			final var upperBound = resolveDefaultUpperBound( info );
			final boolean historicalOwner = influencers.isAllChangesetsSession();
			predicateConsumer.accept( createRestriction( collectionDescriptor, reference,
					collectCollectionRowKeySelectables(), sqlAliasBaseGenerator, info, upperBound, historicalOwner ) );
			if ( historicalOwner && info.modificationTypeMapping != null ) {
				predicateConsumer.accept( collectionDeletionRestriction( collectionDescriptor, reference,
						info, upperBound, sqlAliasBaseGenerator ) );
			}
		}
	}

	@Override
	public void applyPredicate(
			@Nonnull TableGroupJoin tableGroupJoin,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers loadQueryInfluencers) {
		final var group = tableGroupJoin.getJoinedGroup();
		if ( group.getModelPart() instanceof EntityValuedModelPart entityPart ) {
			applyPredicate(
					entityPart.getEntityMappingType(),
					tableGroupJoin::applyPredicate,
					group,
					sqlAliasBaseGenerator,
					loadQueryInfluencers
			);
		}
	}

	@Override
	public void applyPredicate(
			@Nonnull Supplier<Consumer<Predicate>> predicateCollector,
			@Nonnull SqlAstCreationState creationState,
			@Nonnull TableGroup tableGroup,
			@Nonnull NamedTableReference rootTableReference,
			@Nonnull EntityMappingType entityMappingType) {
		if ( hasTemporalPredicate( creationState.getLoadQueryInfluencers() ) ) {
			predicateCollector.get().accept( createEntityRestriction(
					entityMappingType,
					tableGroup,
					rootTableReference,
					creationState.getSqlAliasBaseGenerator()
			) );
		}
	}

	@Override
	public void applyPredicate(
			@Nonnull TableReferenceJoin tableReferenceJoin,
			@Nonnull NamedTableReference primaryTableReference,
			@Nonnull String originalTableName,
			@Nonnull EntityMappingType entityMappingType,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers) {
		if ( influencers.getTemporalIdentifier() != null ) {
			// Correlate REV between primary and joined tables
			final String primaryTable = entityMappingType.getMappedTableDetails().getTableName();
			final var primaryInfo = resolveInfo( primaryTable );
			final var joinedInfo = resolveInfo( originalTableName );
			final var inverseTableInfo = inverseTableInfo( entityMappingType, originalTableName );
			if ( inverseTableInfo != null ) {
				applyInverseTablePredicate( tableReferenceJoin, joinedInfo, inverseTableInfo.owner(),
						hasTemporalPredicate( influencers )
								? resolveDefaultUpperBound( joinedInfo )
								: new ColumnReference( primaryTableReference, primaryInfo.changesetIdMapping() ),
						entityMappingType, sqlAliasBaseGenerator );
				return;
			}
			tableReferenceJoin.applyPredicate( new ComparisonPredicate(
					new ColumnReference( primaryTableReference, primaryInfo.changesetIdMapping() ),
					EQUAL,
					new ColumnReference( tableReferenceJoin.getJoinedTableReference(), joinedInfo.changesetIdMapping() )
			) );
			// If the joined table carries REVTYPE (i.e. the root table), apply the DEL filter
			if ( joinedInfo.modificationTypeMapping() != null && hasTemporalPredicate( influencers ) ) {
				tableReferenceJoin.applyPredicate( new ComparisonPredicate(
						new ColumnReference( tableReferenceJoin.getJoinedTableReference(), joinedInfo.modificationTypeMapping() ),
						NOT_EQUAL,
						new JdbcLiteral<>( ModificationType.DEL, joinedInfo.modificationTypeMapping().getJdbcMapping() )
				) );
			}
		}
	}

	@Override
	public boolean isInverseJoinTable(@Nonnull EntityMappingType entity, @Nonnull String tableName) {
		final var inverse = inverseTableInfo( entity, tableName );
		return inverse != null && inverse.owner() != null;
	}

	private @Nullable InverseTableInfo inverseTableInfo(EntityMappingType entity, String tableName) {
		final var info = tableAuditInfoMap.get( tableName );
		final var inverse = info == null ? null : info.inverseTableInfo();
		return inverse != null && ( !inverse.owned() || isInverseTable( entity, tableName ) ) ? inverse : null;
	}

	private static boolean isInverseTable(EntityMappingType entityMappingType, String tableName) {
		final var persister = entityMappingType.getEntityPersister();
		final var tableNames = persister.getTableNames();
		for ( int i = 0; i < tableNames.length; i++ ) {
			if ( tableNames[i].equals( tableName ) ) {
				return persister.isInverseTable( i );
			}
		}
		return false;
	}

	/**
	 * Restricts the rows of a join table joined by the unowned side of a one-to-one
	 * association to the latest row of each owning entity, as of the given revision,
	 * and leaves out the row which records the removal of the owning entity, since it
	 * still refers to the unowned side.
	 * <p>
	 * When navigating the association in an all-revisions query,
	 * {@link ToOneAttributeMapping} joins the table on the owning side instead.
	 */
	private void applyInverseTablePredicate(
			TableReferenceJoin tableReferenceJoin,
			TableAuditInfo info,
			@Nullable OwnerAuditInfo owner,
			Expression upperBound,
			EntityMappingType entityMappingType,
			SqlAliasBaseGenerator sqlAliasBaseGenerator) {
		if ( owner != null ) {
			final var persister = entityMappingType.getEntityPersister();
			final var joinTable = tableReferenceJoin.getJoinedTableReference();
			tableReferenceJoin.applyPredicate( createMaxRevisionRestriction(
					persister, joinTable, owner.joinTableKey(), sqlAliasBaseGenerator, info, upperBound ) );

			final var ownerTable = new NamedTableReference(
					owner.auditTableName(),
					sqlAliasBaseGenerator.createSqlAliasBase( SUBQUERY_ALIAS_STEM ).generateNewAlias()
			);
			final var modificationTypeQuery = new QuerySpec( false, 1 );
			modificationTypeQuery.getFromClause().addRoot( new StandardTableGroup(
					true,
					new NavigablePath( "owner#audit" ),
					persister,
					ownerTable.getIdentificationVariable(),
					ownerTable,
					null,
					null
			) );
			modificationTypeQuery.getSelectClause().addSqlSelection( new SqlSelectionImpl(
					new ColumnReference( ownerTable, owner.modificationTypeMapping() ) ) );
			final var ownerRestriction = new Junction( Junction.Nature.CONJUNCTION );
			for ( int i = 0; i < owner.key().size(); i++ ) {
				ownerRestriction.add( new ComparisonPredicate(
						new ColumnReference( ownerTable, owner.key().get( i ) ),
						EQUAL,
						new ColumnReference( joinTable, owner.joinTableKey().get( i ) )
				) );
			}
			ownerRestriction.add( new ComparisonPredicate(
					new ColumnReference( ownerTable, owner.changesetIdMapping() ),
					EQUAL,
					new ColumnReference( joinTable, info.changesetIdMapping() )
			) );
			modificationTypeQuery.applyPredicate( ownerRestriction );
			tableReferenceJoin.applyPredicate( new ComparisonPredicate(
					new SelectStatement( modificationTypeQuery ),
					NOT_EQUAL,
					new JdbcLiteral<>( ModificationType.DEL, owner.modificationTypeMapping().getJdbcMapping() )
			) );
		}
	}

	@Override
	public boolean hasRowRestriction(@Nonnull LoadQueryInfluencers influencers) {
		return useAuxiliaryTable( influencers );
	}
	@Override
	public boolean useAuxiliaryTable(@Nonnull LoadQueryInfluencers influencers) {
		return influencers.getTemporalIdentifier() != null;
	}

	@Override
	public boolean isAffectedByInfluencers(@Nonnull LoadQueryInfluencers influencers) {
		return isAffectedByRowRestrictions( influencers );
	}

	@Override
	public boolean isAffectedByRowRestrictions(@Nonnull LoadQueryInfluencers influencers) {
		return useAuxiliaryTable( influencers );
	}

	private boolean hasTemporalPredicate(LoadQueryInfluencers influencers) {
		return hasRowRestriction( influencers )
			&& !influencers.isAllRevisions();
	}
}
