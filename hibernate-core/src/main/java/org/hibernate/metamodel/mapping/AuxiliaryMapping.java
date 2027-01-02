package org.hibernate.metamodel.mapping;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.Incubating;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseGenerator;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;

/// Runtime mapping contract for state-management state associated with an
/// entity or collection.
///
/// An auxiliary mapping describes how a state-management model participates in
/// SQL AST creation.  Examples include soft-delete indicators, temporal row
/// validity columns, history tables, and audit tables.  The contract covers
/// table-name resolution, load-query restrictions, temporal/as-of table
/// decoration, and query-plan influencer sensitivity.
///
/// Mutation execution is intentionally not part of this contract.  Legacy
/// mutation support for auxiliary mappings is exposed separately through
/// [LegacyAuxiliaryMutationSupport], while graph queue mutation support is
/// provided by state-management graph contributors.
///
/// @author Gavin King
/// @since 7.4
@Incubating(since = "7.4")
public interface AuxiliaryMapping {
	/// Whether this attribute is represented in the auxiliary state. This describes
	/// the auxiliary mapping, independently of whether a query reads current state.
	/// An inherited attribute has the same inclusion in every subclass.
	default boolean isAttributeIncluded(@Nonnull AttributeMapping attribute) {
		return true;
	}

	/// Visits the selections represented in the auxiliary state, in mapping order.
	/// For an embeddable, inclusion is checked for each member recursively. Aggregate
	/// columns are visited as a whole, and an embeddable discriminator is retained.
	/// No selection indices are exposed, since omitted members leave gaps in the
	/// positions of the original mapping.
	default void forEachSelectable(
			@Nonnull AttributeMapping attribute,
			@Nonnull Consumer<SelectableMapping> consumer
	) {
		if ( isAttributeIncluded( attribute ) ) {
			if ( attribute instanceof EmbeddableValuedModelPart embedded
					&& embedded.getEmbeddableTypeDescriptor().getAggregateMapping() == null ) {
				final var mapping = embedded.getEmbeddableTypeDescriptor();
				for ( int i = 0; i < mapping.getNumberOfAttributeMappings(); i++ ) {
					forEachSelectable( mapping.getAttributeMapping( i ), consumer );
				}
				final var discriminator = mapping.getDiscriminatorMapping();
				if ( discriminator != null ) {
					discriminator.forEachSelectable( (index, selectable) -> consumer.accept( selectable ) );
				}
			}
			else {
				attribute.forEachSelectable( (index, selectable) -> consumer.accept( selectable ) );
			}
		}
	}

	/// Columns read from a separate collection membership table instead of the
	/// element table. These may also be mapped as attributes of the element.
	@Nonnull
	default List<String> getMembershipColumns() {
		return List.of();
	}

	/// Called during mapping initialization for the inverse side of a shared collection table.
	/// Returns the auxiliary mapping to use for reads of that property, or null if none applies.
	/// @since 8.0
	@Nullable
	default AuxiliaryMapping forInverseCollection(@Nonnull Property inverseProperty) {
		return null;
	}

	/// Called during mapping initialization for a collection mapped by a to-one association
	/// which has a join table. This is the auxiliary mapping of the entity which declares
	/// the to-one association. Returns the auxiliary mapping to use for reads of the rows of
	/// the join table by the collection, or null if none applies.
	/// @since 8.1
	@Nullable
	default AuxiliaryMapping forInverseJoinTable(
			@Nonnull Property inverseProperty,
			@Nonnull Collection inverseCollection,
			@Nonnull PluralAttributeMapping inverseAttribute) {
		return null;
	}

	/// Called during mapping initialization for a subclass. Returns the auxiliary mapping
	/// of the subclass, which by default is the mapping it inherits from its supertype.
	/// @since 8.0
	@Nonnull
	default AuxiliaryMapping forSubclass(
			@Nonnull EntityPersister subclassPersister,
			@Nonnull PersistentClass subclass,
			@Nonnull AuxiliaryMappingCreationContext creationContext) {
		return this;
	}

	/// The primary auxiliary table name.
	///
	/// Single-table state-management strategies generally use this table for all
	/// auxiliary state.  Multi-table strategies, such as audit mappings for
	/// joined inheritance or secondary tables, may use this as the primary table
	/// and resolve table-specific auxiliary names through
	/// [#resolveTableName(String)].
	@Nonnull
	String getTableName();

	/// Resolves the auxiliary table name corresponding to an original mapped
	/// table.
	///
	/// For multi-table inheritance and secondary-table mappings, each source
	/// table may have its own auxiliary table.  Single-table strategies usually
	/// return [#getTableName()].
	@Nonnull
	default String resolveTableName(@Nonnull String originalTableName) {
		return getTableName();
	}

	/// The expression following the dialect's AS OF operator for this table,
	/// or `null` if the table needs no AS OF clause.
	/// @since 8.1
	@Nullable
	default Expression createAsOfExpression(
			@Nonnull String tableExpression,
			@Nonnull LoadQueryInfluencers influencers
	) {
		return null;
	}

	/// Whether this mapping provides historical versions of the mapped state.
	default boolean hasHistory() {
		return false;
	}

	/// The revision identifying a snapshot in an all-revisions query. An association
	/// may inherit its owner's revision even when its own row was written earlier.
	@Nullable
	default ColumnReference resolveRevision(
			@Nonnull EntityMappingType entity,
			@Nonnull TableGroup group,
			@Nullable ColumnReference ownerRevision,
			@Nonnull LoadQueryInfluencers influencers
	) {
		return readsHistoryAtOwnerRevision( influencers ) ? ownerRevision : null;
	}

	/// Additional predicate identifying the same row when a correlation is
	/// rendered as a local root. The entity identifier is already compared.
	@Nullable
	default Predicate createCorrelationPredicate(
			@Nonnull EntityMappingType entity,
			@Nonnull TableGroup local,
			@Nonnull TableGroup outer
	) {
		return null;
	}

	/// Visit existing table references needed by auxiliary restrictions, so
	/// that subclass pruning retains them. Do not create additional joins.
	default void visitRequiredTableReferences(
			@Nonnull EntityMappingType entity,
			@Nonnull TableGroup group,
			@Nonnull Consumer<TableReference> consumer
	) {
	}

	/// The owning association's foreign key when a bidirectional to-one must
	/// read the link from the target's join table. Return null to use the
	/// ordinary association key. This applies to joins and to `fk()` lookups.
	@Nullable
	default ForeignKeyDescriptor getInverseJoinKey(
			@Nonnull EntityMappingType entity,
			@Nonnull String joinTable,
			@Nonnull EntityMappingType target,
			@Nonnull SelectablePath owningPath,
			@Nonnull LoadQueryInfluencers influencers
	) {
		return null;
	}

	/// Applies the auxiliary row restriction while resolving a lazy table group.
	///
	/// This form is used when table references may be created lazily as SQL AST
	/// walking discovers which tables are needed for an entity-valued path.
	void applyPredicate(
			@Nonnull EntityMappingType associatedEntityMappingType,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull LazyTableGroup lazyTableGroup,
			@Nonnull NavigablePath navigablePath,
			@Nonnull SqlAstCreationState creationState);

	/// Applies the auxiliary row restriction to an entity table group.
	///
	/// Implementations should add any predicates required to restrict the table
	/// group to rows visible under the supplied [LoadQueryInfluencers], such as
	/// non-deleted rows or rows valid for the requested temporal identifier.
	void applyPredicate(
			@Nonnull EntityMappingType associatedEntityDescriptor,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull TableGroup tableGroup,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers);

	/// Applies the auxiliary row restriction to a collection table group.
	///
	/// This is the collection counterpart to the entity table-group overload and
	/// is used for state-management rules attached to plural attributes.
	void applyPredicate(
			@Nonnull PluralAttributeMapping associatedEntityDescriptor,
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nonnull TableGroup tableGroup,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers);

	/// Restricts the rows of an entity which is the target of an association. A
	/// predicate on the row alone is passed to `rowRestrictions`, and may be applied
	/// inside a preserved join operand. A predicate which also refers to the owner of
	/// the association is passed to `ownerRestrictions`, and must be applied where
	/// both are in scope.
	///
	/// In an all-revisions query, `ownerRevision` is the revision of the audit snapshot
	/// which owns the association, and the rows are read as of that revision.
	default void applyAssociationRestrictions(
			@Nonnull EntityMappingType associatedEntityDescriptor, @Nonnull TableGroup tableGroup,
			@Nullable Expression ownerRevision,
			@Nonnull Consumer<Predicate> rowRestrictions, @Nonnull Consumer<Predicate> ownerRestrictions,
			@Nonnull SqlAliasBaseGenerator aliases, @Nonnull LoadQueryInfluencers influencers) {
		applyPredicate( associatedEntityDescriptor, rowRestrictions, tableGroup, aliases, influencers );
	}

	/// Restricts the rows of a collection, in the same way as the overload for the
	/// target of an association restricts an entity. For an inverse collection,
	/// `collectionDescriptor` is the inverse attribute being read.
	default void applyAssociationRestrictions(
			@Nonnull PluralAttributeMapping collectionDescriptor, @Nonnull TableGroup tableGroup,
			@Nullable Expression ownerRevision,
			@Nonnull Consumer<Predicate> rowRestrictions, @Nonnull Consumer<Predicate> ownerRestrictions,
			@Nonnull SqlAliasBaseGenerator aliases, @Nonnull LoadQueryInfluencers influencers) {
		applyPredicate( collectionDescriptor, rowRestrictions, tableGroup, aliases, influencers );
	}

	/// Applies the auxiliary row restriction directly to a table-group join.
	///
	/// This form is used when the restriction belongs on the join predicate
	/// rather than on a surrounding query predicate collector.
	void applyPredicate(
			@Nonnull TableGroupJoin tableGroupJoin,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers loadQueryInfluencers);

	/// Applies the auxiliary row restriction for a resolved root table
	/// reference.
	///
	/// The predicate collector is supplied lazily because some callers only need
	/// to allocate a predicate collection when the auxiliary mapping actually
	/// contributes a restriction.
	void applyPredicate(
			@Nonnull Supplier<Consumer<Predicate>> predicateCollector,
			@Nonnull SqlAstCreationState creationState,
			@Nonnull TableGroup tableGroup,
			@Nonnull NamedTableReference rootTableReference, @Nonnull EntityMappingType entityMappingType);

	/// Applies the auxiliary restriction to a joined table reference.
	///
	/// Used for joined inheritance and other multi-table shapes where each
	/// joined source table may have a corresponding auxiliary table.
	///
	/// @param originalTableName the original non-auxiliary table name
	default void applyPredicate(
			@Nonnull TableReferenceJoin tableReferenceJoin,
			@Nonnull NamedTableReference primaryTableReference,
			@Nonnull String originalTableName,
			@Nonnull EntityMappingType entityMappingType,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull LoadQueryInfluencers influencers) {
	}

	/// Additional select expressions to include in each branch of a
	/// table-per-class union subquery.
	///
	/// Audit mappings use this to expose revision-related columns from union
	/// branches.  Strategies that do not need extra branch selections return an
	/// empty list.
	@Nonnull
	default List<String> getExtraSelectExpressions() {
		return List.of();
	}

	/// The columns which a row of the auxiliary table copies from the row of
	/// the given table holding current data, including its key columns.
	///
	/// Empty when the given table has no separate auxiliary table, as when
	/// temporal revisions are held in the table for current data itself.
	@Nonnull
	default List<String> getCopiedColumns(@Nonnull String originalTableName) {
		return List.of();
	}

	/// The JDBC mapping for temporal/as-of comparison values used by this
	/// auxiliary mapping.
	///
	/// This is used when SQL AST table references need to carry an as-of value
	/// for dialects that support native temporal table syntax.
	@Nonnull
	JdbcMapping getJdbcMapping();

	/// Whether this mapping can contribute a row restriction to an association join.
	default boolean hasRowRestriction(@Nonnull LoadQueryInfluencers influencers) {
		return true;
	}

	/// Whether fetching a collection must keep its owner when this mapping hides every row.
	default boolean requiresOwnerPreservationOnCollectionFetch() {
		return false;
	}

	/// Whether these session settings require a target table read for an association
	/// key that could otherwise be read from the foreign key.
	default boolean requiresTargetTableForKeyRead(@Nonnull LoadQueryInfluencers influencers) {
		return isAffectedByRowRestrictions( influencers );
	}

	/// Whether row visibility differs from a load using the default session settings.
	/// Mappings whose SQL varies for other reasons may refine the conservative default.
	default boolean isAffectedByRowRestrictions(@Nonnull LoadQueryInfluencers influencers) {
		return isAffectedByInfluencers( influencers );
	}

	/// Whether this mapping should use its auxiliary table for the supplied
	/// query influencers.
	///
	/// Some strategies use the primary table for current-state queries and an
	/// auxiliary table only for historical or audit views.
	boolean useAuxiliaryTable(@Nonnull LoadQueryInfluencers influencers);

	/// Whether a one-to-many read must join a separate membership table to the element table.
	default boolean requiresSeparateMembershipTable(@Nonnull LoadQueryInfluencers influencers) {
		return false;
	}

	/// The start of a row version when reading at an owner's revision, for testing
	/// whether the joined versions of a collection row, its key, and its element coexist.
	@Nullable
	default SelectableMapping getVersionStart(@Nonnull String originalTableName, @Nonnull LoadQueryInfluencers influencers) {
		return null;
	}

	/// Whether the rows of this mapping can be read as of the revision of the owner of
	/// an association, in which case they are read from its history, in place of its
	/// current state, when an association restriction is given such a revision.
	default boolean readsHistoryAtOwnerRevision(@Nonnull LoadQueryInfluencers influencers) {
		return false;
	}

	/// Whether query plans involving this mapping are affected by the supplied
	/// influencers.
	///
	/// Returning `true` tells load-plan caching that influencer-dependent SQL may
	/// be required, for example when temporal identifiers or audit revision
	/// options alter table selection or restrictions.
	boolean isAffectedByInfluencers(@Nonnull LoadQueryInfluencers influencers);
}
