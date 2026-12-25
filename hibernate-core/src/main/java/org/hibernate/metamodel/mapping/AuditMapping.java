package org.hibernate.metamodel.mapping;

import jakarta.annotation.Nonnull;

import java.util.List;
import java.util.function.Consumer;

import org.hibernate.Incubating;
import org.hibernate.audit.spi.AuditEntityLoader;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseGenerator;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;

import jakarta.annotation.Nullable;

/**
 * Metadata about audit log tables for entities and collections enabled for audit logging.
 *
 * @author Gavin King
 * @see org.hibernate.annotations.Audited
 * @since 7.4
 */
@Incubating(since = "5.4")
public interface AuditMapping extends AuxiliaryMapping {

	@Override
	default boolean hasHistory() {
		return true;
	}

	@Override
	@Nonnull
	default ColumnReference resolveRevision(
			@Nonnull EntityMappingType entity,
			@Nonnull TableGroup group,
			@Nullable ColumnReference ownerRevision,
			@Nonnull LoadQueryInfluencers influencers
	) {
		return ownerRevision != null ? ownerRevision : revisionColumn( entity, group );
	}

	@Override
	@Nonnull
	default SelectableMapping getVersionStart(@Nonnull String originalTableName, @Nonnull LoadQueryInfluencers influencers) {
		return getChangesetIdMapping( originalTableName );
	}

	@Override
	default boolean requiresSeparateMembershipTable(@Nonnull LoadQueryInfluencers influencers) {
		// Historical membership is recorded in the collection audit table.
		return useAuxiliaryTable( influencers );
	}

	/**
	 * The original table from which to read the changeset of an entity.
	 * Every table of a joined hierarchy carries the same revision. When a
	 * forced discriminator makes the root table primary, the subclass join
	 * may be pruned.
	 */
	@Nonnull
	default String resolveRevisionTable(@Nonnull EntityMappingType entity, @Nonnull TableGroup group) {
		final var rootTable = entity.getIdentifierTableDetails().getTableName();
		return group.getPrimaryTableReference().getTableReference( rootTable ) != null
				? rootTable
				: entity.getMappedTableDetails().getTableName();
	}

	/**
	 * Get the changeset ID selectable mapping for the given original table.
	 */
	@Nonnull
	SelectableMapping getChangesetIdMapping(@Nonnull String originalTableName);

	@Override
	@Nullable
	default Predicate createCorrelationPredicate(
			@Nonnull EntityMappingType entity,
			@Nonnull TableGroup local,
			@Nonnull TableGroup outer
	) {
		// The outer query picks the revision. Even at a single changeset the
		// local root can otherwise match every revision of the same entity.
		return local.readsAuxiliaryState() && outer.readsAuxiliaryState()
				? new ComparisonPredicate(
						revisionColumn( entity, local ),
						ComparisonOperator.EQUAL,
						revisionColumn( entity, outer )
				)
				: null;
	}

	private ColumnReference revisionColumn(EntityMappingType entity, TableGroup group) {
		final var table = resolveRevisionTable( entity, group );
		return new ColumnReference( group.resolveTableReference( table ), getChangesetIdMapping( table ) );
	}

	@Override
	default void visitRequiredTableReferences(
			@Nonnull EntityMappingType entity,
			@Nonnull TableGroup group,
			@Nonnull Consumer<TableReference> consumer
	) {
		// Only the root records deletions, even when selecting just subclass columns.
		final var persister = entity.getEntityPersister();
		if ( persister.isInherited() ) {
			final var root = group.getTableReference( null, persister.getRootTableName(), false );
			if ( root != null && root.readsAuxiliaryState() ) {
				consumer.accept( root );
			}
		}
	}

	@Override
	@Nullable
	default ForeignKeyDescriptor getInverseJoinKey(
			@Nonnull EntityMappingType entity,
			@Nonnull String joinTable,
			@Nonnull EntityMappingType target,
			@Nonnull SelectablePath owningPath,
			@Nonnull LoadQueryInfluencers influencers
	) {
		// The join table is versioned with its owner. Look up the owning
		// association at the revision of the inverse side's snapshot.
		return influencers.isAllRevisions() && isInverseJoinTable( entity, joinTable )
				&& target.findByPath( owningPath ) instanceof EntityAssociationMapping owning
				? owning.getForeignKeyDescriptor()
				: null;
	}

	/** Whether the join table's history belongs to the other side of a one-to-one. */
	default boolean isInverseJoinTable(@Nonnull EntityMappingType entity, @Nonnull String tableName) {
		return false;
	}

	/**
	 * Get the modification type selectable mapping for the given original table,
	 * or {@code null} if the table does not carry a modification type column.
	 */
	@Nullable
	SelectableMapping getModificationTypeMapping(@Nonnull String originalTableName);

	/**
	 * Get the invalidating changeset selectable mapping for the given original table,
	 * or {@code null} if the validity audit strategy is not active.
	 */
	@Nullable
	SelectableMapping getInvalidatingChangesetIdMapping(@Nonnull String originalTableName);

	/** Columns of this entity table written by audited inverse collections. */

	/**
	 * Get the entity loader for single-entity audit queries.
	 */
	@Nonnull
	AuditEntityLoader getEntityLoader();

	/**
	 * Build the temporal restriction predicate for the given table
	 * with an explicit upper bound expression.
	 * <p>
	 * Used by {@link org.hibernate.audit.spi.AuditEntityLoader}
	 * implementations to build audit-specific load plans.
	 *
	 * @param includeDeletions if {@code true}, omit the {@code REVTYPE <> DEL} filter
	 */
	@Nonnull
	Predicate createRestriction(
			@Nonnull TableGroupProducer tableGroupProducer,
			@Nonnull TableReference tableReference,
			@Nonnull List<SelectableMapping> keySelectables,
			@Nonnull SqlAliasBaseGenerator sqlAliasBaseGenerator,
			@Nonnull String originalTableName,
			@Nonnull Expression upperBound,
			boolean includeDeletions);
}
