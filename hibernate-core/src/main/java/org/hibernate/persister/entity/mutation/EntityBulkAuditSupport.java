package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.DiscriminatorValue;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.OneToManyCollectionPart;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.greaterThan;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.leftJoin;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.or;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;
import static org.hibernate.persister.collection.mutation.AuditCollectionHelper.isIndexedElementCollection;

/// Writes the audit rows of the entities of an audited hierarchy which mutation
/// queries modified.
///
/// When the transaction completes, the audit rows of every entity in the change
/// log are written by one statement for each audit log table and kind of
/// modification. An entity which no longer exists is removed, unless it did not
/// exist before the transaction either. An entity which exists is added if its
/// last audit row records its removal, or if it has no audit row and the session
/// created it, and is otherwise modified.
///
/// @author Gavin King
/// @since 8.1
@Internal
public class EntityBulkAuditSupport extends EntityBulkChangeSupport {
	/// An audit log table, with the table of the entity whose rows it records.
	///
	/// @param keyColumns the key columns of the table of the entity, which the audit table copies
	/// @param copiedColumns the other columns the audit table copies
	/// @param anchor the identifier table of the entity, if the table is optional, and so may
	///               have no row for an entity, in which case the audit row has null columns
	/// @param discriminated the subclass which owns an optional table in a table shared
	///                      by the hierarchy, whose entities the rows of the anchor table
	///                      are restricted to
	private record AuditedTable(
			String tableName,
			List<String> keyColumns,
			String auditTableName,
			List<String> copiedColumns,
			SelectableMapping changesetIdMapping,
			@Nullable SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetIdMapping,
			@Nullable Anchor anchor,
			@Nullable EntityPersister discriminated) {
	}

	private record Anchor(String tableName, List<String> keyColumns) {
	}

	/// The current changeset, as a timestamp function or as an identifier.
	private record Changeset(@Nullable String timestampFunction, @Nullable Object id) {
		Expression value(BulkStatement statement, SelectableMapping mapping) {
			return changesetId( statement, timestampFunction, id, mapping );
		}
	}

	private volatile @Nullable List<AuditedTable> auditedTables;
	private volatile @Nullable ColumnTypes columnTypes;

	public EntityBulkAuditSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		super( rootPersister, creationContext );
	}

	@Override
	protected Changes changes(@Nonnull SharedSessionContractImplementor session) {
		return session.getAuditWorkQueue().bulkChanges( this );
	}

	@Override
	public Change updateKind(EntityPersister target, int[] assignedAttributes) {
		return isExcludedFromAuditing( target, assignedAttributes ) ? Change.NONE : Change.UPDATE;
	}

	private static boolean isExcludedFromAuditing(EntityPersister entityDescriptor, int[] assignedAttributes) {
		if ( assignedAttributes.length == 0 ) {
			return false;
		}
		for ( int position : assignedAttributes ) {
			if ( !entityDescriptor.isPropertyAuditedExcluded( position ) ) {
				return false;
			}
		}
		return true;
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
		final var auditSupport = castNonNull( getRootPersister().getEntityAuditSupport() );
		final String timestampFunction = auditSupport.getCurrentTimestampFunctionName();
		final Object changesetId = timestampFunction == null ? session.getCurrentChangesetIdentifier() : null;
		final var changeset = new Changeset( timestampFunction, changesetId );
		final var tables = auditedTables();
		// An entity is recorded as removed only if the transaction removed entities,
		// and as added only if the transaction created entities
		final boolean removals = hasRemovals( changes );
		final boolean onlyRemovals = hasOnlyRemovals( changes );
		final boolean creations = hasCreations( changes );
		final boolean onlyCreations = hasOnlyCreations( changes );
		// Even an insert may need to end a DEL row from an earlier changeset.
		for ( var table : tables ) {
			final var invalidatingMapping = table.invalidatingChangesetIdMapping;
			if ( invalidatingMapping != null ) {
				final var statement = newStatement();
				final var audit = table( table.auditTableName, "u" );
				final var key = keyColumns( table, audit );
				Predicate restriction = and(
						isNull( column( audit, invalidatingMapping ) ),
						logged( statement, key, changes, Logged.ANY )
				);
				if ( removals ) {
					final var notDeleted = notPreviouslyRemoved( statement, table, audit, key, changeset );
					restriction = and(
							restriction,
							onlyRemovals ? notDeleted : or( exists( statement, key, rootTable( table ) ), notDeleted )
					);
				}
				statement.executeUpdate(
						new UpdateStatement(
								audit,
								List.of( new Assignment(
										column( audit, invalidatingMapping ),
										changeset.value( statement, invalidatingMapping )
								) ),
								restriction
						),
						session
				);
			}
		}
		for ( var table : tables ) {
			// A removed entity is recorded by a copy of its last audit row
			if ( removals ) {
				copyLastRows( table, changeset, changes, session );
				if ( onlyRemovals ) {
					continue;
				}
			}
			// An added or modified entity is recorded by a copy of its current row
			if ( table.modificationTypeMapping == null ) {
				copyCurrentRows( table, changeset, null, false, changes, session );
			}
			else if ( creations && !onlyCreations ) {
				copyCurrentRows( table, changeset, ModificationType.ADD, true, changes, session );
				copyCurrentRows( table, changeset, ModificationType.MOD, true, changes, session );
			}
			else {
				final var type = creations ? ModificationType.ADD : ModificationType.MOD;
				copyCurrentRows( table, changeset, type, false, changes, session );
			}
		}
		if ( removals ) {
			removeCollections( changes, changeset, hasCollectionChanges, session );
		}
	}

	/// The elements of the collections of a removed entity are recorded by copies
	/// of their last audit rows, instead of by the rows written for this changeset.
	private void removeCollections(
			Changes changes,
			Changeset changeset,
			boolean hasCollectionChanges,
			SharedSessionContractImplementor session
	) {
		for ( var collection : auditedCollections() ) {
			if ( hasCollectionChanges ) {
				final var delete = newStatement();
				final var deleted = table( collection.auditTableName, "d" );
				delete.executeUpdate(
						new DeleteStatement(
								deleted,
								and(
										equal(
												column( deleted, collection.changesetIdMapping ),
												changeset.value( delete, collection.changesetIdMapping )
										),
										removedOwner( delete, collection, deleted, changes, changeset, true )
								)
						),
						session
				);
			}
			final var invalidatingMapping = collection.invalidatingChangesetIdMapping;
			if ( invalidatingMapping != null ) {
				final var update = newStatement();
				final var ended = table( collection.auditTableName, "u" );
				final int closed = update.executeUpdate(
						new UpdateStatement(
								ended,
								List.of( new Assignment(
										column( ended, invalidatingMapping ),
										changeset.value( update, invalidatingMapping )
								) ),
								and(
										isNull( column( ended, invalidatingMapping ) ),
										notEqual(
												column( ended, collection.modificationTypeMapping ),
												update.parameter(
														ModificationType.DEL,
														collection.modificationTypeMapping.getJdbcMapping()
												)
										),
										notEqual(
												column( ended, collection.changesetIdMapping ),
												changeset.value( update, collection.changesetIdMapping )
										),
										removedOwner( update, collection, ended, changes, changeset, false )
								)
						),
						session
				);
				// With collection changes, the session might already have closed rows.
				if ( !hasCollectionChanges && closed == 0 ) {
					continue;
				}
			}
			copyLastCollectionRows( collection, changeset, changes, hasCollectionChanges, session );
		}
	}

	private void copyLastCollectionRows(
			AuditedCollection collection,
			Changeset changeset,
			Changes changes,
			boolean hasCollectionChanges,
			SharedSessionContractImplementor session
	) {
		final var statement = newStatement();
		final var target = table( collection.auditTableName, InsertSelectStatement.DEFAULT_ALIAS );
		final var source = table( collection.auditTableName, "s" );
		final var insert = new InsertSelectStatement( target, List.of() );
		final var select = statement.from( source );
		for ( String column : collection.columns ) {
			final var type = collection.columnTypes.get( column );
			insert.addTargetColumnReference( column( target, column, type ) );
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl( column( source, column, type ) ) );
		}
		final var changesetMapping = collection.changesetIdMapping;
		final var modificationTypeMapping = collection.modificationTypeMapping;
		insert.addTargetColumnReference( column( target, changesetMapping ) );
		select.getSelectClause().addSqlSelection( new SqlSelectionImpl( changeset.value( statement, changesetMapping ) ) );
		insert.addTargetColumnReference( column( target, modificationTypeMapping ) );
		select.getSelectClause().addSqlSelection( new SqlSelectionImpl(
				statement.cast( statement.parameter( ModificationType.DEL, modificationTypeMapping.getJdbcMapping() ),
						modificationTypeMapping ) ) );
		final var end = collection.invalidatingChangesetIdMapping;
		// Without session collection work, only the update above closed rows.
		// Otherwise, a recreated owner might already have replacement elements.
		final var previous = end != null && !hasCollectionChanges
				? equal( column( source, end ), changeset.value( statement, end ) )
				: lastCollectionRow( statement, collection, source, changeset );
		select.applyPredicate( and( previous, removedOwner( statement, collection, source, changes, changeset, false ) ) );
		insert.setSourceSelectStatement( select );
		statement.executeUpdate( insert, session );
	}

	private static Predicate lastCollectionRow(
			BulkStatement statement,
			AuditedCollection collection,
			NamedTableReference source,
			Changeset changeset
	) {
		final var changesetMapping = collection.changesetIdMapping;
		final var modificationTypeMapping = collection.modificationTypeMapping;
		// the last audit row of an element has no later audit row
		final var later = table( collection.auditTableName, "n" );
		final List<Predicate> sameElement = new ArrayList<>();
		for ( String column : collection.identityColumns ) {
			final var type = collection.columnTypes.get( column );
			sameElement.add( equal( column( later, column, type ), column( source, column, type ) ) );
		}
		sameElement.add( greaterThan( column( later, changesetMapping ), column( source, changesetMapping ) ) );
		return and(
				not( statement.exists( statement.from( later ), and( sameElement.toArray( new Predicate[0] ) ) ) ),
				notEqual(
						column( source, modificationTypeMapping ),
						statement.parameter( ModificationType.DEL, modificationTypeMapping.getJdbcMapping() )
				),
				notEqual( column( source, changesetMapping ), changeset.value( statement, changesetMapping ) )
		);
	}

	/// Restricts the rows of a collection audit table to the elements of entities
	/// which the transaction removed. If the owner was recreated, keep its new
	/// collection audit rows and record removals of the old elements they did not replace.
	private Predicate removedOwner(
			BulkStatement statement,
			AuditedCollection collection,
			NamedTableReference rows,
			Changes changes,
			Changeset changeset,
			boolean stillAbsent
	) {
		final var targetTable = collection.targetTable;
		final List<ColumnReference> foreignKey = new ArrayList<>();
		for ( String column : collection.keyColumns ) {
			foreignKey.add( column( rows, column, collection.columnTypes.get( column ) ) );
		}
		if ( collection.targetColumns.equals( targetTable.keyColumns ) ) {
			final var removed = logged( statement, foreignKey, changes, Logged.DELETED );
			return stillAbsent ? and( removed, not( exists( statement, foreignKey, targetTable ) ) ) : removed;
		}
		else {
			// the target of the foreign key is not the key of the owner
			final var owner = table( targetTable.auditTableName, "t" );
			final var types = columnTypes();
			final List<Predicate> restrictions = new ArrayList<>();
			for ( int i = 0; i < foreignKey.size(); i++ ) {
				final String targetColumn = collection.targetColumns.get( i );
				restrictions.add( equal(
						column( owner, targetColumn, types.get( targetTable.tableName, targetColumn ) ),
						foreignKey.get( i )
				) );
			}
			final var ownerKey = keyColumns( targetTable, owner );
			restrictions.add( logged( statement, ownerKey, changes, Logged.DELETED ) );
			// The referenced value may have since been assigned to another owner.
			// Only the revision preceding this changeset identifies the old collection.
			final var end = targetTable.invalidatingChangesetIdMapping;
			restrictions.add( end == null
					? lastEarlierRow( statement, targetTable, owner, ownerKey, changeset )
					: equal( column( owner, end ), changeset.value( statement, end ) ) );
			restrictions.add( notPreviouslyRemoved( statement, targetTable, owner, ownerKey, changeset ) );
			if ( stillAbsent ) {
				restrictions.add( not( exists( statement, ownerKey, targetTable ) ) );
			}
			return statement.exists( statement.from( owner ), and( restrictions.toArray( new Predicate[0] ) ) );
		}
	}

	/// In a table-per-class hierarchy each concrete table holds its own identifier and modification type.
	private AuditedTable rootTable(AuditedTable table) {
		return getRootPersister() instanceof UnionSubclassEntityPersister ? table : auditedTables().get( 0 );
	}

	/// Restricts rows to those whose key the current table holds.
	private Predicate exists(BulkStatement statement, List<? extends Expression> key, AuditedTable table) {
		final var current = table( table.tableName, "c" );
		final var currentKey = keyColumns( table, current );
		final var restrictions = new Predicate[key.size()];
		for ( int i = 0; i < restrictions.length; i++ ) {
			restrictions[i] = equal( currentKey.get( i ), key.get( i ) );
		}
		return statement.exists( statement.from( current ), and( restrictions ) );
	}

	/// Restricts rows to those of entities whose last root audit row of an earlier
	/// changeset records their removal.
	private Predicate lastRowRemoved(
			BulkStatement statement,
			List<? extends Expression> key,
			Changeset changeset,
			AuditedTable rootTable) {
		final var modificationTypeMapping = castNonNull( rootTable.modificationTypeMapping );
		final var last = table( rootTable.auditTableName, "o" );
		final var lastKey = keyColumns( rootTable, last );
		final List<Predicate> restrictions = new ArrayList<>();
		restrictions.add( equal(
				column( last, modificationTypeMapping ),
				statement.parameter( ModificationType.DEL, modificationTypeMapping.getJdbcMapping() )
		) );
		for ( int i = 0; i < lastKey.size(); i++ ) {
			restrictions.add( equal( lastKey.get( i ), key.get( i ) ) );
		}
		restrictions.add( lastEarlierRow( statement, rootTable, last, lastKey, changeset ) );
		return statement.exists( statement.from( last ), and( restrictions.toArray( new Predicate[0] ) ) );
	}

	/// The audit row immediately preceding the changeset being written.
	private Predicate lastEarlierRow(
			BulkStatement statement,
			AuditedTable table,
			NamedTableReference row,
			List<ColumnReference> key,
			Changeset changeset
	) {
		final var revision = table.changesetIdMapping;
		return and(
				notEqual( column( row, revision ), changeset.value( statement, revision ) ),
				noLaterRow( statement, table, row, key, changeset )
		);
	}

	/// Whether an audit row already exists, optionally restricted to this changeset.
	private Predicate audited(
			BulkStatement statement,
			List<? extends Expression> key,
			AuditedTable table,
			@Nullable Changeset changeset) {
		final var audit = table( table.auditTableName, "o" );
		final var auditKey = keyColumns( table, audit );
		final var restrictions = new Predicate[key.size() + ( changeset == null ? 0 : 1 )];
		for ( int i = 0; i < key.size(); i++ ) {
			restrictions[i] = equal( auditKey.get( i ), key.get( i ) );
		}
		if ( changeset != null ) {
			restrictions[key.size()] = equal(
					column( audit, table.changesetIdMapping ),
					changeset.value( statement, table.changesetIdMapping )
			);
		}
		return statement.exists( statement.from( audit ), and( restrictions ) );
	}

	private void copyCurrentRows(
			AuditedTable table,
			Changeset changeset,
			@Nullable ModificationType modificationType,
			boolean distinguishAdded,
			Changes changes,
			SharedSessionContractImplementor session) {
		final var statement = newStatement();
		final var anchor = table.anchor;
		final var current = table( table.tableName, "s" );
		final NamedTableReference keySource;
		final List<ColumnReference> key;
		final QuerySpec select;
		if ( anchor == null ) {
			keySource = current;
			key = keyColumns( table, current );
			select = statement.from( current );
		}
		else {
			keySource = table( anchor.tableName, "a" );
			key = new ArrayList<>();
			final var types = columnTypes();
			for ( String column : anchor.keyColumns ) {
				key.add( column( keySource, column, types.get( anchor.tableName, column ) ) );
			}
			select = statement.from( keySource );
			final var currentKey = keyColumns( table, current );
			final var joinRestrictions = new Predicate[key.size()];
			for ( int i = 0; i < joinRestrictions.length; i++ ) {
				joinRestrictions[i] = equal( currentKey.get( i ), key.get( i ) );
			}
			leftJoin( select, current, and( joinRestrictions ) );
		}
		final var insert = insertInto( table, modificationType != null );
		final var target = insert.getTargetTable();
		for ( var column : key ) {
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl( column ) );
		}
		final var types = columnTypes();
		for ( String column : table.copiedColumns ) {
			select.getSelectClause().addSqlSelection(
					new SqlSelectionImpl( column( current, column, types.get( table.tableName, column ) ) ) );
		}
		select.getSelectClause().addSqlSelection(
				new SqlSelectionImpl( changeset.value( statement, table.changesetIdMapping ) ) );
		final var modificationTypeMapping = table.modificationTypeMapping;
		if ( modificationTypeMapping != null ) {
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl(
					statement.cast(
							statement.parameter( castNonNull( modificationType ), modificationTypeMapping.getJdbcMapping() ),
							modificationTypeMapping
					)
			) );
		}
		final List<Predicate> restrictions = new ArrayList<>();
		final var discriminated = table.discriminated;
		if ( discriminated != null ) {
			restrictions.add( discriminatorRestriction( discriminated, keySource ) );
		}
		// Reference the temporary log just once per statement, as required by MySQL.
		// The ADD runs first, so the MOD may simply skip the rows it just wrote.
		if ( distinguishAdded && modificationType == ModificationType.ADD ) {
			restrictions.add( logged( statement, key, changes, Logged.CREATED ) );
			restrictions.add( or(
					not( audited( statement, key, table, null ) ),
					lastRowRemoved( statement, key, changeset, table )
			) );
		}
		else {
			restrictions.add( logged( statement, key, changes, Logged.ANY ) );
			if ( distinguishAdded ) {
				restrictions.add( not( audited( statement, key, table, changeset ) ) );
			}
		}
		select.applyPredicate( and( restrictions.toArray( new Predicate[0] ) ) );
		insert.setSourceSelectStatement( select );
		assert target != null;
		statement.executeUpdate( insert, session );
	}

	private void copyLastRows(
			AuditedTable table,
			Changeset changeset,
			Changes changes,
			SharedSessionContractImplementor session) {
		final var statement = newStatement();
		final var source = table( table.auditTableName, "s" );
		final var insert = insertInto( table, table.modificationTypeMapping != null );
		final var select = statement.from( source );
		final var key = keyColumns( table, source );
		for ( var column : key ) {
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl( column ) );
		}
		final var types = columnTypes();
		for ( String column : table.copiedColumns ) {
			select.getSelectClause().addSqlSelection(
					new SqlSelectionImpl( column( source, column, types.get( table.tableName, column ) ) ) );
		}
		final var changesetMapping = table.changesetIdMapping;
		select.getSelectClause().addSqlSelection( new SqlSelectionImpl( changeset.value( statement, changesetMapping ) ) );
		final var modificationTypeMapping = table.modificationTypeMapping;
		if ( modificationTypeMapping != null ) {
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl(
					statement.cast(
							statement.parameter( ModificationType.DEL, modificationTypeMapping.getJdbcMapping() ),
							modificationTypeMapping
					)
			) );
		}
		final var invalidatingMapping = table.invalidatingChangesetIdMapping;
		final Predicate previous;
		if ( invalidatingMapping != null ) {
			// The validity strategy just ended the row to copy.
			previous = equal( column( source, invalidatingMapping ), changeset.value( statement, invalidatingMapping ) );
		}
		else {
			previous = and(
					noLaterRow( statement, table, source, key, null ),
					notPreviouslyRemoved( statement, table, source, key, changeset )
			);
		}
		var restriction = and( previous, logged( statement, key, changes, Logged.ANY ) );
		if ( !hasOnlyRemovals( changes ) ) {
			restriction = and( restriction, not( exists( statement, key, rootTable( table ) ) ) );
		}
		select.applyPredicate( restriction );
		insert.setSourceSelectStatement( select );
		statement.executeUpdate( insert, session );
	}

	/// The latest root audit row already tells us whether the entity was
	/// deleted. Only a table without a modification type needs to look it up.
	private Predicate notPreviouslyRemoved(
			BulkStatement statement,
			AuditedTable table,
			NamedTableReference source,
			List<ColumnReference> key,
			Changeset changeset
	) {
		final var type = table.modificationTypeMapping;
		return type == null
				? not( lastRowRemoved( statement, key, changeset, rootTable( table ) ) )
				: notEqual( column( source, type ), statement.parameter( ModificationType.DEL, type.getJdbcMapping() ) );
	}

	private Predicate noLaterRow(
			BulkStatement statement,
			AuditedTable table,
			NamedTableReference source,
			List<ColumnReference> key,
			@Nullable Changeset exclude
	) {
		final var changesetMapping = table.changesetIdMapping;
		final var later = table( table.auditTableName, "n" );
		final var laterKey = keyColumns( table, later );
		final var laterRestrictions = new Predicate[key.size() + ( exclude == null ? 1 : 2 )];
		for ( int i = 0; i < key.size(); i++ ) {
			laterRestrictions[i] = equal( laterKey.get( i ), key.get( i ) );
		}
		laterRestrictions[key.size()] =
				greaterThan( column( later, changesetMapping ), column( source, changesetMapping ) );
		if ( exclude != null ) {
			laterRestrictions[key.size() + 1] =
					notEqual( column( later, changesetMapping ), exclude.value( statement, changesetMapping ) );
		}
		return not( statement.exists( statement.from( later ), and( laterRestrictions ) ) );
	}

	/// An insert into the given audit table of the key columns, the copied columns,
	/// the changeset and, if the table has one, the modification type.
	private InsertSelectStatement insertInto(AuditedTable table, boolean withModificationType) {
		final var target = table( table.auditTableName, InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( target, List.of() );
		final var types = columnTypes();
		for ( String column : table.keyColumns ) {
			insert.addTargetColumnReference( column( target, column, types.get( table.tableName, column ) ) );
		}
		for ( String column : table.copiedColumns ) {
			insert.addTargetColumnReference( column( target, column, types.get( table.tableName, column ) ) );
		}
		insert.addTargetColumnReference( column( target, table.changesetIdMapping ) );
		final var modificationTypeMapping = table.modificationTypeMapping;
		if ( withModificationType && modificationTypeMapping != null ) {
			insert.addTargetColumnReference( column( target, modificationTypeMapping ) );
		}
		return insert;
	}

	/// The key columns of the given reference to the current table or audit table.
	private List<ColumnReference> keyColumns(AuditedTable table, NamedTableReference reference) {
		final var types = columnTypes();
		final List<ColumnReference> columns = new ArrayList<>();
		for ( String column : table.keyColumns ) {
			columns.add( column( reference, column, types.get( table.tableName, column ) ) );
		}
		return columns;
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

	private ColumnTypes columnTypes() {
		var types = columnTypes;
		if ( types == null ) {
			columnTypes = types = new ColumnTypes( getRootPersister(), getFactory() );
		}
		return types;
	}

	/// The audit log table of a collection of an entity of the hierarchy.
	///
	/// @param columns the columns the audit table copies from the collection table
	/// @param keyColumns the columns of the foreign key to the owner
	/// @param identityColumns the columns which identify an element of the collection
	/// @param targetTable the table of the owner which holds the target of the foreign key
	/// @param targetColumns the target columns of the foreign key
	/// @param columnTypes the JDBC types of the columns of the collection table
	private record AuditedCollection(
			String auditTableName,
			List<String> columns,
			List<String> keyColumns,
			List<String> identityColumns,
			SelectableMapping changesetIdMapping,
			SelectableMapping modificationTypeMapping,
			@Nullable SelectableMapping invalidatingChangesetIdMapping,
			AuditedTable targetTable,
			List<String> targetColumns,
			Map<String, JdbcMapping> columnTypes) {
	}

	private volatile @Nullable List<AuditedCollection> auditedCollections;

	private List<AuditedCollection> auditedCollections() {
		var collections = auditedCollections;
		if ( collections == null ) {
			collections = buildAuditedCollections();
			auditedCollections = collections;
		}
		return collections;
	}

	private List<AuditedCollection> buildAuditedCollections() {
		final List<AuditedCollection> collections = new ArrayList<>();
		final String rootEntityName = getRootPersister().getEntityName();
		getFactory().getMappingMetamodel().forEachCollectionDescriptor( collectionPersister -> {
			final var attributeMapping = collectionPersister.getAttributeMapping();
			final var auditMapping = attributeMapping.getAuditMapping();
			if ( auditMapping != null
					&& collectionPersister.getOwnerEntityPersister().getRootEntityName().equals( rootEntityName ) ) {
				collections.add( auditedCollection( collectionPersister, attributeMapping, auditMapping ) );
			}
		} );
		return collections;
	}

	private AuditedCollection auditedCollection(
			CollectionPersister collectionPersister,
			PluralAttributeMapping attributeMapping,
			AuditMapping auditMapping) {
		final String collectionTableName =
				( (CollectionMutationTarget) collectionPersister ).getCollectionTableMapping().getTableName();
		final List<String> columns = new ArrayList<>();
		final List<String> identityColumns = new ArrayList<>();
		final Map<String, JdbcMapping> columnTypes = new HashMap<>();
		final var keyDescriptor = attributeMapping.getKeyDescriptor();
		final List<String> keyColumns = new ArrayList<>();
		keyDescriptor.getKeyPart().forEachSelectable( (index, selectable) -> {
			keyColumns.add( selectable.getSelectionExpression() );
			columnTypes.put( selectable.getSelectionExpression(), selectable.getJdbcMapping() );
		} );
		columns.addAll( keyColumns );
		identityColumns.addAll( keyColumns );
		final var identifierDescriptor = attributeMapping.getIdentifierDescriptor();
		if ( identifierDescriptor != null ) {
			identifierDescriptor.forEachSelectable( (index, selectable) -> {
				columns.add( selectable.getSelectionExpression() );
				identityColumns.add( selectable.getSelectionExpression() );
				columnTypes.put( selectable.getSelectionExpression(), selectable.getJdbcMapping() );
			} );
		}
		else {
			final var indexDescriptor = attributeMapping.getIndexDescriptor();
			if ( indexDescriptor != null ) {
				indexDescriptor.forEachInsertable( (index, selectable) -> {
					columns.add( selectable.getSelectionExpression() );
					identityColumns.add( selectable.getSelectionExpression() );
					columnTypes.put( selectable.getSelectionExpression(), selectable.getJdbcMapping() );
				} );
			}
		}
		final boolean elementIdentifies = !isIndexedElementCollection( attributeMapping );
		final var elementDescriptor = attributeMapping.getElementDescriptor();
		final ModelPart element =
				elementDescriptor instanceof OneToManyCollectionPart oneToMany
						? oneToMany.getAssociatedEntityMappingType().getIdentifierMapping()
						: elementDescriptor;
		element.forEachSelectable( (index, selectable) -> {
			if ( element != elementDescriptor || selectable.isInsertable() && !selectable.isFormula() ) {
				columns.add( selectable.getSelectionExpression() );
				columnTypes.put( selectable.getSelectionExpression(), selectable.getJdbcMapping() );
				if ( elementIdentifies ) {
					identityColumns.add( selectable.getSelectionExpression() );
				}
			}
		} );
		final List<String> targetColumns = new ArrayList<>();
		keyDescriptor.getTargetPart().forEachSelectable( (index, selectable) -> targetColumns.add( selectable.getSelectionExpression() ) );
		final String targetTableName = keyDescriptor.getTargetTable();
		AuditedTable targetTable = auditedTables().get( 0 );
		for ( var table : auditedTables() ) {
			if ( table.tableName.equals( targetTableName ) ) {
				targetTable = table;
			}
		}
		return new AuditedCollection(
				auditMapping.resolveTableName( collectionTableName ),
				columns,
				keyColumns,
				identityColumns,
				auditMapping.getChangesetIdMapping( collectionTableName ),
				castNonNull( auditMapping.getModificationTypeMapping( collectionTableName ) ),
				auditMapping.getInvalidatingChangesetIdMapping( collectionTableName ),
				targetTable,
				targetColumns,
				Map.copyOf( columnTypes )
		);
	}

	private List<AuditedTable> auditedTables() {
		var tables = auditedTables;
		if ( tables == null ) {
			tables = buildAuditedTables();
			auditedTables = tables;
		}
		return tables;
	}

	private List<AuditedTable> buildAuditedTables() {
		final List<AuditedTable> tables = new ArrayList<>();
		final Set<String> tableNames = new HashSet<>();
		addAuditedTables( getRootPersister(), tables, tableNames );
		for ( var subtype : getRootPersister().getSubMappingTypes() ) {
			addAuditedTables( subtype.getEntityPersister(), tables, tableNames );
		}
		return tables;
	}

	private void addAuditedTables(EntityPersister persister, List<AuditedTable> tables, Set<String> tableNames) {
		if ( persister instanceof UnionSubclassEntityPersister && persister.isAbstract() ) {
			return;
		}
		final var auditMapping = castNonNull( persister.getAuditMapping() );
		for ( var currentTable : persister.getTableMappings() ) {
			final String tableName = currentTable.getTableName();
			if ( !currentTable.isInverse() && tableNames.add( tableName ) ) {
				final List<String> tableKeyColumns = keyColumns( currentTable );
				final List<String> copiedColumns = new ArrayList<>();
				for ( String column : auditMapping.getCopiedColumns( tableName ) ) {
					if ( !tableKeyColumns.contains( column ) ) {
						copiedColumns.add( column );
					}
				}
				Anchor anchor = null;
				EntityPersister discriminated = null;
				if ( currentTable.isOptional() && !currentTable.isIdentifierTable() ) {
					// An optional table may have no row for an entity of the class which owns it.
					final var ownTable = ownTable( persister );
					anchor = new Anchor( ownTable.getTableName(), keyColumns( ownTable ) );
					if ( persister != getRootPersister() && ownTable.isIdentifierTable() ) {
						discriminated = persister;
					}
				}
				tables.add( new AuditedTable(
						tableName,
						tableKeyColumns,
						auditMapping.resolveTableName( tableName ),
						copiedColumns,
						auditMapping.getChangesetIdMapping( tableName ),
						auditMapping.getModificationTypeMapping( tableName ),
						auditMapping.getInvalidatingChangesetIdMapping( tableName ),
						anchor,
						discriminated
				) );
			}
		}
	}

	/// The table to which the class itself is mapped.
	private static EntityTableMapping ownTable(EntityPersister persister) {
		final String ownTableName = persister.getTableName();
		for ( var table : persister.getTableMappings() ) {
			if ( table.getTableName().equals( ownTableName ) ) {
				return table;
			}
		}
		return persister.getIdentifierTableMapping();
	}

	private static List<String> keyColumns(EntityTableMapping table) {
		final List<String> columns = new ArrayList<>();
		table.getKeyMapping().forEachKeyColumn( (position, key) -> columns.add( key.getColumnName() ) );
		return columns;
	}
}
