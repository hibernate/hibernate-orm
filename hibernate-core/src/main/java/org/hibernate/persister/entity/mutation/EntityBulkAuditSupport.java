package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.audit.ModificationType;
import org.hibernate.dialect.sql.ast.spi.SubquerySupport;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.DiscriminatorValue;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.AuditedTable;
import org.hibernate.persister.state.spi.MutationAssignments;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.type.BasicType;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkAuditChangeset.matchingKey;
import static org.hibernate.persister.entity.mutation.BulkAuditMapping.references;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.leftJoin;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.or;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;

/// Writes the audit rows of the entities of an audited hierarchy which mutation
/// queries modified.
///
/// When the transaction completes, the audit rows of every entity in the change
/// log are written together, in one statement where the dialect supports
/// data-modifying CTEs. An entity which no longer exists is removed, unless it did not
/// exist before the transaction either. An entity which exists is added if its
/// last audit row records its removal, or if it has no audit row and the session
/// created it, and is otherwise modified.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkAuditSupport extends EntityBulkChangeSupport {
	private volatile @Nullable BulkAuditMapping mapping;

	BulkAuditMapping mapping() {
		var result = mapping;
		if ( result == null ) {
			mapping = result = new BulkAuditMapping( getRootPersister() );
		}
		return result;
	}

	public EntityBulkAuditSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		super( rootPersister, creationContext );
	}

	@Override
	protected Changes changes(@Nonnull SharedSessionContractImplementor session) {
		return session.getAuditWorkQueue().bulkChanges( this );
	}

	@Nonnull
	@Override
	public Change updateKind(@Nonnull EntityPersister target, @Nonnull MutationAssignments assignedAttributes) {
		final var mapping = target.getAuditMapping();
		for ( var attribute : assignedAttributes.attributes() ) {
			if ( mapping.isAttributeIncluded( attribute ) ) {
				return Change.UPDATE;
			}
		}
		return Change.NONE;
	}

	/// Writes the audit rows of the entities in the change log.
	///
	/// The audit rows of the collections of the entities of the hierarchy must already
	/// have been written, so that those of the collections of removed entities can be
	/// replaced.
	///
	/// @param hasCollectionChanges whether the session queued collection audit work
	public void writeAuditRows(
			@Nonnull Changes changes,
			boolean hasCollectionChanges,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var changeset = new BulkAuditChangeset( this, changes, session );
		// An entity is recorded as removed only if the transaction removed entities,
		// and as added only if the transaction created entities.
		final boolean removals = hasRemovals( changes );
		final boolean onlyRemovals = hasOnlyRemovals( changes );
		final boolean creations = hasCreations( changes );
		final boolean mixed = creations && !hasOnlyCreations( changes );
		final boolean multipleReferences = getTableStrategy().supportsMultipleReferences();
		final boolean separateInserts = mixed && ( !multipleReferences || !canSelectModificationType() );
		final var mutations = changeset.statement.new Mutations( multipleReferences && !separateInserts );
		for ( var table : changeset.mapping.tables() ) {
			final var closed = closeRows( changeset, table, mutations, removals, onlyRemovals );
			// A removed entity is recorded by a copy of its last audit row.
			if ( removals ) {
				mutations.add( copyLastRows( changeset, table, closed, onlyRemovals ) );
				if ( onlyRemovals ) {
					continue;
				}
			}
			// An added or modified entity is recorded by a copy of its current row.
			if ( separateInserts && table.modificationTypeMapping() != null ) {
				// If the log may only be referenced once, write additions first.
				// The second insert just skips the audit rows already written.
				mutations.add( copyCurrentRows( changeset, table, ModificationType.ADD, true ) );
				mutations.add( copyCurrentRows( changeset, table, ModificationType.MOD, true ) );
			}
			else {
				final var type = mixed ? null : creations ? ModificationType.ADD : ModificationType.MOD;
				mutations.add( copyCurrentRows( changeset, table, type, false ) );
			}
		}
		if ( removals ) {
			new BulkCollectionAudit( changeset, hasCollectionChanges )
					.removeCollections( mutations, session );
		}
		mutations.execute( session );
		if ( removals ) {
			CollectionAuditRemoval.removeDeletedChildrenInHierarchy( getRootPersister(), session );
		}
	}

	/// Even an insert may need to end a DEL row from an earlier changeset.
	private static @Nullable NamedTableReference closeRows(
			BulkAuditChangeset changeset,
			AuditedTable table,
			BulkStatement.Mutations mutations,
			boolean removals,
			boolean onlyRemovals
	) {
		final var end = table.invalidatingChangesetIdMapping();
		if ( end == null ) {
			return null;
		}
		final var audit = table( table.auditTableName(), "u" );
		final var key = references( audit, table.keyColumns() );
		Predicate restriction = and( isNull( column( audit, end ) ), changeset.logged( key, Logged.ANY ) );
		if ( removals ) {
			final var notDeleted = changeset.notPreviouslyRemoved( table, audit, key );
			restriction = and(
					restriction,
					onlyRemovals ? notDeleted : or( changeset.exists( key, changeset.mapping.rootTable( table ) ), notDeleted )
			);
		}
		mutations.add( changeset.closeRows( audit, end, restriction ) );
		if ( removals && mutations.combined() ) {
			// Only RETURNING can see which rows the sibling CTE closed.
			final var columns = new ArrayList<>( key );
			for ( var column : table.copiedColumns() ) {
				columns.add( column.reference( audit ) );
			}
			return mutations.returning( columns, "s" );
		}
		return null;
	}

	private boolean canSelectModificationType() {
		return getFactory().getJdbcServices().getDialect().getSubquerySupport()
				.supports( SubquerySupport.Feature.EXISTS_IN_SELECT );
	}

	/// Whether an audit row already exists, optionally restricted to this changeset.
	private static Predicate audited(
			BulkAuditChangeset changeset,
			List<ColumnReference> key,
			AuditedTable table,
			boolean currentOnly
	) {
		final var audit = table( table.auditTableName(), "o" );
		var restriction = matchingKey( table, audit, key );
		if ( currentOnly ) {
			final var revision = table.changesetIdMapping();
			restriction = and( restriction, equal( column( audit, revision ), changeset.value( revision ) ) );
		}
		return changeset.statement.exists( changeset.statement.from( audit ), restriction );
	}

	private static Predicate added(BulkAuditChangeset changeset, List<ColumnReference> key, AuditedTable table) {
		return and(
				changeset.logged( key, Logged.CREATED ),
				or(
						not( audited( changeset, key, table, false ) ),
						changeset.lastRowRemoved( key, table )
				)
		);
	}

	private static InsertSelectStatement copyCurrentRows(
			BulkAuditChangeset changeset,
			AuditedTable table,
			@Nullable ModificationType modificationType,
			boolean distinguishAdded
	) {
		final var anchor = table.anchor();
		final var current = table( table.tableName(), "s" );
		final var keySource = anchor == null ? current : table( anchor.tableName(), "a" );
		final var key = references( keySource, anchor == null ? table.keyColumns() : anchor.keyColumns() );
		final var select = changeset.statement.from( keySource );
		if ( anchor != null ) {
			leftJoin( select, current, matchingKey( table, current, key ) );
		}
		final var type = modificationType( changeset, table, key, modificationType );
		final List<Predicate> restrictions = new ArrayList<>();
		final var discriminated = table.discriminated();
		if ( discriminated != null ) {
			restrictions.add( discriminatorRestriction( discriminated, keySource ) );
		}
		if ( distinguishAdded && modificationType == ModificationType.ADD ) {
			restrictions.add( added( changeset, key, table ) );
		}
		else {
			restrictions.add( changeset.logged( key, Logged.ANY ) );
			if ( distinguishAdded ) {
				restrictions.add( not( audited( changeset, key, table, true ) ) );
			}
		}
		select.applyPredicate( and( restrictions.toArray( new Predicate[0] ) ) );
		return changeset.copyRows( table, select, key, current, type );
	}

	private static @Nullable Expression modificationType(
			BulkAuditChangeset changeset,
			AuditedTable table,
			List<ColumnReference> key,
			@Nullable ModificationType type
	) {
		final var mapping = table.modificationTypeMapping();
		if ( mapping == null ) {
			return null;
		}
		if ( type != null ) {
			return changeset.modificationType( type, mapping );
		}
		final var expression = new CaseSearchedExpression( (BasicValuedMapping) mapping.getJdbcMapping() );
		expression.when( added( changeset, key, table ), changeset.modificationType( ModificationType.ADD, mapping ) );
		expression.otherwise( changeset.modificationType( ModificationType.MOD, mapping ) );
		return expression;
	}

	private static InsertSelectStatement copyLastRows(
			BulkAuditChangeset changeset,
			AuditedTable table,
			@Nullable NamedTableReference closed,
			boolean onlyRemovals
	) {
		final var source = closed == null ? table( table.auditTableName(), "s" ) : closed;
		final var select = changeset.statement.from( source );
		final var key = references( source, table.keyColumns() );
		if ( !onlyRemovals ) {
			select.applyPredicate( not( changeset.exists( key, changeset.mapping.rootTable( table ) ) ) );
		}
		if ( closed == null ) {
			final var end = table.invalidatingChangesetIdMapping();
			// The validity strategy just ended the row to copy.
			final var previous = end == null
					? and( changeset.noLaterRow( table, source, key, false ), changeset.notPreviouslyRemoved( table, source, key ) )
					: equal( column( source, end ), changeset.value( end ) );
			select.applyPredicate( and( previous, changeset.logged( key, Logged.ANY ) ) );
		}
		final var type = table.modificationTypeMapping();
		final var deleted = type == null ? null : changeset.modificationType( ModificationType.DEL, type );
		return changeset.copyRows( table, select, key, source, deleted );
	}

	/// Restricts the rows of a table shared by the hierarchy to entities of the
	/// given subclass.
	private static Predicate discriminatorRestriction(EntityPersister persister, NamedTableReference table) {
		final var discriminatorMapping = castNonNull( persister.getDiscriminatorMapping() );
		final var type = (BasicType<?>) discriminatorMapping.getJdbcMapping();
		final var column = column( table, discriminatorMapping );
		final List<DiscriminatorValue> values = discriminatorValues( persister );
		final boolean includeNull = values.contains( DiscriminatorValue.Special.NULL );
		// "not null" includes every non-null value except the literals of other types
		final boolean negated = values.contains( DiscriminatorValue.Special.NOT_NULL );
		final var literals = new InListPredicate( column, negated, null );
		for ( var value : negated ? discriminatorValues( persister.getRootEntityDescriptor() ) : values ) {
			if ( value instanceof DiscriminatorValue.Literal literal && ( !negated || !values.contains( value ) ) ) {
				literals.addExpression( new QueryLiteral<>( literal.value(), type ) );
			}
		}
		final List<Predicate> restrictions = new ArrayList<>();
		if ( negated ) {
			restrictions.add( not( isNull( column ) ) );
		}
		if ( !literals.getListExpressions().isEmpty() ) {
			restrictions.add( literals );
		}
		if ( restrictions.isEmpty() ) {
			assert includeNull;
			return isNull( column );
		}
		final var restriction =
				restrictions.size() == 1 ? restrictions.get( 0 ) : and( restrictions.toArray( new Predicate[0] ) );
		return includeNull ? or( isNull( column ), restriction ) : restriction;
	}

	/// The discriminator values of the given type and its subtypes.
	private static List<DiscriminatorValue> discriminatorValues(EntityMappingType type) {
		final List<DiscriminatorValue> values = new ArrayList<>();
		values.add( type.getDiscriminatorValue() );
		for ( var subtype : type.getSubMappingTypes() ) {
			values.add( subtype.getDiscriminatorValue() );
		}
		return values;
	}
}
