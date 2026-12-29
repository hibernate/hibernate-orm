package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.AuditedCollection;
import org.hibernate.persister.entity.mutation.EntityBulkChangeSupport.Logged;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;

import static org.hibernate.persister.entity.mutation.BulkAuditMapping.references;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.greaterThan;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;
import static org.hibernate.query.sqm.ComparisonOperator.EQUAL;
import static org.hibernate.query.sqm.ComparisonOperator.NOT_DISTINCT_FROM;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.addInsertSelection;

/// The elements of the collections of a removed entity are recorded by copies
/// of their last audit rows, instead of by the rows written for this changeset.
final class BulkCollectionAudit {
	private final BulkAuditChangeset changeset;
	private final BulkStatement statement;
	private final boolean hasCollectionChanges;

	BulkCollectionAudit(BulkAuditChangeset changeset, boolean hasCollectionChanges) {
		this.changeset = changeset;
		statement = changeset.statement;
		this.hasCollectionChanges = hasCollectionChanges;
	}

	void removeCollections(BulkStatement.Mutations mutations, SharedSessionContractImplementor session) {
		final var collections = changeset.mapping.collections();
		if ( collections.isEmpty() ) {
			return;
		}
		// A collection referencing a unique key needs the owner's preceding
		// revision. The validity strategy finds it by its new end revision.
		if ( !mutations.combined() || collections.stream().anyMatch( AuditedCollection::needsClosedOwner ) ) {
			mutations.execute( session );
		}
		if ( hasCollectionChanges ) {
			for ( var collection : collections ) {
				mutations.add( deleteCurrentRows( collection ) );
			}
			// Replacing the session's work must see the effect of these deletes.
			mutations.execute( session );
		}
		for ( var collection : collections ) {
			removeCollection( collection, mutations, session );
		}
	}

	private DeleteStatement deleteCurrentRows(AuditedCollection collection) {
		final var deleted = table( collection.auditTableName(), "d" );
		final var revision = collection.changesetIdMapping();
		return new DeleteStatement(
				deleted,
				and(
						equal( column( deleted, revision ), changeset.value( revision ) ),
						removedOwner( collection, deleted, true )
				)
		);
	}

	private void removeCollection(
			AuditedCollection collection,
			BulkStatement.Mutations mutations,
			SharedSessionContractImplementor session
	) {
		NamedTableReference closed = null;
		final var end = collection.invalidatingChangesetIdMapping();
		if ( end != null ) {
			final var ended = table( collection.auditTableName(), "u" );
			final var update = closeRows( collection, ended, end );
			// With collection changes, the session might already have closed rows.
			if ( mutations.combined() ) {
				mutations.add( update );
				if ( !hasCollectionChanges ) {
					closed = mutations.returning( references( ended, collection.columns() ), "s" );
				}
			}
			else if ( statement.executeUpdate( update, session ) == 0 && !hasCollectionChanges ) {
				return;
			}
		}
		mutations.add( copyLastRows( collection, closed ) );
	}

	private UpdateStatement closeRows(AuditedCollection collection, NamedTableReference rows, SelectableMapping end) {
		return changeset.closeRows(
				rows,
				end,
				and(
						isNull( column( rows, end ) ),
						notDeleted( collection, rows ),
						notCurrent( collection, rows ),
						removedOwner( collection, rows, false )
				)
		);
	}

	private InsertSelectStatement copyLastRows(AuditedCollection collection, @Nullable NamedTableReference closed) {
		final var target = table( collection.auditTableName(), InsertSelectStatement.DEFAULT_ALIAS );
		final var source = closed == null ? table( collection.auditTableName(), "s" ) : closed;
		final var insert = new InsertSelectStatement( target, List.of() );
		final var select = statement.from( source );
		insert.setSourceSelectStatement( select );
		changeset.copyColumns( insert, target, source, collection.columns(), collection.changesetIdMapping() );
		final var type = collection.modificationTypeMapping();
		addInsertSelection( insert, column( target, type ), changeset.modificationType( ModificationType.DEL, type ) );
		if ( closed == null ) {
			final var end = collection.invalidatingChangesetIdMapping();
			// Without session collection work, only the update above closed rows.
			// Otherwise, a recreated owner might already have replacement elements.
			final var previous = end != null && !hasCollectionChanges
					? equal( column( source, end ), changeset.value( end ) )
					: lastCollectionRow( collection, source );
			select.applyPredicate( and( previous, removedOwner( collection, source, false ) ) );
		}
		return insert;
	}

	private Predicate notDeleted(AuditedCollection collection, NamedTableReference row) {
		final var type = collection.modificationTypeMapping();
		return notEqual( column( row, type ), statement.parameter( ModificationType.DEL, type.getJdbcMapping() ) );
	}

	private Predicate notCurrent(AuditedCollection collection, NamedTableReference row) {
		final var revision = collection.changesetIdMapping();
		return notEqual( column( row, revision ), changeset.value( revision ) );
	}

	private Predicate lastCollectionRow(AuditedCollection collection, NamedTableReference source) {
		final var revision = collection.changesetIdMapping();
		// The last audit row of an element has no later audit row.
		final var later = table( collection.auditTableName(), "n" );
		final List<Predicate> sameElement = new ArrayList<>();
		for ( var column : collection.identityColumns() ) {
			sameElement.add( new ComparisonPredicate(
					column.reference( later ),
					column.nullable() ? NOT_DISTINCT_FROM : EQUAL,
					column.reference( source )
			) );
		}
		sameElement.add( greaterThan( column( later, revision ), column( source, revision ) ) );
		return and(
				not( statement.exists( statement.from( later ), and( sameElement.toArray( new Predicate[0] ) ) ) ),
				notDeleted( collection, source ),
				notCurrent( collection, source )
		);
	}

	/// Restricts the rows of a collection audit table to the elements of entities
	/// which the transaction removed. If the owner was recreated, keep its new
	/// collection audit rows and record removals of the old elements they did not replace.
	private Predicate removedOwner(AuditedCollection collection, NamedTableReference rows, boolean stillAbsent) {
		final var foreignKey = references( rows, collection.keyColumns() );
		if ( collection.referencesPrimaryKey() ) {
			final var removed = changeset.logged( foreignKey, Logged.DELETED );
			return stillAbsent ? and( removed, not( changeset.exists( foreignKey, collection.targetTable() ) ) ) : removed;
		}
		return removedOwnerByUniqueKey( collection, foreignKey, stillAbsent );
	}

	private Predicate removedOwnerByUniqueKey(
			AuditedCollection collection,
			List<ColumnReference> foreignKey,
			boolean stillAbsent
	) {
		final var target = collection.targetTable();
		final var owner = table( target.auditTableName(), "t" );
		final List<Predicate> restrictions = new ArrayList<>();
		for ( int i = 0; i < foreignKey.size(); i++ ) {
			restrictions.add( equal( collection.targetColumns().get( i ).reference( owner ), foreignKey.get( i ) ) );
		}
		final var ownerKey = references( owner, target.keyColumns() );
		restrictions.add( changeset.logged( ownerKey, Logged.DELETED ) );
		// The referenced value may have since been assigned to another owner.
		// Only the revision preceding this changeset identifies the old collection.
		final var end = target.invalidatingChangesetIdMapping();
		restrictions.add( end == null
				? changeset.lastEarlierRow( target, owner, ownerKey )
				: equal( column( owner, end ), changeset.value( end ) ) );
		restrictions.add( changeset.notPreviouslyRemoved( target, owner, ownerKey ) );
		if ( stillAbsent ) {
			restrictions.add( not( changeset.exists( ownerKey, target ) ) );
		}
		return statement.exists( statement.from( owner ), and( restrictions.toArray( new Predicate[0] ) ) );
	}
}
