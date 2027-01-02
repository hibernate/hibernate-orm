package org.hibernate.persister.entity.mutation;

import java.util.List;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.CollectionTable;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkAuditMapping.references;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.addInsertSelection;

/// Copies the last membership rows as deletions when the owner or child is deleted.
@Internal
public final class CollectionAuditRemoval extends CollectionAuditRows {
	private final boolean hasCollectionChanges;
	private final Function<NamedTableReference, Predicate> restriction;

	CollectionAuditRemoval(
			@Nonnull AuditStatements changeset,
			@Nonnull CollectionTable collection,
			boolean hasCollectionChanges,
			@Nonnull Function<NamedTableReference, Predicate> restriction
	) {
		super( changeset, collection );
		this.hasCollectionChanges = hasCollectionChanges;
		this.restriction = restriction;
	}

	/// A mutation query logs changes for a whole hierarchy. Joined and
	/// single-table hierarchies record all deletions in the root table.
	static void removeDeletedChildrenInHierarchy(
			@Nonnull EntityPersister root,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var model = session.getFactory().getMappingMetamodel();
		// The set of subclass names includes the root itself.
		for ( var name : root.getSubclassEntityNames() ) {
			final var type = model.getEntityDescriptor( name );
			if ( root instanceof UnionSubclassEntityPersister ) {
				// Each concrete table also supplies deletions for roles of its supertypes.
				if ( !type.isAbstract() ) {
					removeDeletedChildren( type, session );
				}
			}
			else {
				removeDeletedChildren( root, type, session );
			}
		}
	}

	/// A child may be deleted without ever loading the owner. Restrict the
	/// membership rows by the child deletions recorded in this changeset.
	public static void removeDeletedChildren(
			@Nonnull EntityPersister child,
			@Nonnull SharedSessionContractImplementor session
	) {
		// Roles are registered against the declared element type. A removal
		// of a subtype also ends membership in collections of its supertypes.
		for ( EntityMappingType type = child; type != null; type = type.getSuperMappingType() ) {
			removeDeletedChildren( child, type.getEntityPersister(), session );
		}
	}

	private static void removeDeletedChildren(
			@Nonnull EntityPersister child,
			@Nonnull EntityPersister element,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var model = session.getFactory().getMappingMetamodel();
		final var roles = model.getCollectionRolesByEntityParticipant( element.getEntityName() );
		if ( roles == null ) {
			return;
		}
		for ( var role : roles ) {
			final var persister = model.getCollectionDescriptor( role );
			final var attribute = persister.getAttributeMapping();
			final var audit = attribute.getAuditMapping();
			if ( audit != null && persister.isOneToMany() && !persister.isInverse()
					&& persister.getElementPersister() == element ) {
				final var statement = new BulkStatement( session.getFactory(), child );
				final var changeset = new AuditStatements(
						statement,
						castNonNull( child.getEntityAuditSupport() ).getCurrentTimestampFunctionName(),
						session
				);
				final var removal = new CollectionAuditRemoval(
						changeset,
						BulkAuditMapping.collectionTable( attribute, audit ),
						true,
						rows -> deletedChild( child, element, changeset, rows )
				);
				final var mutations = statement.new Mutations( true );
				removal.remove( mutations, session );
				mutations.execute( session );
			}
		}
	}

	@Nonnull
	private static Predicate deletedChild(
			@Nonnull EntityPersister child,
			@Nonnull EntityPersister element,
			@Nonnull AuditStatements changeset,
			@Nonnull NamedTableReference rows
	) {
		final var mapping = castNonNull( child.getAuditMapping() );
		final var identifierTable = child.getIdentifierTableMapping();
		final var tableName = identifierTable.getTableName();
		final var deleted = table( mapping.resolveTableName( tableName ), "d" );
		final var revision = mapping.getChangesetIdMapping( tableName );
		final var type = castNonNull( mapping.getModificationTypeMapping( tableName ) );
		// A joined subclass may rename the key copied to the collection audit table.
		final var key = identifierTable.getKeyMapping();
		final var keyMatch = new Predicate[key.getJdbcTypeCount()];
		element.getIdentifierMapping().forEachSelectable( (i, selectable) ->
				keyMatch[i] = equal( column( deleted, key.getKeyColumn( i ) ), column( rows, selectable ) ) );
		return changeset.statement.exists(
				changeset.statement.from( deleted ),
				and(
						and( keyMatch ),
						equal( column( deleted, revision ), changeset.value( revision ) ),
						equal( column( deleted, type ), changeset.modificationType( ModificationType.DEL, type ) )
				)
		);
	}

	void remove(
			@Nonnull BulkStatement.Mutations mutations,
			@Nonnull SharedSessionContractImplementor session
	) {
		NamedTableReference closed = null;
		final var end = collection.invalidatingChangesetIdMapping();
		if ( end != null ) {
			final var ended = table( collection.auditTableName(), "u" );
			final var update = closeRows( ended, end );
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
		mutations.add( copyLastRows( closed ) );
	}

	@Nonnull
	private UpdateStatement closeRows(@Nonnull NamedTableReference rows, @Nonnull SelectableMapping end) {
		return changeset.closeRows(
				rows,
				end,
				and(
						isNull( column( rows, end ) ),
						notDeleted( rows ),
						notCurrent( rows ),
						restriction.apply( rows )
				)
		);
	}

	@Nonnull
	private InsertSelectStatement copyLastRows(@Nullable NamedTableReference closed) {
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
					: and( latest( source ), notDeleted( source ), notCurrent( source ) );
			select.applyPredicate( and( previous, restriction.apply( source ) ) );
		}
		return insert;
	}
}
