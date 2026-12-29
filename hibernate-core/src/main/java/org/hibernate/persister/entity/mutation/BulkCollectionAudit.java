package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.AuditedCollection;
import org.hibernate.persister.entity.mutation.EntityBulkChangeSupport.Logged;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;

import static org.hibernate.persister.entity.mutation.BulkAuditMapping.references;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;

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
			new CollectionAuditRemoval(
					changeset,
					collection.table(),
					hasCollectionChanges,
					rows -> removedOwner( collection, rows, false )
			).remove( mutations, session );
		}
	}

	private DeleteStatement deleteCurrentRows(AuditedCollection collection) {
		final var deleted = table( collection.table().auditTableName(), "d" );
		final var revision = collection.table().changesetIdMapping();
		return new DeleteStatement(
				deleted,
				and(
						equal( column( deleted, revision ), changeset.value( revision ) ),
						removedOwner( collection, deleted, true )
				)
		);
	}

	/// Restricts the rows of a collection audit table to the elements of entities
	/// which the transaction removed. If the owner was recreated, keep its new
	/// collection audit rows and record removals of the old elements they did not replace.
	private Predicate removedOwner(AuditedCollection collection, NamedTableReference rows, boolean stillAbsent) {
		final var foreignKey = references( rows, collection.table().keyColumns() );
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
