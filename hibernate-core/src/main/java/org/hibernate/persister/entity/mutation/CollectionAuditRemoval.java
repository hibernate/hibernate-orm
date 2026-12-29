package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.CollectionTable;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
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

/// Copies the last audit rows of a removed collection as deletions. The owner
/// restriction selects either one collection key or the owners in a bulk change log.
@Internal
public final class CollectionAuditRemoval {
	private final AuditStatements changeset;
	private final BulkStatement statement;
	private final CollectionTable collection;
	private final boolean hasCollectionChanges;
	private final Function<NamedTableReference, Predicate> ownerRestriction;

	CollectionAuditRemoval(
			@Nonnull AuditStatements changeset,
			@Nonnull CollectionTable collection,
			boolean hasCollectionChanges,
			@Nonnull Function<NamedTableReference, Predicate> ownerRestriction
	) {
		this.changeset = changeset;
		this.statement = changeset.statement;
		this.collection = collection;
		this.hasCollectionChanges = hasCollectionChanges;
		this.ownerRestriction = ownerRestriction;
	}

	/// Remove one collection whose initial membership was never loaded, excluding
	/// any rows already written for a recreated owner in this changeset.
	public static void remove(
			@Nonnull CollectionPersister persister,
			@Nonnull Object key,
			boolean hasCollectionChanges,
			@Nullable String timestampFunction,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var attribute = persister.getAttributeMapping();
		final var collection = BulkAuditMapping.collectionTable( attribute, castNonNull( attribute.getAuditMapping() ) );
		final var statement = new BulkStatement( session.getFactory(), persister.getOwnerEntityPersister() );
		final var changeset = new AuditStatements( statement, timestampFunction, session );
		final var mutations = statement.new Mutations( true );
		final var keyPart = attribute.getKeyDescriptor().getKeyPart();
		final var parameters = new JdbcParameterImpl[keyPart.getJdbcTypeCount()];
		keyPart.decompose(
				key,
				(index, value, mapping) -> {
					final var parameter = new JdbcParameterImpl( mapping.getJdbcMapping() );
					statement.bind( parameter, value );
					parameters[index] = parameter;
				},
				session
		);
		final var keyValues = List.of( parameters );
		final var removal = new CollectionAuditRemoval(
				changeset,
				collection,
				hasCollectionChanges,
				rows -> AuditStatements.matchingKey( collection.keyColumns(), rows, keyValues )
		);
		session.getJdbcCoordinator().executeBatch();
		removal.remove( mutations, session );
		mutations.execute( session );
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
						ownerRestriction.apply( rows )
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
					: lastCollectionRow( source );
			select.applyPredicate( and( previous, ownerRestriction.apply( source ) ) );
		}
		return insert;
	}

	@Nonnull
	private Predicate notDeleted(@Nonnull NamedTableReference row) {
		final var type = collection.modificationTypeMapping();
		return notEqual( column( row, type ), statement.parameter( ModificationType.DEL, type.getJdbcMapping() ) );
	}

	@Nonnull
	private Predicate notCurrent(@Nonnull NamedTableReference row) {
		final var revision = collection.changesetIdMapping();
		return notEqual( column( row, revision ), changeset.value( revision ) );
	}

	@Nonnull
	private Predicate lastCollectionRow(@Nonnull NamedTableReference source) {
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
				notDeleted( source ),
				notCurrent( source )
		);
	}
}
